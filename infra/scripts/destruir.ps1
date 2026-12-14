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
if ($LASTEXITCODE -ne 0) { throw 'terraform destroy no terminó: revise el mensaje y vuelva a ejecutar.' }
foreach ($nombre in 'manager-private-ip', 'worker-token', 'imagenes') {
    & aws ssm delete-parameter --name "/$proyecto/$nombre"
}
Write-Host 'Infraestructura destruida.'
