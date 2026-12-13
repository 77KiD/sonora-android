# Hands Sonora's release key to this repository's GitHub secrets, once, so the Release workflow can sign what it
# builds as build.ps1 does here. Run it in the repository's folder, on the computer that holds the key, with the
# GitHub CLI (gh) signed in.
#
# What is set, from %USERPROFILE%\.sonora-signing:
#   SIGNING_RELEASE_KEYSTORE     sonora-release.jks, in base64
#   SIGNING_OLD_DEBUG_KEYSTORE   old-debug.keystore, in base64
#   SIGNING_LINEAGE              lineage.bin, in base64
#   SIGNING_PASSWORD             the release key's password
#
# GitHub keeps secrets encrypted and shows them to no one, and only this repository's workflows are handed them.
# A pull request from a fork is not. PUBLISH_TOKEN, the token the workflow publishes a release with, is not set
# here: make a fine-grained token with Contents read and write on the public repository, and add it by hand.
$ErrorActionPreference = 'Stop'
$folder = Join-Path $env:USERPROFILE '.sonora-signing'
foreach ($name in 'sonora-release.jks', 'old-debug.keystore', 'lineage.bin', 'password.dpapi') {
    if (-not (Test-Path -LiteralPath (Join-Path $folder $name))) { throw "$name was not found in $folder. Run scripts/new-signing-key.ps1 first." }
}
$gh = (Get-Command gh -ErrorAction Stop).Source
# What is piped to gh goes out as UTF-8, so a password keeps every character it has.
$OutputEncoding = New-Object System.Text.UTF8Encoding $false

function Set-Secret([string]$name, [string]$value) {
    $value | & $gh secret set $name
    if ($LASTEXITCODE -ne 0) { throw "gh could not set $name." }
}
function Read-Base64([string]$name) { [Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $folder $name))) }

Set-Secret 'SIGNING_RELEASE_KEYSTORE' (Read-Base64 'sonora-release.jks')
Set-Secret 'SIGNING_OLD_DEBUG_KEYSTORE' (Read-Base64 'old-debug.keystore')
Set-Secret 'SIGNING_LINEAGE' (Read-Base64 'lineage.bin')
$secure = (Get-Content -LiteralPath (Join-Path $folder 'password.dpapi') -Raw).Trim() | ConvertTo-SecureString
$plain = [Runtime.InteropServices.Marshal]::PtrToStringUni([Runtime.InteropServices.Marshal]::SecureStringToGlobalAllocUnicode($secure))
try { Set-Secret 'SIGNING_PASSWORD' $plain } finally { $plain = $null }
Write-Output 'The signing secrets are set. Add PUBLISH_TOKEN by hand to let the Release workflow publish.'
