<#
.SYNOPSIS
  Abre Grafana, que está en una instancia privada, en http://localhost:3000 por Session Manager. Se corta con Ctrl+C.
  Usuario: admin. La clave está en la instancia: en la sesión de examen-monitoreo, sudo cat /root/grafana-admin
  Requiere el complemento: winget install Amazon.SessionManagerPlugin
#>
. (Join-Path $PSScriptRoot 'comun.ps1')
$s = Leer-Salidas
$env:AWS_REGION = $s['aws_region']

# Recién instalado, el complemento puede no estar aún en el PATH de esta terminal.
$complemento = Join-Path $env:ProgramFiles 'Amazon\SessionManagerPlugin\bin'
if ($env:Path -notlike "*$complemento*") { $env:Path += ";$complemento" }

& aws ssm start-session --target $s['monitoreo_instance_id'] --document-name AWS-StartPortForwardingSession --parameters 'portNumber=3000,localPortNumber=3000'
