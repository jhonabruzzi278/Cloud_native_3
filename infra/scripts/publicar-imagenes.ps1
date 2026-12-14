<#
.SYNOPSIS
  Construye las 5 imágenes (pruebas incluidas) y las sube a ECR con la etiqueta = hash del commit (SW-02).
.EXAMPLE
  $env:AWS_PROFILE = 'mi-perfil'; .\infra\scripts\publicar-imagenes.ps1
#>
param([string]$SalidasJson)
. (Join-Path $PSScriptRoot 'comun.ps1')
$s = Leer-Salidas $SalidasJson
$env:AWS_REGION = $s['aws_region']

$contextos = 'frontend', 'bff', 'crud', 'ms-validador', 'ms-negocio' | ForEach-Object { "services/$_" }
if (& git -C $RaizDir status --porcelain -- $contextos) { throw 'Hay cambios sin commit en el código de algún servicio: la etiqueta no identificaría la imagen.' }
$tag = (& git -C $RaizDir rev-parse --short=12 HEAD).Trim()
$registro = $s['ecr_registro']          # <cuenta>.dkr.ecr.<region>.amazonaws.com/<proyecto>
$servidor = $registro.Split('/')[0]

# Por cmd: la tubería de PowerShell 5.1 altera la clave y ECR responde 400.
cmd /c "aws ecr get-login-password | docker login --username AWS --password-stdin $servidor"
if ($LASTEXITCODE -ne 0) { throw 'No se pudo iniciar sesión en ECR.' }

# docker escribe su progreso en stderr; con 'Stop', PowerShell 5.1 lo toma como error si la salida está redirigida.
# Los fallos reales se detectan con $LASTEXITCODE.
$ErrorActionPreference = 'Continue'
foreach ($nombre in 'frontend', 'bff', 'crud', 'ms-validador', 'ms-negocio') {
    $ya = & aws ecr list-images --repository-name "$($s['project_tag'])/$nombre" --query "length(imageIds[?imageTag=='$tag'])" --output text
    if ($ya -eq '1') { Write-Host "$nombre`:$tag ya está en ECR (etiquetas inmutables)"; continue }
    # El frontend de producción va SIN el modo de desarrollo (VITE_DEV_AUTH=false es el valor por defecto).
    docker build --platform linux/amd64 -t "$registro/$($nombre):$tag" (Join-Path $RaizDir "services\$nombre")
    if ($LASTEXITCODE -ne 0) { throw "Falló la construcción de $nombre." }
    docker push -q "$registro/$($nombre):$tag"
    if ($LASTEXITCODE -ne 0) { throw "Falló la subida de $nombre." }
}
Write-Host "Imágenes publicadas con etiqueta $tag"
