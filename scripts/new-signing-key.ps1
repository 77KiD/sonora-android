# Creates Sonora's own release signing key, once, outside the repository.
#
# The key replaces the shared Android debug key. A key rotation record lets phones that already have the
# debug-signed app install the new APK over it, so nothing on the phone is lost.
#
# What is made, in %USERPROFILE%\.sonora-signing:
#   sonora-release.jks   the release key (PKCS12, alias "sonora")
#   lineage.bin          the rotation record: the debug key handing over to the release key
#   old-debug.keystore   a copy of the debug key, still needed for Android 8.0-8.1 and for the record
#   password.dpapi       the key's password, encrypted for this Windows account only (DPAPI)
#
# Back the folder up somewhere safe, and keep the password too: without the key no later version can be
# installed over this one.
$ErrorActionPreference = 'Stop'
$folder = Join-Path $env:USERPROFILE '.sonora-signing'
$key = Join-Path $folder 'sonora-release.jks'
if (Test-Path -LiteralPath $key) { throw "A release key already exists: $key. Nothing was changed." }

$debug = Join-Path $env:USERPROFILE '.android\debug.keystore'
if (-not (Test-Path -LiteralPath $debug)) { throw "The debug key the installed app is signed with was not found: $debug" }

$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$apksigner = Get-ChildItem -LiteralPath (Join-Path $sdk 'build-tools') -Directory | Where-Object { $_.Name -notmatch '-rc' } |
    Sort-Object { [version]$_.Name } -Descending | ForEach-Object { Join-Path $_.FullName 'apksigner.bat' } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (-not $apksigner) { throw 'apksigner was not found in the Android SDK build-tools.' }
$keytool = (Get-Command keytool -ErrorAction Stop).Source

function Read-Plain([string]$prompt) {
    $secure = Read-Host -Prompt $prompt -AsSecureString
    [Runtime.InteropServices.Marshal]::PtrToStringUni([Runtime.InteropServices.Marshal]::SecureStringToGlobalAllocUnicode($secure))
}
$first = Read-Plain 'New key password (at least 8 characters)'
$second = Read-Plain 'Type it again'
if ($first -ne $second) { throw 'The two passwords differ. Nothing was changed.' }
if ($first.Length -lt 8) { throw 'The password needs at least 8 characters. Nothing was changed.' }

New-Item -ItemType Directory -Force -Path $folder | Out-Null
$env:SONORA_SIGN_PASS = $first
try {
    & $keytool -genkeypair -keystore $key -storetype PKCS12 -alias sonora -keyalg RSA -keysize 4096 -validity 10000 `
        -dname 'CN=Sonora Personal' -storepass:env SONORA_SIGN_PASS -keypass:env SONORA_SIGN_PASS
    if ($LASTEXITCODE -ne 0) { throw 'keytool could not create the key.' }
    Copy-Item -LiteralPath $debug -Destination (Join-Path $folder 'old-debug.keystore')
    & $apksigner rotate --out (Join-Path $folder 'lineage.bin') `
        --old-signer --ks (Join-Path $folder 'old-debug.keystore') --ks-key-alias androiddebugkey --ks-pass pass:android `
        --new-signer --ks $key --ks-key-alias sonora --ks-pass env:SONORA_SIGN_PASS
    if ($LASTEXITCODE -ne 0) { throw 'apksigner could not write the rotation record.' }
    ConvertTo-SecureString -String $first -AsPlainText -Force | ConvertFrom-SecureString | Set-Content -LiteralPath (Join-Path $folder 'password.dpapi') -Encoding ascii
} catch {
    Remove-Item -LiteralPath $key, (Join-Path $folder 'lineage.bin') -ErrorAction SilentlyContinue
    throw
} finally {
    Remove-Item Env:SONORA_SIGN_PASS -ErrorAction SilentlyContinue
    $first = $null; $second = $null
}
Write-Output "Release key ready in $folder"
Write-Output 'Back this folder up, and keep the password somewhere safe.'
