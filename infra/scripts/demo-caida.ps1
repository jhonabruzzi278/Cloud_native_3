<#
.SYNOPSIS
  Pasos de la demostración "un servidor se satura, entra otro y el primero se cae". Verlo con panel-en-vivo.ps1.
  1. saturar  CPU al 100 % en el worker más antiguo; la alarma hace que el autoscaling cree otro (unos 5 min).
  2. repartir Cuando el nuevo aparece Ready: mueve una réplica de cada servicio hacia él.
  3. tumbar   Apaga de golpe el worker saturado; Swarm pasa sus contenedores al otro y el ASG repone la máquina.
  calmar      Detiene la carga (si se quiere volver atrás sin tumbar nada).
#>
param(
    [Parameter(Mandatory)][ValidateSet('saturar', 'repartir', 'tumbar', 'calmar')][string]$Paso,
    [int]$Minutos = 15,
    [string]$SalidasJson
)
. (Join-Path $PSScriptRoot 'comun.ps1')
$s = Leer-Salidas $SalidasJson
$env:AWS_REGION = $s['aws_region']
$asg = $s['worker_asg_name']; $manager = $s['manager_instance_id']

function Ejecutar-En([string]$instancia, [string]$comando) {
    $parametros = New-TemporaryFile
    [IO.File]::WriteAllText($parametros.FullName, (@{ commands = @($comando) } | ConvertTo-Json -Compress), $utf8)
    $envio = Invoke-Aws ssm send-command --instance-ids $instancia --document-name AWS-RunShellScript --parameters "file://$($parametros.FullName)"
    Remove-Item $parametros.FullName
    do {
        Start-Sleep -Seconds 3
        $r = Invoke-Aws ssm list-command-invocations --command-id $envio.Command.CommandId --details
        $inv = $r.CommandInvocations | Select-Object -First 1
    } while (-not $inv -or $inv.Status -in 'Pending', 'InProgress', 'Delayed')
    Write-Host $inv.CommandPlugins[0].Output
    if ($inv.Status -ne 'Success') { throw "El comando en $instancia terminó en $($inv.Status)." }
}

# Workers en servicio, del más antiguo al más nuevo.
function Ver-Workers {
    $grupo = (Invoke-Aws autoscaling describe-auto-scaling-groups --auto-scaling-group-names $asg).AutoScalingGroups[0]
    $ids = @($grupo.Instances | Where-Object { $_.LifecycleState -eq 'InService' } | ForEach-Object { $_.InstanceId })
    if (-not $ids) { throw 'No hay workers en servicio.' }
    $d = Invoke-Aws ec2 describe-instances --instance-ids @ids
    @($d.Reservations | ForEach-Object { $_.Instances } | Sort-Object { [datetime]$_.LaunchTime } | ForEach-Object { $_.InstanceId })
}

switch ($Paso) {
    'saturar' {
        $victima = @(Ver-Workers)[0]
        Write-Host "Saturando $victima durante $Minutos minutos." -ForegroundColor Yellow
        Ejecutar-En $victima "systemd-run --unit=carga-demo --property=RuntimeMaxSec=$($Minutos * 60) /bin/sh -c 'for i in `$(seq `$(nproc)); do sha1sum /dev/zero >/dev/null & done; wait'"
    }
    'calmar' {
        foreach ($w in Ver-Workers) { Ejecutar-En $w 'systemctl stop carga-demo 2>/dev/null; echo carga detenida' }
    }
    'repartir' {
        if (@(Ver-Workers).Count -lt 2) { throw 'Todavía hay un solo worker en servicio: espere a que entre el segundo.' }
        Write-Host 'Repartiendo las réplicas entre los dos workers (1 a 3 minutos).' -ForegroundColor Yellow
        # Bajar a 1 y volver a 2: la réplica nueva cae en el worker que no tiene ese servicio. Siempre queda una
        # atendiendo, y es más rápido y predecible que `service update --force`, que puede juntar las dos.
        $remoto = @'
servicios="front bff crud ms-validador ms-negocio"
juntos=""
for s in $servicios; do
  [ "$(docker service ps examen_$s --filter desired-state=running --format '{{.Node}}' | sort -u | wc -l)" -ge 2 ] || juntos="$juntos $s"
done
for s in $juntos; do docker service scale --detach examen_$s=1 >/dev/null; done
sleep 5
for s in $juntos; do docker service scale --detach examen_$s=2 >/dev/null; echo "$s: segunda replica al otro servidor"; done
for i in $(seq 1 40); do
  docker service ls --format '{{.Replicas}}' | awk -F/ '$1!=$2{f=1} END{exit f}' && break
  sleep 5
done
docker service ls --format '{{.Name}} {{.Replicas}}'
docker stack ps examen --filter desired-state=running --format '{{.Node}} {{.Name}}' | sort
'@ -replace "`r`n", "`n"
        Ejecutar-En $manager $remoto
    }
    'tumbar' {
        $workers = @(Ver-Workers)
        if ($workers.Count -lt 2) { throw 'Con un solo worker la app quedaría caída: primero saturar y repartir.' }
        $victima = $workers[0]
        Write-Host "Apagando de golpe $victima." -ForegroundColor Red
        Invoke-Aws ec2 stop-instances --instance-ids $victima --force | Out-Null
        Write-Host "$victima apagado a las $(Get-Date -Format HH:mm:ss). El otro servidor es $($workers[1])."
    }
}
