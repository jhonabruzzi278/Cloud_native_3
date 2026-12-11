# Plan de implementación detallado — lo que falta para el Examen Transversal 2026

Punto de partida (ya hecho y verificado): pipeline Kafka dividido en `ms-validador` y `ms-negocio`
([services/README.md](../services/README.md)), contrato de eventos y ADR 0001. Este plan cubre **todo lo que falta**,
en fases con dependencias, tareas y **criterios de aceptación (AC) verificables**. Los pesos salen de las pautas
EP5 (encargo) y EP6 (defensa).

## 0. Cómo leer este plan

- **AC** = criterio de aceptación con formato *Dado / Cuando / Entonces* y una **verificación** concreta (prueba, comando o
  archivo de evidencia). Una tarea no está terminada hasta que sus AC pasan y la evidencia está guardada en el repo.
- **Tamaño** por tarea: **S** ≈ medio día · **M** ≈ 1 día · **L** ≈ 2–3 días, de una persona. No conozco la fecha de
  entrega: el orden sale de las dependencias, no de un calendario.
- **Reparto sugerido** (3 integrantes): **A** backend (F1, F2, F7) · **B** identidad y frontend (F3, parte de F5) ·
  **C** infraestructura y Swarm (F4, F5, F6). **F8 es de los tres.** Cada AC lo revisa alguien distinto de quien lo
  construyó: en la defensa cada integrante debe poder explicar *todo*, no solo su parte.

## Avance

| Fase | Estado | Evidencia |
| --- | --- | --- |
| F0 | D1, D2, D3, D5 y D8 **propuestas**; **faltan D4, D6, D7 y D9** (necesitan datos del equipo) | [decisiones.md](decisiones.md) |
| F1 | **Hecha** (2026-12-11): CRUD-01 a CRUD-21 pasan | [services/crud](../services/crud/README.md) · [02-crud-e2e.txt](../services/evidencias/02-crud-e2e.txt) · [03-crud-pruebas.txt](../services/evidencias/03-crud-pruebas.txt) · [postgres.md](postgres.md) |
| F2 | **Hecha** (2026-12-11): BFF-01 a BFF-06 pasan; BFF-07 se verifica en F5 | [services/bff](../services/bff/README.md) · [openapi-bff.yaml](../services/bff/src/main/resources/openapi-bff.yaml) · [04-bff-e2e.txt](../services/evidencias/04-bff-e2e.txt) · [05-bff-pruebas.txt](../services/evidencias/05-bff-pruebas.txt) |
| F3–F8 | Pendientes. F3 y F5 esperan D4 y D7; F4 espera D6 | — |

Diferencias con lo escrito abajo, decididas al implementar F1: tabla `tienda` (el validador exige `store`, `storeFormat`
y `city`); la expiración cuenta desde la publicación en Kafka y no desde el checkout; CRUD-06 admite duplicados
(*al menos una vez*); endpoints extra `GET /api/tiendas` y `GET /api/ventas` (mis compras) para el BFF.

Diferencias decididas al implementar F2: el OpenAPI vive en `services/bff/src/main/resources/openapi-bff.yaml` (dentro
del contexto de `docker build`, así `ContratoOpenApiTest` corre en cada build); endpoints `GET /bff/ordenes/{id}`
(seguimiento tras el checkout) y `GET /bff/mis-ventas/{eventId}` (estado + historial); Actuator del BFF en un puerto
aparte (8091) que no se publica; un proveedor de tokens de desarrollo (perfil `dev-idp`) para probar el BFF de punta a
punta mientras D7 está pendiente.

## 1. Mapa de fases y dependencias

```
F0 Decisiones ──┬─▶ F1 MS CRUD + PostgreSQL + Outbox ──▶ F2 BFF ──▶ F3 Frontend + Entra ID ──┐
                │         (local, Docker)                              ▲                       │
                ├─▶ F4 Infra base (VPC, RDS, Kafka EC2, Swarm) ────────┼──▶ F5 ECR + stack.yml │
                │                                                      │    + ALB interno      ├─▶ F8 Evidencias
                └─▶ F3.1 Registro en Entra ID (manual, 1 vez) ─────────┘    + API Gateway      │   y defensa
                                                       F6 Autoscaling seguro (hooks) ◀─ F4/F5 ┤
                                                       F7 Observabilidad y métricas propias ◀─ F1/F5
```

Ruta crítica: **F0 → F1 → F2 → F3 → F5 → F8**. F4 y F3.1 corren en paralelo desde el día 1 (no dependen del código).

| Fase | Qué entrega | Indicadores de pauta que mueve | Tamaño total |
| --- | --- | --- | --- |
| F0 | Decisiones bloqueantes | todos | S |
| F1 | MS CRUD, PostgreSQL, Outbox, consumidores | EP5 #4 (15 %), #6 · EP6 #4 (15 %) | L+ |
| F2 | BFF | EP5 #1, #3, #4 · EP6 #3 | M |
| F3 | Frontend (carrito + panel) y Entra ID | EP5 #3 (14 %) · EP6 #3 (10 %) | L |
| F4 | VPC, subnets, RDS, Kafka en 2 EC2, SSM | EP5 #2 (12 %) · EP6 #2 (13 %), #7 | L |
| F5 | ECR, `stack.yml`, ALB interno, API Gateway | EP5 #3, #7 · EP6 #3, #6 | L |
| F6 | ASG con lifecycle hooks y drenaje | EP5 #7 (10 %) · EP6 #6 (12 %) | M |
| F7 | Métricas propias, dashboard, logs correlables | EP5 #8 · EP6 #8 | M |
| F8 | Evidencias, resiliencia en vivo, defensa | EP6 #9 (7 %) y todos | M |

## 2. F0 — Decisiones que bloquean (resolver antes de escribir código)

| ID | Decisión | Recomendación | Si no se decide |
| --- | --- | --- | --- |
| D1 | Stack de CRUD y BFF | **Spring Boot 4.2** + Java 21 (mismo JDK que los procesadores). La línea 3.x ya no tiene soporte OSS: 3.5 terminó el 30-06-2026; 4.2 lo tiene hasta el 31-12-2027 ([endoflife.date](https://endoflife.date/spring-boot)) | — |
| D2 | Qué es una "orden" | **Una venta por línea del carrito**: el contrato `Sale` v1 tiene un solo producto. El carrito se agrupa con `ordenId` solo en PostgreSQL | Habría que versionar `Sale` a v2 con ítems y tocar ambos procesadores |
| D3 | Frontend | **Una SPA** (React + Vite + `@azure/msal-browser`) con dos rutas: `/carrito` y `/panel` | — |
| D4 | HTTPS para el redirect URI de Entra ID | Entra solo admite `http://` para `localhost`. El ALB de la demo es HTTP. Recomendado: **CloudFront con su dominio `*.cloudfront.net` delante del ALB** (HTTPS sin comprar dominio). Alternativas: dominio + ACM + Route 53 Alias, o demo con la SPA en `http://localhost` contra API Gateway | El login no funciona en el ALB |
| D5 | Salida a Internet de las subnets privadas | **1 NAT Gateway + endpoint gateway de S3** (como el lab base). Documentar el costo y la alternativa de endpoints de interfaz (SSM, ecr.api, ecr.dkr) | — |
| D6 | Cuenta y región de AWS, perfil local, `instance_profile_name` con SSM + Parameter Store | `us-east-1` (default del lab base) | F4 no arranca |
| D7 | Tenant de Entra ID, quién registra las apps, usuario de prueba | Una persona registra; los tres tienen el usuario de prueba | F3 no arranca |
| D8 | Cómo se scrapean las tareas de Swarm | **Alloy como servicio `global`** en cada nodo: descubre tareas por DNS de la overlay (`tasks.<servicio>`), hace `remote_write` a Prometheus (EC2 de monitoreo) y envía logs a Loki | Prometheus fuera de la overlay no ve los contenedores |
| D9 | Fecha de entrega y de la defensa | La definen ustedes | No se puede calendarizar |

**AC-F0:** existe `docs/decisiones.md` con D1–D9 resueltas, quién decidió y fecha. *Verificación:* archivo versionado.

---

## 3. F1 — MS CRUD, PostgreSQL y Outbox (`services/crud`)

**Objetivo:** que una venta nazca en PostgreSQL como `PENDING` junto a su evento Outbox en **una sola transacción**, llegue a
`ventas-raw`, y vuelva como `PROCESSED` o `REJECTED`. **Dependencias:** F0 (D1, D2). Corre 100 % local, sin AWS.

### 3.1 Modelo de datos (migraciones Flyway)

| Tabla | Columnas clave | Reglas |
| --- | --- | --- |
| `producto` | `id`, `nombre`, `categoria`, `precio_clp` (int, 1..20 000 000), `activo` | Catálogo sembrado en `V2` (≥ 8 productos, uno caro para provocar el rechazo por monto). El tope de precio con `quantity` ≤ 100 mantiene `totalClp` dentro de 32 bits, que es lo que acepta `ms-validador` |
| `tienda` | `id` (texto), `nombre`, `formato`, `ciudad`, `activa` | Sembrada en `V2` con las tiendas del generador anterior. `ms-validador` exige `store`, `storeFormat` y `city` no vacíos, así que salen de aquí y no del cliente; `channel` = `web` si el formato es `online`, si no `presencial` |
| `orden` | `id` (uuid), `customer_id`, `tienda_id`, `channel`, `payment_method`, `idempotency_key`, `created_at` | `UNIQUE (customer_id, idempotency_key)` |
| `venta` | `event_id` (uuid, PK), `orden_id`, `customer_id`, campos de `Sale` v1, `total_clp` (bigint), `status`, `reason`, `stage`, `late`, `processed_at`, `created_at`, `updated_at` | `CHECK status IN ('PENDING','PROCESSED','REJECTED')`; **trigger** que impide salir de un estado terminal |
| `venta_transicion` | `event_id`, `desde`, `hacia`, `fuente` (`CHECKOUT`, `ventas-procesadas`, `ventas-rechazadas`, `EXPIRACION`), `topic`, `partition`, `offset`, `at` | Auditoría: es la traza request → topics → fila |
| `outbox` | `id` (bigserial), `event_id`, `topic`, `key`, `payload` (jsonb), `created_at`, `published_at`, `attempts`, `last_error` | Índice parcial sobre `published_at IS NULL` |

### 3.2 Tareas

| ID | Tarea | Tamaño |
| --- | --- | :-: |
| F1.1 | Esqueleto Spring Boot (Web, JDBC + Flyway, Actuator, `micrometer-registry-prometheus`, `spring-kafka`, Testcontainers), `Dockerfile` multi-etapa | S |
| F1.2 | Migraciones `V1` (esquema + trigger) y `V2` (catálogo) | S |
| F1.3 | `GET /api/productos` | S |
| F1.4 | `POST /api/ordenes`: precio del catálogo, total en 64 bits, `venta` + `outbox` + `venta_transicion` en una transacción, `Idempotency-Key` | M |
| F1.5 | Publicador Outbox: `SELECT … FOR UPDATE SKIP LOCKED`, productor idempotente `acks=all`, marca `published_at` tras el ack, reintentos con backoff | M |
| F1.6 | Consumidores de `ventas-procesadas` y `ventas-rechazadas` (`read_committed`, commit manual tras la transacción de BD) | M |
| F1.7 | Expiración de `PENDING` sin respuesta (job programado, configurable) | S |
| F1.8 | `GET /api/ventas/procesadas` (panel), `GET /api/ventas/{eventId}` y `GET /api/ordenes/{id}` (estado propio) | M |
| F1.9 | Logs JSON con `eventId` en el MDC, métricas, health liveness/readiness | S |
| F1.10 | Pruebas de integración con Testcontainers (Postgres + Kafka) | L |
| F1.11 | `compose.yaml`: `postgres` + `crud`; script de extremo a extremo y evidencia | M |
| F1.12 | `docs/postgres.md`: acceso, backup y restauración | S |

### 3.3 Criterios de aceptación

| AC | Dado / Cuando / Entonces | Verificación |
| --- | --- | --- |
| CRUD-01 | **Catálogo.** Cuando `GET /api/productos` → 200 con ≥ 8 productos activos, `precio_clp` entero > 0 | `ProductoApiIT` |
| CRUD-02 | **Atomicidad.** Cuando `POST /api/ordenes` con 3 líneas válidas → `202`, 3 filas `venta` `PENDING`, 3 filas `outbox` con `published_at` NULL y 3 `venta_transicion`; y cuando se fuerza un fallo al insertar la 3.ª fila de `outbox` → **0 filas nuevas** en las tres tablas | `CheckoutAtomicoIT` (con fallo inyectado) |
| CRUD-03 | **Precio autoritativo.** El cliente envía `unitPriceClp`/`totalClp` falsos → se ignoran; `total_clp = quantity × precio del catálogo`. Producto inexistente o inactivo → `404`; `quantity` fuera de 1..100 → `400`; en todos los errores no se escribe nada | `CheckoutValidacionIT` |
| CRUD-04 | **Reintento del cliente.** Mismo `Idempotency-Key` + mismo `customer_id` dos veces → misma respuesta (mismos `eventId`), sin filas nuevas | `CheckoutIdempotenteIT` |
| CRUD-05 | **Publicación.** Con Kafka arriba, cada fila de `outbox` pasa a `published_at` ≤ 5 s; el mensaje está en `ventas-raw` con clave `customerId` y **lo acepta `ms-validador` real** (no cae en la DLQ) | `OutboxPublicaIT` + CRUD-20 |
| CRUD-06 | **Kafka caído no pierde ventas.** Con los brokers sin responder `POST` sigue devolviendo `202`; el gauge `outbox_pendientes` sube; al volver Kafka se publican todas y el orden de primera aparición en el tópico es el orden de `id` del Outbox. Puede haber duplicados: si el envío vence por tiempo con el broker colgado, el broker igual escribe la petición al reanudarse y el Outbox la reenvía (medido: 6 duplicados de 6 filas). Los absorbe `ms-negocio` como en CRUD-07 | `OutboxKafkaCaidoIT` |
| CRUD-07 | **Caída entre enviar y marcar** (`kill -9` del CRUD): la fila se reenvía (entrega *al menos una vez*, puede haber 2 mensajes) pero el sistema entero **no sobrecuenta**: una sola venta en `ventas-procesadas`, `venta` `PROCESSED` una vez y `EVENTO_DUPLICADO` en la DLQ | paso (f) de `services/scripts/probar-crud-e2e.ps1` → `services/evidencias/02-crud-e2e.txt` |
| CRUD-08 | **Concurrencia.** 2 instancias del publicador sobre 1 000 filas → cada fila se publica **exactamente una vez** (por `SKIP LOCKED`) | `OutboxConcurrenciaIT` |
| CRUD-09 | **`ventas-procesadas`.** `ProcessedSale` de una venta `PENDING` → `PROCESSED`, con `processed_at`, `total_clp`, `late`; se registra la transición con topic/partición/offset; el offset se confirma **después** de la transacción | `ConsumidorProcesadasIT` |
| CRUD-10 | **Idempotencia y terminales.** Reentregar el mismo mensaje → 0 cambios; `ProcessedSale` sobre una venta `REJECTED`, o `RejectionEvent` sobre una `PROCESSED` → ignorados con `WARN` y contador `eventos_ignorados_total{motivo}` | `TransicionesTerminalesIT` |
| CRUD-11 | **`ventas-rechazadas`.** Con `eventId` → `REJECTED` con `reason` y `stage` (`VALIDACION`/`NEGOCIO`); con `eventId` nulo → no falla, suma `rechazos_sin_eventid_total`; `eventId` desconocido → se ignora sin detener el consumidor | `ConsumidorRechazadasIT` |
| CRUD-12 | **Transacciones de Kafka.** Los procesadores usan `exactly_once_v2`: los consumidores usan `isolation.level=read_committed`. Un mensaje de una transacción **abortada** no cambia ningún estado | `ReadCommittedIT` (productor transaccional que aborta) |
| CRUD-13 | **Expiración.** `PENDING` publicada en Kafka hace más de `VENTA_EXPIRA_MIN` (defecto 15) → `REJECTED` con `reason=EXPIRADA`, `stage=CRUD`; no toca estados terminales ni ventas que siguen en el Outbox. Si después llega su `ProcessedSale` → se ignora con `WARN` y `resultado_tras_expirar_total` (límite documentado) | `ExpiracionIT` |
| CRUD-14 | **Panel solo PROCESSED.** Con filas `PENDING`, `PROCESSED` y `REJECTED` mezcladas, `GET /api/ventas/procesadas` devuelve **solo** `PROCESSED`, ordenadas por `processed_at` desc, paginadas (`size` ≤ 100), con filtros `store`, `from`, `to`. No existe parámetro `status`: si se envía → `400` | `PanelSoloProcesadasIT` |
| CRUD-15 | **Estado propio.** `GET /api/ventas/{eventId}` devuelve cualquier estado con su historial; con otro `X-Customer-Id` → `404` (no revela que existe) | `EstadoPropioIT` |
| CRUD-16 | **Defensa en profundidad.** Un `UPDATE` manual `PROCESSED → PENDING` falla por el trigger | `TriggerTerminalIT` |
| CRUD-17 | **Secretos.** Ninguna credencial en el repo. La contraseña de BD llega por variable o por archivo montado (`spring.config.import=configtree:/run/secrets/`); sin ella el arranque falla con un mensaje claro | `grep` de secretos limpio + `ArranqueSinSecretoIT` |
| CRUD-18 | **Salud y métricas.** `/actuator/health/readiness` pasa a `DOWN` si PostgreSQL no responde; `/actuator/prometheus` expone `ventas_creadas_total`, `outbox_pendientes`, `outbox_publicados_total`, `ventas_transicion_total{hacia}`, `eventos_ignorados_total`; los logs son JSON con `eventId` | `ActuatorIT` |
| CRUD-19 | **Build.** `docker build` ejecuta las pruebas unitarias; las `*IT` (necesitan Docker) corren con `mvn verify -Pit` y están documentadas; todas verdes | `services/crud/README.md` + salida guardada |
| CRUD-20 | **Extremo a extremo.** Con el pipeline local arriba: (a) carrito normal → `PENDING` y **no** aparece en el panel; (b) ≤ 15 s después `PROCESSED`, aparece, `total_clp` correcto; (c) producto caro × cantidad > `MAX_SALE_TOTAL_CLP` → `REJECTED` por `MONTO_SOBRE_LIMITE` y no aparece; (d) se inyecta en `ventas-raw` un mensaje inválido con el `eventId` de una venta `PENDING` → `REJECTED` por `VALIDACION`; (e) el mismo `eventId` reenviado → una sola `PROCESSED` | `services/scripts/probar-crud-e2e.ps1` → `services/evidencias/02-crud-e2e.txt` con las consultas SQL |
| CRUD-21 | **Documentación de BD.** `docs/postgres.md` explica acceso (en AWS: *port forwarding* por SSM, nunca público), backup (copias automáticas de RDS 7 días + *snapshot* manual) y restauración (a un punto en el tiempo, a una instancia nueva) | archivo versionado |

**Riesgos F1:** (1) Testcontainers necesita el socket de Docker: no corre dentro de `docker build`, por eso el perfil `it`.
(2) Una `PENDING` expirada cuyo resultado llega tarde queda inconsistente con el pipeline: se documenta y se mide (CRUD-13).

---

## 4. F2 — BFF (`services/bff`)

**Objetivo:** contrato a la medida de las vistas, autorización contextual y **cero lógica de procesamiento de ventas**.
**Dependencias:** F1. **Contexto:** API Gateway valida el token, pero el BFF **vuelve a verificarlo** (defensa en profundidad).

| ID | Tarea | Tamaño |
| --- | --- | :-: |
| F2.1 | Esqueleto Spring Boot + resource server JWT (JWKS de Entra, `iss`, `aud`) | S |
| F2.2 | Endpoints de vista: `GET /bff/catalogo`, `POST /bff/checkout`, `GET /bff/mis-ventas`, `GET /bff/panel/ventas` | M |
| F2.3 | Cliente HTTP al CRUD con timeouts, reintentos solo en `GET`, `X-Correlation-Id` | S |
| F2.4 | OpenAPI del contrato de vistas | S |
| F2.5 | Pruebas con tokens firmados de prueba (JWKS local) | M |

| AC | Dado / Cuando / Entonces | Verificación |
| --- | --- | --- |
| BFF-01 | **Contrato propio.** Los DTO de vista no son los del CRUD (agregan o adaptan campos: p. ej. `mis-ventas/{eventId}` une estado e historial). Documentado en OpenAPI | `services/bff/src/main/resources/openapi-bff.yaml` + `ContratoOpenApiTest` |
| BFF-02 | **Sin dominio de ventas.** El BFF no calcula totales ni estados y **no depende de `kafka-clients`** | prueba de arquitectura (`ArchUnit`) + `mvn dependency:tree` |
| BFF-03 | **Autorización contextual.** `customerId` sale del claim `oid` del **access token**, jamás del cuerpo o de la URL. Sin token → `401`; `aud` o `iss` incorrectos → `401`; sin scope `ventas.crear` en el checkout o sin `ventas.leer` en las consultas → `403` | `SeguridadBffTest` (matriz de 5 tokens) |
| BFF-04 | **Aislamiento.** El cliente A no ve ventas del cliente B en `mis-ventas` | `MisVentasAislamientoTest` |
| BFF-05 | **Degradación.** CRUD caído → `503` con mensaje legible, sin traza; `POST` nunca se reintenta automáticamente | `ResilienciaBffTest` |
| BFF-06 | **Correlación.** `X-Correlation-Id` entra, se propaga al CRUD y aparece en los logs de ambos | `CorrelacionTest` |
| BFF-07 | **Privado.** El puerto del BFF no se publica a Internet; solo lo alcanza el ALB interno | revisado en F5 (SW-04, GW-05) |

---

## 5. F3 — Frontend y Entra ID (`services/frontend`)

**Dependencias:** F2 para la integración; **F3.1 puede hacerse el día 1**.

### 5.1 Registro en Entra ID (tarea manual, una vez)

| ID | Tarea | Tamaño |
| --- | --- | :-: |
| F3.1a | Registrar la **API**: exponer los scopes `ventas.crear` y `ventas.leer`; fijar `accessTokenAcceptedVersion = 2` (el *issuer* v2 es `https://login.microsoftonline.com/<tenant>/v2.0`) | S |
| F3.1b | Registrar la **SPA** (plataforma *Single-page application*, sin secreto), *redirect URIs* de `localhost` y de la URL HTTPS de D4, permisos delegados a los scopes de la API | S |
| F3.1c | Usuario de prueba y consentimiento | S |
| F3.1d | `docs/entra-id.md`: pasos y valores **sin secretos** (tenant, client ids, scopes) | S |

**Aviso técnico:** con tokens v2 el claim `aud` del *access token* es el **client id de la API** (un GUID), no `api://…`. El
*authorizer* de API Gateway debe usar ese valor como `audience`.

### 5.2 Aplicación

| ID | Tarea | Tamaño |
| --- | --- | :-: |
| F3.2 | SPA con MSAL (*Authorization Code + PKCE*), rutas `/carrito` y `/panel`, guardia de ruta | M |
| F3.3 | Catálogo, carrito, checkout (genera una `Idempotency-Key` por compra y la repite si hay 503) y seguimiento del estado (polling cada 3 s a `GET /bff/ordenes/{id}`) | M |
| F3.4 | Panel de ventas procesadas (paginado, filtros) | M |
| F3.5 | Imagen `nginx` con *fallback* de SPA y `/config.js` en tiempo de ejecución (`tenantId`, `clientId`, `apiBase`; **sin secretos**) | S |
| F3.6 | Página de diagnóstico que muestra claims clave (`aud`, `iss`, `scp`, `exp`) **sin mostrar el token completo** — sirve para la defensa | S |

| AC | Dado / Cuando / Entonces | Verificación |
| --- | --- | --- |
| EN-01 | **Tokens correctos.** Un access token decodificado tiene `iss = https://login.microsoftonline.com/<tenant>/v2.0`, `aud = <client id de la API>` y `scp` con `ventas.crear ventas.leer` | página de diagnóstico + captura |
| FE-01 | **PKCE.** En la petición `/authorize` hay `response_type=code`, `code_challenge` y `code_challenge_method=S256`; **no** hay flujo implícito | captura de red (DevTools) |
| FE-02 | **Access ≠ ID token.** Las llamadas a la API llevan `Authorization: Bearer <access token>` (con `aud` de la API). El ID token nunca se envía | captura de red + prueba de la SPA |
| FE-03 | **Compra.** Agregar/quitar ítems y cantidades; el total mostrado = suma; el checkout muestra los `eventId` en `PENDING` y el estado cambia solo (polling) a `PROCESSED` o `REJECTED` | prueba manual guiada + grabación |
| FE-04 | **Panel solo procesadas.** Lista únicamente `PROCESSED`; una venta `PENDING` o `REJECTED` jamás aparece en el panel (su estado se ve aparte, en "mis compras") | `PanelNoMuestraPendientes` (Playwright) |
| FE-05 | **Token inválido.** Token expirado o ausente → la SPA reautentica; la llamada directa sin token a la API devuelve `401` | captura + `curl` (ver GW-03) |
| FE-06 | **Solo habla con API Gateway.** La única URL base del bundle es la de la API; `grep` del build no encuentra hosts de Kafka, PostgreSQL ni del BFF | script `verificar-bundle.sh` |
| FE-07 | **Sin secretos.** El repo y la imagen no contienen secretos (una SPA es cliente público) | escaneo de secretos |
| FE-08 | **Estados de UI.** Cargando, vacío y error visibles en carrito y panel; cierre de sesión funcional | revisión manual |

---

## 6. F4 — Infraestructura base con Terraform (`infra/`)

**Punto de partida:** el repo `aws-docker-swarm-lab` (VPC, ALB, manager, ASG, SSM). **Se extiende**, no se reescribe.
**Dependencias:** D5, D6. Corre en paralelo a F1–F3. **Costo:** NAT, RDS, ALB y 5 EC2 cobran por hora → `terraform destroy`
al terminar cada sesión (INF-10).

| ID | Tarea | Tamaño |
| --- | --- | :-: |
| F4.1 | Importar el lab base a `infra/` y verificar que `plan` funciona en la cuenta | S |
| F4.2 | **Red de 3 capas**: 2 públicas, 2 privadas de aplicación, 2 de datos (**sin ruta por defecto**), en 2 AZ, con tablas de rutas separadas | M |
| F4.3 | Grupos de seguridad según la matriz de abajo | M |
| F4.4 | RDS PostgreSQL 16 privado, *subnet group* de datos, cifrado, backups 7 días, credencial en Secrets Manager | M |
| F4.5 | 2 EC2 de Kafka (AZ distintas): `kafka-01` con ZooKeeper + broker 1, `kafka-02` con broker 2; EBS cifrado persistente; `crear-topicos.sh`. **Misma configuración de broker que `services/compose.yaml`**: `offsets.topic.replication.factor=2`, `transaction.state.log.replication.factor=2`, `transaction.state.log.min.isr=1`, `default.replication.factor=2`, `min.insync.replicas=1`, `auto.create.topics.enable=false` | L |
| F4.6 | EC2 de monitoreo (Prometheus, Grafana, Loki) reutilizando `monitoring/monitoring`, accesible solo por SSM | M |
| F4.7 | Outputs y script de verificación de red | S |

**Matriz de seguridad** (origen → destino : puerto). Todo lo no listado queda denegado.

| Origen | Destino | Puerto | Para qué |
| --- | --- | --- | --- |
| Internet | ALB público | 80 (443 si hay certificado) | Frontend |
| SG ALB público | SG Swarm | 8080 | Ingress del frontend |
| SG VPC Link | SG ALB interno | 80 | API Gateway → BFF |
| SG ALB interno | SG Swarm | 8081 | Puerto publicado del BFF |
| SG Swarm ↔ SG Swarm | SG Swarm | 2377/tcp, 7946/tcp+udp, 4789/udp | Control y overlay |
| SG Swarm | SG Kafka | 9092 | Aplicaciones → brokers |
| SG Kafka ↔ SG Kafka | SG Kafka | 9092, 2181 | Replicación y ZooKeeper (2181 solo entre componentes Kafka) |
| SG Swarm | SG RDS | 5432 | Aplicaciones → PostgreSQL |
| SG Monitoreo | SG Swarm, SG Kafka | puertos de métricas | Scrape |
| *(nada)* | cualquier EC2 | **22** | No hay SSH: se usa SSM |

| AC | Dado / Cuando / Entonces | Verificación |
| --- | --- | --- |
| INF-01 | **Subredes por ruta, no por nombre.** `describe-route-tables` muestra: públicas con `0.0.0.0/0 → igw-…`; de aplicación con `0.0.0.0/0 → nat-…` y **sin** ruta al IGW; de datos **sin** ruta por defecto. Cada subred asociada a su tabla, 2 por capa, en AZ distintas | `scripts/verificar-red.ps1` → `infra/evidencias/red.txt` (el script **falla** si una capa no cumple) |
| INF-02 | **Salida de las privadas.** Un nodo privado hace `docker pull` y `yum` vía NAT; el tráfico a S3 usa el *endpoint* gateway; la elección y su costo están explicados | `infra/README.md` + prueba desde SSM |
| INF-03 | **Mínimo acceso.** Ninguna regla con `0.0.0.0/0` en 9092, 2181, 5432, 2377, 7946, 4789 ni 22. Las reglas coinciden con la matriz | `verificar-sg.ps1` (falla si hay una de más) |
| INF-04 | **RDS aislado.** `PubliclyAccessible=false`, `StorageEncrypted=true`, `BackupRetentionPeriod=7`, subred de datos, credencial en Secrets Manager. Desde Internet no hay ruta; desde un nodo Swarm `psql` conecta | `describe-db-instances` + prueba |
| INF-05 | **Kafka en 2 EC2.** Los brokers están en AZ distintas y privados; `kafka-topics --describe` muestra **RF=2 e ISR `1,2`** en todos los tópicos de `docs/contrato-eventos.md` **y en `__consumer_offsets` y `__transaction_state`**; los datos sobreviven al reinicio de la instancia. Con los valores por defecto de Kafka (3, 2, 3) un clúster de 2 brokers no crea esos tópicos internos: los procesadores (`exactly_once_v2`) no inician transacciones y con `min.isr=2` EV-02 los detiene | salida guardada en `infra/evidencias/kafka-topicos.txt` + `kafka-configs --describe` de ambos brokers |
| INF-06 | **SSM sin SSH.** `aws ssm start-session --target <id>` abre una sesión en cada EC2; ningún SG tiene el puerto 22 | captura + `verificar-sg.ps1` |
| INF-07 | **DNS.** `terraform output -raw frontend_url` entrega el DNS nativo del ALB (o el dominio de CloudFront si D4); no se usa nip.io ni se fijan IP del ALB | output + explicación en el README |
| INF-08 | **IaC limpia.** `terraform fmt -check` y `validate` pasan; `plan` sin errores en cuenta limpia; `destroy` no deja recursos huérfanos; `*.tfstate`, `*.tfvars` y planes en `.gitignore` | CI local + captura de `destroy` |
| INF-09 | **Monitoreo privado.** Grafana solo se abre por *port forwarding* de SSM (`AWS-StartPortForwardingSession`) | captura |
| INF-10 | **Costos.** `infra/README.md` tiene costo aproximado por hora y la lista de "apagar al terminar" | archivo versionado |

---

## 7. F5 — Imágenes, `stack.yml`, ALB interno y API Gateway

**Dependencias:** F1–F3 (imágenes), F4 (red). **Aquí se junta todo.**

| ID | Tarea | Tamaño |
| --- | --- | :-: |
| F5.1 | Repositorios ECR y `scripts/publicar-imagenes.ps1` (build + push, **etiqueta = hash de git**, nunca `latest`) | S |
| F5.2 | Health checks para los procesadores (la JVM ya expone `/metrics` por el agente JMX: `curl -f localhost:<puerto>/metrics`; verificar que la imagen tenga `curl`) | S |
| F5.3 | `stack.yml`: front, bff, crud, ms-validador, ms-negocio | L |
| F5.4 | Secretos de Swarm (contraseña de BD) y redes overlay `front-net` y `back-net` | S |
| F5.5 | ALB **interno** en subredes privadas + *target group* del puerto publicado del BFF | M |
| F5.6 | API Gateway **HTTP API**: VPC Link, integración privada, *JWT authorizer*, rutas con scope, CORS | L |

| AC | Dado / Cuando / Entonces | Verificación |
| --- | --- | --- |
| SW-01 | **Bootstrap seguro.** Manager hace `swarm init`; el worker obtiene IP y token desde **Parameter Store `SecureString`**. El token **no** aparece en Git, user-data ni logs | `grep` + revisión del `user-data` |
| SW-02 | **Imágenes.** Las 5 imágenes están en ECR con etiqueta = hash; un nodo privado las descarga | `aws ecr list-images` |
| SW-03 | **Stack completo.** `docker stack deploy --with-registry-auth -c stack.yml examen` y `docker stack services examen` muestran **todas las réplicas N/N**. Cada servicio tiene `healthcheck`, límites y reservas de CPU/memoria, `update_config`, `rollback_config` y `restart_policy`. `start-first` en front, bff y crud; **`stop-first` en los procesadores** (o volumen por réplica `negocio-state-{{.Task.Slot}}`, o sin volumen y restaurar del *changelog*): Kafka Streams bloquea su directorio de estado y una segunda tarea sobre el mismo volumen del nodo falla al arrancar. **Sin `build:`** | `infra/evidencias/stack-services.txt` |
| SW-04 | **Puertos publicados mínimos.** Solo `front` (8080) y `bff` (8081) publican puertos; CRUD, procesadores, Kafka y BD **no** | `docker service inspect` por servicio |
| SW-05 | **Ubicación de tareas.** El manager queda en `Drain`; las tareas corren en workers (`node.role == worker`); `docker service ps` muestra la distribución | `stack-ps.txt` |
| SW-06 | **Límites explicados.** `docs/swarm-limites.md`: un solo manager es un punto único de falla (y por qué 2 managers **no** dan tolerancia), qué haría falta (3 o 5 managers), volúmenes locales no se replican, escalar procesadores no aumenta brokers ni RF | archivo versionado |
| SW-07 | **Estado de los procesadores.** Si una tarea de `ms-negocio` se mueve de nodo, restaura su estado desde el *changelog* y el lag vuelve a 0 | `docker service update --force` + log `restauracion terminada` |
| GW-01 | **Ruta privada.** API Gateway → VPC Link → ALB interno → BFF. `curl` al DNS del ALB interno desde fuera de la VPC no responde | prueba + captura |
| GW-02 | **Authorizer.** *Issuer* `https://login.microsoftonline.com/<tenant>/v2.0`, `audience` = client id de la API; rutas `POST /bff/checkout` exige `ventas.crear`, los `GET` exigen `ventas.leer`. Los scopes de la ruta se escriben **sin** prefijo (`ventas.crear`, como viene en `scp`), no `api://<id>/ventas.crear` como los pide la SPA; con prefijo todo da 403 ([AWS](https://docs.aws.amazon.com/apigateway/latest/developerguide/http-api-jwt-authorizer.html)) | `terraform show` |
| GW-03 | **Casos de token** (con `curl`): sin token → **401**; token expirado → **401**; `aud` equivocado → **401**; válido **sin scope** → **403**; válido con scope → **200** y el BFF registra los claims | `infra/evidencias/gateway-tokens.txt` |
| GW-04 | **CORS y límites.** CORS solo para el origen de la SPA; *throttling* básico; *access logs* a CloudWatch | `terraform show` |
| GW-05 | **Cadena de SG.** El ALB interno solo acepta tráfico del SG del VPC Link; el BFF solo del ALB interno | `verificar-sg.ps1` |

---

## 8. F6 — Autoscaling seguro (ASG + lifecycle hooks)

El lab base **no** implementa el hook de lanzamiento (usa 30 min de gracia); la guía del examen dice que eso **no sustituye** el
requisito. **Dependencias:** F4, F5.

| ID | Tarea | Tamaño |
| --- | --- | :-: |
| F6.1 | *Lifecycle hook* `EC2_INSTANCE_LAUNCHING` (heartbeat 10 min). El worker, tras `docker swarm join`, comprueba `docker info --format '{{.Swarm.LocalNodeState}}'` = `active` (el estado `Ready` de `docker node ls` solo se ve desde el manager) y llama `complete-lifecycle-action` (`CONTINUE`; `ABANDON` si falla) | M |
| F6.2 | Hook `EC2_INSTANCE_TERMINATING`: regla de **EventBridge** (`EC2 Instance-terminate Lifecycle Action`) → **SSM Run Command en el manager**, porque `drain` solo se ejecuta ahí: `docker node update --availability drain`, esperar que no queden tareas en el nodo, `complete-lifecycle-action` y `docker node rm` (si no, el nodo queda `Down` en la lista) | M |
| F6.3 | Política de escalado (CPU 50 % del lab o métrica de lag en CloudWatch) con *warm-up* y *cooldown* | S |
| F6.4 | IAM de mínimo privilegio para los workers | S |

| AC | Dado / Cuando / Entonces | Verificación |
| --- | --- | --- |
| ASG-01 | **No entra sin unirse.** Una instancia nueva no pasa a `InService` hasta que su nodo está `Ready`. Si se rompe el token a propósito → `ABANDON` y la instancia no recibe tráfico | `describe-scaling-activities` + captura |
| ASG-02 | **Scale-out.** `set-desired-capacity 2` → `docker node ls` muestra 3 nodos `Ready`; antes/después de `docker service ps` guardados. Se documenta que **Swarm no rebalancea solo** las tareas existentes: se fuerza con `docker service update --force` o `docker service scale` | `infra/evidencias/scaleout-{antes,despues}.txt` |
| ASG-03 | **Scale-in sin caída.** Bajar la capacidad drena el nodo; las tareas se reprograman; ningún servicio queda en 0 réplicas y un `curl` en bucle al frontend no ve errores | `curl-bucle.txt` |
| ASG-04 | **Sin oscilación.** Política con *warm-up* (300 s) y *cooldown* definidos | `terraform show` |
| ASG-05 | **Mínimo privilegio.** El rol de worker solo puede leer el parámetro del token, hacer *pull* de ECR y completar el hook de lanzamiento. El rol del manager agrega `autoscaling:CompleteLifecycleAction` para el de terminación; la regla de EventBridge usa un rol con solo `ssm:SendCommand` sobre el manager y el documento | revisión de las políticas IAM |

---

## 9. F7 — Observabilidad y métricas propias

**Dependencias:** F1, F5, D8. Hoy solo hay métricas JMX de Kafka/Streams: faltan los contadores de negocio.

| ID | Tarea | Tamaño |
| --- | --- | :-: |
| F7.1 | Contadores y latencia en `ms-validador` y `ms-negocio` (p. ej. `ventas_validadas_total`, `ventas_rechazadas_total{reason}`, `ventas_procesadas_total{late}`, `ventas_duplicadas_total`, `ventas_latencia_segundos`) | M |
| F7.2 | Alloy como servicio `global`: scrape por DNS de la overlay → `remote_write` a Prometheus; logs de contenedores → Loki | M |
| F7.3 | Dashboard de Grafana de la arquitectura 2026 (extiende `ep5-local.json`) | M |
| F7.4 | Logs JSON con `eventId` en los cuatro servicios | S |

| AC | Dado / Cuando / Entonces | Verificación |
| --- | --- | --- |
| OBS-01 | **Contadores.** Tras el escenario controlado, `ventas_rechazadas_total{reason}` suma 4 y `ventas_duplicadas_total` suma 1, igual que la DLQ | consulta PromQL guardada |
| OBS-02 | **Targets.** Todos los servicios figuran `up` aunque Swarm los mueva de nodo | captura de *Targets* |
| OBS-03 | **Dashboard.** Paneles de: *consumer lag* por grupo, procesadas/rechazadas/duplicadas por minuto, latencia p95, `outbox_pendientes`, particiones subreplicadas/ISR, tasa de DLQ y tardías | export JSON versionado + captura |
| OBS-04 | **Correlación.** Una consulta LogQL por un `eventId` muestra su recorrido CRUD → validador → negocio → CRUD | captura |
| OBS-05 | **Lag.** Con `ms-negocio` detenido el lag de su grupo crece y vuelve a 0 al reiniciarlo, y se ve en el panel | captura antes/durante/después |

---

## 10. F8 — Evidencias, resiliencia en vivo y defensa

| ID | Tarea | Tamaño |
| --- | --- | :-: |
| F8.1 | **Guion de demostración** que cubre los 10 casos de la sección 4 del encargo: comando, resultado esperado y archivo de evidencia por caso | M |
| F8.2 | Ensayo de **broker detenido**: ISR `[x]`, el flujo sigue, recuperación y lag; límites de 2 brokers y ZooKeeper | S |
| F8.3 | Capturas de AWS (route tables, SG, subredes/AZ, SSM, DNS) | S |
| F8.4 | Diagrama de arquitectura y C4 actualizados (hoy `arquitectura_encargo.mmd` es del laboratorio anterior) | M |
| F8.5 | README raíz **reproducible** desde cero | M |
| F8.6 | `docs/defensa.md`: las preguntas de defensa con respuesta **anclada a archivos y líneas de este repo** | M |
| F8.7 | Ensayo cronometrado de 10 min, **plan B** con capturas si el scale-out tarda | S |

| AC | Dado / Cuando / Entonces | Verificación |
| --- | --- | --- |
| EV-01 | **Los 10 casos** del encargo (normal, inválida, duplicado, fuera de orden, token inválido, broker detenido, scale-out, subredes, SSM/DNS, fallo/reintento) tienen comando y evidencia guardada | tabla en `docs/evidencias.md` con enlace a cada archivo |
| EV-02 | **Broker detenido.** Con `kafka-02` detenido: ISR baja, las ventas se siguen aceptando (`acks=all`, `min.insync.replicas=1`), al volver el ISR se restablece y el lag llega a 0. Se declara el límite de 2 brokers y de un ZooKeeper | `evidencias/broker-detenido.txt` |
| EV-03 | **Trazabilidad.** Una venta se sigue de punta a punta por `eventId`: petición → fila `PENDING` → `ventas-raw` → `ventas-validadas` → `ventas-procesadas` → fila `PROCESSED` | `evidencias/traza-venta.txt` |
| EV-04 | **Reproducible por otra persona.** Alguien que **no** escribió una sección levanta el entorno local (y el de AWS con `terraform apply`) usando solo el README | registro de la prueba (quién, cuándo, qué falló) |
| EV-05 | **Sin secretos.** Escaneo del historial y del árbol (`gitleaks` o `grep`) limpio; `.env`, `*.tfvars`, `*.tfstate` ignorados | salida del escaneo |
| EV-06 | **Defensa individual.** Cada integrante responde en voz alta las preguntas de `docs/defensa.md` sin leer, señalando el código o el comando que lo demuestra | acta del ensayo |
| EV-07 | **Tiempo.** La demostración completa cabe en 10 min (guion 0:00–10:00 de la pauta EP6) | cronómetro del ensayo |

---

## 11. Definición de "terminado" (aplica a toda tarea)

1. Todos sus AC pasan y la evidencia está **en el repo** (no en un chat ni en el escritorio de alguien).
2. Pruebas automatizadas verdes; las que necesitan Docker, documentadas.
3. Sin secretos en el árbol ni en el historial.
4. README del componente y `docs/contrato-eventos.md` actualizados si cambió un contrato.
5. Revisado por alguien que no lo escribió.
6. Commit con mensaje descriptivo.

## 12. Matriz pauta → criterios de aceptación

| Indicador (peso EP5) | Cubierto por |
| --- | --- |
| 1 · Límites entre servicios (12 %) | ADR 0001 ✔ · BFF-02 · SW-07 |
| 2 · Subredes, seguridad, administración (12 %) | INF-01…INF-09 · GW-05 |
| 3 · Frontends, Entra ID, API Gateway (14 %) | EN-01 · FE-01…FE-08 · GW-01…GW-04 · BFF-03 |
| 4 · BFF, CRUD, PostgreSQL (15 %) | CRUD-01…CRUD-21 · BFF-01…BFF-07 |
| 5 · Pipeline Kafka (18 %) | **hecho** (15 pruebas + evidencia) · INF-05 · OBS-05 |
| 6 · Errores, DLQ, idempotencia, `eventTime` (14 %) | **hecho en los procesadores** · CRUD-07, CRUD-10…CRUD-13 · EV-01 |
| 7 · Swarm, autoscaling, resiliencia (10 %) | SW-01…SW-07 · ASG-01…ASG-05 |
| 8 · Pruebas, observabilidad, reproducibilidad (5 %) | CRUD-19 · OBS-01…OBS-05 · EV-04, EV-05 |
| **EP6** · Comunicación y defensa individual (7 %) | EV-06 · EV-07 |

## 13. Riesgos transversales

| Riesgo | Efecto | Mitigación |
| --- | --- | --- |
| Redirect URI HTTP rechazado por Entra ID (D4) | El login no funciona en AWS | Resolver D4 en F0; probar el login en la primera semana |
| `aud` mal configurado en el authorizer | Todas las llamadas dan `401` | Decodificar el token primero (EN-01); documentar el valor exacto |
| Costo de AWS (NAT, RDS, ALB, 5 EC2) | Gasto inesperado | INF-10; `destroy` al terminar cada sesión |
| Scale-out lento durante la defensa | Se pierde el bloque 6:00–7:30 | Ejecutarlo **antes** y llevar las capturas (plan B, F8.7) |
| Kafka con 2 brokers: `min.insync.replicas=1` | Sin redundancia mientras un broker está caído | Declararlo; está en README y en la defensa |
| `PENDING` expirada con resultado tardío | Estado inconsistente | CRUD-13: ignorar, registrar y medir; expiración generosa |
| Dependencia de una sola persona por área | Nadie más puede explicarla en la defensa | Revisión cruzada de cada AC (sección 0) |
