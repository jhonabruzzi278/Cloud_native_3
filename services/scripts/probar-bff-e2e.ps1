<#
.SYNOPSIS
  Prueba de extremo a extremo del BFF con el CRUD y el pipeline reales (criterios BFF-03 a BFF-06 del plan).

.DESCRIPTION
  Requiere el entorno local arriba (services/compose.yaml): docker compose -p dsy1107-split up -d --build
  Mientras no exista el registro en Entra ID (decision D7), usa un proveedor de tokens de DESARROLLO:
    - genera en memoria una clave RSA 2048 (la privada nunca se escribe a disco);
    - publica solo la clave publica (JWKS) en services/.dev-idp/jwks.json, servida por el contenedor idp-dev;
    - levanta el BFF apuntando a ese issuer y JWKS, y firma access tokens con la forma de Entra ID v2.
  El BFF verifica esos tokens con el mismo codigo que usara contra Entra ID; solo cambian issuer y JWKS.
  Guarda la salida en services/evidencias/04-bff-e2e.txt. Sale con codigo 1 si algo falla.
#>
param(
    [string]$Proyecto = 'dsy1107-split',
    [string]$Base = 'http://localhost:8081',
    [string]$Salida = (Join-Path $PSScriptRoot '..\evidencias\04-bff-e2e.txt')
)

$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
$utf8 = New-Object System.Text.UTF8Encoding $false
[Console]::OutputEncoding = $utf8
Set-Location (Join-Path $PSScriptRoot '..')

$script:lineas = New-Object System.Collections.Generic.List[string]
$script:fallas = 0
function Log([string]$texto) { Write-Host $texto; $script:lineas.Add($texto) }
function Titulo([string]$texto) { Log ''; Log ('=' * 100); Log $texto; Log ('=' * 100) }
function Exigir([bool]$condicion, [string]$mensaje) {
    if ($condicion) { Log "  OK    $mensaje" } else { Log "  FALLA $mensaje"; $script:fallas++ }
}
function Compose { docker compose -p $Proyecto --profile bff --profile dev-idp @args }
function Sql([string]$consulta) { Compose exec -T postgres psql -U ventas -d ventas -At -c $consulta }

# ---------- Tokens con la forma de Entra ID v2 ----------
function B64Url([byte[]]$bytes) { [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_') }
function NuevaClave { New-Object System.Security.Cryptography.RSACng 2048 }
function Jwt($clave, [string]$kid, [hashtable]$claims) {
    $cabecera = B64Url ($utf8.GetBytes((@{ alg = 'RS256'; typ = 'JWT'; kid = $kid } | ConvertTo-Json -Compress)))
    $cuerpo = B64Url ($utf8.GetBytes(($claims | ConvertTo-Json -Compress)))
    $firma = $clave.SignData($utf8.GetBytes("$cabecera.$cuerpo"),
        [System.Security.Cryptography.HashAlgorithmName]::SHA256, [System.Security.Cryptography.RSASignaturePadding]::Pkcs1)
    return "$cabecera.$cuerpo.$(B64Url $firma)"
}
function Claims([hashtable]$cambios = @{}) {
    $ahora = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
    $c = @{ iss = $issuer; aud = $api; oid = $oidA; azp = $spa; scp = 'ventas.crear ventas.leer'; ver = '2.0'
            iat = $ahora - 60; nbf = $ahora - 60; exp = $ahora + 3600 }
    foreach ($k in $cambios.Keys) { $c[$k] = $cambios[$k] }
    return $c
}

# ---------- HTTP ----------
function Api([string]$metodo, [string]$ruta, [string]$token, [string]$cuerpo, [hashtable]$extra = @{}) {
    $cabeceras = @{}
    if ($token) { $cabeceras['Authorization'] = "Bearer $token" }
    foreach ($k in $extra.Keys) { $cabeceras[$k] = $extra[$k] }
    $p = @{ Uri = "$Base$ruta"; Method = $metodo; Headers = $cabeceras; UseBasicParsing = $true; TimeoutSec = 30 }
    if ($cuerpo) { $p['Body'] = $utf8.GetBytes($cuerpo); $p['ContentType'] = 'application/json; charset=utf-8' }
    try {
        $r = Invoke-WebRequest @p
        $texto = $utf8.GetString($r.RawContentStream.ToArray())
        return [pscustomobject]@{ Status = [int]$r.StatusCode; Texto = $texto; Json = ($texto | ConvertFrom-Json); Headers = $r.Headers }
    } catch {
        $resp = $_.Exception.Response
        if (-not $resp) { return [pscustomobject]@{ Status = 0; Texto = $_.Exception.Message; Json = $null; Headers = @{} } }
        $texto = (New-Object IO.StreamReader($resp.GetResponseStream(), $utf8)).ReadToEnd()
        $json = $null; try { $json = $texto | ConvertFrom-Json } catch { }
        $h = @{}; foreach ($k in $resp.Headers.AllKeys) { $h[$k] = $resp.Headers[$k] }
        return [pscustomobject]@{ Status = [int]$resp.StatusCode; Texto = $texto; Json = $json; Headers = $h }
    }
}
function EsperarSano([string]$servicio, [int]$segundos = 180) {
    $limite = (Get-Date).AddSeconds($segundos)
    while ((Get-Date) -lt $limite) {
        $id = Compose ps -q $servicio
        if ($id -and (docker inspect --format '{{.State.Health.Status}}' $id) -eq 'healthy') { return $true }
        Start-Sleep -Seconds 2
    }
    return $false
}

# =====================================================================================================================
$issuer = 'http://idp-dev/dev/v2.0'
$api = [guid]::NewGuid().ToString(); $spa = [guid]::NewGuid().ToString()
$oidA = [guid]::NewGuid().ToString(); $oidB = [guid]::NewGuid().ToString()
$kid = "dev-$([guid]::NewGuid().ToString('N').Substring(0, 8))"
$clave = NuevaClave; $ajena = NuevaClave

Titulo 'BFF · extremo a extremo: token -> BFF -> MS CRUD -> Kafka -> ms-validador -> ms-negocio -> MS CRUD'
Log "  fecha:   $((Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))"
Log "  commit:  $(git describe --always --dirty --abbrev=7 2>$null)"
Log "  issuer de desarrollo: $issuer (JWKS en http://idp-dev/jwks.json, clave privada solo en memoria)"
Log "  audiencia (client id de la API): $api · SPA: $spa"
Log "  cliente A (oid): $oidA · cliente B (oid): $oidB"

$n = $clave.ExportParameters($false)
$jwks = @{ keys = @(@{ kty = 'RSA'; use = 'sig'; alg = 'RS256'; kid = $kid; n = (B64Url $n.Modulus); e = (B64Url $n.Exponent) }) } |
    ConvertTo-Json -Depth 5 -Compress
New-Item -ItemType Directory -Force -Path '.dev-idp' | Out-Null
[IO.File]::WriteAllText((Join-Path (Resolve-Path '.dev-idp') 'jwks.json'), $jwks, $utf8)

$env:JWT_ISSUER = $issuer; $env:JWT_JWKS_URI = 'http://idp-dev/jwks.json'; $env:ENTRA_API_CLIENT_ID = $api
Titulo 'Preparación: idp-dev y BFF'
Compose up -d --build idp-dev bff 2>&1 | Where-Object { $_ -match 'Started|Running|Healthy|Built|Error' } | ForEach-Object { Log "  $_" }
Exigir (EsperarSano 'bff') 'BFF sano (healthcheck del puerto de administración)'
Compose logs bff --no-log-prefix 2>$null | Where-Object { $_ -like '*access token: issuer*' } | Select-Object -Last 1 |
    ForEach-Object { Log "  log del BFF al arrancar: $(($_ | ConvertFrom-Json).message)" }

$tokA = Jwt $clave $kid (Claims)
$tokB = Jwt $clave $kid (Claims @{ oid = $oidB })
Log '  claims del access token del cliente A (EN-01, sin el token):'
Log "    $((Claims) | ConvertTo-Json -Compress)"

Titulo 'BFF-03 · matriz de tokens contra el BFF real'
$ahora = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
$casos = @(
    @{ n = 'sin token';                          t = $null;                                                          get = 401; post = 401 },
    @{ n = 'vencido';                            t = (Jwt $clave $kid (Claims @{ iat = $ahora - 7200; nbf = $ahora - 7200; exp = $ahora - 3600 })); get = 401; post = 401 },
    @{ n = 'firma con otra clave (mismo kid)';   t = (Jwt $ajena $kid (Claims));                                     get = 401; post = 401 },
    @{ n = 'aud de otra API';                    t = (Jwt $clave $kid (Claims @{ aud = [guid]::NewGuid().ToString() })); get = 401; post = 401 },
    @{ n = 'ID token (aud = client id de la SPA)'; t = (Jwt $clave $kid (Claims @{ aud = $spa }));                   get = 401; post = 401 },
    @{ n = 'iss de otro emisor';                 t = (Jwt $clave $kid (Claims @{ iss = 'https://otro/v2.0' }));     get = 401; post = 401 },
    @{ n = 'solo ventas.leer';                   t = (Jwt $clave $kid (Claims @{ scp = 'ventas.leer' }));           get = 200; post = 403 },
    @{ n = 'solo ventas.crear';                  t = (Jwt $clave $kid (Claims @{ scp = 'ventas.crear' }));          get = 403; post = 400 }
)
Log ('  {0,-38} {1,-22} {2}' -f 'token', 'GET /bff/catalogo', 'POST /bff/checkout (sin cuerpo válido)')
foreach ($c in $casos) {
    $g = Api GET '/bff/catalogo' $c.t
    $p = Api POST '/bff/checkout' $c.t '{}' @{ 'Idempotency-Key' = 'matriz-0000-0001' }
    Log ('  {0,-38} {1,-22} {2}' -f $c.n, $g.Status, $p.Status)
    Exigir ($g.Status -eq $c.get -and $p.Status -eq $c.post) "$($c.n): GET $($c.get), POST $($c.post)"
}
Log '  respuesta completa sin token (curl -i):'
curl.exe -s -i "$Base/bff/catalogo" | Where-Object { $_ -match '^(HTTP|WWW-Authenticate|Content-Type|X-Correlation-Id|\{)' } |
    ForEach-Object { Log "    $_" }
Log '  403 con solo ventas.leer en el checkout (curl -i):'
curl.exe -s -i -X POST -H "Authorization: Bearer $(Jwt $clave $kid (Claims @{ scp = 'ventas.leer' }))" `
    -H 'Content-Type: application/json' -H 'Idempotency-Key: matriz-0000-0002' -d '{}' "$Base/bff/checkout" |
    Where-Object { $_ -match '^(HTTP|WWW-Authenticate|\{)' } | ForEach-Object { Log "    $_" }
Log '  (POST con solo ventas.crear da 400: pasa la autorización y falla la validación del cuerpo vacío)'

Titulo 'Compra del cliente A por el BFF (BFF-04, BFF-06)'
$corr = "e2e-bff-$([guid]::NewGuid().ToString('N').Substring(0, 10))"
$clave1 = "compra-$([guid]::NewGuid().ToString('N'))"
$pedido = '{"tiendaId":"falabella-online","medioPago":"crédito","customerId":"' + $oidB + '","items":[{"productoId":2,"cantidad":1},{"productoId":5,"cantidad":3}]}'
$c1 = Api POST '/bff/checkout' $tokA $pedido @{ 'Idempotency-Key' = $clave1; 'X-Correlation-Id' = $corr }
Log "  POST /bff/checkout (con customerId de B en el cuerpo, se ignora) -> $($c1.Status) estado=$($c1.Json.estado) totalClp=$($c1.Json.totalClp) Location=$($c1.Headers['Location'])"
Exigir ($c1.Status -eq 202 -and $c1.Json.estado -eq 'PENDING') 'checkout 202 en PENDING'
Exigir ($c1.Headers['X-Correlation-Id'] -eq $corr) 'la respuesta devuelve el X-Correlation-Id recibido'
$ordenId = $c1.Json.ordenId
$ids = @($c1.Json.lineas | ForEach-Object { $_.eventId })
Exigir ((Sql "SELECT string_agg(DISTINCT customer_id, ',') FROM venta WHERE orden_id = '$ordenId'") -eq $oidA) 'el CRUD guardó las ventas con el oid de A (no el customerId del cuerpo)'
$c2 = Api POST '/bff/checkout' $tokA $pedido @{ 'Idempotency-Key' = $clave1 }
Exigir ($c2.Status -eq 202 -and $c2.Json.repetida -eq $true -and $c2.Json.ordenId -eq $ordenId) 'reintento con la misma Idempotency-Key: misma orden, repetida=true'

$inicio = Get-Date; $orden = $null
do { Start-Sleep -Seconds 1; $orden = Api GET "/bff/ordenes/$ordenId" $tokA } while ($orden.Json.estado -eq 'PENDING' -and ((Get-Date) - $inicio).TotalSeconds -lt 20)
Log "  seguimiento GET /bff/ordenes/$ordenId -> estado=$($orden.Json.estado) ($($orden.Json.estadoTexto)) tras $([math]::Round(((Get-Date) - $inicio).TotalSeconds, 1)) s"
Exigir ($orden.Json.estado -eq 'PROCESSED') 'la orden llega a PROCESSED'
$orden.Json.lineas | ForEach-Object { Log "    $($_.eventId) $($_.producto) x$($_.cantidad) = $($_.totalClp) $($_.estado)" }

Titulo 'BFF-04 · aislamiento: B no ve lo de A'
Exigir ((Api GET "/bff/ordenes/$ordenId" $tokB).Status -eq 404) 'B pide la orden de A -> 404'
Exigir ((Api GET "/bff/mis-ventas/$($ids[0])" $tokB).Status -eq 404) 'B pide una venta de A -> 404'
$misA = Api GET '/bff/mis-ventas?tamano=100' $tokA
$misB = Api GET '/bff/mis-ventas?tamano=100' $tokB
$idsMisA = @($misA.Json.ventas | ForEach-Object { $_.eventId }); $idsMisB = @($misB.Json.ventas | ForEach-Object { $_.eventId })
Exigir (@($ids | Where-Object { $idsMisA -contains $_ }).Count -eq 2) 'mis-ventas de A contiene sus 2 ventas'
Exigir (@($ids | Where-Object { $idsMisB -contains $_ }).Count -eq 0) 'mis-ventas de B no contiene ninguna venta de A'
Exigir ((Api GET "/bff/mis-ventas?customerId=$oidA" $tokB).Status -eq 400) 'B intenta pasar customerId por parámetro -> 400'
$det = Api GET "/bff/mis-ventas/$($ids[0])" $tokA
Log "  detalle de $($ids[0]): estado=$($det.Json.venta.estado) historial: $((@($det.Json.historial | ForEach-Object { "$($_.hacia) ($($_.origen))" })) -join ' -> ')"
Exigir (@($det.Json.historial).Count -eq 2) 'el detalle une estado e historial (PENDING -> PROCESSED)'
$panel = Api GET '/bff/panel/ventas?tamano=100' $tokA
Exigir (@($panel.Json.ventas | Where-Object { $ids -contains $_.eventId }).Count -eq 2) 'el panel muestra las 2 ventas confirmadas'
Exigir (-not ($panel.Texto -match 'customerId|paymentMethod|' + [regex]::Escape($oidA))) 'el panel no expone datos del cliente'

Titulo 'BFF-06 · correlación en los logs del BFF y del CRUD'
$logBff = @(Compose logs bff --no-log-prefix 2>$null | Where-Object { $_ -like "*$corr*" })
$logCrud = @(Compose logs crud --no-log-prefix 2>$null | Where-Object { $_ -like "*$corr*" })
Log "  líneas con correlationId=$corr · BFF: $($logBff.Count) · CRUD: $($logCrud.Count)"
$logBff | Select-Object -First 2 | ForEach-Object { $j = $_ | ConvertFrom-Json; Log "    BFF : $($j.message)" }
$logCrud | Select-Object -First 2 | ForEach-Object { $j = $_ | ConvertFrom-Json; Log "    CRUD: $($j.message) (eventId=$($j.eventId))" }
Exigir ($logBff.Count -ge 1 -and $logCrud.Count -ge 1) 'el mismo X-Correlation-Id aparece en los logs de ambos servicios'
Exigir (@($logBff | Where-Object { $_ -like '*token aceptado*' -and $_ -like "*oid=$oidA*" }).Count -ge 1) 'el BFF registró los claims del token (oid, scp, aud), no el token'
Exigir (@(Compose logs bff --no-log-prefix 2>$null | Where-Object { $_ -like "*$($tokA.Substring(0, 40))*" }).Count -eq 0) 'ningún log contiene el token'

Titulo 'BFF-05 · CRUD detenido -> 503 legible; al volver, todo sigue'
Compose stop crud 2>&1 | Out-Null
$g = Api GET '/bff/catalogo' $tokA
$p = Api POST '/bff/checkout' $tokA $pedido @{ 'Idempotency-Key' = "caido-$([guid]::NewGuid().ToString('N'))" }
Log "  GET /bff/catalogo -> $($g.Status) Retry-After=$($g.Headers['Retry-After']) · $($g.Texto)"
Log "  POST /bff/checkout -> $($p.Status)"
Exigir ($g.Status -eq 503 -and $p.Status -eq 503) 'lectura y checkout responden 503'
Exigir (-not ($g.Texto -match 'Exception|\bat [a-z]+\.|crud:8080')) 'sin traza ni nombres internos en la respuesta'
Compose start crud 2>&1 | Out-Null
Exigir (EsperarSano 'crud') 'el CRUD vuelve a estar sano'
Exigir ((Api GET '/bff/catalogo' $tokA).Status -eq 200) 'el BFF responde 200 de nuevo sin reiniciarse'

Titulo "Resultado: $(if ($script:fallas -eq 0) { 'TODO OK' } else { "$($script:fallas) FALLA(S)" })"
Compose stop bff idp-dev 2>&1 | Out-Null
Log '  bff e idp-dev detenidos (la clave privada de desarrollo se descarta al terminar el script)'
Remove-Item Env:\JWT_ISSUER, Env:\JWT_JWKS_URI, Env:\ENTRA_API_CLIENT_ID -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path (Split-Path $Salida) | Out-Null
[IO.File]::WriteAllLines((Resolve-Path (Split-Path $Salida)).Path + '\' + (Split-Path $Salida -Leaf), $script:lineas, $utf8)
Write-Host "evidencia: $Salida"
if ($script:fallas -gt 0) { exit 1 }
