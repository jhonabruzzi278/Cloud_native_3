# Decisiones bloqueantes (F0)

Registro de las decisiones D1–D9 del [plan](PLAN_IMPLEMENTACION.md#2-f0--decisiones-que-bloquean-resolver-antes-de-escribir-código).
**AC-F0** se cumple cuando las nueve tienen estado `Decidida`, quién decidió y fecha.

Estados: `Propuesta` (recomendación aplicada para no bloquear F1; el equipo la confirma o la cambia) · `Decidida` ·
`Pendiente` (necesita un dato que solo tiene el equipo).

| ID | Decisión | Estado | Valor | Quién · fecha |
| --- | --- | --- | --- | --- |
| D1 | Stack de CRUD y BFF | Propuesta | Spring Boot 4.2.0 + Java 21. La línea 3.x no tiene soporte OSS desde el 30-06-2026; 4.2 lo tiene hasta el 31-12-2027 ([endoflife.date](https://endoflife.date/spring-boot)). Los procesadores siguen en Kafka Streams sin Spring: no comparten código con el CRUD | Kiro · 2026-12-11 |
| D2 | Qué es una "orden" | Propuesta | Una venta (`Sale` v1) por línea del carrito. La orden agrupa sus ventas solo en PostgreSQL (`venta.orden_id`). El contrato de eventos no cambia | Kiro · 2026-12-11 |
| D3 | Frontend | Propuesta | Una SPA React + Vite + `@azure/msal-browser`, rutas `/carrito` y `/panel` | Kiro · 2026-12-11 |
| D4 | HTTPS para el redirect URI de Entra ID | **Pendiente** | Recomendado: CloudFront (`*.cloudfront.net`) delante del ALB. Alternativas: dominio propio + ACM + Route 53, o demo con la SPA en `http://localhost` | — |
| D5 | Salida a Internet de las subredes privadas | Propuesta | 1 NAT Gateway + endpoint gateway de S3. El costo y la alternativa (endpoints de interfaz SSM, `ecr.api`, `ecr.dkr`) se documentan en `infra/README.md` | Kiro · 2026-12-11 |
| D6 | Cuenta y región de AWS, perfil local, instance profile | **Pendiente** | Región propuesta `us-east-1`. Falta: id de cuenta, nombre del perfil de AWS CLI y `instance_profile_name` con SSM + Parameter Store | — |
| D7 | Tenant de Entra ID, quién registra las apps, usuario de prueba | **Pendiente** | Falta: tenant id, integrante que registra la API y la SPA, usuario de prueba compartido | — |
| D8 | Scrape de las tareas de Swarm | Propuesta | Alloy como servicio `global`: descubre tareas por DNS de la overlay (`tasks.<servicio>`), `remote_write` a Prometheus y logs a Loki | Kiro · 2026-12-11 |
| D9 | Fecha de entrega y de la defensa | **Pendiente** | — | — |

## Decisiones de detalle tomadas al implementar F1

| Tema | Valor | Por qué |
| --- | --- | --- |
| Tiendas | Tabla `tienda` sembrada con las del generador anterior; la orden elige `tiendaId` | `ms-validador` exige `store`, `storeFormat` y `city` no vacíos; no se aceptan del cliente |
| `channel` | `web` si la tienda es `online`, si no `presencial` | Igual que el generador anterior |
| Tope de precio | `precio_clp` entre 1 y 20 000 000; `quantity` entre 1 y 100 | `ms-validador` exige `totalClp` de 32 bits: 100 × 20 000 000 < 2 147 483 647 |
| `customerId` | Lo entrega el BFF en `X-Customer-Id` (claim `oid` del access token). El CRUD no es público | El CRUD no valida tokens; solo lo alcanza el BFF por la red `back-net` |

## Decisiones de detalle tomadas al implementar F2

| Tema | Valor | Por qué |
| --- | --- | --- |
| Quién ve el panel | **Pendiente.** Hoy basta `ventas.leer`: cualquier usuario con sesión ve las ventas confirmadas de todos, sin datos del cliente (ni `customerId` ni medio de pago) | Si el panel es solo para personal, agregar un *app role* de Entra (p. ej. `Panel.Leer`, claim `roles`) en F3.1a y exigirlo en el BFF y en la ruta de API Gateway |
| Actuator del BFF | Puerto 8091, sin publicar | Swarm solo publica 8081 hacia el ALB interno; healthcheck y Alloy usan 8091 por la overlay |
| Tokens de desarrollo | Perfil `dev-idp` de compose y `probar-bff-e2e.ps1` | Probar el BFF de punta a punta sin esperar D7. Nunca se despliega |
| Metadatos RFC 9728 | `/.well-known/oauth-protected-resource` (Spring Security 7) con issuer y scopes reales | Spring lo publica por defecto y anunciaba tokens ligados a certificado, que no se usan |
