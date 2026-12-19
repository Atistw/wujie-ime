# AND-FLOAT-1 浮動鍵盤幾何與儲存（wujie-ime #28 之一）

## 目標
- 為 Android 浮動鍵盤模式提供純函式幾何計算與偏好儲存，供後續 AND-FLOAT-2 視窗整合使用。不處理：ShanjieImeService、CandidateBarView、KeyboardCanvasView、AndroidManifest 等既有檔案，以及執行期視窗行為。
- 新增 `android/app/src/main/java/com/shanjie/ime/FloatingGeometry.kt`：
  - `clamp(fx: Float, fy: Float): Pair<Float, Float>`：夾到 [0,1]，NaN/Inf 視為預設值 (0.5, 1.0)。
  - `boxRect(usable: Rect, boxW: Int, boxH: Int, fx: Float, fy: Float): Rect`：left = usable.left + round((usable.width-boxW)*fx)，top 同理；方框比可用區寬或高時該軸置中（可為負位移但不超過一半）。
  - `fractionFromDrag(usable: Rect, boxW: Int, boxH: Int, left: Int, top: Int): Pair<Float, Float>`：boxRect 的反函式，結果再 clamp；可動範圍為 0 時回 0.5。
  - `touchRegionRect(box: Rect): Rect`：回傳方框矩形複本（保留未來擴張邊距用，預設 0）。
  - `floatWidth(usableW: Int, minPx: Int): Int = min(usableW, max(minPx, round(usableW*0.70)))`。
  - 為可單元測試，Rect 用本檔自訂 `data class IRect(left, top, right, bottom)`，不依賴 android.graphics.Rect。
- 新增 `android/app/src/main/java/com/shanjie/ime/FloatingPrefs.kt`：包 SharedPreferences（名稱沿用 ShanjieImeService 的 PREFS_NAME，由建構子傳入 SharedPreferences 介面），鍵：`float_mode_p`/`float_mode_l`（Boolean，預設 false）、`float_fx_p`/`float_fx_l`、`float_fy_p`/`float_fy_l`（Float，預設 0.5/1.0）。API：`load(landscape): FloatState(mode, fx, fy)`、`save(landscape, state)`；讀到越界或 NaN 回預設。
- 新增 `android/app/src/test/java/com/shanjie/ime/FloatingGeometryTest.kt`、`FloatingPrefsTest.kt`（用假 SharedPreferences 或 Map 實作）。

## 案例
- usable=(0,0,1000,2000)、box 700x600、fx=0、fy=0 → (0,0,700,600)；fx=1,fy=1 → (300,1400,1000,2000)。
- fractionFromDrag 拖到 left=-50、top=5000 → (0,1)。
- boxRect→fractionFromDrag 來回換算誤差 ≤ 1px/對應比例。
- 方框 1200 寬 > usable 1000 → 水平置中 left=-100。
- 直向存 (true,0.2,0.3)、橫向存 (false,0.8,0.9)，各自讀回不互相覆蓋。
- 偏好存 NaN 或 1.7 → 讀回預設 (0.5,1.0)。
- floatWidth(1000, 280)=700；floatWidth(300, 280)=280；floatWidth(200, 280)=200。

## 驗收
- `cd android && ./gradlew :app:testDebugUnitTest` 全過（含既有測試）。
- git diff 只含上述 4 個新檔；零既有檔案修改；無網路權限變更。

## 共用模組
- 無既有共用模組變更；新增 `FloatingGeometry.kt`（IRect、幾何純函式）將由 AND-FLOAT-2 的 ShanjieImeService 呼叫，`FloatingPrefs.kt` 沿用 ShanjieImeService 的 SharedPreferences 名稱 PREFS_NAME（由呼叫端傳入，本檔不寫死）。

## 畫面與欄位清單
- 本單無畫面變更。儲存欄位：
- `float_mode_p` / `float_mode_l`：Boolean，直向/橫向是否浮動，預設 false。
- `float_fx_p` / `float_fx_l`：Float，水平位置比例 [0,1]，預設 0.5。
- `float_fy_p` / `float_fy_l`：Float，垂直位置比例 [0,1]，預設 1.0。

## 運維與呼叫契約
- 狀態歸屬：浮動模式與位置僅存於本機 SharedPreferences，由 FloatingPrefs 唯一讀寫；直向/橫向各自一組，互不覆蓋。
- 冪等策略：save 為整組覆寫，同值重複寫入結果相同；load 為純讀取無副作用；幾何函式為純函式。
- 錯誤與日誌：越界、NaN、Inf 或型別錯誤時回預設值，不拋例外；本單不寫日誌，不記錄使用者輸入內容。
- 運行入口：本單無運行入口，僅由單元測試 `./gradlew :app:testDebugUnitTest` 呼叫；AND-FLOAT-2 起由 ShanjieImeService 呼叫。

## 風險
- 等級：低。純新增、無呼叫端。

## 不處理
- 視窗高度、onComputeInsets、觸控區域套用（屬 AND-FLOAT-2）。
- 拖曳把手與工具列浮動切換鈕（屬 AND-FLOAT-2）。
- 鍵盤縮窄後的觸控校準調整（屬實機觀察項）。
