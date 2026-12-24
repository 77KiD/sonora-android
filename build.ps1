param([switch]$SkipNative, [switch]$Release, [string[]]$Architectures = @('arm64-v8a'))
$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not (Test-Path -LiteralPath $sdk)) { throw 'Android SDK not found. Set ANDROID_HOME.' }
$sdkProperty = $sdk.Replace('\','/').Replace(':','\:')
Set-Content -LiteralPath 'local.properties' -Value "sdk.dir=$sdkProperty" -Encoding ascii
if (-not $SkipNative) {
    $ndk = Get-ChildItem -LiteralPath (Join-Path $sdk 'ndk') -Directory | Sort-Object Name -Descending | Select-Object -First 1
    if (-not $ndk) { throw 'Install Android NDK with SDK Manager first.' }
    $bin = Join-Path $ndk.FullName 'toolchains\llvm\prebuilt\windows-x86_64\bin'
    if (-not $env:LIBCLANG_PATH) {
        $portableClang = Join-Path $PSScriptRoot '.sonora-tools-online/libclang/libclang-18.1.1.data/platlib/clang/native'
        if (Test-Path -LiteralPath (Join-Path $portableClang 'libclang.dll')) { $env:LIBCLANG_PATH = (Resolve-Path -LiteralPath $portableClang).Path }
        else { throw 'Set LIBCLANG_PATH to libclang.dll directory; upstream QuickJS Android bindings require bindgen.' }
    }
    $sysroot = Join-Path (Split-Path $bin) 'sysroot'
    $clangResources = Get-ChildItem -LiteralPath (Join-Path (Split-Path $bin) 'lib/clang') -Directory | Sort-Object Name -Descending | Select-Object -First 1
    foreach ($architecture in $Architectures) {
        $target = switch ($architecture) { 'arm64-v8a' { 'aarch64-linux-android' } 'x86_64' { 'x86_64-linux-android' } default { throw "Unsupported ABI: $architecture" } }
        $compiler = Join-Path $bin "$($target)26-clang.cmd"
        $linkerVariable = 'CARGO_TARGET_' + $target.ToUpperInvariant().Replace('-','_') + '_LINKER'
        [Environment]::SetEnvironmentVariable($linkerVariable,$compiler,'Process')
        [Environment]::SetEnvironmentVariable('CC_'+$target.Replace('-','_'),$compiler,'Process')
        [Environment]::SetEnvironmentVariable('AR_'+$target.Replace('-','_'),(Join-Path $bin 'llvm-ar.exe'),'Process')
        [Environment]::SetEnvironmentVariable('BINDGEN_EXTRA_CLANG_ARGS_'+$target.Replace('-','_'),"--target=$($target)26 --sysroot=`"$sysroot`" -resource-dir=`"$($clangResources.FullName)`"",'Process')
        Push-Location -LiteralPath 'native'
        try { & cargo +stable build --release --locked --target $target; if ($LASTEXITCODE -ne 0) { throw "Native build failed: $target" } }
        finally { Pop-Location }
        $destination = Join-Path 'app/src/main/jniLibs' $architecture
        New-Item -ItemType Directory -Force -Path $destination | Out-Null
        Copy-Item -LiteralPath "native/target/$target/release/libsonora_android.so" -Destination (Join-Path $destination 'libsonora_android.so')
        # Soloist on the phone (Soloist.java) needs glibc and two small libraries of its own beside the app's library.
        if ($architecture -eq 'arm64-v8a') {
            # Windows answers `python` with a stub that only opens the Store when no Python is installed under that name,
            # and it is found before a real one: it is passed over, and the launcher `py` is asked next.
            $pythons = @(Get-Command python -All -ErrorAction SilentlyContinue | Where-Object { $_.Source -notlike '*\WindowsApps\*' }) + @(Get-Command py -ErrorAction SilentlyContinue)
            # Ubuntu's packages are packed with zstd: of several Pythons, one that can read it is the one to use.
            $python = $pythons | Where-Object { & $_.Source -c 'import sys, importlib.util as u; sys.exit(0 if sys.version_info >= (3, 14) or u.find_spec(sys.argv[1]) else 1)' zstandard 2>$null; $LASTEXITCODE -eq 0 } | Select-Object -First 1
            if (-not $python) { $python = $pythons | Select-Object -First 1 }
            if ($python) { & $python.Source scripts/soloist-runtime.py --ndk $ndk.FullName --out $destination; if ($LASTEXITCODE -ne 0) { throw 'Soloist runtime build failed' } }
            else { Write-Warning 'Python not found: this build cannot run Soloist on the phone.' }
        }
    }
}
# -Release makes the APK to hand out: shrunk, optimised and not debuggable. Without it the build is the quick debug one.
if ($Release) { & .\gradlew.bat assembleRelease lintRelease } else { & .\gradlew.bat assembleDebug lintDebug }
$built = if ($Release) { 'app/build/outputs/apk/release/app-release-unsigned.apk' } else { 'app/build/outputs/apk/debug/app-debug.apk' }
if ($LASTEXITCODE -ne 0) { throw 'Android build failed.' }
# The version comes from app/build.gradle, which writes it here while it builds.
$version = (Get-Content -LiteralPath 'app/build/version.txt' -Raw).Trim()
$destination = Join-Path $PSScriptRoot $(if ($Release) { "Sonora-Personal-$version-release.apk" } else { "Sonora-Personal-$version.apk" })
# Signed with Sonora's own release key (scripts/new-signing-key.ps1). The rotation record carries the old debug
# key's consent, so the APK installs over a debug-signed one; Android 8.0-8.1 still check the old key.
$signing = Join-Path $env:USERPROFILE '.sonora-signing'
if (Test-Path -LiteralPath (Join-Path $signing 'sonora-release.jks')) {
    $apksigner = Get-ChildItem -LiteralPath (Join-Path $sdk 'build-tools') -Directory | Where-Object { $_.Name -notmatch '-rc' } |
        Sort-Object { [version]$_.Name } -Descending | ForEach-Object { Join-Path $_.FullName 'apksigner.bat' } | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $apksigner) { throw 'apksigner was not found in the Android SDK build-tools.' }
    $secure = (Get-Content -LiteralPath (Join-Path $signing 'password.dpapi') -Raw).Trim() | ConvertTo-SecureString
    $env:SONORA_SIGN_PASS = [Runtime.InteropServices.Marshal]::PtrToStringUni([Runtime.InteropServices.Marshal]::SecureStringToGlobalAllocUnicode($secure))
    try {
        & $apksigner sign --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false --rotation-min-sdk-version 28 `
            --ks (Join-Path $signing 'old-debug.keystore') --ks-key-alias androiddebugkey --ks-pass pass:android `
            --next-signer --ks (Join-Path $signing 'sonora-release.jks') --ks-key-alias sonora --ks-pass env:SONORA_SIGN_PASS `
            --lineage (Join-Path $signing 'lineage.bin') --out $destination $built
        if ($LASTEXITCODE -ne 0) { throw 'Signing with the release key failed.' }
    } finally { Remove-Item Env:SONORA_SIGN_PASS -ErrorAction SilentlyContinue }
    & $apksigner verify $destination
    if ($LASTEXITCODE -ne 0) { throw 'The signed APK does not verify.' }
} else {
    if ($Release) { throw 'A release build needs the release key in %USERPROFILE%\.sonora-signing. Run scripts/new-signing-key.ps1 once.' }
    Write-Warning 'No release key in %USERPROFILE%\.sonora-signing: the APK keeps the debug key. Run scripts/new-signing-key.ps1 once.'
    Copy-Item -LiteralPath $built -Destination $destination
}
Write-Output "APK: $destination"
