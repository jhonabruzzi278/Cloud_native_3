# Servicios · SPA, BFF, MS CRUD y pipeline Kafka

| Servicio | Responsabilidad | Entrada → salida | Pruebas |
| --- | --- | --- | --- |
| [frontend](frontend) | SPA React: carrito, mis compras, panel y diagnóstico. Login Entra ID (Auth Code + PKCE). | navegador → `/bff/*` | 18 |
| [bff](bff) | Contrato de vistas para la SPA. Vuelve a verificar el access token de Entra ID; `customerId` = claim `oid`. Sin Kafka ni BD. | `/bff/*` → API del CRUD | 38 |
| [crud](crud) | Estado de cada venta en PostgreSQL. Checkout → `PENDING` + Outbox en una transacción; cierra la venta con los resultados. | `POST /api/ordenes` → `ventas-raw` · `ventas-procesadas` + `ventas-rechazadas` → `PROCESSED`/`REJECTED` | 12 + 18 IT |
| [ms-validador](ms-validador) | Valida y normaliza el contrato de venta. Sin estado. | `ventas-raw` → `ventas-validadas` · `ventas-raw-dlq` + `ventas-rechazadas` | 8 |
| [ms-negocio](ms-negocio) | Idempotencia por `eventId`, regla de monto, total final, `eventTime`/ventana/gracia. | `ventas-validadas` → `ventas-procesadas` · `ventas-agregadas` · `ventas-tardias` · DLQ/`ventas-rechazadas` | 7 |

Por qué dos servicios: [ADR 0001](../docs/adr/0001-separar-validador-y-procesador-de-negocio.md).
Mensajes, tópicos y estados: [contrato de eventos](../docs/contrato-eventos.md).

## Probar sin brokers (cada servicio)

```powershell
docker run --rm -v "${PWD}/ms-validador:/src" -v m2cache:/root/.m2 -w /src maven:3.9-eclipse-temurin-21 mvn -B -ntp test
docker run --rm -v "${PWD}/ms-negocio:/src" -v m2cache:/root/.m2 -w /src maven:3.9-eclipse-temurin-21 mvn -B -ntp test
```

Las pruebas de integración del CRUD (Testcontainers) se corren aparte: ver [crud/README.md](crud/README.md#pruebas).

## Probar de punta a punta (Kafka real: 2 brokers + ZooKeeper, PostgreSQL 16)

Desde esta carpeta. `up --build` solo construye cada imagen si pasan sus pruebas. La contraseña de PostgreSQL va en
`services/.env`, que no se versiona; el CRUD y PostgreSQL la reciben como secreto en `/run/secrets/db_password`.

```powershell
Copy-Item .env.example .env          # y cambie DB_PASSWORD
docker compose -p dsy1107-split up -d --build
# Recorrido completo del CRUD con el pipeline real (CRUD-07 y CRUD-20):
powershell -ExecutionPolicy Bypass -File scripts\probar-crud-e2e.ps1
# Escenarios controlados del pipeline (generador del laboratorio anterior):
docker compose -p dsy1107-split run --rm --no-deps --use-aliases -e PRODUCER_MODE=escenarios producer
docker compose -p dsy1107-split down -v
```

El script del CRUD deja su salida, con las consultas SQL y las métricas, en
[evidencias/02-crud-e2e.txt](evidencias/02-crud-e2e.txt). El API del CRUD queda en `http://localhost:8090/api/...`.

El BFF va en el perfil `bff` porque necesita los datos de Entra ID. Su prueba de extremo a extremo levanta el BFF con
un proveedor de tokens de desarrollo (perfil `dev-idp`) y deja la salida en
[evidencias/04-bff-e2e.txt](evidencias/04-bff-e2e.txt):

```powershell
powershell -ExecutionPolicy Bypass -File scripts\probar-bff-e2e.ps1
```

La SPA va en el perfil `web` (incluye el BFF) y queda en http://localhost:5173; cómo correrla con o sin Entra ID:
[frontend/README.md](frontend/README.md). Evidencias: [06](evidencias/06-frontend-pruebas.txt) y [07](evidencias/07-frontend-navegador.txt).

El modo `escenarios` publica la secuencia controlada (4 inválidos, 1 duplicado, 1 tardío dentro de gracia y 1 fuera).
Resultado esperado y verificado, guardado en [evidencias/01-pipeline-dividido.txt](evidencias/01-pipeline-dividido.txt):

| Tópico | Registros | Qué demuestra |
| --- | ---: | --- |
| `ventas-raw` | 12 | Entrada con 4 inválidos y 1 duplicado |
| `ventas-validadas` | 8 | Pasan los válidos; el duplicado **sí** pasa (el validador no deduplica) |
| `ventas-procesadas` | 7 | 8 menos el duplicado; incluye la tardía con `late=true` |
| `ventas-rechazadas` | 4 | Los 4 inválidos, correlacionables por `eventId` (el JSON cortado va con `eventId: null`); sin el duplicado |
| `ventas-raw-dlq` | 5 | 4 inválidos (`VALIDACION`) + 1 `EVENTO_DUPLICADO` (`NEGOCIO`) |
| `ventas-agregadas` | 2 | `[T, T+60)` = 3 ventas, $7.500 · `[T+60, T+120)` = 2 ventas, $12.000 (igual que el servicio único) |
| `ventas-tardias` | 1 | Venta válida de $9.000 fuera de gracia: no suma al agregado |

Lag de ambos grupos (`ms-validador`, `ms-negocio`): 0.

## Variables

| Servicio | Variable | Defecto |
| --- | --- | --- |
| ambos | `KAFKA_BOOTSTRAP`, `GROUP_ID`, `STREAMS_STATE_DIR` | `localhost:9092`, nombre del servicio, `/tmp/kafka-streams` |
| `ms-validador` | `RAW_TOPIC`, `VALIDATED_TOPIC`, `DLQ_TOPIC`, `REJECTED_TOPIC` | `ventas-raw`, `ventas-validadas`, `ventas-raw-dlq`, `ventas-rechazadas` |
| `ms-negocio` | `VALIDATED_TOPIC`, `PROCESSED_TOPIC`, `AGG_TOPIC`, `DLQ_TOPIC`, `REJECTED_TOPIC`, `LATE_TOPIC` | `ventas-validadas`, `ventas-procesadas`, `ventas-agregadas`, `ventas-raw-dlq`, `ventas-rechazadas`, `ventas-tardias` |
| `ms-negocio` | `WINDOW_SECONDS`, `WINDOW_GRACE_SECONDS`, `DEDUP_RETENTION_HOURS`, `MAX_SALE_TOTAL_CLP` | `60`, `30`, `24`, `10000000` |

## Qué falta para cerrar el pipeline (pasos siguientes del plan)

- El generador `producer` (`app/app`) queda solo para los escenarios controlados; las ventas reales entran por el
  Outbox del CRUD.
- Métricas propias de `ms-validador` y `ms-negocio` (procesados/rechazados/duplicados y latencia): hoy solo están las
  de JMX de Kafka/Streams. El CRUD ya expone las suyas.
- Desplegar en AWS: [`stack.yml`](../stack.yml) e [infraestructura](../infra/README.md) escritos y validados sin cuenta;
  falta aplicarlos. Este `compose.yaml` es solo el entorno local.
- `app/app` (servicio único) queda como referencia del laboratorio anterior; no se despliega en la arquitectura 2026.
