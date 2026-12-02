#requires -Version 5.1
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Serial,
    [string]$Adb = 'adb',
    [string]$Payload,
    [string]$Apk,
    [switch]$CheckOnly,
    [switch]$ApplySavedSettings,
    [switch]$EnableOverlay
)
$ErrorActionPreference = 'Stop'
$deviceDir = $PSScriptRoot
if (-not $Apk) { $Apk = Join-Path $deviceDir '../app/build/outputs/apk/debug/app-debug.apk' }

function Invoke-Adb {
    param([string[]]$Arguments)
    $output = @(& $Adb -s $Serial @Arguments 2>&1)
    if ($LASTEXITCODE -ne 0) { throw "adb failed: $($Arguments -join ' ')`n$($output -join "`n")" }
    return ($output -join "`n").Trim()
}

# Validate everything before mutating the device.
if ((Invoke-Adb -Arguments @('get-state')) -ne 'device') { throw 'ADB device is not online' }
$model = Invoke-Adb -Arguments @('shell','getprop','ro.product.device')
if ($model -ne 'rc701') { throw "Unsupported device: $model" }
$firmware = Invoke-Adb -Arguments @('shell','getprop','ro.build.display.id')
Write-Host "Device=$Serial Firmware=$firmware"
if ($CheckOnly) {
    Invoke-Adb -Arguments @('shell','ls','-ld','/mnt/dji_persist/.sup','/mnt/dji_persist/.sup/toybox')
    Invoke-Adb -Arguments @('shell','ls','-ln','/data/local/tmp/rcmd','/data/local/tmp/rout')
    Invoke-Adb -Arguments @('shell','run-as','com.tunnathub.app','cat','shared_prefs/rc_guard.xml')
    Invoke-Adb -Arguments @('shell','settings','get','secure','enabled_accessibility_services')
    return
}
if (-not $Payload -or -not (Test-Path -LiteralPath $Payload -PathType Leaf)) {
    throw 'Supply -Payload with the verified RC701 wlm_evil.json from your reference project'
}
if (-not (Test-Path -LiteralPath $Apk -PathType Leaf)) { throw "APK not found: $Apk" }
foreach ($name in @('dispatch.sh','rloop3','rcguard_radio.sh')) {
    if (-not (Test-Path -LiteralPath (Join-Path $deviceDir $name))) { throw "Missing $name" }
}

$scratch = Join-Path ([IO.Path]::GetTempPath()) ('rcguard-deploy-' + [Guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($scratch) | Out-Null
Write-Host "Local deployment evidence: $scratch"
$originalProperty = Invoke-Adb -Arguments @('shell','getprop','wlm_product.cfg.json')
[IO.File]::WriteAllText((Join-Path $scratch 'original-wlm-property.txt'), $originalProperty)
[IO.File]::WriteAllText((Join-Path $scratch 'device.txt'), "Serial=$Serial`nFirmware=$firmware`n")
$utf8 = New-Object System.Text.UTF8Encoding($false)
function Push-Verified {
    param([string]$Local, [string]$Remote)
    Invoke-Adb -Arguments @('push',$Local,$Remote) | Write-Host
    $expected = (Get-FileHash -LiteralPath $Local -Algorithm SHA256).Hash.ToLowerInvariant()
    $observed = Invoke-Adb -Arguments @('shell','sha256sum',$Remote)
    if (-not $observed.StartsWith($expected)) { throw "Hash mismatch: $Remote" }
    "$Remote $expected" | Add-Content -LiteralPath (Join-Path $scratch 'sha256.txt')
}
Push-Verified -Local $Apk -Remote '/data/local/tmp/tun_nat_hub_deploy.apk'
$installed = Invoke-Adb -Arguments @('shell','pm','install','-r','/data/local/tmp/tun_nat_hub_deploy.apk')
if ($installed -notmatch 'Success') { throw "Install failed: $installed" }
# Stop app workers before taking ownership of its shared command channel.
Invoke-Adb -Arguments @('shell','am','force-stop','com.tunnathub.app') | Write-Host
Push-Verified -Local $Payload -Remote '/data/local/tmp/wlm_evil.json'
foreach ($name in @('dispatch.sh','rloop3','rcguard_radio.sh')) {
    $local = Join-Path $scratch $name
    $content = [IO.File]::ReadAllText((Join-Path $deviceDir $name)).Replace("`r`n", "`n")
    [IO.File]::WriteAllText($local, $content, $utf8)
    Push-Verified -Local $local -Remote "/data/local/tmp/$name"
}
Invoke-Adb -Arguments @('shell','chmod','644','/data/local/tmp/wlm_evil.json') | Write-Host
Invoke-Adb -Arguments @('shell','chmod','755','/data/local/tmp/dispatch.sh','/data/local/tmp/rloop3','/data/local/tmp/rcguard_radio.sh') | Write-Host
Invoke-Adb -Arguments @('shell','setprop','wlm_product.cfg.json','/data/local/tmp/wlm_evil.json') | Write-Host
Invoke-Adb -Arguments @('shell','setprop','ctl.restart','dji_wlm') | Write-Host
Start-Sleep -Seconds 4
$uidText = Invoke-Adb -Arguments @('shell','pm','list','packages','-U','com.tunnathub.app')
if ($uidText -notmatch 'uid:(\d+)') { throw "Cannot resolve app UID: $uidText" }
$appUid = $Matches[1]
foreach ($path in @('/data/local/tmp/rcmd','/data/local/tmp/rout')) {
    $mode = Invoke-Adb -Arguments @('shell','ls','-ln',$path)
    if ($mode -notmatch "^-rw-------\s+1\s+$appUid\s+$appUid\s+") { throw "Bad channel ownership: $mode" }
}

function Invoke-RootCommand {
    param([string]$Command)
    # rloop3 accepts argv words only. Never submit shell pipelines or UI input.
    if ($Command -notmatch '^[-A-Za-z0-9_./: %]+$') { throw 'Invalid root command characters' }
    $commandFile = Join-Path $scratch 'command.txt'
    [IO.File]::WriteAllText($commandFile, "$Command`n", $utf8)
    Invoke-Adb -Arguments @('push',$commandFile,'/data/local/tmp/rcguard_deploy_command') | Out-Null
    Invoke-Adb -Arguments @('shell',"run-as com.tunnathub.app sh -c 'cp /dev/null /data/local/tmp/rout && cp /data/local/tmp/rcguard_deploy_command /data/local/tmp/rcmd'") | Out-Null
    $deadline = [DateTime]::UtcNow.AddSeconds(15)
    do {
        Start-Sleep -Milliseconds 250
        $result = Invoke-Adb -Arguments @('shell','run-as','com.tunnathub.app','cat','/data/local/tmp/rout')
        if ($result -match '\[rc=(\d+)\]\s*$') {
            if ($Matches[1] -ne '0') { throw "Root command failed: $Command`n$result" }
            Write-Host $result
            return $result
        }
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Root command timed out; stop deployment and inspect channel before retrying: $Command"
}
$identity = Invoke-RootCommand '/system/bin/id'
if ($identity -notmatch 'uid=0\(root\)') { throw "Root identity not verified: $identity" }
Invoke-RootCommand '/system/bin/mkdir -p /mnt/dji_persist/.sup' | Out-Null
Invoke-RootCommand '/system/bin/chmod 755 /mnt/dji_persist/.sup' | Out-Null
Invoke-RootCommand '/system/bin/cp /system/bin/toybox /mnt/dji_persist/.sup/toybox' | Out-Null
Invoke-RootCommand '/system/bin/chown 0:0 /mnt/dji_persist/.sup/toybox' | Out-Null
Invoke-RootCommand '/system/bin/chmod 4755 /mnt/dji_persist/.sup/toybox' | Out-Null
$mode = Invoke-Adb -Arguments @('shell','ls','-ln','/mnt/dji_persist/.sup/toybox')
if ($mode -notmatch '^-rwsr-xr-x\s+1\s+0\s+0\s+') { throw "Bad toybox permissions: $mode" }
$systemHash = (Invoke-Adb -Arguments @('shell','sha256sum','/system/bin/toybox')).Split(' ')[0]
$copyHash = (Invoke-Adb -Arguments @('shell','sha256sum','/mnt/dji_persist/.sup/toybox')).Split(' ')[0]
if ($systemHash -ne $copyHash) { throw 'Persistent toybox hash differs from system toybox' }
$appIdentity = Invoke-Adb -Arguments @('shell','run-as','com.tunnathub.app','/mnt/dji_persist/.sup/toybox','id')
if ($appIdentity -notmatch '(?:^|\s)(?:euid|uid)=0\(root\)') { throw "App cannot use toybox: $appIdentity" }
Write-Host $appIdentity
Invoke-RootCommand '/data/local/tmp/rcguard_radio.sh status' | Out-Null
if ($EnableOverlay) {
    $current = Invoke-Adb -Arguments @('shell','settings','get','secure','enabled_accessibility_services')
    $services = @()
    if ($current -and $current -ne 'null') { $services = @($current -split ':') }
    $overlay = 'com.tunnathub.app/com.tunnathub.app.guard.overlay.PowerOverlayAccessibilityService'
    if ($services -notcontains $overlay) { $services += $overlay }
    Invoke-Adb -Arguments @('shell','settings','put','secure','enabled_accessibility_services',($services -join ':')) | Write-Host
    Invoke-Adb -Arguments @('shell','settings','put','secure','accessibility_enabled','1') | Write-Host
}
Invoke-Adb -Arguments @('shell','am','start','-W','-n','com.tunnathub.app/.MainActivity') | Write-Host
if ($ApplySavedSettings) {
    Invoke-Adb -Arguments @('shell','run-as','com.tunnathub.app','am','start-foreground-service','--user','0','-n','com.tunnathub.app/.guard.runtime.GuardService','--es','trigger','deployment') | Write-Host
    Write-Host 'Saved settings submitted. Inspect rc_guard.xml after the service finishes.'
}
Write-Host 'Deployment verified. Cold reboot acceptance is a separate step; see docs/RC_Guard_部署与复现.md.'
