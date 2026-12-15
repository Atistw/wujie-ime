# SPEC: AND-002-1 安卓輸入法 Gradle 專案骨架、JNI 橋接整合與資料／碼表儲存層

## 目標

在 `android/` 下建立「善解嘸蝦米安卓版」最小可行輸入法的第一張垂直切片：完成 Android Gradle 專案骨架、接上既有 `android/jni-bridge/kotlin/com/shanjie/ime/ShanjieBridge.kt` 介面（單一來源不複製），並實作兩個可於 JVM 單元測試驗證的資料與碼表儲存元件，讓後續 AND-002-2（輸入法服務與自繪鍵盤）與 AND-002-3（設定頁與檔案挑選器匯入）能直接在其上開發。

1. **Android Gradle 專案骨架（`android/`）**：
   - 使用本機既有 `C:\Tools\gradle-8.11.1\bin\gradle.bat wrapper --gradle-version 8.11.1` 生成標準 `gradlew`、`gradlew.bat` 與 `gradle/wrapper/`。
   - 建立 `android/settings.gradle.kts`、`android/build.gradle.kts`、`android/gradle.properties`、`android/app/build.gradle.kts`、`android/app/src/main/AndroidManifest.xml`。
   - 設定 `applicationId = "com.shanjie.ime"`、`minSdk = 26`、`targetSdk = 35`、`compileSdk = 35`、AGP `8.7.3`、Kotlin `2.0.21`、純傳統 Android View（不引入 Jetpack Compose）。
   - `packaging { jniLibs { useLegacyPackaging = false } }` 以保持 Android 15+ 16 KB 頁面段對齊相容。
   - 透過 `sourceSets["main"].java.srcDirs("../jni-bridge/kotlin")` 直接掛載既有的 `ShanjieBridge.kt`，不得另行複製一份造成介面漂移。
   - `AndroidManifest.xml` 嚴禁宣告 `android.permission.INTERNET` 或任何網路權限（純離線隱私紅線）。
   - 更新根目錄或 `android/.gitignore`，忽略 `android/.gradle/`、`android/app/build/`、`android/local.properties`、`android/dist/`、`android/app/src/main/assets/shanjie-data/`、`android/app/src/main/jniLibs/`。

2. **資料資產首次解壓器 `DataAssetExtractor`（`android/app/src/main/java/com/shanjie/ime/DataAssetExtractor.kt`）**：
   - 抽象來源介面（例如 `AssetSource`，提供列出相對路徑與開啟 `InputStream`），讓正式執行接 `AssetManager`、單元測試可直接用記憶體或暫存目錄測。
   - `ensureExtracted(targetDir: File, bundleVersion: String, source: AssetSource): ExtractResult`：
     - 若 `targetDir/bundle.version` 內容與 `bundleVersion` 相符且必要目錄存在，直接回傳 `AlreadyUpToDate` 不重複複製。
     - 複製每個檔案時先寫入 `.tmp` 再原子更名；嚴格驗證相對路徑不得包含 `..` 或跳出 `targetDir`（路徑穿越直接拋 `IllegalArgumentException`）。
     - 全部檔案複製成功後才寫入 `bundle.version`，避免中途失敗留下半套狀態。

3. **使用者自備碼表儲存 `LiuTableStore`（`android/app/src/main/java/com/shanjie/ime/LiuTableStore.kt`）**：
   - 管理私有目錄下的 `liu/liu.cin`（提供 `tableFile(): File`、`isImported(): Boolean`）。
   - `importFromStream(input: InputStream): ImportResult`：
     - 驗證串流為有效 UTF-8 `.cin` 內容：必須同時包含 `%chardef begin` 與 `%chardef end`，且區間內至少存在 1 筆有效「碼 + 空白/Tab + 字」條目；格式不符時回傳失敗結果且不覆蓋既有檔案。
     - 驗證通過後先寫入同目錄暫存檔再原子替換為 `liu/liu.cin`，回傳成功與有效條目數。
   - `clear()` 可清除已匯入的 `liu.cin`。

## 畫面與欄位清單

本單不實作畫面、頁籤或按鈕。以下定義後續切片的顯示欄位與操作對應；本單只驗收底層回傳值及檔案狀態，不驗收畫面。

- **資料包狀態欄位（AND-002-2）**：`ensureExtracted(...)` 回傳 `Extracted` 或 `AlreadyUpToDate` 時顯示「資料已就緒」；解壓拋出例外時顯示「資料準備失敗」，不得顯示就緒。
- **碼表狀態欄位（AND-002-2／AND-002-3）**：依 `isImported()` 顯示「已匯入」或「未匯入」。未匯入時，AND-002-2 顯示提示條並採英文直出。
- **匯入結果與有效條目數欄位（AND-002-3）**：`importFromStream(...)` 成功時顯示「匯入成功」及本次 `entryCount`；格式驗證失敗時顯示「碼表格式不符，未更換既有碼表」，不顯示本次成功筆數。
- **判案資訊區塊（AND-002-3）**：分開呈現「目前碼表狀態」與「本次匯入結果」。例如原有合法碼表、本次選了空表，須同時顯示「已匯入」與「本次匯入失敗」。
- **按鈕與對應動作（AND-002-3）**：「選擇並匯入碼表」開啟系統檔案挑選器，取得串流後呼叫 `importFromStream(...)`；取消挑選時不呼叫、不更動碼表。「清除碼表」呼叫 `clear()`，再以 `isImported()` 重新判定顯示狀態。

## 案例

1. **Gradle 專案建置與純離線檢查**：
   - 執行 `gradlew.bat :app:testDebugUnitTest :app:assembleDebug` 退出碼為 0，產出 `app-debug.apk`。
   - `AndroidManifest.xml` 不含 `INTERNET` 權限；`ShanjieBridge` 類別由 `app` 模組直接引用編譯通過。
2. **DataAssetExtractor 首次解壓、重入略過與防路徑穿越**：
   - 首次呼叫 `ensureExtracted`：所有來源檔完整落盤、`bundle.version` 寫入成功，回傳 `Extracted`。
   - 相同 `bundleVersion` 第二次呼叫：直接回傳 `AlreadyUpToDate` 且不重寫檔案。
   - 更換新 `bundleVersion`：重新解壓並更新 `bundle.version`。
   - 來源路徑含 `../evil.txt`：拒絕寫入並拋出 `IllegalArgumentException`，不建立 `targetDir` 外任何檔案。
3. **LiuTableStore 匯入驗證與原子替換**：
   - 初始空目錄：`isImported()` 回傳 `false`。
   - 匯入合法 `.cin` 片段（含 `%chardef begin`、`ix 我`、`%chardef end`）：回傳成功、`entryCount == 1`、`isImported()` 變為 `true`。
   - 匯入缺 `%chardef begin` 或空表內容：回傳失敗，且已存在的合法 `liu.cin` 維持原樣不被破壞。
4. **既有 Rust 測試回歸不破壞**：
   - `cargo test -p core -p shanjie-win-proto -p shanjie-tip -p shanjie-host --lib --bins liu`（65 項）與 `cargo test -p jni-bridge`（3 項）維持全數通過。

## 不處理

- 不實作 `InputMethodService`、鍵盤畫布、候選字列、地球鍵與 123 數字頁（留給 AND-002-2）。
- 不實作設定頁 Activity 與系統檔案挑選器（SAF）畫面（留給 AND-002-3）。
- 不修改 `core/`、`windows/` 或 `android/jni-bridge/src/` 任何既有 Rust 程式碼與 JNI 簽章。
- 不將 185 MB 資料包或 `libshanjie_android.so` 提交進 Git 版控。

## 共用模組

- 無

## 風險

等級：低

非高風險：執行期僅寫入 App 私有目錄的資產與碼表檔案，不涉及資料庫寫入、權限擴張、對外服務或使用者輸入蒐集。資產路徑須在寫入前驗證，避免寫出目標目錄；碼表須先通過格式驗證才可原子替換，無效匯入不得破壞既有檔案。離線要求以合併後的 Manifest 驗證。

- **執行環境變數繼承**：若 Agent Bus 跑手啟動時尚未繼承新設定的使用者環境變數，執行 Gradle 前請顯式指定 `JAVA_HOME=C:\Tools\jdk-17` 與 `ANDROID_HOME=C:\Android\sdk`（並於工作區本地產生 `android/local.properties` 寫入 `sdk.dir=C\:\\Android\\sdk`，該檔已被 `.gitignore` 排除，不可提交進 Git）。
- **Gradle Wrapper 二進位檔**：不可手寫 `gradle-wrapper.jar`，務必呼叫本機已安裝的 `C:\Tools\gradle-8.11.1\bin\gradle.bat wrapper --gradle-version 8.11.1` 生成。
- **純離線隱私紅線**：禁止在 Manifest 或依賴中帶入 `android.permission.INTERNET`；須確認合併後的 Manifest 未因依賴而新增任何網路權限。

## 澄清定案

- 本單為 AND-002（3 張垂直切片）的第 1 張，已與使用者確認：
  1. 專案採純傳統 Android View 框架，不引入 Jetpack Compose。
  2. 資料包採 App 資產於首次啟動解壓至私有目錄的策略（本單先完成解壓機制與單元測試，大型資料資產檔本身不進 Git）。
  3. 未匯入 `liu.cin` 前不崩潰，由 `LiuTableStore.isImported()` 提供明確狀態給上層切換提示條與英文直出模式。
  4. `policy.json` 維持既有 Rust 測試閘道不動，本單額外要求 `./gradlew.bat :app:testDebugUnitTest :app:assembleDebug` 通過。

## 執行環境與避雷備註（重跑補註）
- 本機 `C:\Android\sdk\platforms\android-35`（含完整 `android.jar` 與 `source.properties`）、`build-tools\35.0.0`、`C:\Tools\jdk-17`、`C:\Tools\gradle-8.11.1` 皆已完整就位；請直接使用 `ANDROID_HOME=C:\Android\sdk` 與 `JAVA_HOME=C:\Tools\jdk-17`，**切勿**另行下載或重抓 Android SDK。
- 執行 `cargo test` 時**切勿覆寫 `CARGO_TARGET_DIR`**（請沿用環境預設共用編譯快取），避免在隔離工作樹重編全套 Rust 依賴導致 900 秒逾時。
- 若產生 `android/local.properties`，請確保其列入 `.gitignore` 且不提交進版本庫。
