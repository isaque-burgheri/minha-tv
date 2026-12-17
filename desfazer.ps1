# Devolve a TV ao que era antes do instalar.ps1: religa os apps e a tela inicial do Google.
# Rode no mesmo computador da instalação, que guardou o estado original.
#
# Uso: .\desfazer.ps1 -Tv 192.168.1.50 [-Lista tv\outra.txt]
param(
    [Parameter(Mandatory = $true)][string]$Tv,
    [string]$Lista = (Join-Path $PSScriptRoot 'tv\debloat.txt')
)
$ErrorActionPreference = 'Stop'
$OutputEncoding = New-Object System.Text.UTF8Encoding $false
$env:TV_HOST = $Tv
$py = Join-Path $PSScriptRoot 'tools\venv\Scripts\python.exe'
$tvPy = Join-Path $PSScriptRoot 'tools\tv.py'
$stock = 'com.google.android.apps.tv.launcherx'
$arquivo = Join-Path $PSScriptRoot ('backup\' + ($Tv -replace '[^A-Za-z0-9._-]', '_') + '.json')
$antes = $null
if (Test-Path -LiteralPath $arquivo) {
    $antes = Get-Content -LiteralPath $arquivo -Raw -Encoding UTF8 | ConvertFrom-Json
    if ("$($antes.tela)" -match '^([A-Za-z0-9_.]+)/' -and $Matches[1] -ne 'com.gathin.tvhome' -and $Matches[1] -ne 'android') { $stock = $Matches[1] }
}

$global:LASTEXITCODE = 0
& (Join-Path $PSScriptRoot 'tools\restore.ps1') -TvHost $Tv $Lista -Stock $stock
if ($LASTEXITCODE -ne 0) { throw 'A restauração não terminou; veja a mensagem acima.' }

function Restore-Setting([string]$Grupo, [string]$Nome, [string]$Valor) {
    if (-not $Valor -or $Valor -eq 'null') { $c = "settings delete $Grupo $Nome" }
    elseif ($Valor -match '^[A-Za-z0-9_./:-]+$') { $c = "settings put $Grupo $Nome $Valor" }
    else { Write-Warning "Valor inesperado para $Nome; deixei como está."; return }
    & $py -I $tvPy $c | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "A TV não aceitou $Nome." }
}
if ($antes) {
    Restore-Setting global private_dns_mode $antes.dnsModo
    Restore-Setting global private_dns_specifier $antes.dnsNome
    Restore-Setting secure screensaver_components $antes.protetor
} else {
    Write-Warning 'Sem backup desta TV neste computador: DNS e protetor de tela ficaram como estão.'
}
Write-Host 'Pronto. O launcher e os apps continuam instalados; desinstale pela TV se quiser.'
