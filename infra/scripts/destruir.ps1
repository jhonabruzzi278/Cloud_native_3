<#
.SYNOPSIS
  Destruye toda la infraestructura (Terraform pide escribir "yes") y borra los tres parámetros que Terraform no
  gestiona: los escriben el manager y desplegar.ps1, y en un apply posterior quedarían apuntando a lo que ya no existe.
  Se pierde la base de datos, con todas las ventas.
#>
. (Join-Path $PSScriptRoot 'comun.ps1')
$s = Leer-Salidas
$env:AWS_REGION = $s['aws_region']
$proyecto = $s['project_tag']

$ErrorActionPreference = 'Continue'
& terraform "-chdir=$InfraDir" destroy
if ($LASTEXITCODE -ne 0) {
    # Caso visto el 13-12-2026: el grupo de autoscaling queda esperando el drenaje del último worker.
    Write-Host 'El destroy no terminó. Se liberan las esperas del autoscaling y se reintenta.' -ForegroundColor Yellow
    $esperando = & aws autoscaling describe-auto-scaling-groups --auto-scaling-group-names $s['worker_asg_name'] --query "AutoScalingGroups[0].Instances[?LifecycleState=='Terminating:Wait'].InstanceId" --output text
    foreach ($id in ("$esperando" -split '\s+' | Where-Object { $_ -like 'i-*' })) {
        & aws autoscaling complete-lifecycle-action --lifecycle-hook-name "$proyecto-worker-drain" --auto-scaling-group-name $s['worker_asg_name'] --instance-id $id --lifecycle-action-result CONTINUE
    }
    & terraform "-chdir=$InfraDir" destroy
    if ($LASTEXITCODE -ne 0) { throw 'terraform destroy no terminó: revise el mensaje y vuelva a ejecutar.' }
}
foreach ($nombre in 'manager-private-ip', 'worker-token', 'imagenes') {
    & aws ssm delete-parameter --name "/$proyecto/$nombre"
}
Write-Host 'Infraestructura destruida.'
