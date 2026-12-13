# SPA de ventas (carrito y panel)

React 19 + Vite + `@azure/msal-browser` 5. Solo habla con la API (`apiBase`): en AWS, API Gateway; en local, el BFF.

| Ruta | Vista |
| --- | --- |
| `/carrito` | Catálogo, carrito y checkout; la orden se consulta cada 3 s hasta que deja de estar `PENDING` |
| `/mis-compras` | Ventas propias en cualquier estado, con historial |
| `/panel` | Solo ventas `PROCESSED`, con filtros por tienda y fecha |
| `/diagnostico` | Claims del access token (`aud`, `iss`, `scp`, `exp`…), sin mostrar el token |

## Cómo funciona el login

- Authorization Code + PKCE (`S256`). `redirect.html` es la página puente que exige MSAL 5 y es el único redirect URI.
- A la API va el **access token** (scopes `api://<api>/ventas.crear` y `ventas.leer`), nunca el ID token.
- La configuración llega en tiempo de ejecución por `/config.js`, que nginx escribe desde variables de entorno:
  `AUTH_MODE`, `API_BASE`, `ENTRA_TENANT_ID`, `ENTRA_SPA_CLIENT_ID`, `ENTRA_API_CLIENT_ID`. Sin ellas no arranca.
- Entra ID exige HTTPS fuera de `localhost` (decisión D4). Sin HTTPS el login no funciona en el ALB.
- La compra usa una `Idempotency-Key` por carrito: reintentar tras un 503 no la duplica.

## Ejecutar con Entra ID

Ver [docs/entra-id.md](../../docs/entra-id.md).

## Ejecutar sin tenant (solo desarrollo)

Un emisor local firma tokens con la forma de Entra v2. En una terminal, desde `services/`:

```powershell
node scripts/idp-dev.mjs
```

En otra:

```powershell
$env:AUTH_MODE='dev'; $env:VITE_DEV_AUTH='true'; $env:DEV_TOKEN_URL='http://127.0.0.1:8095/token'
$env:JWT_ISSUER='http://idp-dev/dev/v2.0'; $env:JWT_JWKS_URI='http://idp-dev/jwks.json'
$env:ENTRA_API_CLIENT_ID='11111111-1111-1111-1111-111111111111'
docker compose -p dsy1107-split --profile web --profile dev-idp up -d --build
```

Abrir http://localhost:5173. La imagen que vaya a AWS se construye **sin** `VITE_DEV_AUTH`: no incluye este modo y
`verificar-bundle` falla si aparece.

## Pruebas

`docker build` corre las 18 pruebas, compila y revisa el bundle. Sin Docker:

```powershell
npm ci; npm test; npm run build; npm run verificar-bundle
```
