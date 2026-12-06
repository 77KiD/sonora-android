param([switch]$SkipNative, [string[]]$Architectures = @('arm64-v8a','x86_64'))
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
        $portableClang = Join-Path $PSScriptRoot '../.sonora-tools-online/libclang/libclang-18.1.1.data/platlib/clang/native'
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
    }
}
& .\gradlew.bat assembleDebug lintDebug
if ($LASTEXITCODE -ne 0) { throw 'Android build failed.' }
$destination = Join-Path $PSScriptRoot 'Sonora-Personal-0.4.1.apk'
Copy-Item -LiteralPath 'app/build/outputs/apk/debug/app-debug.apk' -Destination $destination
Write-Output "APK: $destination"
