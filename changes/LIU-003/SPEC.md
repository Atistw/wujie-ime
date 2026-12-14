# SPEC: LIU-003 Windows 端接上嘸蝦米（設定值 LiuMode、常駐程序與文字服務）

## 目標

讓 Windows 版（開發版身分「善解輸入法（開發版）」）能用嘸蝦米打字：使用者在 `HKCU\Software\shanjie-dev` 設 `LiuMode = 1`（DWORD），常駐程序把引擎切到鍵盤方案 `3`（LIU-002 已完成的嘸蝦米組字器），文字服務在空組字時攔下嘸蝦米字根鍵。既有 `KeyScheme`（0～1）的語意、範圍與所有注音行為不變。

1. **設定（`windows/proto/src/settings.rs`）**：
   - 新增常數 `VAL_LIU_MODE: &str = "LiuMode"`，`Settings` 新增欄位 `liu_mode: bool`（預設 `false`），在 `from_lookup` 以 `clamp_bool(get(VAL_LIU_MODE), def.liu_mode)` 讀取；所有列出設定值名稱的清單（如 `windows/settings/src/ffi.rs` 讀寫清單、`host/src/settings_reg.rs` 監看清單）一併加入。
2. **通訊協定（`windows/proto/src/lib.rs`）**：
   - `ClientConfig.key_scheme` 解碼時接受 `0`、`1`、`3`（原本只接受 `<= 1`）；`2` 與其他值照舊拒絕。編碼不變。
3. **常駐程序（`windows/host/src/engine.rs` 等）**：
   - 新增函式 `fn engine_scheme(s: &Settings) -> u32`：`s.liu_mode` 為真回 `3`，否則回 `u32::from(s.key_scheme.min(2))`。
   - 所有呼叫 `shanjie_engine_set_key_scheme` 的地方（目前在 `engine.rs` 約 812／832、963～964、2939、3091 行一帶）改用 `engine_scheme`；設定熱重載時，`engine_scheme(old) != engine_scheme(new)` 就重設方案。
   - 若 `shanjie_engine_set_key_scheme(e, 3, …)` 失敗（例如資料夾內沒有 `liu\liu.cin`），退回 `u32::from(s.key_scheme.min(2))` 再設一次，並在診斷紀錄（`diag`）記一筆 `liu_table_missing`；不得讓常駐程序結束。
   - 送給文字服務的 `ClientConfig.key_scheme`：引擎實際處於方案 3 時為 `3`，否則維持原值。
4. **文字服務（`windows/tip/src/keys.rs` 的 `may_eat`）**：
   - 在 `composing || window` 判斷之後、既有規則之前，加入：`cfg.key_scheme == 3` 時，只有 `KIND_CHAR`、`modifiers == 0`、且字元為 `a`～`z`、`,`、`.`、`'`、`[`、`]` 才回 `true`；其他一律回 `false`（含數字、空白、Shift 與 Ctrl 組合）。
5. **單元測試**：放在各檔既有的測試模組，測試名稱都含 `liu`。

## 畫面與欄位清單

- 本單不新增設定介面畫面；開關方式為登錄值 `HKCU\Software\shanjie-dev\LiuMode`（DWORD，`0` 關、`1` 開），設定程式的讀寫清單需認得這個值名以免被清除。
- 輸入時的候選窗沿用既有候選窗元件：顯示欄位為組字區（目前打的字根碼）、候選字清單（依上下文重排後的順序）、目前選取項（第一個）。
- 按鍵對應動作：字根鍵加碼、空白鍵送出第一候選、數字鍵 1～9 選字、Backspace 刪碼、Esc 清除、Enter 送出原字根碼（行為由 LIU-002 的核心組字器決定，本單只負責轉送）。

## 案例

1. `Settings::from_lookup` 有 `LiuMode=1` → `liu_mode == true`；沒有或值為 `7` → `false`。
2. `ClientConfig` 以 `key_scheme=3` 編碼再解碼 → 成功且值為 `3`；`key_scheme=2` 解碼 → 失敗（既有測試維持）。
3. `engine_scheme`：`liu_mode=true, key_scheme=1` → `3`；`liu_mode=false, key_scheme=1` → `1`；`liu_mode=false, key_scheme=0` → `0`。
4. `may_eat`（`key_scheme=3`、未組字、無候選窗）：`'a'`、`','`、`'['` → `true`；`'1'`、空白、Shift+`'a'`、Ctrl+`'c'` → `false`。
5. `may_eat`（`key_scheme=3`、組字中）→ 任何鍵 `true`（沿用既有 `composing` 規則）。
6. 常駐程序：以 LIU-002 的 `with_lexicon` 方式或既有測試輔助建引擎、未裝碼表時套用 `liu_mode=true` 的設定 → 引擎方案退回 `key_scheme` 原值、不 panic。
7. 既有 `core` 的 `liu` 測試維持通過。

## 不處理

- 不改 `core/` 任何檔案。
- 不做設定程式的介面選項、不改安裝程式（MSI／setup.exe）、不改正式版身分（`release-ids`）。
- 不附帶嘸蝦米碼表；碼表由使用者放在安裝資料夾的 `data\liu\liu.cin`。
- 不改 macOS、Linux 端。

## 共用模組

- `windows/proto/src/settings.rs`、`windows/proto/src/lib.rs`：常駐程序、文字服務、設定程式共用的設定與協定，只做上述新增值與放寬解碼。
- `windows/host/src/engine.rs`：只改方案設定的呼叫點與新增 `engine_scheme`。

## 風險

- 等級：低
- 非高風險：本機輸入法設定新增一個布林值與按鍵攔截規則，不連網、不新增權限、不碰個資；讀碼表失敗時退回原方案，不影響注音使用。

## 澄清定案

- 來源：Atis 2026-12-14 選方案 A（裝 MSVC 後做 Windows 版）；「A，裝吧，002 我合併了」。
- 開關用新登錄值 `LiuMode`，不擴大 `KeyScheme` 範圍：原因是 `proto/src/settings.rs:365` 把 `KeyScheme` 夾在 0～1、`proto/src/lib.rs:621` 解碼只收 `<= 1`，擴大會牽動所有注音分支。
- 驗證指令：`cargo test -p core -p shanjie-win-proto -p shanjie-tip -p shanjie-host --lib --bins liu` 全部通過（MSVC 工具鏈，倉庫已設 rustup 目錄覆寫）。
