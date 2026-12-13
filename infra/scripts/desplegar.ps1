<#
.SYNOPSIS
  Despliega stack.yml en el manager por SSM (sin SSH). La clave de la BD va de Secrets Manager a un secreto de
  Docker DENTRO del manager: nunca pasa por este equipo.
.PARAMETER SoloMostrar
  Muestra el script que se ejecutaría en el manager, sin enviarlo.
#>
param([string]$SalidasJson, [string]$Tag, [switch]$SoloMostrar)
. (Join-Path $PSScriptRoot 'comun.ps1')
$s = Leer-Salidas $SalidasJson
if (-not $Tag) { $Tag = (& git -C $RaizDir rev-parse --short=12 HEAD).Trim() }

$region = $s['aws_region']; $proyecto = $s['project_tag']; $registro = $s['ecr_registro']
$entra = $s['entra']

function B64([string]$ruta) {
    $texto = [IO.File]::ReadAllText((Join-Path $RaizDir $ruta), $utf8) -replace "`r`n", "`n"
    [Convert]::ToBase64String($utf8.GetBytes($texto))
}
$archivos = ''
foreach ($ruta in 'stack.yml', 'infra/alloy/logs.alloy', 'infra/alloy/metrics.alloy') {
    $archivos += "echo '$(B64 $ruta)' | base64 -d > '$ruta'`n"
}
$variables = [ordered]@{
    REGISTRO = $registro; TAG = $Tag; CONFIG_VERSION = $Tag
    API_BASE = $s['api_url']
    ENTRA_TENANT_ID = $entra.tenant_id; ENTRA_API_CLIENT_ID = $entra.api_client_id; ENTRA_SPA_CLIENT_ID = $entra.spa_client_id
    KAFKA_BOOTSTRAP = $s['kafka_bootstrap']; DB_HOST = $s['rds_endpoint']
    LOKI_URL = "http://$($s['monitoreo_ip']):3100/loki/api/v1/push"
    PROMETHEUS_URL = "http://$($s['monitoreo_ip']):9090/api/v1/write"
}
$exportar = ($variables.GetEnumerator() | ForEach-Object { "export $($_.Key)='$($_.Value)'" }) -join "`n"
$secreto = $s['rds_secret_arn']

$remoto = @"
set -eu
mkdir -p /opt/examen/infra/alloy
cd /opt/examen
$archivos
aws ecr get-login-password --region $region | docker login --username AWS --password-stdin $($registro.Split('/')[0])
VERSION=`$(aws secretsmanager get-secret-value --region $region --secret-id '$secreto' --query VersionId --output text | cut -c1-8)
export DB_SECRET="db_password_`$VERSION"
docker secret inspect "`$DB_SECRET" >/dev/null 2>&1 ||
  aws secretsmanager get-secret-value --region $region --secret-id '$secreto' --query SecretString --output text |
  python3 -c 'import json,sys; sys.stdout.write(json.load(sys.stdin)["password"])' | docker secret create "`$DB_SECRET" - >/dev/null
$exportar
docker stack deploy --with-registry-auth --detach=true -c stack.yml $proyecto
# Los workers nuevos descargan estas imágenes antes de entrar en servicio.
aws ssm put-parameter --region $region --name /$proyecto/imagenes --type String --overwrite \
  --value "`$(docker stack services $proyecto --format '{{.Image}}' | grep '\.dkr\.ecr\.' | sort -u | tr '\n' ' ')" >/dev/null
docker stack services $proyecto
"@ -replace "`r`n", "`n"

if ($SoloMostrar) { $remoto; return }

$env:AWS_REGION = $region
$parametros = New-TemporaryFile
[IO.File]::WriteAllText($parametros.FullName, (@{ commands = @($remoto) } | ConvertTo-Json -Compress), $utf8)
$envio = Invoke-Aws ssm send-command --instance-ids $s['manager_instance_id'] --document-name AWS-RunShellScript --parameters "file://$($parametros.FullName)"
Remove-Item $parametros.FullName
$id = $envio.Command.CommandId
do {
    Start-Sleep -Seconds 5
    $r = Invoke-Aws ssm list-command-invocations --command-id $id --details
    $inv = $r.CommandInvocations | Select-Object -First 1
} while (-not $inv -or $inv.Status -in 'Pending', 'InProgress', 'Delayed')
Write-Host $inv.CommandPlugins[0].Output
if ($inv.Status -ne 'Success') { throw "El despliegue terminó en $($inv.Status)." }
Write-Host "Desplegado $proyecto`:$Tag · frontend $($s['frontend_url']) · API $($s['api_url'])"
