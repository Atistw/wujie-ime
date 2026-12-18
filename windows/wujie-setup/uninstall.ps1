# 嘸界輸入法（Wujie IME）反安裝腳本
param(
    [string]$InstallDir = "$env:ProgramFiles\wujie-ime"
)

$ErrorActionPreference = "Continue"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

Write-Host "==========================================" -ForegroundColor Cyan
Write-Host "  嘸界輸入法（Wujie IME）反安裝程式" -ForegroundColor Cyan
Write-Host "==========================================" -ForegroundColor Cyan
Write-Host ""

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "正在請求系統管理員權限..." -ForegroundColor Yellow
    Start-Process -FilePath "powershell.exe" -Verb RunAs -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$($MyInvocation.MyCommand.Path)`" -InstallDir `"$InstallDir`""
    exit 0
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

Write-Host "[1/4] 停止常駐主程式..." -ForegroundColor Yellow
$normInstall = $InstallDir.TrimEnd('\').ToLowerInvariant(); Get-Process -Name "shanjie-host" -ErrorAction SilentlyContinue | ForEach-Object { try { if ($_.Path -and $_.Path.ToLowerInvariant().StartsWith($normInstall + "\")) { $_ | Stop-Process -Force -ErrorAction SilentlyContinue } } catch {} }
Start-Sleep -Milliseconds 500

Write-Host "[2/4] 反註冊文字服務..." -ForegroundColor Yellow
$dllPath = Join-Path $InstallDir "shanjie_tip.dll"
if (Test-Path $dllPath) {
    Start-Process -FilePath "$env:SystemRoot\System32\regsvr32.exe" -ArgumentList "/u", "/s", "`"$dllPath`"" -Wait
}

Write-Host "[3/4] 移除開機啟動與反安裝登錄..." -ForegroundColor Yellow
Remove-ItemProperty -Path "HKLM:\Software\Microsoft\Windows\CurrentVersion\Run" -Name "WujieIME" -ErrorAction SilentlyContinue
Remove-Item -Path "HKLM:\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\WujieIME" -Recurse -Force -ErrorAction SilentlyContinue

$ans = Read-Host "是否一併清除個人設定（HKCU\Software\WujieIME）？[y/N]"
if ($ans -match "^[yY]") {
    Remove-Item -Path "HKCU:\Software\WujieIME" -Recurse -Force -ErrorAction SilentlyContinue
    Write-Host "  已清除個人設定" -ForegroundColor Green
}

Write-Host "[4/4] 移除安裝檔案..." -ForegroundColor Yellow
# 先把目錄中非鎖定的檔案刪除，若 DLL 被鎖定則排程重開機刪除
$locked = $false
if (Test-Path $InstallDir) {
    Get-ChildItem -Path $InstallDir -Recurse -Force | Sort-Object FullName -Descending | ForEach-Object {
        try {
            Remove-Item $_.FullName -Force -Recurse -ErrorAction Stop
        } catch {
            $locked = $true
            [Win32FileOps]::MoveFileEx($_.FullName, $null, [Win32FileOps]::MOVEFILE_DELAY_UNTIL_REBOOT) | Out-Null
        }
    }
    try {
        Remove-Item $InstallDir -Force -ErrorAction Stop
    } catch {
        $locked = $true
        [Win32FileOps]::MoveFileEx($InstallDir, $null, [Win32FileOps]::MOVEFILE_DELAY_UNTIL_REBOOT) | Out-Null
    }
}

Write-Host ""
Write-Host "反安裝完成。" -ForegroundColor Green
if ($locked) {
    Write-Host "部分檔案仍被系統程式載入中，已排程於下次重新開機時自動清除。" -ForegroundColor Yellow
}
Read-Host "按 Enter 鍵關閉視窗"
