<#
.SYNOPSIS
  INF-01: clasifica cada subred por SU TABLA DE RUTAS y falla si una capa no cumple. Salida en evidencias/red.txt.
#>
param([string]$SalidasJson)
. (Join-Path $PSScriptRoot 'comun.ps1')
$s = Leer-Salidas $SalidasJson
$env:AWS_REGION = $s['aws_region']
$vpc = $s['vpc_id']
$subredes = (Invoke-Aws ec2 describe-subnets --filters "Name=vpc-id,Values=$vpc").Subnets
$tablas = (Invoke-Aws ec2 describe-route-tables --filters "Name=vpc-id,Values=$vpc").RouteTables

$lineas = @("# Rutas por subred · VPC $vpc · $((Get-Date).ToUniversalTime().ToString('u'))", '')
$fallas = 0
foreach ($sub in ($subredes | Sort-Object CidrBlock)) {
    $capa = ($sub.Tags | Where-Object Key -eq 'Tier').Value
    $tabla = $tablas | Where-Object { $_.Associations.SubnetId -contains $sub.SubnetId } | Select-Object -First 1
    $defecto = @($tabla.Routes | Where-Object DestinationCidrBlock -eq '0.0.0.0/0')
    $destino = if (-not $defecto) { 'sin ruta por defecto' } else { "$($defecto[0].GatewayId)$($defecto[0].NatGatewayId)" }
    $ok = switch ($capa) {
        'publica' { $destino -like 'igw-*' }
        'app' { $destino -like 'nat-*' }
        'datos' { -not $defecto }
        default { $false }
    }
    if (-not $ok) { $fallas++ }
    $lineas += '{0,-5} {1,-8} {2,-16} {3,-12} {4} {5} 0.0.0.0/0 -> {6}' -f $(if ($ok) { 'OK' } else { 'FALLA' }), $capa, $sub.CidrBlock,
        $sub.AvailabilityZone, $sub.SubnetId, $tabla.RouteTableId, $destino
}
foreach ($capa in 'publica', 'app', 'datos') {
    $az = @($subredes | Where-Object { ($_.Tags | Where-Object Key -eq 'Tier').Value -eq $capa } | ForEach-Object AvailabilityZone | Sort-Object -Unique)
    if ($az.Count -lt 2) { $fallas++; $lineas += "FALLA la capa $capa no está en dos AZ" }
}
$lineas += '', "Resultado: $(if ($fallas) { "$fallas FALLA(S)" } else { 'TODO OK' })"
$lineas | ForEach-Object { Write-Host $_ }
[IO.File]::WriteAllLines((Join-Path $InfraDir 'evidencias\red.txt'), [string[]]$lineas, $utf8)
exit ([int]($fallas -gt 0))
