# 上游同步（BopoMola）

本倉庫衍生自上游 [Nanako0129/BopoMola](https://github.com/Nanako0129/BopoMola)（remote `upstream`），
嘸蝦米（Liu）核心、嘸界品牌與三平台外殼都是本倉庫的修改。**不要整包 merge 上游**：
上游的變更可能衝擊 Liu 組字、重排權重與品牌改寫，整包合併後無法分辨壞掉的是哪一邊。

## 節奏

- 每月一次（或上游出現標為 security／fix 的重大版本時），由一人負責盤點。
- 盤點範圍：`git log --oneline main..upstream/main` 中動到 `core/`、`windows/`、`macos/`、`linux/`、`data/` 的提交；
  只動上游文件或網站的提交可略過，但要記一筆「已看」。

## 分流（每筆都要有結論，不留「待評估」超過一個月）

| 結論 | 適用 | 動作 |
|---|---|---|
| 採 | 上游的 bug 修正、安全修正，或不與 Liu 相衝的引擎改進 | 摘取該提交的 diff，人工套用到本倉庫，跑 `policy.json` 的測試後開 PR |
| 擱置 | 依賴上游未採的基礎建設，或與 Liu 權重／碼表流程衝突 | 記下提交雜湊與理由，下個月再看 |
| 不採 | 與嘸界定位衝突（例如注音優先的預設行為） | 記下提交雜湊與理由，不再重看，除非上游行為改變 |

## 記錄

在 `docs/upstream-sync.md` 檔尾的盤點紀錄追加一節：盤點日期、上游 HEAD 雜湊、本倉庫 main 雜湊、
採／擱置／不採各幾筆。不需要逐筆流水帳，只記擱置與不採的雜湊與一句理由。

## 盤點紀錄

（尚未盤點。首次盤點時記下當時 `git rev-list --count main..upstream/main` 與 `upstream/main..main` 的數字作為基準。）
