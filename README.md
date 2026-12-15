# 嘸界輸入法（Wujie IME）

繁體中文 · [English](README.en.md)

> **上游致謝與分責聲明**
>
> 本專案基於 [Nanako0129](https://github.com/Nanako0129) 開發的開源專案 **[善解輸入法（BopoMola）](https://github.com/Nanako0129/BopoMola)**（Apache License 2.0）修改衍生，擴充自備碼表之嘸蝦米輸入支援與 Android 行動／平板輸入法實作。
>
> - 本專案為**非官方獨立衍生版本**，與原作者無從屬關係。
> - 使用本專案遇到的任何問題，請直接在本倉庫的 Issues 回報，**切勿打擾上游原作者**。
> - 如果你欣賞核心解碼引擎與整句重排設計，歡迎支持上游原作者：[BopoMola GitHub](https://github.com/Nanako0129/BopoMola) · [Patreon 贊助 Nanako0129](https://www.patreon.com/Nanako0129)。

---

## 專案定位與主要改動

**嘸界輸入法（Wujie IME）** 承襲善解輸入法的本機整句解碼與語言模型重排引擎，並針對嘸蝦米族群與 Android 平板／藍牙鍵盤情境加入以下衍生功能：

- **自備碼表嘸蝦米輸入**：支援匯入使用者自行準備的 `.cin` 碼表，搭配本機重排引擎提升選字準確度。
- **Android 專屬輸入法（`io.github.atistw.wujie.ime`）**：
  - 完整支援**藍牙／實體鍵盤**：自動切換貼底精簡候選列，無組字殘留字根，並支援 `Shift + Space` 或 `Ctrl + Space` 快速切換中／英打。
  - **候選列右側工具組**：一鍵切換 **中／英** 純英文直出、**繁／简** 轉換、剪貼簿 **貼上**、**語音輸入**，以及藍牙模式下的軟鍵盤展開鈕。
  - **聯想詞與自訂詞庫**：上字後自動推薦常見後續詞（如打「早」接「早安、早餐、早點」），並可在設定頁自行新增、管理或匯入詞庫。
  - **語音輸入與相容性診斷**：內建系統語音視窗直連與多引擎輪詢降級，對陸版補裝 Google 服務的平板也能穩定收音上字，設定頁附帶一鍵語音診斷工具。
  - **操作細節優化**：`123` 與 `,` 符號鍵位互換、底部安全留白避開系統輸入法切換鈕、支援觸控容錯與動態熱區。

> **碼表聲明**：本倉庫**不包含**任何商業或受著作權保護的嘸蝦米碼表檔案（`.cin`）。使用者需自行準備合法取得之碼表並透過設定頁匯入。

---

## Android 建置與安裝

1. 確認已備妥 Rust ARM64 Android JNI 函式庫與資料包（`android/dist/data`）。
2. 執行單元測試與打包 Debug APK：
   ```bash
   cd android
   ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```
3. 安裝 `android/app/build/outputs/apk/debug/app-debug.apk` 後，開啟「嘸界輸入法」設定頁：
   - 匯入你的 `liu.cin` 碼表。
   - 前往系統設定啟用「嘸界輸入法」。
   - 如需使用語音輸入，請於設定頁授權麥克風並點擊「直接測試系統語音視窗」確認可用。

---

## 授權與第三方致謝

- 本專案原始碼沿用上游 **[Apache License 2.0](LICENSE)** 授權發佈，詳細衍生修改清單見 [NOTICE](NOTICE)。
- 詞庫、語言模型與第三方元件之完整授權與出處保留於 [`LICENSES/`](LICENSES/) 與 [`LICENSES/data.md`](LICENSES/data.md)，包含 CC BY-SA 4.0、MIT、BSD 與教育部辭典相關條款。
