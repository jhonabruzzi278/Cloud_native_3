<#
.SYNOPSIS
  Despliega stack.yml en un Swarm LOCAL de un nodo y comprueba SW-03, SW-04, SW-07 y el envio de logs y metricas.

.DESCRIPTION
  Requiere las imagenes locales (docker compose -p dsy1107-split --profile web build) y la imagen de produccion del
  frontend (dsy1107-frontend:prod), services/.env con DB_PASSWORD, Node, y los puertos 8080, 8081, 8095, 9090 y 3100
  libres. Usa tokens de DESARROLLO (no Entra ID). Al terminar borra el stack y, si lo creo, sale del Swarm.
  Salida en infra/evidencias/stack-local.txt. Codigo 1 si algo falla.
#>
$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
$utf8 = New-Object System.Text.UTF8Encoding $false
[Console]::OutputEncoding = $utf8
$raiz = Resolve-Path (Join-Path $PSScriptRoot '..\..')
Set-Location $raiz

$script:lineas = New-Object System.Collections.Generic.List[string]
$script:fallas = 0
function Log([string]$t) { Write-Host $t; $script:lineas.Add($t) }
function Titulo([string]$t) { Log ''; Log ('=' * 90); Log $t; Log ('=' * 90) }
function Exigir([bool]$ok, [string]$m) { if ($ok) { Log "  OK    $m" } else { Log "  FALLA $m"; $script:fallas++ } }

$creado = $false
if ((docker info --format '{{.Swarm.LocalNodeState}}') -ne 'active') { docker swarm init | Out-Null; $creado = $true }
$idp = $null
try {
    foreach ($s in 'bff', 'crud', 'ms-validador', 'ms-negocio') { docker tag "dsy1107-${s}:local" "dsy1107/${s}:local" }
    docker tag dsy1107-frontend:prod dsy1107/frontend:local
    $clave = (Get-Content services\.env | Where-Object { $_ -like 'DB_PASSWORD=*' }) -replace '^DB_PASSWORD=', ''
    $tmp = New-TemporaryFile
    [IO.File]::WriteAllText($tmp.FullName, $clave, $utf8)
    docker secret create db_password_local $tmp.FullName | Out-Null
    Remove-Item $tmp.FullName

    $env:ENTRA_API_CLIENT_ID = '11111111-1111-1111-1111-111111111111'
    $idp = Start-Process node -ArgumentList 'services/scripts/idp-dev.mjs' -PassThru -WindowStyle Hidden
    Start-Sleep -Seconds 2

    $env:REGISTRO = 'dsy1107'; $env:TAG = 'local'; $env:API_BASE = 'http://localhost:8081'
    $env:ENTRA_TENANT_ID = '00000000-0000-0000-0000-000000000001'
    $env:ENTRA_SPA_CLIENT_ID = '22222222-2222-2222-2222-222222222222'
    $env:KAFKA_BOOTSTRAP = 'kafka-1:9092,kafka-2:9092'; $env:DB_HOST = 'postgres'; $env:DB_SECRET = 'db_password_local'
    $env:LOKI_URL = 'http://loki:3100/loki/api/v1/push'; $env:PROMETHEUS_URL = 'http://prometheus:9090/api/v1/write'
    $env:ROL_TAREAS = 'manager'

    Titulo 'docker stack deploy (stack.yml + complemento local)'
    Log "  fecha: $((Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ'))  commit: $(git describe --always --dirty --abbrev=7)"
    docker stack deploy --resolve-image never --detach=true -c stack.yml -c infra/local/stack.local.yml examen 2>&1 | ForEach-Object { Log "  $_" }
    Exigir ($LASTEXITCODE -eq 0) 'stack.yml es valido y se despliega'

    $propios = 'front', 'bff', 'crud', 'ms-validador', 'ms-negocio', 'alloy-logs', 'alloy-metrics'
    $limite = (Get-Date).AddMinutes(8)
    do {
        Start-Sleep -Seconds 10
        $estado = docker stack services examen --format '{{.Name}} {{.Replicas}}'
        $listos = @($propios | Where-Object { $n = "examen_$_"; $estado | Where-Object { $_ -match "^$n (\d+)/\1\b" } })
    } while ($listos.Count -lt $propios.Count -and (Get-Date) -lt $limite)
    Titulo 'SW-03 · servicios y replicas'
    docker stack services examen --format '{{.Name}}  {{.Mode}}  {{.Replicas}}  {{.Image}}' | ForEach-Object { Log "  $_" }
    Exigir ($listos.Count -eq $propios.Count) "los $($propios.Count) servicios de la aplicacion llegan a N/N (healthcheck incluido)"

    Titulo 'SW-03 · politicas por servicio'
    foreach ($s in 'front', 'bff', 'crud', 'ms-validador', 'ms-negocio') {
        $spec = (docker service inspect "examen_$s" | ConvertFrom-Json)[0].Spec
        $r = $spec.TaskTemplate.Resources
        $hc = [bool]$spec.TaskTemplate.ContainerSpec.Healthcheck.Test
        Log ('  {0,-13} update={1,-11} rollback={2,-11} mem={3}/{4} MB healthcheck={5}' -f $s, $spec.UpdateConfig.Order,
            $spec.RollbackConfig.Order, ($r.Reservations.MemoryBytes / 1MB), ($r.Limits.MemoryBytes / 1MB), $hc)
        Exigir ($hc -and $r.Limits.MemoryBytes -gt 0 -and $r.Reservations.MemoryBytes -gt 0) "${s}: healthcheck, limites y reservas"
    }

    Titulo 'SW-04 · puertos publicados'
    $publican = @()
    foreach ($s in $propios) {
        $spec = (docker service inspect "examen_$s" | ConvertFrom-Json)[0].Spec
        $p = @($spec.EndpointSpec.Ports | Where-Object { $_ } | ForEach-Object { "$($_.PublishedPort)->$($_.TargetPort) ($($_.PublishMode))" })
        Log "  $s : $(if ($p.Count) { $p -join ', ' } else { 'ninguno' })"
        if ($p.Count) { $publican += $s }
    }
    Exigir (($publican -join ',') -eq 'front,bff') 'solo front (8080) y bff (8081) publican puertos'
    Exigir ((Invoke-WebRequest http://localhost:8080/health -UseBasicParsing).StatusCode -eq 200) 'front responde en 8080'
    Exigir ((Invoke-WebRequest http://localhost:8081/.well-known/oauth-protected-resource -UseBasicParsing).StatusCode -eq 200) 'ruta de salud del ALB interno (8081) responde 200'

    Titulo 'Compra a traves del stack: token de desarrollo -> bff -> crud -> Kafka -> procesadores -> PostgreSQL'
    $tok = (Invoke-RestMethod http://127.0.0.1:8095/token -Method Post -Body '{"usuario":"a"}' -ContentType 'application/json').accessToken
    $h = @{ Authorization = "Bearer $tok"; 'Idempotency-Key' = "swarm-$([guid]::NewGuid().ToString('N'))" }
    $orden = Invoke-RestMethod http://localhost:8081/bff/checkout -Method Post -Headers $h -ContentType 'application/json' -Body '{"tiendaId":"paris-online","medioPago":"efectivo","items":[{"productoId":1,"cantidad":2}]}'
    Log "  checkout -> $($orden.estado) orden=$($orden.ordenId)"
    $inicio = Get-Date
    do { Start-Sleep 2; $o = Invoke-RestMethod "http://localhost:8081/bff/ordenes/$($orden.ordenId)" -Headers $h } while ($o.estado -eq 'PENDING' -and ((Get-Date) - $inicio).TotalSeconds -lt 60)
    Log "  seguimiento -> $($o.estado) tras $([int]((Get-Date) - $inicio).TotalSeconds) s"
    Exigir ($o.estado -eq 'PROCESSED') 'la venta llega a PROCESSED dentro de Swarm'

    Titulo 'Actualizacion sin corte del frontend (start-first)'
    $job = Start-Job { $mal = 0; $n = 0; $fin = (Get-Date).AddSeconds(75); while ((Get-Date) -lt $fin) { try { Invoke-WebRequest http://localhost:8080/health -UseBasicParsing -TimeoutSec 5 | Out-Null } catch { $mal++ }; $n++; Start-Sleep -Milliseconds 250 }; "$n $mal" }
    Start-Sleep 3
    docker service update --force --detach=false examen_front 2>&1 | Out-Null
    $r = (Receive-Job $job -Wait) -split ' '
    Log "  peticiones durante la actualizacion: $($r[0]), fallidas: $($r[1])"
    Exigir ([int]$r[1] -eq 0) 'ninguna peticion falla mientras se reemplazan las tareas'

    Titulo 'SW-07 · reemplazar las tareas de ms-negocio: restaura estado y el lag vuelve a 0'
    docker service update --force --detach=false examen_ms-negocio 2>&1 | Out-Null
    Start-Sleep 30
    # Logs de cada contenedor: "docker service logs" puede quedarse colgado en Docker Desktop.
    $logs = docker ps -qf 'label=com.docker.swarm.service.name=examen_ms-negocio' | ForEach-Object { docker logs $_ 2>&1 }
    $rest =@($logs | Select-String 'restauracion terminada')
    $conDatos = @($rest | Where-Object { $_.Line -match 'registros=[1-9]' })
    Log "  lineas 'restauracion terminada': $($rest.Count) (con registros restaurados: $($conDatos.Count))"
    $conDatos | Select-Object -First 4 | ForEach-Object { Log "    $(($_.Line -replace '^.*?\|\s*', '') -replace '^\[[^\]]+\] ', '')" }
    Exigir ($conDatos.Count -ge 1) 'las tareas nuevas restauran registros desde el changelog'
    $k = docker ps -qf 'label=com.docker.swarm.service.name=examen_kafka-1'
    $lag = docker exec $k kafka-consumer-groups --bootstrap-server kafka-1:9092 --describe --group ms-negocio 2>$null
    $pend = 0; foreach ($l in $lag) { $c = $l -split '\s+'; if ($c[0] -eq 'ms-negocio' -and $c[5] -match '^\d+$') { $pend += [int]$c[5] } }
    Log "  lag total del grupo ms-negocio: $pend"
    Exigir ($pend -eq 0) 'lag 0 despues del reemplazo'
    Titulo 'Kafka: replicacion de los topicos internos (INF-05)'
    docker exec $k kafka-topics --bootstrap-server kafka-1:9092 --describe 2>$null | Select-String 'TopicId.*' | Select-String '__consumer_offsets|__transaction_state' |
        ForEach-Object { Log "  $(($_.Line -replace 'TopicId: \S+\s+', '') -replace '\s+', ' ' -replace 'Configs:.*$', '')" }

    Titulo 'Logs y metricas por Alloy'
    $up = Invoke-RestMethod 'http://localhost:9090/api/v1/query?query=count%20by%20(job)%20(up%20%3D%3D%201)'
    $up.data.result | ForEach-Object { Log "  up job=$($_.metric.job): $($_.value[1]) replica(s)" }
    $apps = @($up.data.result | Where-Object { $_.metric.job -in 'crud', 'bff', 'ms-validador', 'ms-negocio' })
    Exigir ($apps.Count -eq 4) 'Prometheus recibe los 4 jobs de la aplicacion por remote_write'
    $lk = Invoke-RestMethod 'http://localhost:3100/loki/api/v1/label/service/values'
    Log "  Loki, etiqueta service: $($lk.data -join ', ')"
    Exigir (@($lk.data | Where-Object { $_ -in 'examen_crud', 'examen_bff', 'examen_ms-negocio', 'examen_ms-validador' }).Count -eq 4) 'Loki recibe los logs de los 4 servicios'
}
finally {
    Titulo "Resultado: $(if ($script:fallas -eq 0) { 'TODO OK' } else { "$($script:fallas) FALLA(S)" })"
    [IO.File]::WriteAllLines((Join-Path $raiz 'infra\evidencias\stack-local.txt'), $script:lineas, $utf8)
    if ($script:fallas -gt 0) {
        docker stack ps examen --no-trunc --format '{{.Name}} {{.CurrentState}} {{.Error}}' | Where-Object { $_ -notmatch 'Running|Complete' } | Select-Object -First 15
    }
    if ($idp) { Stop-Process -Id $idp.Id -Force }
    if (-not $env:CONSERVAR_STACK) {
        docker stack rm examen | Out-Null
        do { Start-Sleep 3 } while (docker ps -q --filter 'label=com.docker.stack.namespace=examen')
        Start-Sleep 5
        docker secret rm db_password_local | Out-Null
        if ($creado) { docker swarm leave --force | Out-Null }
    }
}
exit ([int]($script:fallas -gt 0))
