# 嘸界 Windows 安裝殼

GitHub 發佈的 `wujie-ime-v<版本>-windows-x64-setup.exe`（v1.0.0 起）用這裡的檔案打包，不走 `scripts/windows/build-msi.ps1 msi`：那條路的產品名稱、安裝資料夾與升級識別碼仍是上游「善解」的。

- `wujie-setup-stub.exe`：解壓並執行 `install.ps1` 的 .NET 啟動程式（取自 v1.0.0 安裝檔，原始碼不在本倉庫）。
- `install.ps1`／`uninstall.ps1`／`uninstall.cmd`：安裝到 `%ProgramFiles%\wujie-ime`，覆蓋升級時保留 `data\liu\liu.cin`。
- `payload-manifest.txt`：安裝包內的檔案清單與順序。
- `build_setup.py`：組出 setup.exe。

```
pwsh scripts/windows/build-msi.ps1 binaries -Out <dir> -Arch x64
python -I windows/wujie-setup/build_setup.py --version 1.0.1 --bin <dir>\bin --out wujie-ime-v1.0.1-windows-x64-setup.exe
```

`binaries` 需要 PowerShell 7、WiX 3.14、.NET 8 SDK、Visual Studio C++ 與 `i686-pc-windows-msvc` 編譯目標。
