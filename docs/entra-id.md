# Registro en Microsoft Entra ID (decisión D7, tarea F3.1)

Se hace una vez, en https://entra.microsoft.com → *Identidad* → *Aplicaciones* → *Registros de aplicaciones*.
Ningún valor de esta página es secreto: la SPA es un cliente público y **no se crea secreto de cliente**.

## 1. API (`ventas-api`)

1. *Nuevo registro* → nombre `ventas-api`, cuentas de este directorio, sin URI de redirección.
2. *Exponer una API* → *URI de id. de aplicación*: `api://<client id de la API>` (el valor por defecto).
3. *Agregar un ámbito*, dos veces: `ventas.crear` (registrar compras) y `ventas.leer` (ver catálogo, compras y panel).
4. *Manifiesto*: `requestedAccessTokenVersion` = `2` (en el formato antiguo, `accessTokenAcceptedVersion`). Sin esto
   el `iss` es `sts.windows.net` y el BFF y API Gateway rechazan el token.

## 2. SPA (`ventas-spa`)

1. *Nuevo registro* → nombre `ventas-spa`, cuentas de este directorio.
2. *Autenticación* → *Agregar una plataforma* → **Aplicación de página única**, con la URI
   `http://localhost:5173/redirect.html`. En AWS se agrega `https://<dominio de D4>/redirect.html`.
3. No marcar "tokens de acceso" ni "tokens de id." del flujo implícito.
4. *Permisos de API* → *Mis API* → `ventas-api` → `ventas.crear` y `ventas.leer` (delegados) → *Conceder consentimiento*.

## 3. Usuario de prueba

*Usuarios* → *Nuevo usuario*. Se comparte entre los tres integrantes por un canal privado, **nunca** en el repo.

## 4. Valores a copiar en `services/.env`

```
ENTRA_TENANT_ID=<Id. de directorio (inquilino)>
ENTRA_API_CLIENT_ID=<Id. de aplicación de ventas-api>
ENTRA_SPA_CLIENT_ID=<Id. de aplicación de ventas-spa>
```

```powershell
docker compose -p dsy1107-split --profile web up -d --build
```

Abrir http://localhost:5173. En la página **Diagnóstico** deben verse (criterio EN-01): `iss` =
`https://login.microsoftonline.com/<tenant>/v2.0`, `aud` = client id de `ventas-api` (un GUID, **no** `api://…`) y
`scp` = `ventas.crear ventas.leer`. Ese mismo `aud` es el *audience* del authorizer de API Gateway.
