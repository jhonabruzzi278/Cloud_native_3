# MS CRUD de ventas

Dueño del estado de cada venta en PostgreSQL. Crea la venta en `PENDING` junto a su evento Outbox **en una sola
transacción**, la publica en `ventas-raw` y la cierra en `PROCESSED` o `REJECTED` al consumir los resultados del
pipeline. Spring Boot 4.2 + Java 21, JDBC (`JdbcClient`) y Flyway. Contrato: [contrato de eventos](../../docs/contrato-eventos.md).

```
POST /api/ordenes ─▶ [ orden + venta PENDING + venta_transicion + outbox ]  (1 transacción)
                                         │
              publicador (cada 500 ms, FOR UPDATE SKIP LOCKED, acks=all)
                                         ▼
                                    ventas-raw ─▶ ms-validador ─▶ ms-negocio
                                                                     │
       consumidor read_committed ◀── ventas-procesadas / ventas-rechazadas
                │
       venta PROCESSED | REJECTED  (+ venta_transicion con topic/partición/offset)
```

## API

No es pública: solo la llama el BFF por la red interna. El BFF pone en `X-Customer-Id` el claim `oid` del access token
ya verificado; el CRUD no valida tokens.

| Método y ruta | Cabeceras | Qué hace |
| --- | --- | --- |
| `GET /api/productos` | — | Catálogo activo (`id`, `nombre`, `categoria`, `precioClp`) |
| `GET /api/tiendas` | — | Tiendas activas (`id`, `nombre`, `formato`, `ciudad`) |
| `POST /api/ordenes` | `X-Customer-Id`, `Idempotency-Key` | Checkout. `202` + `Location`. Una venta `PENDING` por línea |
| `GET /api/ordenes/{ordenId}` | `X-Customer-Id` | Orden propia con el estado de cada venta. De otro cliente: `404` |
| `GET /api/ventas?page&size` | `X-Customer-Id` | Ventas propias en cualquier estado ("mis compras") |
| `GET /api/ventas/{eventId}` | `X-Customer-Id` | Venta propia + historial de transiciones. De otro cliente: `404` |
| `GET /api/ventas/procesadas?page&size&store&from&to` | — | Panel: **solo `PROCESSED`**, por `processed_at` desc, `size` ≤ 100. Cualquier otro parámetro (p. ej. `status`) → `400` |
| `GET /actuator/health/liveness` · `/readiness` · `/prometheus` | — | Salud (readiness depende de PostgreSQL, no de Kafka) y métricas |

Cuerpo del checkout. Precios y totales que mande el cliente se ignoran: el precio sale del catálogo.

```json
{"tiendaId": "paris-online", "paymentMethod": "débito", "items": [{"productoId": 1, "quantity": 2}]}
```

| Respuesta | Cuándo |
| --- | --- |
| `202` | Aceptada. Con la misma `Idempotency-Key` devuelve la misma orden y `Idempotent-Replayed: true` |
| `400` | Validación: `quantity` fuera de 1..100, 0 o más de 20 líneas, `paymentMethod` distinto de `débito`/`crédito`/`efectivo`, falta una cabecera, JSON inválido |
| `404` | Tienda o producto inexistente o inactivo |
| `422` | La `Idempotency-Key` ya se usó con otro carrito |
| `503` | PostgreSQL no disponible (sin traza en la respuesta) |

Con Kafka caído el checkout **sigue devolviendo `202`**: las ventas esperan en el Outbox y `outbox_pendientes` sube.

## Decisiones de diseño

- **Una venta por línea** (decisión D2): `Sale` v1 tiene un solo producto. La orden agrupa sus ventas solo en PostgreSQL.
- **Entrega al menos una vez** desde el Outbox. Si el CRUD muere entre el ack de Kafka y el commit, o si un envío vence
  por tiempo con el broker colgado, la fila se reenvía. `ms-negocio` descarta la copia por `eventId`
  (`EVENTO_DUPLICADO` en la DLQ) y los estados terminales del CRUD hacen el resto.
- **Estados terminales** en dos capas: el `UPDATE … WHERE status = 'PENDING'` del consumidor y un trigger de BD que
  rechaza cualquier salida de `PROCESSED`/`REJECTED`, aunque sea un `UPDATE` manual.
- **Expiración** (`VENTA_EXPIRA_MIN`, 15 min): se cuenta desde que la venta se **publicó**, no desde el checkout. Una
  venta que espera en el Outbox porque Kafka está caído no expira. Si el resultado llega después de expirar, se ignora
  y suma `resultado_tras_expirar_total`.
- **Mensajes que nunca podrán aplicarse** (ilegibles, venta desconocida o ya terminada) se registran con WARN y
  métrica y se dejan pasar; reintentarlos bloquearía la partición. Un fallo de PostgreSQL sí se reintenta sin límite
  (no se confirma el offset).
- **Consumidores** en el grupo `GROUP_ID` (`ms-crud`), `read_committed`, offset confirmado por registro después del
  commit de BD.

## Variables

| Variable | Defecto | Uso |
| --- | --- | --- |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER` | `localhost`, `5432`, `ventas`, `ventas` | PostgreSQL |
| `DB_PASSWORD` o archivo `/run/secrets/db_password` | — (**obligatoria**) | Sin ella el arranque se corta con un mensaje que dice qué falta |
| `KAFKA_BOOTSTRAP` | `localhost:9092` | Brokers |
| `RAW_TOPIC`, `PROCESSED_TOPIC`, `REJECTED_TOPIC` | `ventas-raw`, `ventas-procesadas`, `ventas-rechazadas` | Tópicos |
| `GROUP_ID` | `ms-crud` | Grupo de los consumidores de resultados |
| `OUTBOX_HABILITADO`, `OUTBOX_INTERVALO_MS`, `OUTBOX_LOTE`, `OUTBOX_BACKOFF_MAX_MS` | `true`, `500`, `100`, `10000` | Publicador |
| `VENTA_EXPIRA_MIN`, `EXPIRACION_INTERVALO_MS` | `15`, `60000` | Expiración |
| `CONSUMIDORES_HABILITADOS` | `true` | Consumidores de resultados |
| `LOG_FORMAT` | `logstash` | Logs JSON con `correlationId` y `eventId` del MDC |

## Métricas propias (`/actuator/prometheus`)

`ventas_creadas_total`, `ventas_transicion_total{hacia}`, `outbox_pendientes`, `outbox_publicados_total`,
`outbox_fallos_total`, `eventos_ignorados_total{motivo=REPETIDO|CONTRADICTORIO|DESCONOCIDO|ILEGIBLE|TRAS_EXPIRAR}`,
`rechazos_sin_eventid_total`, `resultado_tras_expirar_total`.

## Pruebas

| Tipo | Cómo | Qué cubre |
| --- | --- | --- |
| Unitarias (12) | Corren en `docker build` | Validación de entrada, forma del JSON `Sale` v1, arranque sin secreto (CRUD-03, 14, 15, 17) |
| Integración (18) | `-Pit`, necesitan Docker (Testcontainers: PostgreSQL 16 + Kafka) | CRUD-01 a CRUD-16 y CRUD-18 |
| Extremo a extremo | [`../scripts/probar-crud-e2e.ps1`](../scripts/probar-crud-e2e.ps1) con el compose arriba | CRUD-07 y CRUD-20 con `ms-validador` y `ms-negocio` reales |

```powershell
# Desde services/crud. Unitarias:
docker run --rm -v "${PWD}:/src" -v m2cache:/root/.m2 -w /src maven:3.9-eclipse-temurin-21 mvn -B -ntp test
# Unitarias + integración (Docker Desktop: el contenedor usa el socket de Docker y llega a los puertos por host.docker.internal):
docker run --rm -v "${PWD}:/src" -v m2cache:/root/.m2 -v /var/run/docker.sock:/var/run/docker.sock `
  -e TESTCONTAINERS_HOST_OVERRIDE=host.docker.internal -w /src maven:3.9-eclipse-temurin-21 mvn -B -ntp verify -Pit
```

Salidas guardadas: [03-crud-pruebas.txt](../evidencias/03-crud-pruebas.txt) (unitarias e integración) y
[02-crud-e2e.txt](../evidencias/02-crud-e2e.txt) (extremo a extremo).

`OutboxKafkaCaidoIT` pausa el broker. El envío vence por tiempo, pero el broker escribe la petición al reanudarse y el
Outbox la reenvía: en la evidencia aparecen 6 duplicados de 6 filas. La prueba exige que no se pierda ninguna venta y
que el orden de primera aparición sea el del Outbox; no exige cero duplicados, porque la garantía es *al menos una vez*.

Base de datos (acceso, respaldo y restauración): [docs/postgres.md](../../docs/postgres.md).
