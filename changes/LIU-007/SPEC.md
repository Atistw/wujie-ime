# SPEC: LIU-007 嘸蝦米備援前文（讀不到游標前文字時，用本輸入法剛送出的字）

## 目標

LINE 電腦版等 Qt6 程式交給 TSF 的文件在游標前永遠是空的：`read_left_context`（`windows/tip/src/doc.rs`）的 `ShiftStart` 呼叫成功但移動量為 0，從文件開頭 `ShiftStartToRange` 也只讀到 0 字元（量測證據：Gitea wujie-ime#18，兩輪共 32 次 0 成功；記事本對照組讀得到）。結果嘸蝦米在這類程式裡永遠沒有前文，例如打「自」送出後再打「己」，預設排序出「已」。

本單讓 Windows TIP 在**嘸蝦米方案（`key_scheme == 3`）**下，於同一個 `ITfContext` 記住本輸入法剛送出的最後 2 個 Unicode 字元（含標點），當讀前文得到「呼叫成功但游標前 0 字」時，改用這份記憶當前文送給常駐程序。任何可能讓游標移動、或讓記憶失真的事件都清掉並歸零這份記憶。

1. **讀前文結果分型（`windows/tip/src/doc.rs`）**
   - `read_left_context` 改為回傳三種結果（名稱可自訂，例如 `LeftRead`）：
     - `Text(Vec<u16>)`：照現行流程讀到並經 `leftctx::sanitize_left_context` 清理後的前文（可為空，例如清理後無內容）。
     - `ZeroBeforeCaret`：僅限 `ShiftStart` 呼叫**成功**且 `moved == 0` 這一個出口。
     - `Unavailable`：其餘所有失敗出口（密碼欄、`GetSelection` 失敗、`range_is_sensitive`、`Clone`／`Collapse` 失敗、`ShiftStart` 回錯誤、`GetText` 失敗）。
   - 現有所有隱私閘門與歸零行為一律保留，順序不變。

2. **備援記憶與判斷（純邏輯，`windows/tip/src/leftctx.rs`）**
   - 新增常數 `pub const LIU_FALLBACK_CHARS: usize = 2;`。
   - 新增不 derive `Debug` 的結構（例如 `CommitTail`），只存最多 `LIU_FALLBACK_CHARS` 個 Unicode 字元的 UTF-16：
     - `push_commit(&mut self, commit_utf16: &[u16])`：把送出文字接在既有記憶之後，只保留結尾 2 個 Unicode 字元（不切破代理對）；被丟掉的部分與暫存緩衝要歸零。
     - `clear(&mut self)`：內容以 0 覆寫後清空。
     - `Drop` 時同樣歸零。
   - 新增純函式 `pub fn choose_left_context(read: LeftRead, tail: &CommitTail, liu: bool, is_terminal: bool) -> Vec<u16>`：
     - `Text(v)` → 回傳 `v`（照舊，不看記憶）。
     - `ZeroBeforeCaret` 且 `liu == true` 且記憶非空 → 回傳 `sanitize_left_context(記憶, is_terminal)`。
     - 其餘情況 → 回傳空 `Vec`。

3. **接線（`windows/tip/src/tip.rs`）**
   - 每個 `TextService` 持有一份 `CommitTail` 及其所屬的 `ITfContext`（只接受同一個 context 的記憶，context 不同視為無記憶）。
   - **記錄時機**：`doc::apply` 成功套用且 `out.commit` 非空時呼叫 `push_commit`，但必須同時滿足以下條件，否則改為 `clear`：
     - `client::scheme() == Some(3)`；
     - `client::allows_left_context()` 為真；
     - `appinfo::process_info()` 存在且 `!privacy_blocked`、`!is_terminal`；
     - `last_field_sensitive` 為假。
   - **清除時機**（全部呼叫 `clear`）：
     - 現有每一處把 `last_char_kind` 設為 `LastCharKind::Unknown` 的地方（停用、失去焦點、`OnSetFocus` 換文件、輸入法未啟用、連線封鎖等）。
     - 任何不被本輸入法吃掉、直通給應用程式的按鍵（現有以 `cjk_spacing::passthrough_next_kind` 更新 `last_char_kind` 的分支），包括方向鍵、Home／End、PageUp／PageDown、Enter、Backspace、Delete、Tab、帶 Ctrl／Alt 的組合鍵，以及 ASCII 模式下直通的字母。例外（2026-12-18 量測後追加）：直通的 Backspace（不帶 Ctrl／Alt／Win）只用 `pop_char` 去掉最後一個字，去完為空才 `clear`，記憶最多保留八個字、送出仍只取最後兩個；LINE 實測打錯字按 Backspace 重打時，整段清掉會讓下一字失去前文。
     - `client::scheme()` 不是 `Some(3)` 時（切換方案）。
   - **使用時機**：兩處讀前文的呼叫點（`impl … read_left_context` 與 `OnKeyDown` 編輯工作階段內的讀取）改為先拿 `LeftRead`，再經 `choose_left_context(read, &tail, client::scheme() == Some(3), is_terminal)` 決定送出的 `left_context`。
   - 記憶內容不得寫入記錄、`OutputDebugString`、計時檔或任何協定以外的通道。

4. **規格文件（`docs/spec/windows-tip.md`）**
   - 在 §5.5 第 5 點（左文與隱私政策）補一段「嘸蝦米備援前文」：觸發條件、記憶長度、記錄條件、清除時機、已知限制（偵測不到輸入框內的滑鼠點擊）。

## 案例

1. **LINE 情境**：方案 3，送出「自」→ 下一次組字起點讀到 `ZeroBeforeCaret` → `choose_left_context` 回傳「自」→ 常駐程序收到 `left_context == "自"`。
2. **記事本情境（讀得到前文）**：讀到 `Text("今天自")` → 回傳「今天自」，記憶不參與。
3. **真的在文件開頭**：剛啟動、尚未送字，讀到 `ZeroBeforeCaret`，記憶為空 → 回傳空。
4. **按方向鍵後**：送出「自」，按 ← 直通給應用程式 → 記憶被清空 → 下一次 `ZeroBeforeCaret` 回傳空。
5. **非嘸蝦米方案**：方案 0（注音），送出「自」後 `ZeroBeforeCaret` → 回傳空，且記憶不記錄。
6. **截斷與標點**：依序送出「今天」「自」→ 記憶為「天自」；再送出「。」→ 記憶為「自。」，經 `sanitize_left_context` 後交給核心。
7. **代理對**：送出含擴充 B 區漢字（UTF-16 代理對）的文字，記憶保留結尾 2 個 Unicode 字元且不切破代理對。
8. **失敗出口不用備援**：讀到 `Unavailable`（例如密碼欄或 `ShiftStart` 回錯誤）時，即使記憶非空也回傳空。
9. **敏感欄位不記**：`last_field_sensitive == true` 時送字，記憶被清空而非更新。

## 不處理

- 不偵測輸入框內的滑鼠點擊或游標被應用程式自行移動（已知限制，寫進規格文件即可）。
- 不改常駐程序（`windows/host/`）、協定（`windows/proto/`）與核心（`core/`）。
- 不擴大記憶長度供語意重排使用（維持 2 個字元）。
- 不處理注音、拼音等其他方案。
- 不改 macOS、Linux、Android 端。
- 不做 LINE 實機驗收；合併後由主 session 在本機換上安裝版、於 LINE 實測。

## 共用模組

- `windows/tip/src/leftctx.rs`：`sanitize_left_context`、`FETCH_UTF16`、`token_allows_left_context`
- `windows/tip/src/doc.rs`：`read_left_context`、`apply`
- `windows/tip/src/client.rs`：`scheme`、`allows_left_context`
- `windows/tip/src/appinfo.rs`：`process_info`（`privacy_blocked`、`is_terminal`）
- `windows/tip/src/cjk_spacing.rs`：`passthrough_next_kind`（作為直通按鍵的判斷點，不改其行為）

## 風險

- 等級：高
- 隱私：本單首次在 TIP 記憶體中保存使用者送出的字元（最多 2 個 Unicode 字元）。`cjk_spacing.rs` 檔頭寫明「不存任何字元」，本單不改該模組，但整個 TIP 從此有一處存字。必須做到：
  - 只在現有前文閘門全部放行時記錄；
  - 清除與 `Drop` 時歸零；
  - 不 derive `Debug`；
  - 不寫入任何記錄或計時檔。
- 誤判：輸入框內滑鼠點擊無法偵測，最壞情況是下一個字的預設排序參考錯誤前文，使用者仍可從候選清單手動選字。不會寫入或刪除文件內容。
- 範圍擴散：讀前文結果分型後，兩個呼叫點都要改；漏改任一處會讓備援只在部分路徑生效。
- 測試能否被跑到：倉庫 `policy.json` 的 `test_argv` 以 `liu` 過濾測試名稱，本單所有新測試名稱必須以 `liu_` 開頭，否則流水線不會執行。

## 澄清定案

- 1A：只在讀前文得到「呼叫成功但游標前 0 字」、且同一個 context 有本輸入法剛送出的記憶時才用備援；讀得到前文的程式不會用到。
- 2A：記憶長度 2 個 Unicode 字元。原題寫「2 個漢字」，定稿細化為含標點的 2 個字元，好讓「。」之後的前文如實為無漢字結尾，與核心 `set_left_context("引。")` 的既有行為一致。
- 3A：接受滑鼠點擊偵測不到的缺口，寫進規格文件的已知限制。
- 4B：只在嘸蝦米方案（`key_scheme == 3`）生效。
- 新測試以 `liu_` 開頭命名，至少涵蓋案例 1、3、4、5、6、7、8、9 的純邏輯部分（`leftctx.rs` 單元測試）。
