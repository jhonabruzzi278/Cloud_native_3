<#
.SYNOPSIS
  INF-03, INF-06, GW-05: las reglas de ingreso en AWS deben ser EXACTAMENTE las de la matriz (ni una más).
  Salida en evidencias/security-groups.txt.
#>
param([string]$SalidasJson)
. (Join-Path $PSScriptRoot 'comun.ps1')
$s = Leer-Salidas $SalidasJson
$env:AWS_REGION = $s['aws_region']
$grupos = (Invoke-Aws ec2 describe-security-groups --filters "Name=vpc-id,Values=$($s['vpc_id'])").SecurityGroups
$prefijo = "$($s['project_tag'])-"
$nombres = @{}
foreach ($g in $grupos) { $nombres[$g.GroupId] = $g.GroupName.Replace($prefijo, '').Replace('-', '_') }

$reales = foreach ($g in ($grupos | Where-Object { $_.GroupName -like "$prefijo*" })) {
    foreach ($p in $g.IpPermissions) {
        $puertos = if ($p.FromPort -eq $p.ToPort) { "$($p.FromPort)" } else { "$($p.FromPort)-$($p.ToPort)" }
        $origenes = @($p.UserIdGroupPairs | ForEach-Object { $nombres[$_.GroupId] }) +
            @($p.IpRanges | ForEach-Object { if ($_.CidrIp -eq '0.0.0.0/0') { 'internet' } else { $_.CidrIp } }) +
            @($p.PrefixListIds | ForEach-Object { 'cloudfront' }) + @($p.Ipv6Ranges | ForEach-Object { $_.CidrIpv6 })
        foreach ($o in $origenes) { "$o -> $($nombres[$g.GroupId]) $($p.IpProtocol)/$puertos" }
    }
}
$esperadas = $s['matriz_seguridad'] | ForEach-Object { "$($_.origen) -> $($_.destino) $($_.protocolo)/$($_.puerto)" }

$lineas = @("# Reglas de ingreso · $((Get-Date).ToUniversalTime().ToString('u'))", '') + ($reales | Sort-Object)
$sobran = @($reales | Where-Object { $_ -notin $esperadas })
$faltan = @($esperadas | Where-Object { $_ -notin $reales })
$sobran | ForEach-Object { $lineas += "FALLA regla de más: $_" }
$faltan | ForEach-Object { $lineas += "FALLA regla ausente: $_" }
$lineas += '', "Resultado: $(if ($sobran.Count + $faltan.Count) { 'HAY DIFERENCIAS con la matriz' } else { "TODO OK ($($esperadas.Count) reglas, sin SSH)" })"
$lineas | ForEach-Object { Write-Host $_ }
[IO.File]::WriteAllLines((Join-Path $InfraDir 'evidencias\security-groups.txt'), [string[]]$lineas, $utf8)
exit ([int](($sobran.Count + $faltan.Count) -gt 0))
