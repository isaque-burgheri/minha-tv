# Deixa uma TV igual à de casa: limpeza, launcher, configurações e os apps Fotos na TV, Minhas Fotos e Cantinho Bíblico.
#
# Uso: .\instalar.ps1 -Tv 192.168.1.50              instala tudo
#      .\instalar.ps1 -Tv 192.168.1.50 -Conferir    só compara a TV com este pacote; não muda nada
#      -Lista tv\outra.txt   lista de limpeza de outro modelo (a padrão só serve para a TCL G09)
#      -SemDns               não liga o bloqueio de anúncios por DNS (AdGuard)
param(
    [Parameter(Mandatory = $true)][string]$Tv,
    [switch]$Conferir,
    [string]$Lista = '',
    [switch]$SemDns
)
$ErrorActionPreference = 'Stop'
$OutputEncoding = New-Object System.Text.UTF8Encoding $false
$raiz = $PSScriptRoot
$listaPadrao = Join-Path $raiz 'tv\debloat.txt'
if ($Lista) { $Lista = (Resolve-Path -LiteralPath $Lista).Path } else { $Lista = $listaPadrao }
$py = Join-Path $raiz 'tools\venv\Scripts\python.exe'
$tvPy = Join-Path $raiz 'tools\tv.py'
$env:TV_HOST = $Tv
$launcher = 'com.gathin.tvhome'
$stock = 'com.google.android.apps.tv.launcherx'
$ajudante = "$launcher/.InputKeyService"
$relogio = "$launcher/.ClockDream"
$dns = 'dns.adguard-dns.com'
$fotos = 'br.isaque.fotostv'
$pastaTv = "/sdcard/Android/data/$launcher/files"
$apks = [ordered]@{
    $launcher             = Join-Path $raiz 'apks\launcher-3.4.apk'
    $fotos                = Join-Path $raiz 'apks\fotos-na-tv.apk'
    'br.isaque.minhasfotos' = Join-Path $raiz 'apks\minhas-fotos.apk'
    'br.isaque.cantinho'  = Join-Path $raiz 'apks\cantinho-biblico.apk'
}

if (-not (Test-Path -LiteralPath $py)) {
    Write-Host 'Preparando as ferramentas (só na primeira vez)...'
    if (Get-Command py -ErrorAction SilentlyContinue) { & py -3 -m venv (Join-Path $raiz 'tools\venv') }
    else { & python -m venv (Join-Path $raiz 'tools\venv') }
    if ($LASTEXITCODE -ne 0) { throw 'Instale o Python 3 (python.org) e rode de novo.' }
    & $py -m pip install --quiet -r (Join-Path $raiz 'tools\requirements.txt')
    if ($LASTEXITCODE -ne 0) { throw 'Não deu para baixar as ferramentas; confira a internet e rode de novo.' }
}

function Invoke-TvShell([string]$Comando) {
    $saida = @(& $py -I $tvPy $Comando)
    if ($LASTEXITCODE -ne 0) { throw "A TV não respondeu a: $Comando" }
    $saida | ForEach-Object { "$_".Trim() }
}
function Get-TvSetting([string]$Grupo, [string]$Nome) { "$(Invoke-TvShell "settings get $Grupo $Nome")".Trim() }
function Get-Pacotes([string]$Filtro) {
    @(Invoke-TvShell "pm list packages $Filtro" | Where-Object { $_ -match '^package:' } | ForEach-Object { $_ -replace '^package:', '' })
}
function Get-Config([string]$Texto) {
    $mapa = @{}
    try { $obj = $Texto | ConvertFrom-Json } catch { return $mapa }
    if ($obj) { foreach ($p in $obj.PSObject.Properties) { $mapa[$p.Name] = ConvertTo-Json -Compress -InputObject $p.Value } }
    $mapa
}
# As chaves do pacote que faltam ou diferem na TV.
function Get-ConfigDiferente {
    $quero = Get-Config (Get-Content -LiteralPath (Join-Path $raiz 'tv\tema\config.json') -Raw -Encoding UTF8)
    $tenho = Get-Config ((Invoke-TvShell "cat $pastaTv/config.json 2>/dev/null") -join "`n")
    @($quero.Keys | Where-Object { $tenho[$_] -cne $quero[$_] } | Sort-Object)
}
function Test-ApkIgual([string]$Pacote) {
    $linha = "$(Invoke-TvShell "pm path $Pacote >/dev/null && md5sum `$(pm path $Pacote | cut -d: -f2)")"
    $linha.Split(' ')[0] -eq (Get-FileHash -Algorithm MD5 -LiteralPath $apks[$Pacote]).Hash.ToLower()
}
function Get-Tela { "$(@(Invoke-TvShell 'cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME') | Select-Object -Last 1)" }
function Test-Permissao { "$(Invoke-TvShell "dumpsys package $fotos | grep WRITE_SECURE_SETTINGS:")" -match 'granted=true' }
$pacotes = @(Get-Content -LiteralPath $Lista -Encoding UTF8 | ForEach-Object { ($_ -replace '#.*$', '').Trim() } | Where-Object { $_ })

# Os apps da lista que existem na TV e continuam ligados.
function Get-Ligados {
    $ativos = Get-Pacotes '-e'
    $pacotes | Where-Object { $ativos -ccontains $_ }
}

$aparelho = "$(Invoke-TvShell 'getprop ro.product.device')"
$sdk = "$(Invoke-TvShell 'getprop ro.build.version.sdk')"
Write-Host "TV: $aparelho, Android SDK $sdk"

function Show-Comparacao {
    $script:faltas = 0
    function Say([bool]$Ok, [string]$Nome, [string]$Detalhe) {
        if ($Ok) { Write-Host "  OK         $Nome" }
        else { $script:faltas++; Write-Host "  DIFERENTE  $Nome  $Detalhe" -ForegroundColor Yellow }
    }
    $desligados = Get-Pacotes '-d'
    $ligados = @(Get-Ligados)
    Say ($ligados.Count -eq 0) 'Limpeza' "ainda ligados: $($ligados -join ', ')"
    $sobra = @($desligados | Where-Object { $pacotes -cnotcontains $_ -and $_ -ne $stock })
    if ($sobra.Count) { Write-Host "  (desligados na TV e fora da lista: $($sobra -join ', '))" }
    $tela = Get-Tela
    Say ($tela -like "$launcher/*") 'Tela inicial' $tela
    foreach ($p in $apks.Keys) { Say (Test-ApkIgual $p) "App $p" 'ausente ou em outra versão' }
    Say (Test-Permissao) 'Permissão do Fotos na TV' ''
    $dif = @(Get-ConfigDiferente)
    if ($dif -contains 'dock_apps') {
        Write-Host '  (a barra principal da TV foi arrumada pelo controle ou difere da do pacote)'
        $dif = @($dif | Where-Object { $_ -ne 'dock_apps' })
    }
    Say ($dif.Count -eq 0) 'Configuração do launcher' "chaves: $($dif -join ', ')"
    Say ((Get-TvSetting secure enabled_accessibility_services) -like '*InputKeyService*') 'Botões do controle' ''
    Say ((Get-TvSetting secure screensaver_components) -eq $relogio) 'Protetor de tela' ''
    if (-not $SemDns) {
        Say ((Get-TvSetting global private_dns_mode) -eq 'hostname' -and (Get-TvSetting global private_dns_specifier) -eq $dns) 'DNS AdGuard' ''
    }
    Write-Host "Diferenças: $script:faltas"
}

if ($Conferir) { Show-Comparacao; return }

if ($sdk -notmatch '^\d+$' -or [int]$sdk -lt 26) { throw 'O launcher precisa de Android 8 (SDK 26) ou mais novo. Nada foi mudado.' }
if ($Lista -eq $listaPadrao -and $aparelho -ne 'G09') {
    throw "A lista de limpeza deste pacote é da TCL G09 e esta TV é '$aparelho'. Desligar o app errado pode estragar a TV. Veja 'Outra TV' no README e passe -Lista. Nada foi mudado."
}

Write-Host '1/6 Guardando como a TV está hoje...'
$pastaBackup = Join-Path $raiz 'backup'
New-Item -ItemType Directory -Force $pastaBackup | Out-Null
$arquivo = Join-Path $pastaBackup (($Tv -replace '[^A-Za-z0-9._-]', '_') + '.json')
# Uma TV que já passou por aqui não é o estado original: gravá-la faria o desfazer.ps1 não desfazer nada.
if ((Get-Tela) -like "$launcher/*") { Write-Host 'Esta TV já usa o launcher; não gravei um novo estado original.' }
elseif (-not (Test-Path -LiteralPath $arquivo)) {
    [ordered]@{
        data = (Get-Date -Format s); aparelho = $aparelho; tela = Get-Tela
        pacotes = @(Get-Pacotes ''); desligados = @(Get-Pacotes '-d')
        dnsModo = Get-TvSetting global private_dns_mode; dnsNome = Get-TvSetting global private_dns_specifier
        protetor = Get-TvSetting secure screensaver_components
        config = (Invoke-TvShell "cat $pastaTv/config.json 2>/dev/null") -join "`n"
    } | ConvertTo-Json | Out-File -LiteralPath $arquivo -Encoding utf8
}

Write-Host '2/6 Desligando o que não é usado...'
if (@(Get-Ligados).Count -eq 0) { Write-Host 'Já está feito.' }
else {
    $global:LASTEXITCODE = 0
    & (Join-Path $raiz 'tools\disable.ps1') -TvHost $Tv $Lista
    if ($LASTEXITCODE -ne 0) { throw 'A limpeza não terminou; veja a mensagem acima.' }
}

Write-Host '3/6 Launcher...'
$env:TV_HOST = $Tv
if ((Get-Tela) -like "$launcher/*" -and (Test-ApkIgual $launcher)) { Write-Host 'Já está instalado e é a tela inicial.' }
else {
    $destino = Join-Path $raiz 'launcher\app\build\outputs\apk\release'
    New-Item -ItemType Directory -Force $destino | Out-Null
    Copy-Item -LiteralPath $apks[$launcher] (Join-Path $destino 'app-release.apk') -Force
    $env:SKIP_BUILD = '1'
    Push-Location
    try { & (Join-Path $raiz 'launcher\build-and-install.ps1') -TvHost $Tv -InputKeyService }
    finally { Pop-Location; Remove-Item Env:SKIP_BUILD -ErrorAction SilentlyContinue }
}
if ((Get-Tela) -notlike "$launcher/*") { throw 'O launcher novo não virou a tela inicial; o instalador parou aqui.' }

# Enviar a configuração apaga os papéis de parede da TV, então só vai quando há diferença.
Write-Host '4/6 Configuração do launcher...'
if (@(Get-ConfigDiferente).Count -eq 0) { Write-Host 'Já está igual.' }
else {
    $fotosNaTv = @(Invoke-TvShell "ls $pastaTv/wallpapers 2>/dev/null" | Where-Object { $_ })
    if ($fotosNaTv.Count -gt 0) {
        Write-Warning 'Esta TV já tem fotos de wallpaper, e enviar a configuração as apagaria. Pulei esta etapa; tire as fotos pela TV e rode de novo se quiser aplicá-la.'
    } else {
        $global:LASTEXITCODE = 0
        Push-Location
        try { & (Join-Path $raiz 'tools\theme.ps1') -TvHost $Tv (Join-Path $raiz 'tv\tema') } finally { Pop-Location }
        if ($LASTEXITCODE -ne 0) { throw 'A configuração não foi aplicada; veja a mensagem acima.' }
    }
}

Write-Host '5/6 Apps Fotos na TV, Minhas Fotos e Cantinho Bíblico...'
foreach ($p in @($fotos, 'br.isaque.minhasfotos', 'br.isaque.cantinho')) {
    if (Test-ApkIgual $p) { continue }
    & $py -I $tvPy --push $apks[$p] /data/local/tmp/app.apk
    if ($LASTEXITCODE -ne 0) { throw "Não deu para enviar $p." }
    $r = (Invoke-TvShell 'pm install -r /data/local/tmp/app.apk; rm -f /data/local/tmp/app.apk') -join ' '
    if ($r -notmatch 'Success') { throw "A TV recusou ${p}: $r" }
}
# É a única permissão que deixa o app entregar fotos ao launcher. Ela é ampla: permite mudar ajustes do sistema.
Invoke-TvShell "pm grant $fotos android.permission.WRITE_SECURE_SETTINGS" | Out-Null

Write-Host '6/6 Protetor de tela e DNS...'
Invoke-TvShell "settings put secure screensaver_components $relogio" | Out-Null
if (-not $SemDns) {
    Invoke-TvShell "settings put global private_dns_specifier $dns; settings put global private_dns_mode hostname" | Out-Null
}

Write-Host 'Conferindo:'
Show-Comparacao
Write-Host 'Pronto. Agora instale os apps da lista do README pela Play Store e, no fim, desligue a depuração na TV.'
