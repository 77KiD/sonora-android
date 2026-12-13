# Signs the release APK GitHub built, on the computer that holds Sonora's key.
#
# GitHub's Release workflow builds Sonora-Personal-<version>-unsigned.apk for every commit on main and attests
# where it came from; the signing key never leaves %USERPROFILE%\.sonora-signing. This script, run in the
# repository's folder with main checked out at the commit to release:
#
#   1. finds the finished Release run for that commit (or takes -Run <id>) and downloads its unsigned APK,
#   2. checks GitHub's attestation: that the APK was built by this repository's Release workflow from main,
#   3. signs it as build.ps1 signs a release, into Sonora-Personal-<version>-release.apk,
#   4. checks the signed APK holds the same files as the unsigned one (scripts/verify-release.py).
#
# Both APKs are left in the repository's folder, where scripts/publish-release.py looks for them:
#
#   powershell -ExecutionPolicy Bypass -File scripts\sign-release.ps1
#   python scripts\publish-release.py ..\sonora-android-languages --push
#
# It needs the GitHub CLI (gh) signed in, Python, and the Android SDK's build-tools.
param([string]$Run, [string]$Repository = '77KiD/sonora-android')
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath (Split-Path -Parent $PSScriptRoot)

$gh = (Get-Command gh -ErrorAction Stop).Source
$python = (Get-Command python -ErrorAction Stop).Source
$signing = Join-Path $env:USERPROFILE '.sonora-signing'
foreach ($name in 'sonora-release.jks', 'old-debug.keystore', 'lineage.bin', 'password.dpapi') {
    if (-not (Test-Path -LiteralPath (Join-Path $signing $name))) { throw "$name was not found in $signing. Run scripts/new-signing-key.ps1 first." }
}
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not (Test-Path -LiteralPath $sdk)) { throw 'Android SDK not found. Set ANDROID_HOME.' }
$apksigner = Get-ChildItem -LiteralPath (Join-Path $sdk 'build-tools') -Directory | Where-Object { $_.Name -notmatch '-rc' } |
    Sort-Object { [version]$_.Name } -Descending | ForEach-Object { Join-Path $_.FullName 'apksigner.bat' } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
if (-not $apksigner) { throw 'apksigner was not found in the Android SDK build-tools.' }

# What is released is the commit checked out here: what is new is read from its history when it is published.
if (& git status --porcelain) { throw 'There are uncommitted changes here. Commit or set them aside first.' }
$head = (& git rev-parse HEAD).Trim()

# 1. The run that built this commit.
if (-not $Run) {
    $found = & $gh run list --repo $Repository --workflow release.yml --branch main --commit $head --status success --limit 1 --json databaseId | ConvertFrom-Json
    if ($LASTEXITCODE -ne 0) { throw 'gh could not list the Release runs.' }
    if (-not $found) { throw "No finished Release run on main was found for $head. Push it to main and wait for the run, or name one with -Run." }
    $Run = [string]$found[0].databaseId
} else {
    $named = & $gh run view $Run --repo $Repository --json 'headSha,conclusion' | ConvertFrom-Json
    if ($LASTEXITCODE -ne 0) { throw "gh could not read run $Run." }
    if ($named.conclusion -ne 'success') { throw "Run $Run did not finish well ($($named.conclusion))." }
    if ($named.headSha -ne $head) { throw "Run $Run built $($named.headSha), and $head is checked out here." }
}
Write-Output "Release run $Run built $head"
$folder = Join-Path ([IO.Path]::GetTempPath()) "sonora-release-$Run"
if (Test-Path -LiteralPath $folder) { Remove-Item -LiteralPath $folder -Recurse -Force }
& $gh run download $Run --repo $Repository --name sonora-release-unsigned --dir $folder
if ($LASTEXITCODE -ne 0) { throw "gh could not download the APK of run $Run." }
$unsigned = @(Get-ChildItem -LiteralPath $folder -Filter 'Sonora-Personal-*-unsigned.apk')
if ($unsigned.Count -ne 1) { throw "Run $Run holds $($unsigned.Count) unsigned APKs, not one." }
$unsigned = $unsigned[0]
if ($unsigned.Name -notmatch '^Sonora-Personal-(\d+(\.\d+){1,3})-unsigned\.apk$') { throw "$($unsigned.Name) does not name a version." }
$version = $Matches[1]

# 2. GitHub's word for where it was built. A build of a pull request, or by another workflow, is refused.
& $gh attestation verify $unsigned.FullName --repo $Repository --signer-workflow "$Repository/.github/workflows/release.yml" --source-ref refs/heads/main
if ($LASTEXITCODE -ne 0) { throw 'The attestation does not hold: this APK is not shown to be built by the Release workflow from main. Nothing was signed.' }

# 3. Signed as build.ps1 signs a release. The rotation record carries the old debug key's consent, so the APK
# installs over a debug-signed one; Android 8.0-8.1 still check the old key.
$destination = "Sonora-Personal-$version-release.apk"
$kept = "Sonora-Personal-$version-unsigned.apk"
Copy-Item -LiteralPath $unsigned.FullName -Destination $kept -Force
$secure = (Get-Content -LiteralPath (Join-Path $signing 'password.dpapi') -Raw).Trim() | ConvertTo-SecureString
$env:SONORA_SIGN_PASS = [Runtime.InteropServices.Marshal]::PtrToStringUni([Runtime.InteropServices.Marshal]::SecureStringToGlobalAllocUnicode($secure))
try {
    & $apksigner sign --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false --rotation-min-sdk-version 28 `
        --ks (Join-Path $signing 'old-debug.keystore') --ks-key-alias androiddebugkey --ks-pass pass:android `
        --next-signer --ks (Join-Path $signing 'sonora-release.jks') --ks-key-alias sonora --ks-pass env:SONORA_SIGN_PASS `
        --lineage (Join-Path $signing 'lineage.bin') --out $destination $kept
    if ($LASTEXITCODE -ne 0) { throw 'Signing with the release key failed.' }
} finally { Remove-Item Env:SONORA_SIGN_PASS -ErrorAction SilentlyContinue }
& $apksigner verify $destination
if ($LASTEXITCODE -ne 0) { throw 'The signed APK does not verify.' }

# 4. Signing must have changed none of the files.
& $python (Join-Path $PSScriptRoot 'verify-release.py') $destination $kept
if ($LASTEXITCODE -ne 0) { Remove-Item -LiteralPath $destination -Force; throw 'The signed APK does not hold the same files as the one GitHub built. It was deleted.' }

# publish-release.py reads the version from where a local build writes it.
New-Item -ItemType Directory -Force -Path 'app/build' | Out-Null
Set-Content -LiteralPath 'app/build/version.txt' -Value $version -Encoding ascii
Remove-Item -LiteralPath $folder -Recurse -Force
Write-Output "Signed: $destination"
Write-Output 'To publish it: python scripts\publish-release.py <folder of sonora-android-languages> --push'
