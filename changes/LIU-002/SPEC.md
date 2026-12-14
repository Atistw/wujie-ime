# SPEC: LIU-002 嘸蝦米組字器與引擎鍵盤方案 3

## 目標

讓引擎在鍵盤方案 `3` 時以嘸蝦米輸入：打字根碼即時列出候選字（依上下文以小模型重排，用 LIU-001 的 `crate::liu::rerank`），空白鍵送出第一候選，數字鍵選字。注音的解碼流程（方案 0～2）完全不動。

1. **新模組 `core/src/liu_composer.rs`**（並在 `core/src/lib.rs` 加 `pub mod liu_composer;`）：
   - `pub struct LiuComposer`：持有 `Arc<crate::liu::LiuTable>`、目前字根碼 `buf: String`、目前候選 `cands: Vec<String>`。
   - `pub fn new(table: Arc<LiuTable>) -> Self`；`pub fn is_empty(&self) -> bool`（`buf` 為空）；`pub fn clear(&mut self)`。
   - `pub const LIU_DELTA: f64 = 1.0;`（重排門檻，log10 單位；加 `// ponytail:` 註解說明是可調參數、需實際打字校準）。
   - `pub fn key(&mut self, k: &crate::engine::Key, left: &str, score: impl Fn(&str, &str) -> f64) -> LiuStep`，`pub struct LiuStep { pub handled: bool, pub commit: String }`。每次 `buf` 改變後以 `rerank(table.candidates(buf), left, &score, LIU_DELTA)` 重算 `cands`。規則（`m` 為 `k.modifiers`）：
     - 字根鍵：`KeyKind::Char` 且 `m == 0` 且 `ch` 為 `a`～`z`、`,`、`.`、`'`、`[`、`]` → 加進 `buf`（`buf` 已達 5 個字元時忽略該鍵），`handled = true`。
     - `Space`：`cands` 非空 → `commit = cands[0]`，清空；`buf` 非空但無候選 → `handled = true`，不送出、保留 `buf`；`buf` 空 → `handled = false`。
     - 數字 `1`～`9`（`Char`、`m == 0`）：`cands` 非空且序號在範圍內 → 送出該候選並清空；`buf` 非空但序號超出 → `handled = true` 不動作；`buf` 空 → `handled = false`。
     - `Backspace`：`buf` 非空 → 刪最後一個字元並重算；空 → `handled = false`。
     - `Esc`：`buf` 非空 → 清空，`handled = true`；空 → `handled = false`。
     - `Enter`：`buf` 非空 → `commit = buf`（原樣英文字母）並清空；空 → `handled = false`。
     - 其他鍵（含帶 Ctrl／Option／Command 的鍵、Shift+字母）：`buf` 空 → `handled = false`；`buf` 非空 → `handled = true`，不改狀態。
   - `pub fn preedit(&self) -> &str`（回 `buf`）、`pub fn candidates(&self) -> &[String]`。
   - `pub fn pick(&mut self, index: usize) -> Option<String>`：`index` 在 `cands` 範圍內 → 回傳該字並清空，否則 `None`。
2. **引擎接線（`core/src/engine.rs`，只做以下改動）**：
   - `Engine` 新增欄位 `liu: Option<LiuComposer>`（`with_lexicon` 與 `build` 初始化為 `None`）。
   - 新增 `pub fn set_liu_table(&mut self, table: Arc<LiuTable>)`：建立 `LiuComposer`。
   - `set_key_scheme`：允許 `scheme == 3`。若 `self.liu` 為 `None`，嘗試讀 `data_dir/liu/liu.cin`（`data_dir` 為 `None` 或檔案讀不到 → 回 `Ok(None)` 且 `key_scheme` 維持原值）；讀到則 `LiuTable::parse` 後建立組字器。切離方案 3 時清空組字器的 `buf`。
   - `key()`：`key_scheme == 3` 且 `self.liu` 為 `Some` 時，在進入 `key_timed` 前直接交給組字器處理。分數函式：`self.tinylm` 為 `Some(m)` 時用 `m.ll_many(&[(ctx, cand)])` 取第一個值（錯誤回 `f64::NAN`），`None` 時一律回 `f64::NAN`（等同不重排）；`ctx` 用 `self.left_full`。回傳的 `Output`：`handled`、`commit` 依 `LiuStep`；`preedit = buf`；`cursor_utf16 = buf` 的 UTF-16 長度；`candidates = cands`；`selected = Some(0)`（候選非空時，否則 `None`）；`total = 候選數`；`first = 0`；`columns = 0`；`vertical = 0`；其餘數值欄位為 `0`。
   - `pick(index)`：`key_scheme == 3` 時改由組字器 `pick` 處理，送出時回 `Some(Output)`（`handled = true`，`commit = 該字`），否則 `Ok(None)`。
3. **單元測試**：組字器測試放 `core/src/liu_composer.rs` 的 `#[cfg(test)] mod tests`；引擎接線測試放 `core/src/engine.rs` 新增的 `#[cfg(test)] mod liu_engine_tests`（用 `Engine::with_lexicon(Arc::new(Lexicon::parse("ㄅㄚ 爸 -1.0\n").unwrap()), Layout::Standard)` 建引擎，不需要任何模型檔）。

## 案例

碼表一律用：`"%chardef begin\na 對\na 夕\nab 晶\n%chardef end\n"`。

1. 組字器依序按 `a`、`b` → `preedit()=="ab"`、`candidates()==["晶"]`；再按 `Space` → `commit=="晶"`，之後 `is_empty()`。
2. 按 `a` → 候選 `["對","夕"]`；按 `2` → `commit=="夕"`。
3. 假分數 `{對:-3.0, 夕:-1.0}` 時按 `a` → 候選第一個是 `夕`，`Space` 送出 `夕`。
4. 按 `z`（碼表無此碼）再按 `Space` → `handled==true`、`commit` 為空、`preedit()=="z"`；按 `Esc` → 清空且 `handled==true`。
5. `buf` 空時按 `Space`、`Enter`、`Backspace`、`1` → 全部 `handled==false`。
6. 按 `a`、`b` 再 `Backspace` → `preedit()=="a"`、候選 `["對","夕"]`；按 `Enter` → `commit=="a"`。
7. 連按 6 個字根鍵 → `preedit()` 長度為 5。
8. `buf` 非空時按 Ctrl+c（`modifiers` 含 Ctrl）→ `handled==true`、狀態不變。
9. 引擎：`with_lexicon` 引擎未設碼表時 `set_key_scheme(3)` → `Ok(None)` 且原方案不變；`set_liu_table` 後 `set_key_scheme(3)` → `Ok(Some(_))`。
10. 引擎方案 3：`key(a)` 的 `Output.candidates==["對","夕"]`、`preedit=="a"`、`selected==Some(0)`；`pick(1)` → `commit=="夕"`；`key(Space)` 在空組字時 `handled==false`。
11. 引擎切回 `set_key_scheme(0)` 後按 `a` → 不經組字器（`Output.candidates` 不含 `對`）。
12. 既有 `liu::` 測試維持通過。

## 不處理

- 不改 `core/src/ffi.rs`（`shanjie_engine_set_key_scheme` 本來就把數值傳給 `set_key_scheme`）、`core/src/tinylm.rs`、`core/src/liu.rs`。
- 不改 `windows/`、`macos/`、`linux/` 任何檔案，不做設定介面。
- 不做 VRSF 選字、翻頁、簡碼提示、反查、學習、標點、全形。
- 不附帶任何嘸蝦米碼表進版控。

## 共用模組

- `core/src/engine.rs`：只新增 `liu` 欄位、`set_liu_table`、`set_key_scheme` 的方案 3 分支、`key()` 與 `pick()` 開頭的方案 3 分支，以及 `liu_engine_tests` 測試模組；方案 0～2 的程式路徑不改。
- `core/src/lib.rs`：只加一行 `pub mod liu_composer;`。

## 風險

- 等級：低
- 非高風險：本機輸入法內部的字串狀態機，不連網、不涉及權限或個資；唯一讀檔為使用者自備的 `data_dir/liu/liu.cin`，讀不到即拒絕切換方案。

## 澄清定案

- 來源：Atis 2026-12-14 拍板方案 A（Windows 版嘸蝦米同碼字選字），「你繼續做嘸蝦米的項目」；本單為第二張垂直小單，接 LIU-001。
- 驗證指令：`cargo test -p core --lib liu` 全部通過。
