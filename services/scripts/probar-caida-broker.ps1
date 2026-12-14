<#
.SYNOPSIS
  Caída y recuperación de Kafka con la arquitectura 2026 (EV-02; defensa EP6: RF, ISR, lag y límites).

.DESCRIPTION
  Requiere la pila local arriba: docker compose -p dsy1107-split up -d
  Escenario A: cae el broker 2 mientras se compra. Debe seguir procesando y recuperar el ISR.
  Escenario B: cae "kafka-01" completo (broker 1 + ZooKeeper, como en la EC2 del diagrama). Muestra el límite:
  no se pueden elegir líderes; las ventas quedan PENDING (esperando en el Outbox o en ventas-raw, según quién
  lidere su partición) y se procesan al volver, sin pérdida ni duplicados.
  Salida en services/evidencias/08-caida-broker.txt. Código 1 si algo falla. Tarda unos 5 minutos.
#>
param(
    [string]$Proyecto = 'dsy1107-split',
    [string]$Base = 'http://localhost:8090',
    [string]$Salida = (Join-Path $PSScriptRoot '..\evidencias\08-caida-broker.txt')
)
$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
$utf8 = New-Object System.Text.UTF8Encoding $false
[Console]::OutputEncoding = $utf8
Set-Location (Join-Path $PSScriptRoot '..')

$script:lineas = New-Object System.Collections.Generic.List[string]
$script:fallas = 0
function Log([string]$t) { Write-Host $t; $script:lineas.Add($t) }
function Titulo([string]$t) { Log ''; Log ('=' * 100); Log $t; Log ('=' * 100) }
function Exigir([bool]$ok, [string]$m) { if ($ok) { Log "  OK    $m" } else { Log "  FALLA $m"; $script:fallas++ } }
function Compose { docker compose -p $Proyecto @args }
function Sql([string]$q) { Compose exec -T postgres psql -U ventas -d ventas -At -F '|' -c $q }

$cliente = "caida-$([guid]::NewGuid().ToString('N').Substring(0, 10))"
function Comprar([int]$n) {
    $aceptadas = 0
    for ($i = 0; $i -lt $n; $i++) {
        $cuerpo = '{"tiendaId":"paris-online","paymentMethod":"débito","items":[{"productoId":1,"quantity":1}]}'
        try {
            $r = Invoke-WebRequest "$Base/api/ordenes" -Method Post -UseBasicParsing -TimeoutSec 20 -ContentType 'application/json; charset=utf-8' `
                -Headers @{ 'X-Customer-Id' = $cliente; 'Idempotency-Key' = [guid]::NewGuid().ToString() } -Body $utf8.GetBytes($cuerpo)
            if ($r.StatusCode -eq 202) { $aceptadas++ }
        } catch { }
        Start-Sleep -Milliseconds 200
    }
    return $aceptadas
}
function Estados {
    $h = @{ PENDING = 0; PROCESSED = 0; REJECTED = 0 }
    Sql "SELECT status, count(*) FROM venta WHERE customer_id = '$cliente' GROUP BY status" | ForEach-Object { $c = $_ -split '\|'; $h[$c[0]] = [int]$c[1] }
    return $h
}
function EsperarProcesadas([int]$total, [int]$segundos) {
    $inicio = Get-Date
    do { $e = Estados; if ($e.PROCESSED -ge $total) { break }; Start-Sleep -Seconds 3 } while (((Get-Date) - $inicio).TotalSeconds -lt $segundos)
    return [int]((Get-Date) - $inicio).TotalSeconds
}
function Particiones([string]$broker) {
    Compose exec -T $broker kafka-topics --bootstrap-server "${broker}:9092" --describe --topic ventas-raw 2>$null |
        Where-Object { $_ -match 'Partition: ' } | ForEach-Object { Log "    $((($_ -replace 'TopicId:\s*\S+', '') -replace '\s+', ' ').Trim())" }
}
function Subreplicadas([string]$broker) {
    @(Compose exec -T $broker kafka-topics --bootstrap-server "${broker}:9092" --describe --under-replicated-partitions 2>$null | Where-Object { $_ -match 'Partition: ' }).Count
}
function Lag([string]$broker) {
    $partes = foreach ($grupo in 'ms-validador', 'ms-negocio', 'ms-crud') {
        $suma = 0; $leidas = 0
        Compose exec -T $broker kafka-consumer-groups --bootstrap-server "${broker}:9092" --describe --group $grupo --timeout 20000 2>$null |
            ForEach-Object { $c = $_ -split '\s+'; if ($c[0] -eq $grupo -and $c[5] -match '^\d+$') { $suma += [int]$c[5]; $leidas++ } }
        "$grupo=$(if ($leidas) { $suma } else { '?' })"
    }
    return $partes -join ' '
}
function EsperarSano([string]$servicio, [int]$segundos = 180) {
    $limite = (Get-Date).AddSeconds($segundos)
    while ((Get-Date) -lt $limite) {
        $id = Compose ps -q $servicio
        if ($id -and (docker inspect --format '{{.State.Health.Status}}' $id) -eq 'healthy') { return $true }
        Start-Sleep -Seconds 3
    }
    return $false
}
function Duplicadas {
    Sql "SELECT count(*) FROM (SELECT t.event_id FROM venta_transicion t JOIN venta v USING (event_id) WHERE v.customer_id = '$cliente' AND t.hacia = 'PROCESSED' GROUP BY t.event_id HAVING count(*) > 1) d"
}

Titulo 'Kafka: caída y recuperación (2 brokers + 1 ZooKeeper, RF=2, min.insync.replicas=1, acks=all)'
Log "  fecha:  $((Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))   commit: $(git describe --always --dirty --abbrev=7 2>$null)"
Log "  cliente de la prueba: $cliente"

Log '  Lectura del lag: en tópicos escritos en transacciones (exactly_once_v2) queda 1 por partición aunque no haya'
Log '  nada pendiente: es el marcador COMMIT, que ocupa un offset y no es un mensaje. Por eso ms-crud muestra 6.'

Titulo 'A0 · Antes (todo sano)'
$a = Comprar 10
$t = EsperarProcesadas 10 90
Exigir ($a -eq 10 -and (Estados).PROCESSED -eq 10) "10 compras aceptadas y PROCESSED en $t s"
Log '  ventas-raw:'; Particiones 'kafka-1'
$urp = Subreplicadas 'kafka-1'
Log "  particiones subreplicadas: $urp   lag: $(Lag 'kafka-1')"
Exigir ($urp -eq 0) 'ISR completo antes de la prueba'

Titulo 'A1 · Broker 2 DETENIDO, se sigue comprando'
Compose stop kafka-2 2>&1 | Out-Null
$inicioCaida = Get-Date
$a = Comprar 20
Log "  lag justo después de comprar: $(Lag 'kafka-1')"
$t = EsperarProcesadas 30 180
$e = Estados
Log '  ventas-raw:'; Particiones 'kafka-1'
$urp = Subreplicadas 'kafka-1'
Log "  particiones subreplicadas (todos los tópicos): $urp"
Log "  compras aceptadas (202): $a de 20 · PROCESSED: $($e.PROCESSED) de 30 · PENDING: $($e.PENDING) · espera: $t s"
Exigir ($a -eq 20) 'la API sigue aceptando compras'
Exigir ($e.PROCESSED -eq 30) 'el pipeline sigue procesando con un solo broker'
Exigir ($urp -gt 0) 'el ISR se reduce (hay particiones subreplicadas)'
Log "  lag: $(Lag 'kafka-1')"

Titulo 'A2 · Broker 2 reiniciado'
$inicio = Get-Date
Compose start kafka-2 2>&1 | Out-Null
Exigir (EsperarSano 'kafka-2') 'kafka-2 vuelve a estar healthy'
do { Start-Sleep -Seconds 3; $urp = Subreplicadas 'kafka-1' } while ($urp -gt 0 -and ((Get-Date) - $inicio).TotalSeconds -lt 120)
Log "  ISR completo $([int]((Get-Date) - $inicio).TotalSeconds) s después de arrancarlo (caído $([int]($inicio - $inicioCaida).TotalSeconds) s)"
Exigir ($urp -eq 0) 'ninguna partición subreplicada'
Compose exec -T kafka-1 kafka-leader-election --bootstrap-server kafka-1:9092 --election-type preferred --all-topic-partitions 2>&1 | Out-Null
Log '  ventas-raw (tras elegir el líder preferido):'; Particiones 'kafka-1'
$a = Comprar 5
$t = EsperarProcesadas 35 90
$e = Estados
Log "  lag: $(Lag 'kafka-1')"
Exigir ($e.PROCESSED -eq 35 -and $e.PENDING -eq 0) 'todo procesado tras la recuperación'
Exigir ((Duplicadas) -eq '0') 'ninguna venta con dos transiciones a PROCESSED'

Titulo 'B1 · Se cae "kafka-01" completo: broker 1 + ZooKeeper (límite de la topología)'
Compose stop zookeeper kafka-1 2>&1 | Out-Null
$a = Comprar 10
Start-Sleep -Seconds 45
$e = Estados
$visto = @(Compose exec -T kafka-2 kafka-topics --bootstrap-server kafka-2:9092 --describe --topic ventas-raw 2>&1 | Where-Object { $_ -match 'Partition: ' })
Log "  describe de ventas-raw desde kafka-2: $(if ($visto.Count) { "$($visto.Count) particiones, sin cambio de líder posible" } else { 'no responde (no hay controlador)' })"
$visto | ForEach-Object { Log "    $((($_ -replace 'TopicId:\s*\S+', '') -replace '\s+', ' ').Trim())" }
$outbox = Sql "SELECT count(*) FROM outbox o JOIN venta v USING (event_id) WHERE v.customer_id = '$cliente' AND o.published_at IS NULL"
Log "  compras aceptadas (202): $a de 10 · tras 45 s: PROCESSED $($e.PROCESSED - 35) de 10 · PENDING $($e.PENDING) · sin publicar en el Outbox: $outbox (las demás ya están en ventas-raw)"
Exigir ($a -eq 10) 'la API sigue aceptando compras (quedan en PostgreSQL)'
# No se exige un valor: depende de qué broker lidere la partición del cliente y los coordinadores.
Log "  observado: $(if ($e.PENDING -gt 0) { "$($e.PENDING) ventas sin procesar mientras falta kafka-01 (sin controlador no se reasignan líderes)" } else { 'esta vez todo se procesó: la partición y los coordinadores estaban en kafka-2' })"

Titulo 'B2 · Vuelve kafka-01'
$inicio = Get-Date
Compose start zookeeper 2>&1 | Out-Null
Compose start kafka-1 2>&1 | Out-Null
Exigir (EsperarSano 'kafka-1' 240) 'kafka-1 vuelve a estar healthy'
$t = EsperarProcesadas 45 240
$e = Estados
Log "  todas PROCESSED $([int]((Get-Date) - $inicio).TotalSeconds) s después de arrancarlo"
do { Start-Sleep -Seconds 3; $urp = Subreplicadas 'kafka-2' } while ($urp -gt 0 -and ((Get-Date) - $inicio).TotalSeconds -lt 240)
Log "  particiones subreplicadas: $urp   lag: $(Lag 'kafka-2')"
Exigir ($e.PROCESSED -eq 45 -and $e.PENDING -eq 0 -and $e.REJECTED -eq 0) '45 de 45 ventas PROCESSED: no se perdió ninguna'
Exigir ((Duplicadas) -eq '0') 'ninguna venta con dos transiciones a PROCESSED'
Exigir ($urp -eq 0) 'ISR completo al terminar'

Titulo "Resultado: $(if ($script:fallas -eq 0) { 'TODO OK' } else { "$($script:fallas) FALLA(S)" })"
[IO.File]::WriteAllLines($Salida, $script:lineas, $utf8)
exit ([int]($script:fallas -gt 0))
