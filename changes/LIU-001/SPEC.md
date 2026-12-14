# SPEC: LIU-001 嘸蝦米碼表載入與上下文重排核心模組

## 目標

在 `core/src/liu.rs` 新增純 Rust 模組（不新增任何 crate 依賴），提供嘸蝦米碼表解析與「依上下文重排同碼候選字」功能，並在 `core/src/lib.rs` 加一行 `pub mod liu;` 註冊。本單只做核心函式與單元測試，不接引擎按鍵流程。

1. **碼表解析 `LiuTable::parse(text: &str) -> LiuTable`**：
   - 讀 `.cin` 格式：只處理 `%chardef begin` 與 `%chardef end` 之間的行；其他區段（`%keyname` 等）一律略過。
   - 每行以第一個空白或 Tab 切成 `碼` 與 `字`；`碼` 轉小寫；空行、以 `#` 開頭的行、切不出兩欄的行略過。
   - 同一個碼的候選字保留檔案出現順序；同碼同字重複出現只留第一次。
2. **查詢 `LiuTable::candidates(&self, code: &str) -> &[String]`**：碼轉小寫後查表，查無回傳空切片。`LiuTable::len(&self) -> usize` 回傳碼的數量。
3. **重排 `rerank(cands: &[String], left_context: &str, score: impl Fn(&str, &str) -> f64, delta: f64) -> Vec<String>`**：
   - `score(left_context, cand)` 由呼叫端注入（正式環境接 `TinyLm::ll_many`，測試用假函式），本模組不得直接載入模型檔。
   - 候選數 0 或 1：原樣回傳。
   - 計算每個候選的分數；分數最高者為 j（同分取原序較前者）。只有 `score[j] - score[0] >= delta` 時，才把 j 移到第一位；其餘候選維持原相對順序。否則原樣回傳。
   - `delta` 為負數或非有限值（NaN、無限大）時視同 `0.0`；任一分數非有限值時原樣回傳。
4. **單元測試**：放在 `core/src/liu.rs` 內的 `#[cfg(test)] mod tests`，涵蓋下列全部案例。

## 案例

1. 碼表文字 `"%gen_inp\n%chardef begin\na 對\na 夕\nab 晶\n%chardef end\n"` → `candidates("a") == ["對","夕"]`、`candidates("AB") == ["晶"]`、`len() == 2`。
2. 同碼同字重複：`a 對` 出現兩次 → `candidates("a") == ["對"]`。
3. 查無碼 `candidates("zzz")` → 空切片。
4. `rerank(["對","夕"], "今", 假分數{對:-3.0, 夕:-1.0}, 0.5)` → `["夕","對"]`。
5. 同上但 `delta = 5.0` → 原樣 `["對","夕"]`。
6. 三個候選 `["甲","乙","丙"]`，分數 `{甲:-2, 乙:-2, 丙:-0.5}`、`delta=0.1` → `["丙","甲","乙"]`。
7. 單一候選、空候選 → 原樣回傳；分數含 `f64::NAN` → 原樣回傳；`delta = -1.0` 視同 `0.0`。

## 不處理

- 不修改 `core/src/engine.rs`、`core/src/ffi.rs`、`core/src/tinylm.rs` 與任何 `windows/`、`macos/`、`linux/` 檔案。
- 不實作按鍵分派、鍵盤方案切換、VRSF 選字、TSF 前端設定。
- 不附帶任何嘸蝦米碼表檔案進版控。

## 共用模組

- `core/src/lib.rs`：只新增一行 `pub mod liu;`，不改其他內容。

## 風險

- 等級：低
- 非高風險：純記憶體字串處理與排序函式加離線單元測試，不讀檔、不連網、不涉及權限或個資。

## 澄清定案

- 來源：Atis 2026-12-14 拍板方案 A（先做 Windows 版嘸蝦米同碼字選字），本單為第一張垂直小單。
- 驗證指令：`cargo test -p core --lib liu` 全部通過。
