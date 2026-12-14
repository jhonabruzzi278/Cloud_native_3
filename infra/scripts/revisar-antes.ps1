<#
.SYNOPSIS
  Revisa, antes de levantar la infraestructura, lo que suele fallar. Solo lee: no crea ni cambia nada.
#>
$ErrorActionPreference = 'Continue'
$infra = Split-Path $PSScriptRoot -Parent
$raiz = Split-Path $infra -Parent
$script:faltan = 0

function Anotar([bool]$bien, [string]$que, [string]$arreglo) {
    if ($bien) { Write-Host "  OK     $que" -ForegroundColor Green; return }
    $script:faltan++
    Write-Host "  FALTA  $que" -ForegroundColor Red
    Write-Host "         $arreglo" -ForegroundColor Yellow
}

Write-Host 'Programas'
foreach ($p in 'aws', 'terraform', 'git', 'docker') {
    Anotar ([bool](Get-Command $p -ErrorAction SilentlyContinue)) $p "Instalar $p y abrir una terminal nueva."
}
$complemento = Join-Path $env:ProgramFiles 'Amazon\SessionManagerPlugin\bin\session-manager-plugin.exe'
Anotar (Test-Path $complemento) 'complemento de Session Manager' 'winget install Amazon.SessionManagerPlugin'
& docker info *> $null
Anotar ($LASTEXITCODE -eq 0) 'Docker Desktop abierto' 'Abrir Docker Desktop y esperar a que termine de arrancar.'

Write-Host 'Archivos que no están en GitHub'
$tfvars = Join-Path $infra 'terraform.tfvars'
Anotar (Test-Path $tfvars) 'infra/terraform.tfvars' 'Crearlo: docs/COMANDOS.md, sección 2.'
$entorno = Join-Path $raiz 'services\.env'
$completo = (Test-Path $entorno) -and
    @(Select-String -Path $entorno -Pattern '^(DB_PASSWORD|ENTRA_TENANT_ID|ENTRA_API_CLIENT_ID|ENTRA_SPA_CLIENT_ID)=.+').Count -eq 4
Anotar $completo 'services/.env con la clave local y los tres IDs de Entra' 'Completarlo: docs/COMANDOS.md, sección 2.'

Write-Host 'Laboratorio de AWS'
$cuenta = & aws sts get-caller-identity --query Account --output text 2>$null
$conectado = $LASTEXITCODE -eq 0
Anotar $conectado 'credenciales vigentes' 'Start Lab y copiar de nuevo las credenciales: docs/COMANDOS.md, sección 1.'
if ($conectado -and (Test-Path $tfvars)) {
    $rol = Select-String -Path $tfvars -Pattern '^\s*events_role_arn\s*=\s*"arn:aws:iam::(\d{12}):' | Select-Object -First 1
    if ($rol) {
        $anterior = $rol.Matches[0].Groups[1].Value
        Anotar ($anterior -eq $cuenta) 'events_role_arn es de esta cuenta' "En infra/terraform.tfvars cambiar $anterior por $cuenta."
    }
}

Write-Host 'Repositorio y Terraform'
$pendientes = & git -C $raiz status --porcelain -- services
Anotar (-not $pendientes) 'sin cambios sin commit en services/' 'Hacer commit: las imágenes se etiquetan con el último commit.'
$desplegado = @(& terraform "-chdir=$infra" state list 2>$null).Count
if ($desplegado -gt 0) { Write-Host "  AVISO  ya hay $desplegado recursos en Terraform: está desplegado o quedó a medias." -ForegroundColor Yellow }
else { Write-Host '  OK     no hay nada desplegado: se puede hacer terraform apply' -ForegroundColor Green }

Write-Host ''
if ($script:faltan) { Write-Host "Faltan $($script:faltan) cosas." -ForegroundColor Red; exit 1 }
Write-Host 'Todo listo para levantar.' -ForegroundColor Green
