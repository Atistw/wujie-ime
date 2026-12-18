# 嘸界輸入法（Wujie IME）Windows x64 一鍵安裝腳本（不含商業碼表）
param(
    [string]$InstallDir = "$env:ProgramFiles\wujie-ime",
    [switch]$Silent
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$Version = "1.0.1"
$SourceDir = Split-Path -Parent $MyInvocation.MyCommand.Path

Write-Host "==========================================" -ForegroundColor Cyan
Write-Host "  嘸界輸入法（Wujie IME）安裝程式" -ForegroundColor Cyan
Write-Host "  版本：$Version" -ForegroundColor Cyan
Write-Host "==========================================" -ForegroundColor Cyan
Write-Host ""

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "[錯誤] 請以系統管理員身分執行此安裝程式。" -ForegroundColor Red
    exit 1
}

Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public static class Win32FileOps {
    [DllImport("kernel32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    public static extern bool MoveFileEx(string lpExistingFileName, string lpNewFileName, int dwFlags);
    public const int MOVEFILE_DELAY_UNTIL_REBOOT = 0x4;
}
"@

Write-Host "[1/6] 檢查微軟執行階段相依..." -ForegroundColor Yellow
$vcRuntime = Join-Path $env:SystemRoot "System32\VCRUNTIME140.dll"
$missingVc = -not (Test-Path $vcRuntime)
if ($missingVc) {
    Write-Host "  [警告] 未偵測到 VCRUNTIME140.dll！" -ForegroundColor Red
    Write-Host "  若稍後註冊文字服務失敗，請先安裝 Microsoft Visual C++ 2015-2022 Redistributable (x64)：" -ForegroundColor Yellow
    Write-Host "  https://aka.ms/vs/17/release/vc_redist.x64.exe" -ForegroundColor Yellow
} else {
    Write-Host "  OK：已偵測到 VCRUNTIME140.dll" -ForegroundColor Green
}

Write-Host "[2/6] 停止既有嘸界輸入法常駐程式..." -ForegroundColor Yellow
$normInstall = $InstallDir.TrimEnd('\').ToLowerInvariant()
$stopped = 0
Get-Process -Name "shanjie-host" -ErrorAction SilentlyContinue | ForEach-Object {
    try {
        $exePath = $_.Path
        if ($exePath -and $exePath.ToLowerInvariant().StartsWith($normInstall + "\")) {
            $_ | Stop-Process -Force -ErrorAction SilentlyContinue
            $stopped++
        }
    } catch {}
}
if ($stopped -gt 0) {
    Start-Sleep -Milliseconds 600
    Write-Host "  已停止 $stopped 個既有常駐程序" -ForegroundColor Green
} else {
    Write-Host "  目前無執行中的嘸界輸入法常駐程序" -ForegroundColor Gray
}

Write-Host "[3/6] 複製程式檔案與語意詞庫模型至 $InstallDir ..." -ForegroundColor Yellow
if (-not (Test-Path $InstallDir)) {
    New-Item -ItemType Directory -Path $InstallDir -Force | Out-Null
}

Get-ChildItem -Path $InstallDir -Filter "shanjie*.old-*" -ErrorAction SilentlyContinue | ForEach-Object {
    Remove-Item $_.FullName -Force -ErrorAction SilentlyContinue
}

$srcDll = Join-Path $SourceDir "payload\shanjie_tip.dll"
$dstDll = Join-Path $InstallDir "shanjie_tip.dll"
$hotSwapped = $false
if (Test-Path $dstDll) {
    try {
        Copy-Item -Path $srcDll -Destination $dstDll -Force -ErrorAction Stop
    } catch {
        $stamp = Get-Date -Format "yyyyMMddHHmmss"
        $oldDll = "$dstDll.old-$stamp"
        Write-Host "  偵測到舊版文字服務 DLL 正被使用，執行熱替換..." -ForegroundColor Yellow
        Move-Item -Path $dstDll -Destination $oldDll -Force
        [Win32FileOps]::MoveFileEx($oldDll, $null, [Win32FileOps]::MOVEFILE_DELAY_UNTIL_REBOOT) | Out-Null
        Copy-Item -Path $srcDll -Destination $dstDll -Force
        $hotSwapped = $true
        Write-Host "  熱替換完成（舊檔已排程於下次重開機自動移除）" -ForegroundColor Green
    }
} else {
    Copy-Item -Path $srcDll -Destination $dstDll -Force
}

$srcHost = Join-Path $SourceDir "payload\shanjie-host.exe"
$dstHost = Join-Path $InstallDir "shanjie-host.exe"
try {
    Copy-Item -Path $srcHost -Destination $dstHost -Force -ErrorAction Stop
} catch {
    # The text service may have restarted the resident host right after step 2: a running exe can be renamed but not overwritten.
    $oldHost = "$dstHost.old-$(Get-Date -Format 'yyyyMMddHHmmss')"
    Move-Item -Path $dstHost -Destination $oldHost -Force
    [Win32FileOps]::MoveFileEx($oldHost, $null, [Win32FileOps]::MOVEFILE_DELAY_UNTIL_REBOOT) | Out-Null
    Copy-Item -Path $srcHost -Destination $dstHost -Force
    Get-Process -Name "shanjie-host" -ErrorAction SilentlyContinue | Where-Object { $_.Path -and $_.Path.ToLowerInvariant().StartsWith($normInstall + "\") -and $_.Path -ne $dstHost } | Stop-Process -Force -ErrorAction SilentlyContinue
    $hotSwapped = $true
    Write-Host "  常駐程式熱替換完成（舊檔已排程於下次重開機自動移除）" -ForegroundColor Green
}

if (Test-Path (Join-Path $SourceDir "payload\LICENSE")) {
    Copy-Item -Path (Join-Path $SourceDir "payload\LICENSE") -Destination (Join-Path $InstallDir "LICENSE") -Force
}
if (Test-Path (Join-Path $SourceDir "payload\LICENSES")) {
    Copy-Item -Path (Join-Path $SourceDir "payload\LICENSES") -Destination $InstallDir -Recurse -Force
}
Copy-Item -Path (Join-Path $SourceDir "uninstall.ps1") -Destination (Join-Path $InstallDir "uninstall.ps1") -Force
Copy-Item -Path (Join-Path $SourceDir "uninstall.cmd") -Destination (Join-Path $InstallDir "uninstall.cmd") -Force

Write-Host "  正在部署詞庫與語言模型（約 231 MB，不含商業碼表）..." -ForegroundColor Gray
$srcData = Join-Path $SourceDir "payload\data"
$dstData = Join-Path $InstallDir "data"
& robocopy $srcData $dstData /E /R:2 /W:1 /NFL /NDL /NJH /NJS /NC /NS /NP | Out-Null
if ($LASTEXITCODE -ge 8) {
    throw "複製 data 目錄失敗（robocopy exit code: $LASTEXITCODE）"
}
$liuDir = Join-Path $dstData "liu"
if (-not (Test-Path $liuDir)) {
    New-Item -ItemType Directory -Path $liuDir -Force | Out-Null
}
$liuCin = Join-Path $liuDir "liu.cin"
$hasLiuCin = Test-Path $liuCin
Write-Host "  檔案部署完成" -ForegroundColor Green

Write-Host "[4/6] 註冊輸入法文字服務（regsvr32）..." -ForegroundColor Yellow
$regProc = Start-Process -FilePath "$env:SystemRoot\System32\regsvr32.exe" -ArgumentList "/s", "`"$dstDll`"" -Wait -PassThru
if ($regProc.ExitCode -ne 0) {
    Write-Host "  [失敗] regsvr32 回傳錯誤碼：$($regProc.ExitCode)" -ForegroundColor Red
    if ($missingVc -or $regProc.ExitCode -eq 3) {
        Write-Host "  可能原因：系統缺少 Visual C++ 2015-2022 Redistributable (x64)。" -ForegroundColor Yellow
        Write-Host "  請先安裝 https://aka.ms/vs/17/release/vc_redist.x64.exe 後再重新執行本安裝程式。" -ForegroundColor Yellow
    }
    exit $regProc.ExitCode
}
Write-Host "  TSF 文字服務註冊成功" -ForegroundColor Green

Write-Host "[5/6] 寫入開機啟動與嘸蝦米預設設定..." -ForegroundColor Yellow
$runKey = "HKLM:\Software\Microsoft\Windows\CurrentVersion\Run"
Set-ItemProperty -Path $runKey -Name "WujieIME" -Value "`"$InstallDir\shanjie-host.exe`" --resident --logon"

$settingsKey = "HKCU:\Software\WujieIME"
if (-not (Test-Path $settingsKey)) {
    New-Item -Path $settingsKey -Force | Out-Null
}
Set-ItemProperty -Path $settingsKey -Name "LiuMode" -Type DWord -Value 1
Set-ItemProperty -Path $settingsKey -Name "CjkSpacing" -Type DWord -Value 1
Write-Host "  已啟用 LiuMode=1（嘸蝦米模式）與 CjkSpacing=1（中英數自動補空格）" -ForegroundColor Green

Write-Host "[6/6] 註冊反安裝項目..." -ForegroundColor Yellow
$arpKey = "HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\WujieIME"
if (-not (Test-Path $arpKey)) {
    New-Item -Path $arpKey -Force | Out-Null
}
Set-ItemProperty -Path $arpKey -Name "DisplayName" -Value "嘸界輸入法（Wujie IME）"
Set-ItemProperty -Path $arpKey -Name "DisplayVersion" -Value $Version
Set-ItemProperty -Path $arpKey -Name "Publisher" -Value "Wujie IME (Atistw)"
Set-ItemProperty -Path $arpKey -Name "DisplayIcon" -Value "`"$InstallDir\shanjie-host.exe`",0"
Set-ItemProperty -Path $arpKey -Name "InstallLocation" -Value $InstallDir
Set-ItemProperty -Path $arpKey -Name "UninstallString" -Value "`"$InstallDir\uninstall.cmd`""
Set-ItemProperty -Path $arpKey -Name "URLInfoAbout" -Value "https://github.com/Atistw/wujie-ime"
Set-ItemProperty -Path $arpKey -Name "NoModify" -Type DWord -Value 1
Set-ItemProperty -Path $arpKey -Name "NoRepair" -Type DWord -Value 1
Write-Host "  已完成反安裝項目註冊" -ForegroundColor Green

Write-Host ""
Write-Host "==========================================" -ForegroundColor Green
Write-Host "  嘸界輸入法（Wujie IME）安裝完成！" -ForegroundColor Green
Write-Host "==========================================" -ForegroundColor Green
Write-Host "安裝路徑：$InstallDir"
Write-Host "輸入法名稱：嘸界輸入法"
Write-Host "使用方式：按 Win + Space 切換至「嘸界輸入法」即可開始使用（工作列顯示「嘸」字）。"
if ($hasLiuCin) {
    Write-Host "碼表狀態：已偵測並保留既有碼表 $liuCin" -ForegroundColor Green
} else {
    Write-Host ""
    Write-Host "[重要提醒] 本公開安裝包不含商業嘸蝦米碼表（liu.cin）。" -ForegroundColor Yellow
    Write-Host "請將您合法自備的 liu.cin 複製至：$liuCin" -ForegroundColor Yellow
    Write-Host "放入後重新切換輸入法即可啟用嘸蝦米模式（放入前會自動維持注音模式）。" -ForegroundColor Yellow
}
if ($hotSwapped) {
    Write-Host "提示：本次為升級熱替換，已開啟的程式請重新啟動，或登出再登入以載入新版元件。" -ForegroundColor Yellow
}
Write-Host "提醒：常駐主程式會在切換輸入法或下次登入時以一般使用者權限自動啟動。" -ForegroundColor Gray
Write-Host "反安裝：可從 Windows「設定 → 應用程式」移除「嘸界輸入法（Wujie IME）」，或執行 $InstallDir\uninstall.cmd" -ForegroundColor Gray
exit 0
