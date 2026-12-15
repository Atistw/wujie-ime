# SPEC: LIU-006 嘸蝦米雙層容錯（無效碼鄰鍵容錯＋形近字詞庫提示）

## 目標

在保留嘸蝦米「一碼一字」手感與 `LIU-004`／`LIU-005` 既有行為的前提下，為鍵盤方案 `3`（嘸蝦米）補齊毫秒級雙層容錯：手滑打成無效碼時提供鄰鍵候選，打成合法錯別字（如「引擊→引擎」）時利用台灣詞庫與詞包反向查出形近字並附於候選尾端供按鍵一鍵選取。

1. **詞庫前綴查詢（`core/src/lib.rs`）**：
   - 在 `Lexicon` 新增 `pub fn words_with_prefix(&self, prefix: &str, max_results: usize) -> Vec<String>`：
     - 利用 `Core::by_word` 與 `Layer::by_word` 依 UTF-8 位元組排序的特性，以二分搜尋（`partition_point`）定位所有以 `prefix` 開頭且長度嚴格大於 `prefix` 的詞條，合併去重後最多回傳 `max_results` 筆（例如 64 筆）。
     - 若 `prefix` 為空或 `max_results == 0`，直接回傳空 `Vec`。

2. **鄰鍵碼表反查與形近字詞庫提示（`core/src/liu.rs`）**：
   - 新增常數 `pub const LIU_FUZZY_MAX_CANDS: usize = 5;`。
   - 在 `LiuTable` 新增 `pub fn adjacent_key_candidates(&self, code: &str, max_cands: usize) -> Vec<String>`：
     - 依標準 QWERTY 鍵盤同列左右相鄰鍵表（`q`–`p`、`a`–`l`、`z`–`m` 與 `,`↔`.`），對 `code`（限 2～4 碼）逐字元替換為左右相鄰鍵，查詢 `self.candidates(&alt)` 並去重回傳候選字（上限 `max_cands`）。
   - 新增靜態繁體高頻形近字混淆群組表（至少涵蓋 `擊擎`、`己已巳`、`未末`、`辨辯辦瓣`、`拆折析`、`候侯`、`徒徙陡`、`博搏縛`、`即既`、`具俱`、`微徵`、`厲勵`、`竟競`、`概慨`、`拔撥`、`歷曆`、`廷延`、`戌戍戊戎`、`哀衰衷`、`段鍛` 等常見繁體易混字）與公開查詢函式 `pub fn are_confusable(a: char, b: char) -> bool`（相同字元回 `false`，同群組不同字元回 `true`）。
   - 新增 `pub fn confusable_lexicon_suggestions(left_context: &str, cands: &[String], has_word: impl Fn(&str) -> bool, words_with_prefix: impl Fn(&str) -> Vec<String>) -> Vec<String>`：
     - 取 `left_context` 尾端最後 1 個漢字 `prev`（若尾端非漢字則回空）；
     - 僅當 `cands` 非空且所有 `prev + cand` 皆不在詞庫（`!has_word`）時，檢查 `words_with_prefix(&prev)` 中的 2 字詞：若某詞的第 2 個漢字 `alt` 與任一單字候選 `cand` 互為形近字（`are_confusable`）且不在 `cands` 中，則收入建議清單（去重，最多回傳 3 個）。

3. **組字器與核心引擎接線（`core/src/liu_composer.rs`、`core/src/engine.rs`）**：
   - 在 `LiuComposer` 的候選刷新流程中，補入雙層容錯回呼（保留原有 `key`、`key_batch`、`key_with_english` 簽名相容，或新增 `key_full` 讓 `Engine::key()` 呼叫）：
     - **第一層（無效碼鄰鍵容錯）**：當 `!english_run`、`table.candidates(&buf)` 為空、`!known_english(&buf)`（維持 `LIU-005` 優先權：命中 `english.tsv` 的詞不觸發容錯）且 `(2..=4).contains(&buf.len())` 時，以 `table.adjacent_key_candidates(&buf, 24)` 取得鄰鍵候選，先依 `lexicon_word_bonus > 0`（與前文成詞優先）排序截斷至 `LIU_FUZZY_MAX_CANDS`（5 個），再走既有 `rerank_scores` 批次評分。
     - **第二層（形近字詞庫提示）**：當 `!english_run` 且碼表有命中中文候選（`!cands.is_empty()`）時，呼叫 `confusable_lexicon_suggestions`，將命中的形近字附於中文候選之後（英文撞碼項之前或之後皆可，但絕不搶占第 1 位空白鍵直出，且不重複加入）。
   - `Engine::key()` 方案 3 分支接上 `self.lex.has_word` 與 `self.lex.words_with_prefix(p, 64)`。
   - `Engine::pick()` 在關閉混打刷新候選時，維持原有候選一致性，不影響 `LIU-005` 的 `pick` 回歸測試。

## 案例

1. **詞庫前綴查詢**：詞庫含 `引擎`、`引導`、`其他`（含詞包層 `引爆`）→ `words_with_prefix("引", 10)` 包含 `引擎`、`引導`、`引爆`，不含 `其他` 與單字 `引`。
2. **第一層無效碼鄰鍵容錯**：碼表含 `ab 晶`，按無效 2 碼 `av`（`v` 鄰鍵為 `b`）且 `av` 不在英文表 → 候選包含 `晶`，按 `Space` 可送出 `晶`；按 `z`（1 碼）不觸發容錯，仍維持無候選。
3. **無效碼優先權不破壞 `LIU-005`**：碼表無 `the`、英文表有 `the`、`english_enabled = true` → 按 `the` 再按 `Space` 仍直接送出 `"the"`，不會被鄰鍵容錯搶走。
4. **第二層形近字詞庫提示（「引擊→引擎」）**：詞庫含 `引擎`、`引導`（不含 `引擊`），碼表含 `ch 擊` → `left_context = "引"` 時按 `ch`，候選為 `["擊", "擎"]`；按 `Space` 仍送出 `"擊"`（不亂改原字），按 `2` 則送出 `"擎"`。
5. **已成詞不誤觸形近字提示**：詞庫含 `引導` 與 `引擎`，若 `left_context = "引"` 且碼表候選本身包含 `導` → 不附加形近字提示，候選維持原本清單。
6. **標點結尾不誤觸形近字提示**：`left_context = "引。"` 時按 `ch` → 候選僅有 `["擊"]`，不附 `"擎"`。
7. **既有測試全過**：`policy.json` 內定義的 `test_argv`（`core`、`shanjie-win-proto`、`shanjie-tip`、`shanjie-host` 的 `liu` 測試）全數通過。

## 不處理

- 不改動 `core/src/tinylm.rs`、`core/src/ffi.rs`、`windows/tip/`、`windows/host/`。
- 不做自動覆寫已送出文字（僅透過候選列附帶提示讓使用者按數字鍵選取）。
- 不做整句暫存解碼、不做外掛大型字形模型或連網下載字表。
- 不改動方案 0～2（注音、拼音、小鶴雙拼）任何行為。

## 共用模組

- `core/src/lib.rs`：僅新增唯讀查詢函式 `Lexicon::words_with_prefix`，不改動既有結構與載入邏輯。
- `core/src/engine.rs`：僅修改 `Engine::key()` 方案 3 分支與補測試；方案 0～2 不改。
- 不觸碰 `core/src/tinylm.rs`。

## 風險

- 等級：低
- 說明：純本機詞庫與碼表查詢擴充，無網路、權限、個資或外部相依；候選提示置於既有候選尾端，不改變空白鍵預設出字手感，且透過前綴查詢上限（64 筆）與鄰鍵粗篩上限（5 筆）確保單鍵延遲壓在毫秒級。

## 澄清定案

- 來源：Atis 2026-12-15 拍板「全預設」與「選項 B 例外走委外閘道」：
  1. 無效碼優先權：命中 `english.tsv` 或超過 4 碼優先轉英文；不在英文表且 2～4 碼才觸發鄰鍵容錯。
  2. 形近字詞庫提示：僅於候選尾端提示，不自動覆寫原字。
- 驗證指令：`cargo +stable-x86_64-pc-windows-msvc test -p core -p shanjie-win-proto -p shanjie-tip -p shanjie-host --lib --bins liu`。
