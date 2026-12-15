# SPEC: LIU-005 嘸蝦米免切換中英數混打與自動補空格

## 目標

在保留嘸蝦米「一碼一字」手感與注音／拼音／小鶴雙拼完全不變的前提下，讓鍵盤方案 `3`（嘸蝦米）支援免切換中英數混打，並確保既有的中英文自動補空格（`cjk_spacing`）在方案 3 正常生效。

1. **組字器中英混打（`core/src/liu_composer.rs`）**：
   - `LiuComposer` 新增英文段狀態 `english_run: bool`（預設 `false`），`clear()` 時重置為 `false`。英文段長度上限 `MAX_ENGLISH_LEN: usize = 32`；一般純字根碼（含符號字根 `, . ' [ ]`）維持 `MAX_CODE_LEN: usize = 5`。
   - 新增可帶英文詞判斷與總開關的方法（例如 `key_with_english` 或擴充 `key_batch` 並保留既有 `key` 簽名相容，確保舊單元測試不破）：
     - **Shift＋大寫字母開英文段**：當 `english_enabled == true`、`buf` 為空、收到 `KeyKind::Char` 且 `modifiers == MOD_SHIFT` 且 `ch.is_ascii_alphabetic()` 時，進入 `english_run = true`，寫入大寫字母到 `buf`，`cands` 清空，`handled = true`。
     - **第 5 碼英文字母自動轉英文**：當 `english_enabled == true`、`!english_run`、`buf.len() == 4` 且 `buf` 全為 ASCII 字母（不含符號字根 `, . ' [ ]`），收到第 5 個 ASCII 字母（無修飾或 `MOD_SHIFT`）時，轉入 `english_run = true`，將該字母接在 `buf` 後並清空 `cands`，`handled = true`。
     - **英文段內按鍵（`english_run == true`）**：
       - 接受 ASCII 字母（依 `MOD_SHIFT` 決定大小寫）、數字 `0`～`9` 與常見英數符號 `-`、`_`、`.`、`'`，未達 32 字元時附加到 `buf`，`handled = true`。
       - `Space` 或 `Enter`：`commit = buf` 並清空（含重置 `english_run`），`handled = true`。
       - `Backspace`：刪除 `buf` 最後一字元；若 `buf` 變空則重置 `english_run = false`，`handled = true`。
       - `Esc`：清空並重置 `english_run = false`，`handled = true`。
     - **無效碼命中英文詞**：當 `english_enabled == true`、`!english_run`、`table.candidates(&buf)` 為空、`buf` 全為 ASCII 字母且 `is_english_word(&buf)` 為真時，按 `Space` 直接送出 `buf` 並清空（`handled = true`）；若未命中英文表且 `buf.len() <= 4`，維持既有「保留 `buf` 不送出」行為（留待 LIU-006 容錯接手）。
     - **2～4 碼撞碼英文列入候選末尾**：當 `english_enabled == true`、`!english_run`、`table.candidates(&buf)` 非空、`buf.len() >= 2`、`buf` 全為 ASCII 字母且 `is_english_word(&buf)` 為真時，將 `buf` 附於重排後中文候選清單的最後一項（不重複加入、不搶占第 1 位空白鍵直出，可用數字鍵或 `pick` 選取）。
   - `Output` 欄位：當 `english_run == true` 時，`english_run_utf16_start = 0`、`english_run_utf16_len = buf.encode_utf16().count() as u32`；否則皆為 `0`。

2. **核心引擎接線（`core/src/engine.rs`）**：
   - `Engine::key()` 的方案 3 分支改讀取 `self.english`（中英混打總開關）與 `self.auto_table`（`english.tsv`）：以 `self.auto_table.as_ref().is_some_and(|t| t.has(w))` 作為 `is_english_word` 判定。
   - 方案 0～2（注音、拼音、小鶴雙拼）行為完全不變。

3. **Windows 文字服務與常駐程序接線（`windows/tip/src/keys.rs`、`windows/host/src/engine.rs`）**：
   - `windows/tip/src/keys.rs` 的 `may_eat`（`cfg.key_scheme == 3` 分支，約第 187～189 行）：除了原本無修飾的 `a`～`z` 與 `, . ' [ ]`，當 `cfg.english` 為真時，也放行 `k.modifiers == MOD_SHIFT && ch.is_ascii_alphabetic()`，讓大寫開頭英文字可進入組字器。
   - `windows/host/src/engine.rs`：`LiuMode::load` 與 `apply_changed_setters` 同步 `settings.english` 至 `LiuMode` 內部的 `CoreEngine::set_english`，確保設定頁的中英混打開關對方案 3 生效。
   - 驗證 `windows/tip/src/doc.rs` 既有的 `cjk_spacing::apply` 在方案 3 下對中英文交界送出字串（例如先送中文再送英文詞，或先送英文詞再送中文）自動補半形空格，並補單元測試鎖定。

## 案例

碼表使用：`"%chardef begin\na 對\na 夕\nab 晶\nok 好\n%chardef end\n"`，假設英文表含 `ok`、`the`、`report`。

1. **Shift 大寫開頭免切換英打**：`english_enabled = true`，空組字按 `Shift+A`、`i`、`2`、`Space` → 過程中 `preedit == "Ai2"`、`english_run_utf16_len == 3`、`candidates` 為空；按 `Space` 後 `commit == "Ai2"` 且清空。
2. **第 5 碼英文字母自動轉英文**：`english_enabled = true`，依序按 `r`、`e`、`p`、`o`、`r`、`t`、`Space` → 第 5 碼起進入英文段，`preedit == "report"`、`english_run_utf16_len == 6`；按 `Space` 送出 `"report"`。
3. **含符號字根不誤觸英文段**：依序按 `,`、`.`、`'`、`[`、`]`、`a` → 仍受 `MAX_CODE_LEN = 5` 限制，`preedit == ",.'[]"`，不進入英文段。
4. **無效碼命中英文詞**：碼表無 `the`、英文表有 `the`，依序按 `t`、`h`、`e`、`Space` → 直接 `commit == "the"` 並清空；若按碼表與英文表都沒有的 `z`、`Space` → 維持 `commit == ""` 且保留 `preedit == "z"`。
5. **2～4 碼撞碼英文附於候選尾端**：碼表 `ok` 對應 `["好"]`、英文表有 `ok`，按 `o`、`k` → 候選為 `["好", "ok"]`；按 `Space` 送出 `"好"`（不搶占中文），按 `2` 則送出 `"ok"`。
6. **總開關關閉時維持純嘸蝦米**：`english_enabled = false` 時，空組字按 `Shift+A` 回 `handled == false`；按 `o`、`k` 候選只有 `["好"]`。
7. **Windows TIP 按鍵放行**：`windows/tip/src/keys.rs` 在 `key_scheme == 3` 且 `english == true` 時，`may_eat` 放行 `Shift+A..Z`；`english == false` 時不放行。
8. **既有測試全過**：`policy.json` 內定義的 `test_argv`（`core`、`shanjie-win-proto`、`shanjie-tip`、`shanjie-host` 的 `liu` 測試）全數通過。

## 不處理

- 不實作無效碼鄰鍵容錯與形近字詞庫糾錯（留給下一單 `LIU-006`）。
- 不改動 `core/src/tinylm.rs`、`core/src/liu.rs`、`core/src/ffi.rs`。
- 不改動注音、漢語拼音、小鶴雙拼（方案 0～2）的組字與中英混打邏輯。
- 不做整句暫存緩衝區、不做 macOS／Linux 端修改、不做設定頁新 UI 欄位（沿用既有 `english` 與 `cjk_spacing` 開關）。

## 共用模組

- `core/src/engine.rs`：僅於 `Engine::key()` 方案 3 分支傳遞 `self.english` 與 `self.auto_table` 查詢閉包，並於 `liu_engine_tests` 新增測試；方案 0～2 不改。
- `windows/tip/src/keys.rs`：僅修改 `may_eat` 內 `cfg.key_scheme == 3` 的單一分支與補測試。
- `windows/host/src/engine.rs`：僅於 `LiuMode` 載入與設定同步處呼叫 `set_english`。
- 不觸碰 `core/src/tinylm.rs`。

## 風險

- 等級：低
- 說明：本機輸入法組字與按鍵路由改動，不連網、不涉權限或個資；修改 `windows/tip/src/keys.rs` 的 `may_eat` 需確保 `OnTestKeyDown` 與 `CoreEngine::key` 的 `handled` 判定完全一致（IMM32 契約：`may_eat` 吃下的鍵在核心必須處理），因此以 `cfg.english` 同時閘住 TIP 與核心兩端，並以單元測試雙邊鎖定。

## 澄清定案

- 來源：Atis 2026-12-15 拍板「全預設」：
  1. 無效碼優先權：命中 `english.tsv` 或超過 4 碼轉英文；不在英文表且 ≤ 4 碼保留給 `LIU-006` 容錯。
  2. 2～4 碼撞碼英文（如 `ok`、`ai`、`pdf`）：排在同碼中文候選末尾，不搶占第 1 位空白鍵直出。
  3. 拆單順序：先執行並合併 `LIU-005`，再送 `LIU-006`。
- 驗證指令：`cargo +stable-x86_64-pc-windows-msvc test -p core -p shanjie-win-proto -p shanjie-tip -p shanjie-host --lib --bins liu`（或依 `policy.json` 的 `test_argv`）。
