<#
.SYNOPSIS
  Panel en vivo para la demostración: autoscaling, CPU, nodos de Swarm, réplicas por servidor y disponibilidad.
  Se cierra con Ctrl+C. Solo lee: no cambia nada.
#>
param([string]$SalidasJson, [int]$Cada = 5)
. (Join-Path $PSScriptRoot 'comun.ps1')
$s = Leer-Salidas $SalidasJson
$env:AWS_REGION = $s['aws_region']
$asg = $s['worker_asg_name']; $manager = $s['manager_instance_id']; $front = $s['frontend_url']

# Sondeo aparte, una vez por segundo, para no perder una caída corta mientras el panel consulta AWS.
$registro = Join-Path ([IO.Path]::GetTempPath()) "panel-sondeo-$PID.txt"
$sondeo = Start-Job -ScriptBlock {
    param($url, $archivo)
    Add-Type -AssemblyName System.Net.Http
    $http = New-Object System.Net.Http.HttpClient
    $http.Timeout = [TimeSpan]::FromSeconds(3)
    $ok = 0; $mal = 0; $ultimo = 'ninguno'
    while ($true) {
        try {
            $codigo = [int]$http.GetAsync("$url/health").Result.StatusCode
            if ($codigo -eq 200) { $ok++ } else { $mal++; $ultimo = "$(Get-Date -Format HH:mm:ss) HTTP $codigo" }
        }
        catch { $mal++; $ultimo = "$(Get-Date -Format HH:mm:ss) sin respuesta" }
        Set-Content -Path $archivo -Value "$ok|$mal|$ultimo"
        Start-Sleep -Seconds 1
    }
} -ArgumentList $front, $registro

function Ver-Manager([string]$comando) {
    $parametros = New-TemporaryFile
    [IO.File]::WriteAllText($parametros.FullName, (@{ commands = @($comando) } | ConvertTo-Json -Compress), $utf8)
    $envio = Invoke-Aws ssm send-command --instance-ids $manager --document-name AWS-RunShellScript --parameters "file://$($parametros.FullName)"
    Remove-Item $parametros.FullName
    for ($i = 0; $i -lt 20; $i++) {
        Start-Sleep -Seconds 1
        $r = Invoke-Aws ssm list-command-invocations --command-id $envio.Command.CommandId --details
        $inv = $r.CommandInvocations | Select-Object -First 1
        if ($inv -and $inv.Status -notin 'Pending', 'InProgress', 'Delayed') { return $inv.CommandPlugins[0].Output }
    }
    return 'sin respuesta del manager'
}

$remoto = @'
echo "BFF=$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8081/bff/catalogo)"
docker node ls --format '{{.Hostname}}|{{.Status}}|{{.Availability}}' | sed 's/^/NODO|/'
docker stack ps examen --filter desired-state=running --format '{{.Node}}|{{.Name}}|{{.CurrentState}}' | sed 's/^/TAREA|/'
'@ -replace "`r`n", "`n"

$inicio = Get-Date
try {
    while ($true) {
        try {
            $grupo = (Invoke-Aws autoscaling describe-auto-scaling-groups --auto-scaling-group-names $asg).AutoScalingGroups[0]
            $actividades = (Invoke-Aws autoscaling describe-scaling-activities --auto-scaling-group-name $asg --max-items 3).Activities
            $cpu = @{}
            $hasta = (Get-Date).ToUniversalTime()
            foreach ($i in $grupo.Instances) {
                $d = (Invoke-Aws cloudwatch get-metric-statistics --namespace AWS/EC2 --metric-name CPUUtilization --dimensions "Name=InstanceId,Value=$($i.InstanceId)" --start-time $hasta.AddMinutes(-11).ToString('yyyy-MM-ddTHH:mm:ssZ') --end-time $hasta.ToString('yyyy-MM-ddTHH:mm:ssZ') --period 60 --statistics Average).Datapoints
                $punto = $d | Sort-Object { [datetime]$_.Timestamp } | Select-Object -Last 1
                if ($punto) { $cpu[$i.InstanceId] = [math]::Round($punto.Average) }
            }
            $swarm = (Ver-Manager $remoto) -split "`n" | ForEach-Object { $_.Trim() } | Where-Object { $_ }
            $partes = if (Test-Path $registro) { (Get-Content $registro -Raw).Trim() -split '\|' } else { 0, 0, 'ninguno' }

            Clear-Host
            Write-Host "PANEL EN VIVO  $(Get-Date -Format HH:mm:ss)  (lleva $([int]((Get-Date) - $inicio).TotalMinutes) min)" -ForegroundColor Cyan
            Write-Host ''
            $color = if ([int]$partes[1] -eq 0) { 'Green' } else { 'Yellow' }
            Write-Host "APP (frontend)   respuestas OK: $($partes[0])   fallidas: $($partes[1])   último fallo: $($partes[2])" -ForegroundColor $color
            $bff = ($swarm | Where-Object { $_ -like 'BFF=*' }) -replace 'BFF=', ''
            $color = if ($bff -eq '401') { 'Green' } else { 'Red' }
            Write-Host "APP (BFF)        HTTP $bff  (401 = responde y exige token)" -ForegroundColor $color
            Write-Host ''
            Write-Host "AUTOSCALING      deseados: $($grupo.DesiredCapacity)   mínimo $($grupo.MinSize), máximo $($grupo.MaxSize)" -ForegroundColor Cyan
            foreach ($i in $grupo.Instances) {
                $uso = if ($cpu.ContainsKey($i.InstanceId)) { "$($cpu[$i.InstanceId]) %" } else { 'sin dato' }
                $color = if ($cpu[$i.InstanceId] -ge 50) { 'Red' } elseif ($i.LifecycleState -ne 'InService') { 'Yellow' } else { 'Green' }
                Write-Host ("  {0}  {1,-20} {2,-10} CPU {3}" -f $i.InstanceId, $i.LifecycleState, $i.HealthStatus, $uso) -ForegroundColor $color
            }
            Write-Host ''
            Write-Host 'SERVIDORES DEL SWARM' -ForegroundColor Cyan
            foreach ($linea in ($swarm | Where-Object { $_ -like 'NODO|*' })) {
                $n = $linea -split '\|'
                $tareas = @($swarm | Where-Object { $_ -like "TAREA|$($n[1])|*" })
                $listas = @($tareas | Where-Object { $_ -like '*|Running*' })
                $color = if ($n[2] -ne 'Ready') { 'Red' } elseif ($n[3] -eq 'Drain') { 'DarkGray' } else { 'Green' }
                Write-Host ("  {0,-22} {1,-6} {2,-7} contenedores activos: {3}" -f $n[1], $n[2], $n[3], $listas.Count) -ForegroundColor $color
                if ($tareas.Count) {
                    $nombres = ($tareas | ForEach-Object { (($_ -split '\|')[2]) -replace '^examen_', '' -replace '\.[a-z0-9]{20,}$', '' }) | Sort-Object
                    Write-Host "      $($nombres -join '  ')"
                }
            }
            Write-Host ''
            Write-Host 'ÚLTIMOS MOVIMIENTOS DEL AUTOSCALING' -ForegroundColor Cyan
            foreach ($a in $actividades) {
                Write-Host "  $(([datetime]$a.StartTime).ToLocalTime().ToString('HH:mm:ss'))  $($a.StatusCode)  $($a.Description)"
            }
        }
        catch { Write-Host "No se pudo consultar AWS: $($_.Exception.Message)" -ForegroundColor Red }
        Start-Sleep -Seconds $Cada
    }
}
finally {
    Stop-Job $sondeo; Remove-Job $sondeo
    if (Test-Path $registro) { Remove-Item $registro }
}
