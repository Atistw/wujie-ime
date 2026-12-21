# 上游同步（BopoMola）

本倉庫衍生自上游 [Nanako0129/BopoMola](https://github.com/Nanako0129/BopoMola)（remote `upstream`），
嘸蝦米（Liu）核心、嘸界品牌與三平台外殼都是本倉庫的修改。

**做法：以上游的發版標籤（例如 `v1.3.1`）整包合併到同步分支，保留下面「嘸界清單」裡的檔案，再開 PR。**
不逐筆摘取：上游的記憶體與效能改善是一串互相依賴的提交（例如 RSS-3B1、MEM-MODE-SWITCH-1、PERKEY-LOOKUP-1），
單挑幾筆裝不起來；上游一週可以多出三百多筆，逐筆分流的成本比整併高。
要分辨壞掉的是哪一邊時，合併前的 main 雜湊記在下面的紀錄，用 `git bisect` 在同步分支上找。

## 節奏

- 每月一次，或上游發了標為 security／fix 的版本時。
- 合併點用上游的發版標籤，不用 `upstream/main` 的最新提交（標籤是上游發版前測過的點）。
- 開 `git config rerere.enabled true`：同一批衝突解過一次，下次自動套用。

## 嘸界清單（合併時一律保留本倉庫版本）

| 路徑 | 理由 |
|---|---|
| `README.md`、`README.en.md` | 嘸界自己的說明 |
| `windows-update.txt`、`appcast.xml`、`site/`、`docs/releases/` | 上游的更新源、網站與發版說明，對嘸界無作用 |
| `.github/workflows/` | 上游發版流程用他們的簽章密鑰，嘸界跑不了 |
| `macos/`、`scripts/build-app.sh` 等 macOS 打包腳本 | 見下方擱置：上游把設定頁改成獨立程序，嘸蝦米設定要在 Mac 上重寫 |
| `windows/settings/src/updater.rs` 的 `PROD_FEED_URL`、`PROD_PUBKEY_B64`、`DOWNLOAD_URL_PREFIX` | 嘸界自己的更新清單與金鑰；退回上游會讓已安裝的嘸界每天提示裝上游善解（測試 `prod_feed_is_wujie_not_upstream` 會擋） |

品牌字串（「善解」→「嘸界」）：合併後用 `git diff main -- windows/ android/ | grep '^+.*善解'` 查上游新加的使用者可見字串，一併改名。

## 衝突的處理原則

- 嘸蝦米相關的程式（`core/src/liu*.rs`、方案 3 的分支、`windows/tip` 的前文備援 `commit_tail`）以本倉庫的語意為準，接到上游的新流程上。
- 前文備援：上游新增的每個「按鍵直通」路徑都要呼叫 `forget_tail_for_passthrough`，「情境不可用／換文件」路徑要呼叫 `clear_commit_tail`。
- 常駐程式 `windows/host/src/engine.rs`：本倉庫把設定函式改成 `EngineBox` 方法（嘸蝦米引擎掛在 `EngineBox.liu`），上游仍用裸指標函式；合併時保留 `EngineBox` 版本，把上游的新設定項接進去。

## 記錄

在本檔尾的盤點紀錄追加一節：日期、上游標籤與雜湊、合併前 main 雜湊、兩邊提交數、擱置與不採的項目各一句理由。

## 盤點紀錄

### 2026-12-21：v1.3.1（首次）

- 上游標籤 `v1.3.1`（`6e62cfa0`）；合併前 main `8dc0e85a`。分叉點 `e73be37f`（2026-12-14）。
- 基準：`main..v1.3.1` 364 筆、`v1.3.1..main` 75 筆（`main..upstream/main` 374 筆，多出的是 v1.3.1 之後的網站與文件）。
- 採：核心記憶體與效能（SJEA AutoTable、BlockCache、`trim_memory`、TinyLM int8、asset mode）、核心修正、詞庫、Windows TIP 修正（Ctrl+A 全選、Caps Lock、全形）、常駐程式（打字中延後釋放記憶體、OpenCC 簡體輸出）。
- 擱置：macOS 全部（上游 SETTINGS-PROC-1 把設定頁移到獨立程序，嘸蝦米設定 UI 要在 Mac 上重寫並編譯，這台 Windows 驗不了）。
- 不採：上游網站、發版說明、更新源、發版 workflow（見嘸界清單）。
- 新資料檔 `english-auto.sjea`：已加進 `windows/wujie-setup` 與 `android/scripts/pack_android_data.py`；缺檔時核心退回讀 `english.tsv`，只是多吃記憶體。

## 嘸界的 Windows 更新清單

- 設定程式每天讀 `https://raw.githubusercontent.com/Atistw/wujie-ime/update-feed/windows-update.txt`，用嘸界自己的 Ed25519 公鑰驗簽，版本較新才提示，點下去開 `https://github.com/Atistw/wujie-ime/releases/tag/v<版號>`。
- 清單放在 GitHub 的 `update-feed` 分支（只有這一個檔），Gitea 與 GitHub main 的同步不碰它。倉庫根目錄的 `windows-update.txt` 是上游的，嘸界不讀。
- 私鑰只在發版那台電腦的 Windows 認證管理員（服務名 `wujie-ime-update-feed`）。發 Windows 新版時：
  1. 用 `scripts/windows/build-msi.ps1` 打包，建 GitHub release `v<版號>` 附 setup.exe。
  2. `python -I tools/wujie_update_feed.py sign --version <版號> --setup <setup.exe> --out windows-update.txt`
  3. 用用戶端驗：`SHANJIE_FEED_MANIFEST=windows-update.txt SHANJIE_FEED_VERSION=<版號> SHANJIE_FEED_SHA256_X64=<雜湊> cargo test --release -p shanjie-settings --lib -- --ignored --exact updater::tests::release_feed_manifest_verifies_with_the_production_key`
  4. 推到 GitHub `update-feed` 分支。release 先建好再推清單，不然使用者點下去會開到不存在的頁面。
- 私鑰遺失或外洩：已安裝版本只認舊公鑰，只能發帶新公鑰的版本，請使用者手動安裝。
