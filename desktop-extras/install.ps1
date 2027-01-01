<#
  Sonora 電腦版額外功能：安裝腳本

  做的事：
    1. 下載（或更新）官方 Sonora 原始碼到 -Dir 指定的資料夾
    2. 切到測試過的官方版本（加 -Latest 則用官方最新版）
    3. 套用 patches 資料夾裡的額外功能
    4. 用 cargo 建置，完成後印出 sonora.exe 的位置（加 -Run 會直接開啟）

  用法（在這個資料夾裡執行）：
    powershell -ExecutionPolicy Bypass -File .\install.ps1
    powershell -ExecutionPolicy Bypass -File .\install.ps1 -Dir D:\sonora-extras -Latest -Run
#>
param(
    [string]$Dir = (Join-Path $env:USERPROFILE 'sonora-extras'),
    [switch]$Latest,
    [switch]$Run
)

$ErrorActionPreference = 'Stop'
$Upstream = 'https://github.com/sonorahq/sonora.git'
# The official commit these patches were built and tested on.
$Tested = '864706a1979bafd37f9a74da4fe6a1cc8db54fac'
$Patches = Join-Path $PSScriptRoot 'patches'

function Say($text) { Write-Host "==> $text" -ForegroundColor Cyan }
function Fail($text) { Write-Host "錯誤：$text" -ForegroundColor Red; exit 1 }
# Not named Git: PowerShell names ignore case, so a Git function would hide git.exe.
function Invoke-GitStep { & git @args; if ($LASTEXITCODE -ne 0) { Fail "git $($args -join ' ') 失敗" } }
function Stop-GitAm { try { & git am --abort 2>&1 | Out-Null } catch { } }

foreach ($tool in 'git', 'cargo') {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) {
        Fail "找不到 $tool。請先安裝：git 用 'winget install Git.Git'，cargo 用 'winget install Rustlang.Rustup'，裝好後重開 PowerShell。"
    }
}
$patchFiles = @(Get-ChildItem -Path $Patches -Filter '*.patch' | Sort-Object Name)
if ($patchFiles.Count -eq 0) { Fail "在 $Patches 找不到任何 .patch 檔" }

# 1. Get the official source.
if (Test-Path (Join-Path $Dir '.git')) {
    Say "更新 $Dir 裡的官方原始碼"
    Push-Location $Dir
    if (& git status --porcelain) { Pop-Location; Fail "$Dir 有未提交的改動，請先處理或換一個 -Dir" }
    if (Test-Path (Join-Path $Dir '.git\rebase-apply')) { Stop-GitAm }
    Invoke-GitStep fetch --quiet origin
} else {
    if (Test-Path $Dir) { Fail "$Dir 已存在但不是 git 資料夾，請換一個 -Dir" }
    Say "下載官方原始碼到 $Dir"
    Invoke-GitStep clone --quiet --filter=blob:none $Upstream $Dir
    Push-Location $Dir
}

# 2. Pick the base version.
if ($Latest) { $base = 'origin/main'; Say '使用官方最新版' } else { $base = $Tested; Say "使用測試過的官方版本 $Tested" }
Invoke-GitStep checkout --quiet -B sonora-extras $base

# 3. Apply the extras. git am needs a name to record; use the user's own if set.
$name = & git config user.name; $mail = & git config user.email
if (-not $name) { $name = 'Sonora extras' }; if (-not $mail) { $mail = 'extras@localhost' }
Say "套用 $($patchFiles.Count) 個額外功能"
& git -c "user.name=$name" -c "user.email=$mail" am --quiet --3way @($patchFiles | ForEach-Object FullName)
if ($LASTEXITCODE -ne 0) {
    Stop-GitAm
    Pop-Location
    if ($Latest) { Fail '額外功能和官方最新版衝突。請不加 -Latest 再執行一次，改用測試過的版本。' }
    Fail '套用額外功能失敗。'
}

# 4. Build.
Say '建置中（第一次約 10 到 20 分鐘）'
& cargo build --release -p sonora
if ($LASTEXITCODE -ne 0) { Pop-Location; Fail '建置失敗，請看上面 cargo 的錯誤訊息。' }
$targetDir = if ($env:CARGO_TARGET_DIR) { $env:CARGO_TARGET_DIR } else { Join-Path $Dir 'target' }
$exe = Join-Path $targetDir 'release\sonora.exe'
if (-not (Test-Path $exe)) { Pop-Location; Fail "建置完成但找不到 $exe" }
Pop-Location

Say "完成：$exe"
Write-Host '設定 → 播放 → 手機連動，可以看到給手機版輸入的配對碼。'
if ($Run) { Start-Process $exe }
