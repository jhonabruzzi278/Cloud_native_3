# BFF de ventas

Backend for Frontend de la SPA (carrito y panel). Spring Boot 4.2 + Java 21, Spring Security (resource server JWT)
y `RestClient`. Contrato: [openapi-bff.yaml](src/main/resources/openapi-bff.yaml).

```
SPA ──▶ API Gateway (JWT authorizer) ──▶ VPC Link ──▶ ALB interno ──▶ BFF :8081 ──▶ MS CRUD :8080
                                                                        │
                                       vuelve a verificar el token (firma, iss, aud, exp, scope)
                                       customerId = claim oid · X-Correlation-Id · reintento solo en GET
```

## Qué hace y qué no

| Hace | No hace |
| --- | --- |
| Vuelve a verificar el access token de Entra ID aunque API Gateway ya lo validó (defensa en profundidad) | No conoce Kafka ni PostgreSQL: no están ni en su classpath (`ArquitecturaTest`) |
| Saca la identidad del cliente **solo** del claim `oid`; ningún endpoint acepta un id de cliente | No calcula totales ni estados: los muestra tal como vienen del CRUD |
| Adapta el contrato a las vistas: nombres en español, textos de estado y motivo, catálogo por categoría, detalle con historial, panel sin datos del cliente | No repite un `POST`: el que reintenta es la SPA, con la misma `Idempotency-Key` |
| Responde 503 legible (con `Retry-After`) si el CRUD no responde; reintenta los `GET` ante fallos transitorios | No publica Actuator en el puerto de la API |

## Endpoints

| Método y ruta | Scope | Vista |
| --- | --- | --- |
| `GET /bff/catalogo` | `ventas.leer` | Tiendas y productos agrupados por categoría |
| `POST /bff/checkout` (cabecera `Idempotency-Key`) | `ventas.crear` | `202` con la orden en `PENDING` y `Location: /bff/ordenes/{id}` |
| `GET /bff/ordenes/{ordenId}` | `ventas.leer` | Estado de la orden y de cada línea (la SPA lo consulta cada 3 s) |
| `GET /bff/mis-ventas?pagina&tamano` | `ventas.leer` | Ventas propias en cualquier estado |
| `GET /bff/mis-ventas/{eventId}` | `ventas.leer` | Una venta propia con su historial de estados |
| `GET /bff/panel/ventas?pagina&tamano&tienda&desde&hasta` | `ventas.leer` | Solo ventas `PROCESSED`, sin datos del cliente |

Un parámetro de consulta no previsto (`status`, `customerId`…) responde 400. Una orden o venta de otro cliente responde
404. Errores en `application/problem+json`. El token, nunca en los logs: el BFF registra `oid`, `scp`, `aud`, `azp`,
`iss` y `exp` de cada petición aceptada (evidencia de GW-03).

## Verificación del token

| Claim | Se exige | Por qué |
| --- | --- | --- |
| firma | JWKS de `https://login.microsoftonline.com/<tenant>/discovery/v2.0/keys` | Solo Entra puede emitirlo |
| `iss` | `https://login.microsoftonline.com/<tenant>/v2.0` | Tokens v2 (`accessTokenAcceptedVersion = 2`); rechaza otros tenants y el issuer v1 `sts.windows.net` |
| `aud` | client id (GUID) del registro de la API | Un ID token de la SPA (su `aud` es el client id de la SPA) no sirve |
| `exp`, `nbf` | vigente, 60 s de tolerancia | |
| `scp` | `ventas.crear` en el checkout, `ventas.leer` en las lecturas | Mínimo privilegio por operación |
| `oid` | GUID | Es el `customerId` que recibe el CRUD en `X-Customer-Id` |

## Variables

| Variable | Defecto | Uso |
| --- | --- | --- |
| `ENTRA_TENANT_ID` | — (**obligatoria**) | GUID del tenant. De él salen issuer y JWKS |
| `ENTRA_API_CLIENT_ID` | — (**obligatoria**) | Client id de la API = `aud` esperado |
| `JWT_ISSUER`, `JWT_JWKS_URI` | vacías | Solo pruebas locales con el proveedor de desarrollo; reemplazan los derivados del tenant |
| `CRUD_URL` | `http://localhost:8090` | MS CRUD (en Swarm, por la red interna) |
| `CRUD_CONNECT_TIMEOUT`, `CRUD_READ_TIMEOUT`, `CRUD_INTENTOS_GET` | `2s`, `5s`, `3` | Tiempos máximos e intentos de un GET |
| `BFF_CORS_ORIGINS` | vacía | Orígenes del navegador permitidos en desarrollo; en AWS el CORS lo hace API Gateway |
| `PORT`, `MANAGEMENT_PORT` | `8081`, `8091` | API (publicado) y Actuator (no publicado: healthcheck y Alloy) |

Sin `ENTRA_TENANT_ID` o `ENTRA_API_CLIENT_ID` el arranque se corta con un mensaje que dice qué falta.

## Pruebas

Todas corren dentro de `docker build` (no necesitan Docker): el JWKS y el CRUD son servidores HTTP locales y los
tokens se firman con una clave RSA generada en la prueba. Las respuestas del CRUD son JSON capturado del servicio real
([src/test/resources/crud](src/test/resources/crud)).

| Clase | Criterio |
| --- | --- |
| `SeguridadBffTest` | BFF-03: 8 tokens inválidos → 401 sin llegar al CRUD; scope equivocado → 403; sin `oid` → 403; metadatos RFC 9728 |
| `VistasBffTest` | BFF-01, BFF-03, BFF-04: el pedido se traduce, `customerId` del cuerpo se ignora, cada cliente ve lo suyo, panel sin datos del cliente, totales sin recalcular |
| `ResilienciaBffTest`, `CrudCaidoTest` | BFF-05: 503 legible; GET con 3 intentos; POST con uno solo, también con timeout |
| `CorrelacionTest` | BFF-06: `X-Correlation-Id` en la respuesta, en cada llamada al CRUD y en los logs JSON |
| `ArquitecturaTest` | BFF-02: sin dependencias de Kafka ni JDBC, ni en el código ni en el classpath |
| `ContratoOpenApiTest` | BFF-01: el OpenAPI y los controladores tienen las mismas rutas, métodos y scopes |
| `JwtConfigTest` | Issuer y JWKS derivados del tenant; error claro si falta configuración |

```powershell
# Desde services/bff
docker run --rm -v "${PWD}:/src" -v m2cache:/root/.m2 -w /src maven:3.9-eclipse-temurin-21 mvn -B -ntp verify
```

Extremo a extremo con el CRUD y el pipeline reales: [`../scripts/probar-bff-e2e.ps1`](../scripts/probar-bff-e2e.ps1).
Mientras no exista el registro en Entra ID (decisión D7) usa un **proveedor de tokens de desarrollo**: genera una clave
RSA en memoria, publica solo el JWKS (contenedor `idp-dev`, perfil `dev-idp`) y firma tokens con la forma de Entra v2.
El BFF los verifica con el mismo código; solo cambian `JWT_ISSUER` y `JWT_JWKS_URI`. En AWS esas variables quedan
vacías. Salidas: [05-bff-pruebas.txt](../evidencias/05-bff-pruebas.txt) y [04-bff-e2e.txt](../evidencias/04-bff-e2e.txt).

Con Entra ID real, en local: poner `ENTRA_TENANT_ID` y `ENTRA_API_CLIENT_ID` en `services/.env` y
`docker compose -p dsy1107-split --profile bff up -d --build bff`.
