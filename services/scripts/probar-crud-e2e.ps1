<#
.SYNOPSIS
  Prueba de extremo a extremo del MS CRUD con el pipeline real (criterio CRUD-20 del plan).

.DESCRIPTION
  Requiere el entorno local arriba (services/compose.yaml):  docker compose -p dsy1107-split up -d --build
  Recorre: (a) carrito normal queda PENDING y no aparece en el panel; (b) pasa a PROCESSED en <= 15 s y aparece;
  (c) producto caro sobre MAX_SALE_TOTAL_CLP queda REJECTED por MONTO_SOBRE_LIMITE; (d) un mensaje invalido con el
  eventId de una venta PENDING la deja REJECTED por VALIDACION; (e) reenviar el mismo eventId no crea otra PROCESSED;
  (f) CRUD-07: una fila del Outbox enviada pero no marcada se reenvia y el sistema no sobrecuenta.
  Guarda la salida, con las consultas SQL, en services/evidencias/02-crud-e2e.txt. Sale con codigo 1 si algo falla.

  Para (a) y (d) reinicia el CRUD con el publicador del Outbox apagado (OUTBOX_HABILITADO=false), asi las ventas
  quedan PENDING el tiempo necesario; los consumidores siguen activos. Luego lo vuelve a encender.
#>
param(
    [string]$Proyecto = 'dsy1107-split',
    [string]$Base = 'http://localhost:8090',
    [string]$Salida = (Join-Path $PSScriptRoot '..\evidencias\02-crud-e2e.txt')
)

$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
$utf8 = New-Object System.Text.UTF8Encoding $false
$OutputEncoding = $utf8
[Console]::OutputEncoding = $utf8
Set-Location (Join-Path $PSScriptRoot '..')

$script:lineas = New-Object System.Collections.Generic.List[string]
$script:fallas = 0

function Log([string]$texto) { Write-Host $texto; $script:lineas.Add($texto) }
function Titulo([string]$texto) { Log ''; Log ('=' * 100); Log $texto; Log ('=' * 100) }
function Exigir([bool]$condicion, [string]$mensaje) {
    if ($condicion) { Log "  OK    $mensaje" } else { Log "  FALLA $mensaje"; $script:fallas++ }
}
function Compose { docker compose -p $Proyecto @args }
function Sql([string]$consulta) { Compose exec -T postgres psql -U ventas -d ventas -At -F ' | ' -c $consulta }
function SqlTabla([string]$consulta) {
    Log "  SQL> $consulta"
    Compose exec -T postgres psql -U ventas -d ventas -c $consulta | ForEach-Object { Log "  $_" }
}

function Api([string]$metodo, [string]$ruta, [string]$cliente, [string]$cuerpo, [string]$clave) {
    $cabeceras = @{ 'X-Correlation-Id' = "e2e-$([guid]::NewGuid().ToString('N').Substring(0, 12))" }
    if ($cliente) { $cabeceras['X-Customer-Id'] = $cliente }
    if ($clave) { $cabeceras['Idempotency-Key'] = $clave }
    $parametros = @{ Uri = "$Base$ruta"; Method = $metodo; Headers = $cabeceras; UseBasicParsing = $true }
    if ($cuerpo) {
        $parametros['Body'] = $utf8.GetBytes($cuerpo)
        $parametros['ContentType'] = 'application/json; charset=utf-8'
    }
    try {
        $r = Invoke-WebRequest @parametros
        $texto = $utf8.GetString($r.RawContentStream.ToArray())
        return [pscustomobject]@{ Status = [int]$r.StatusCode; Json = ($texto | ConvertFrom-Json) }
    } catch {
        $estado = if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { 0 }
        return [pscustomobject]@{ Status = $estado; Json = $null }
    }
}

function EsperarSalud([int]$segundos = 120) {
    $limite = (Get-Date).AddSeconds($segundos)
    while ((Get-Date) -lt $limite) {
        try {
            $r = Invoke-WebRequest -Uri "$Base/actuator/health/readiness" -UseBasicParsing -TimeoutSec 3
            if ($r.StatusCode -eq 200) { return $true }
        } catch { }
        Start-Sleep -Seconds 2
    }
    return $false
}

function ReiniciarCrud([string]$outbox) {
    $env:OUTBOX_HABILITADO = $outbox
    Compose up -d --no-deps crud 2>$null | Out-Null
    Start-Sleep -Seconds 3
    $ok = EsperarSalud
    Exigir $ok "CRUD listo con OUTBOX_HABILITADO=$outbox"
}

function EsperarVenta([string]$eventId, [string]$estado, [int]$segundos) {
    $limite = (Get-Date).AddSeconds($segundos)
    while ((Get-Date) -lt $limite) {
        if ((Sql "SELECT status FROM venta WHERE event_id = '$eventId'") -eq $estado) { return $true }
        Start-Sleep -Milliseconds 500
    }
    return $false
}

function Inyectar([string]$topico, [string]$clave, [string]$valor) {
    # docker directo (no la función Compose): la entrada por tubería de una función no llega al proceso de adentro.
    "$clave|$valor" | docker compose -p $Proyecto exec -T kafka-1 kafka-console-producer `
        --bootstrap-server kafka-1:9092 --topic $topico --property parse.key=true --property 'key.separator=|' 2>$null
}

function LeerTopico([string]$topico, [string]$filtro) {
    @(Compose exec -T kafka-1 kafka-console-consumer --bootstrap-server kafka-1:9092 --topic $topico `
        --from-beginning --timeout-ms 8000 --isolation-level read_committed 2>$null |
        Where-Object { $_ -like "*$filtro*" })
}

function EnPanel([string[]]$eventIds) {
    $panel = Api GET '/api/ventas/procesadas?size=100'
    $ids = @($panel.Json.items | ForEach-Object { $_.eventId })
    return @($eventIds | Where-Object { $ids -contains $_ })
}

function Carrito([string]$tienda, [object[]]$items) {
    $lineas = ($items | ForEach-Object { "{`"productoId`":$($_[0]),`"quantity`":$($_[1])}" }) -join ','
    return "{`"tiendaId`":`"$tienda`",`"paymentMethod`":`"débito`",`"items`":[$lineas]}"
}

# ---------------------------------------------------------------------------------------------------------------------
$cliente = "e2e-$([guid]::NewGuid().ToString('N').Substring(0, 8))"
Titulo 'CRUD-20 · extremo a extremo: MS CRUD -> ventas-raw -> ms-validador -> ms-negocio -> MS CRUD'
Log "  fecha:    $((Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))"
Log "  commit:   $(git describe --always --dirty --abbrev=7 2>$null)"
Log "  cliente:  $cliente"
Log "  servicios:"
Compose ps --format '    {{.Service}}  {{.Status}}' | ForEach-Object { Log $_ }

Titulo 'Preparación: CRUD con el publicador del Outbox apagado (las ventas quedan PENDING)'
ReiniciarCrud 'false'

Titulo '(a) Carrito normal -> PENDING y NO aparece en el panel'
$a = Api POST '/api/ordenes' $cliente (Carrito 'paris-online' @(@(1, 2), @(7, 1))) "e2e-a-$cliente"
Log "  POST /api/ordenes -> $($a.Status) ordenId=$($a.Json.ordenId) status=$($a.Json.status) totalClp=$($a.Json.totalClp)"
$idsA = @($a.Json.ventas | ForEach-Object { $_.eventId })
Exigir ($a.Status -eq 202) 'checkout aceptado con 202'
Exigir ($a.Json.status -eq 'PENDING' -and @($a.Json.ventas | Where-Object { $_.status -ne 'PENDING' }).Count -eq 0) 'orden y sus 2 ventas en PENDING'
Exigir ((EnPanel $idsA).Count -eq 0) 'ninguna de las 2 ventas aparece en el panel'
SqlTabla "SELECT v.event_id, v.status, v.product, v.quantity, v.total_clp, o.published_at IS NOT NULL AS publicada FROM venta v JOIN outbox o USING (event_id) WHERE v.customer_id = '$cliente' ORDER BY v.linea"

Titulo '(d) Mensaje inválido con el eventId de una venta PENDING -> REJECTED por VALIDACION'
$d = Api POST '/api/ordenes' $cliente (Carrito 'paris-online' @(, @(2, 1))) "e2e-d-$cliente"
$idD = $d.Json.ventas[0].eventId
Log "  POST /api/ordenes -> $($d.Status) eventId=$idD status=$($d.Json.ventas[0].status)"
$payloadD = Sql "SELECT payload::text FROM outbox WHERE event_id = '$idD'"
$invalido = $payloadD -replace '"totalClp":\s*\d+', '"totalClp": 1'
Log "  se inyecta en ventas-raw (clave $cliente) el payload con totalClp alterado:"
Log "    $invalido"
Inyectar 'ventas-raw' $cliente $invalido
Exigir (EsperarVenta $idD 'REJECTED' 30) 'la venta pasa a REJECTED'
SqlTabla "SELECT event_id, status, reason, stage FROM venta WHERE event_id = '$idD'"
Exigir ((Sql "SELECT reason || '/' || stage FROM venta WHERE event_id = '$idD'") -eq 'TOTAL_INCORRECTO/VALIDACION') 'reason TOTAL_INCORRECTO y stage VALIDACION'
Exigir ((EnPanel @($idD)).Count -eq 0) 'la venta rechazada no aparece en el panel'

Titulo '(b) Publicador del Outbox encendido -> PROCESSED en <= 15 s y aparece en el panel'
ReiniciarCrud 'true'
$inicio = Get-Date
$procesadas = $idsA | ForEach-Object { EsperarVenta $_ 'PROCESSED' 30 }
$segundos = [math]::Round(((Get-Date) - $inicio).TotalSeconds, 1)
Log "  tiempo desde que el CRUD quedó listo hasta PROCESSED: $segundos s"
Exigir (@($procesadas | Where-Object { -not $_ }).Count -eq 0) 'las 2 ventas de (a) pasan a PROCESSED'
Exigir ($segundos -le 15) 'en 15 s o menos'
Exigir ((EnPanel $idsA).Count -eq 2) 'las 2 ventas aparecen en el panel'
$totalA = Sql "SELECT sum(total_clp) FROM venta WHERE event_id IN ('$($idsA -join "','")')"
Exigir ($totalA -eq [string](2 * 14990 + 5990)) "total_clp correcto (2 x 14.990 + 1 x 5.990 = $totalA)"
SqlTabla "SELECT event_id, status, total_clp, late, processed_at - created_at AS demora FROM venta WHERE event_id IN ('$($idsA -join "','")') ORDER BY linea"
Log '  la copia válida de (d) también se publicó; el pipeline la procesa pero la venta ya era terminal:'
Start-Sleep -Seconds 5
Exigir ((Sql "SELECT status FROM venta WHERE event_id = '$idD'") -eq 'REJECTED') 'la venta de (d) sigue REJECTED (estado terminal)'

Titulo '(c) Producto caro x cantidad > MAX_SALE_TOTAL_CLP -> REJECTED por MONTO_SOBRE_LIMITE'
$c = Api POST '/api/ordenes' $cliente (Carrito 'paris-online' @(, @(9, 3))) "e2e-c-$cliente"
$idC = $c.Json.ventas[0].eventId
Log "  POST /api/ordenes -> $($c.Status) eventId=$idC totalClp=$($c.Json.totalClp) (3 x 3.990.000)"
Exigir (EsperarVenta $idC 'REJECTED' 30) 'la venta pasa a REJECTED'
Exigir ((Sql "SELECT reason || '/' || stage FROM venta WHERE event_id = '$idC'") -eq 'MONTO_SOBRE_LIMITE/NEGOCIO') 'reason MONTO_SOBRE_LIMITE y stage NEGOCIO'
Exigir ((EnPanel @($idC)).Count -eq 0) 'no aparece en el panel'

Titulo '(e) El mismo eventId reenviado a ventas-raw -> una sola PROCESSED'
$idE = $idsA[0]
$payloadE = Sql "SELECT payload::text FROM outbox WHERE event_id = '$idE'"
Log "  se reenvía a ventas-raw el mismo payload de $idE"
Inyectar 'ventas-raw' $cliente $payloadE
Start-Sleep -Seconds 8
$dlq = LeerTopico 'ventas-raw-dlq' $idE
$enProcesadas = LeerTopico 'ventas-procesadas' $idE
Log "  ventas-raw-dlq con ese eventId: $($dlq.Count) · ventas-procesadas con ese eventId: $($enProcesadas.Count)"
Exigir (@($dlq | Where-Object { $_ -like '*EVENTO_DUPLICADO*' }).Count -eq 1) 'el duplicado quedó en la DLQ como EVENTO_DUPLICADO'
Exigir ($enProcesadas.Count -eq 1) 'ventas-procesadas tiene un solo resultado para ese eventId'
Exigir ((Sql "SELECT count(*) FROM venta_transicion WHERE event_id = '$idE' AND hacia = 'PROCESSED'") -eq '1') 'una sola transición a PROCESSED'
Exigir ((Sql "SELECT status FROM venta WHERE event_id = '$idE'") -eq 'PROCESSED') 'la venta sigue PROCESSED'

Titulo '(f) CRUD-07 · fila del Outbox enviada pero no marcada -> se reenvía y el sistema no sobrecuenta'
# Simula el estado que deja un kill -9 del CRUD entre el ack de Kafka y el commit de PostgreSQL: el mensaje ya
# está en ventas-raw pero published_at quedó NULL (la transacción no se confirmó). El publicador lo vuelve a enviar.
$idF = $idsA[1]
Log "  UPDATE outbox SET published_at = NULL para $idF (estado tras una caída entre enviar y marcar)"
Sql "UPDATE outbox SET published_at = NULL WHERE event_id = '$idF'" | Out-Null
$limite = (Get-Date).AddSeconds(20)
while ((Get-Date) -lt $limite -and (Sql "SELECT published_at IS NOT NULL FROM outbox WHERE event_id = '$idF'") -ne 't') {
    Start-Sleep -Milliseconds 500
}
SqlTabla "SELECT event_id, attempts, published_at IS NOT NULL AS publicada FROM outbox WHERE event_id = '$idF'"
Start-Sleep -Seconds 8
$enRaw = LeerTopico 'ventas-raw' $idF
$dlqF = LeerTopico 'ventas-raw-dlq' $idF
$procF = LeerTopico 'ventas-procesadas' $idF
Log "  mensajes con ese eventId · ventas-raw: $($enRaw.Count) · ventas-raw-dlq: $($dlqF.Count) · ventas-procesadas: $($procF.Count)"
Exigir ($enRaw.Count -eq 2) 'el Outbox lo envió dos veces (entrega al menos una vez)'
Exigir (@($dlqF | Where-Object { $_ -like '*EVENTO_DUPLICADO*' }).Count -eq 1) 'ms-negocio descartó la segunda copia (EVENTO_DUPLICADO en la DLQ)'
Exigir ($procF.Count -eq 1) 'un solo resultado en ventas-procesadas'
Exigir ((Sql "SELECT count(*) FROM venta_transicion WHERE event_id = '$idF' AND hacia = 'PROCESSED'") -eq '1') 'una sola transición a PROCESSED en PostgreSQL'

Titulo 'Estado final de las ventas del cliente y su auditoría'
SqlTabla "SELECT event_id, linea, product, quantity, total_clp, status, reason, stage FROM venta WHERE customer_id = '$cliente' ORDER BY created_at, linea"
SqlTabla "SELECT t.event_id, t.desde, t.hacia, t.fuente, t.reason, t.topic, t.""partition"", t.""offset"" FROM venta_transicion t JOIN venta v USING (event_id) WHERE v.customer_id = '$cliente' ORDER BY t.id"

Titulo 'Métricas del CRUD (/actuator/prometheus)'
Log '  Contadores desde el último reinicio del CRUD (paso b). CONTRADICTORIO >= 1: la copia válida de (d).'
$prom = $utf8.GetString((Invoke-WebRequest -Uri "$Base/actuator/prometheus" -UseBasicParsing).RawContentStream.ToArray())
$prom -split "`n" | Where-Object { $_ -match '^(ventas_|outbox_|eventos_ignorados|rechazos_sin|resultado_tras)' } | ForEach-Object { Log "  $_" }

Titulo "Resultado: $(if ($script:fallas -eq 0) { 'TODO OK' } else { "$($script:fallas) FALLA(S)" })"
Remove-Item Env:\OUTBOX_HABILITADO -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path (Split-Path $Salida) | Out-Null
[System.IO.File]::WriteAllLines((Resolve-Path (Split-Path $Salida)).Path + '\' + (Split-Path $Salida -Leaf), $script:lineas, $utf8)
Write-Host "evidencia: $Salida"
if ($script:fallas -gt 0) { exit 1 }
