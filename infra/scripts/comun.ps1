# Funciones compartidas. Requieren AWS CLI v2 y, para leer las salidas, Terraform (o -SalidasJson).
$ErrorActionPreference = 'Stop'
$utf8 = New-Object System.Text.UTF8Encoding $false
[Console]::OutputEncoding = $utf8
$InfraDir = Split-Path $PSScriptRoot -Parent
$RaizDir = Split-Path $InfraDir -Parent

function Leer-Salidas([string]$SalidasJson) {
    if ($SalidasJson) { $texto = Get-Content -Raw -Encoding UTF8 $SalidasJson }
    else { $texto = (& terraform "-chdir=$InfraDir" output -json) -join "`n" }
    $json = $texto | ConvertFrom-Json
    $salidas = @{}
    foreach ($p in $json.PSObject.Properties) { $salidas[$p.Name] = $p.Value.value }
    if (-not $salidas['project_tag']) { throw 'No hay salidas de Terraform: ejecute terraform apply primero.' }
    return $salidas
}

function Invoke-Aws {
    # Ejecuta aws CLI y devuelve el JSON como objeto; falla si el comando falla.
    $texto = (& aws @args --output json) -join "`n"
    if ($LASTEXITCODE -ne 0) { throw "aws $($args -join ' ') fallo" }
    if ($texto) { return $texto | ConvertFrom-Json }
}
