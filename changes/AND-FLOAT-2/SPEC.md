# AND-FLOAT-2 浮動鍵盤視窗整合與切換（wujie-ime #28 之二）

## 目標
- 把 AND-FLOAT-1 已合併的 FloatingGeometry.kt、FloatingPrefs.kt 接進輸入法視窗，提供「浮動／固定」兩種模式。固定模式行為與現行版本相同。
- 新增 `android/app/src/main/java/com/shanjie/ime/FloatingWindowState.kt`（純 Kotlin，不依賴 android.*，可單元測試）：
  - `data class FloatInsetsPlan(val contentTop: Int, val visibleTop: Int, val touchable: IRect?)`：touchable 為 null 表示沿用整窗觸控（固定模式）。
  - `fun plan(floating: Boolean, windowH: Int, box: IRect?, keyboardTop: Int): FloatInsetsPlan`：
    - floating=true 且 box 不為 null：contentTop = visibleTop = windowH（App 不被推上或縮小），touchable = FloatingGeometry.touchRegionRect(box)。
    - 其餘情況：contentTop = visibleTop = keyboardTop，touchable = null。
  - `fun effectiveFloating(saved: Boolean, compactHardware: Boolean): Boolean = saved && !compactHardware`（外接實體鍵盤時強制固定）。
  - `fun toggled(state: FloatState): FloatState = state.copy(mode = !state.mode)`（位置比例保留）。
- 修改 `android/app/src/main/java/com/shanjie/ime/ShanjieImeService.kt`：
  - onCreate 建立 `FloatingPrefs(getSharedPreferences(PREFS_NAME, MODE_PRIVATE))`。
  - onCreateInputView（現行第 214–332 行）：最外層改為 FrameLayout；既有 LinearLayout（候選列＋鍵盤，以下稱「鍵盤方框」）放在其中。
    - 固定模式：FrameLayout 高度 WRAP_CONTENT、鍵盤方框寬 MATCH_PARENT、貼底，畫面與 padding 計算（applyContainerPadding，第 166–174 行）維持現狀。
    - 浮動模式：輸入法視窗與 FrameLayout 改為 MATCH_PARENT 高度（呼叫 `window?.window?.setLayout(MATCH_PARENT, MATCH_PARENT)`，並把 input view 父層的 LayoutParams 高度設為 MATCH_PARENT）；鍵盤方框寬度 = FloatingGeometry.floatWidth(可用寬, dpPx(280f))，位置 = FloatingGeometry.boxRect(可用區, 寬, 高, fx, fy)；可用區 = 視窗扣掉 lastInsetLeft/Right/Bottom 與狀態列高度。
    - 鍵盤方框頂端加一條拖曳把手（高 16dp、寬同方框，中間一條 32dp×4dp 圓角短橫線）。拖曳時即時更新方框位置；放開時以 FloatingGeometry.fractionFromDrag 換算比例並 FloatingPrefs.save(當前方向, …)。
  - 覆寫 `onComputeInsets(outInsets)`：呼叫 FloatingWindowState.plan 取得結果；touchable 不為 null 時設 `outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION` 並把 touchableRegion 設為該矩形；否則呼叫 super 並保持現行行為。
  - updateKeyboardVisibility（第 120–126 行）與 onConfigurationChanged（第 128–136 行）：依 effectiveFloating 重新套用版面；轉向時改讀該方向的 FloatState。
  - 外接實體鍵盤（isCompactHardwareMode 為真）時一律固定模式，不讀也不改寫已存的浮動設定。
- 修改 `android/app/src/main/java/com/shanjie/ime/CandidateBarView.kt`：
  - 新增 `var onToggleFloating: (() -> Unit)? = null` 與按鈕 floatBtn，放在 actionContainer 的 voiceBtn 之後、keyboardBtn 之前，樣式比照 pasteBtn（第 90–98 行）。文字：固定模式顯示「浮」、浮動模式顯示「固」，浮動時用 makeActionPillBg(active = true)。
  - 新增 `fun setFloating(floating: Boolean)` 更新按鈕外觀；`setCompactHardwareMode(true)` 時隱藏 floatBtn。
  - refreshOrientation 把 floatBtn 一併套用字級與 padding。
- 新增 `android/app/src/test/java/com/shanjie/ime/FloatingWindowStateTest.kt`。

## 案例
- plan(floating=true, windowH=2400, box=(150,1600,850,2300), keyboardTop=1700) → contentTop=2400、visibleTop=2400、touchable=(150,1600,850,2300)。
- plan(floating=false, windowH=2400, box=任意, keyboardTop=1700) → contentTop=1700、visibleTop=1700、touchable=null。
- plan(floating=true, windowH=2400, box=null, keyboardTop=1700) → 等同固定模式結果。
- effectiveFloating(saved=true, compactHardware=true)=false；(true,false)=true；(false,false)=false。
- toggled(FloatState(false,0.2,0.3)) = FloatState(true,0.2,0.3)；再 toggled 一次回原值。

## 驗收
- `cd android && ./gradlew :app:testDebugUnitTest --rerun` 全過（含既有 70 支）。
- git diff 只含：新增 FloatingWindowState.kt、FloatingWindowStateTest.kt，修改 ShanjieImeService.kt、CandidateBarView.kt；FloatingGeometry.kt、FloatingPrefs.kt、KeyboardCanvasView.kt、AndroidManifest.xml 不改動；無權限變更。
- 固定模式程式路徑：onComputeInsets 在 touchable 為 null 時直接呼叫 super，不另外設值。

## 共用模組
- 呼叫 AND-FLOAT-1 的 FloatingGeometry（boxRect、fractionFromDrag、touchRegionRect、floatWidth、IRect）與 FloatingPrefs（load、save、FloatState），不修改這兩檔。
- SharedPreferences 名稱沿用 ShanjieImeService.PREFS_NAME。

## 畫面與欄位清單
- 候選列新增按鈕「浮／固」：位置在「語音」之後、「鍵盤」之前；外接實體鍵盤時隱藏。
- 浮動模式鍵盤方框：寬度為可用寬的 70%（下限 280dp，不超過可用寬）；頂端拖曳把手 16dp。
- 儲存欄位沿用 AND-FLOAT-1：float_mode_p/l、float_fx_p/l、float_fy_p/l，本單不新增欄位。

## 運維與呼叫契約
- 狀態歸屬：浮動模式與位置由 FloatingPrefs 讀寫；ShanjieImeService 只在切換鈕按下與拖曳放開時寫入，其餘時機只讀。
- 冪等策略：切換鈕每按一次反轉 mode 並整組 save；拖曳放開重算比例後整組 save，同位置重複放開結果相同。
- 錯誤與日誌：setLayout 或 onComputeInsets 發生例外時以 runCatching 包住並退回固定模式，Log.w(TAG, …) 只記例外類別名稱，不記錄使用者輸入內容。
- 運行入口：ShanjieImeService.onCreateInputView、onComputeInsets、onConfigurationChanged、CandidateBarView.onToggleFloating。

## 風險
- 等級：高（看板二級分流採保守分類；原規格風險評估維持中）。
- 等級：中。改動輸入法主視窗版面與觸控區域。
- 小米 HyperOS 若不允許輸入法視窗撐滿全螢幕，退路為「縮窄＋僅左右拖曳」，留待 AND-FLOAT-3 實機結果再決定，本單不實作退路。

## 不處理
- 鍵盤縮窄後的觸控校準調整（TouchCalibration 不改）。
- 浮動方框縮放、透明度、記住寬度。
- 實機測試（屬 AND-FLOAT-3，由使用者以小米 14 測 Windows App 遠端桌面與 LINE）。
