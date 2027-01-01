<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/icon.png">
  <source media="(prefers-color-scheme: light)" srcset="assets/icon.png">
  <img src="assets/icon_full.png" alt="Rhythm CN" width="180">
</picture>

# Rhythm CN

**以 Project Rhythm 為基礎的 GPLv3 繁體中文修改版**

[简体中文](README.md) | 繁體中文

[![License](https://img.shields.io/badge/License-GPL_v3-4285f4?style=flat-square)](LICENSE)
[![Release](https://img.shields.io/github/v/release/DiEr-TouShou/Rhythm-CN?include_prereleases&style=flat-square&logo=github&color=673ab7)](https://github.com/DiEr-TouShou/Rhythm-CN/releases)
[![Downloads](https://img.shields.io/github/downloads/DiEr-TouShou/Rhythm-CN/total?style=flat-square&logo=download&color=00bcd4)](https://github.com/DiEr-TouShou/Rhythm-CN/releases)
[![Platform](https://img.shields.io/badge/Android-8.0%2B-34A853?style=flat-square&logo=android)](https://developer.android.com/)

[下載](https://github.com/DiEr-TouShou/Rhythm-CN/releases) · [原始碼](https://github.com/DiEr-TouShou/Rhythm-CN) · [授權條款](LICENSE) · [第三方說明](THIRD_PARTY_NOTICES.md)

</div>

---

> **說明：** Rhythm CN 是以 [Project Rhythm](https://github.com/cromaguy/Rhythm) 為基礎的社群修改版，**並非上游官方發行版**，也不代表上游作者或華為、酷狗、ESLyric、APlayer 的官方立場。

## 目前版本

最新預發行版為 **5.7.521.1434-CN-RC3.2**（版本碼 575211448），安裝檔見 [RC3.2 Pre-Release](https://github.com/DiEr-TouShou/Rhythm-CN/releases/tag/v5.7.521.1434-CN-RC3.2)。

本版新增實驗性的 Lyricon 歌詞中繼：使用者閱讀須知並等待 10 秒後主動開啟，即可向本機相容 Lyricon 的服務傳送播放資訊與同步歌詞。背螢幕歌詞卡片等顯示效果需要另行安裝相應服務與卡片；Rhythm CN 不包含這些元件，也不保證第三方模組的相容性。

## 功能與修改

- 以 Project Rhythm 為基礎的本機音樂播放器，保留 Material 3 Expressive 介面、本機媒體庫、播放佇列和系統媒體控制。
- 簡體／繁體中文介面與在地化；應用程式識別碼為 `io.diertoushou.rhythm`。
- 酷狗歌詞搜尋：優先取得 KRC 逐字歌詞，支援逐句 LRC 備援；保留 Better Lyrics、Lyrically、LRCLib、酷狗等來源和手動查詢。
- 桌面歌詞與狀態列歌詞：支援長句隨播放進度橫向捲動，保留字型、顏色、描邊、陰影、位置和同步調整。
- 實驗性背螢幕歌詞中繼：透過 Lyricon Provider 向相容服務提供同步歌詞；預設關閉，開啟前需確認分享資訊須知。
- 播放歷史儲存採用序列化寫入與原子刷盤，修復並行寫入、清除和強制刷盤之間的競態。
- 其他在地化、播放控制和穩定性修改，詳見 [提交歷史](https://github.com/DiEr-TouShou/Rhythm-CN/commits/main)。

## 下載與安裝

- 標準套件名稱：`io.diertoushou.rhythm`。
- 建議使用 ARM64 套件；其他 ABI 可使用通用套件。
- 目前為 **Pre-Release** 測試版本，可能仍有未涵蓋的問題；回報時請附裝置型號、Android 版本和問題日誌。
- 公開 Release 僅提供標準套件，不包含裝置專用的第三方套件名稱相容版。

## 從原始碼建置

需要 Gradle Wrapper、JDK 21 和 Android SDK 37.2。Debug 單元測試與 Release 建置：

```powershell
.\gradlew.bat :app:testGithubDebugUnitTest
.\gradlew.bat :app:assembleGithubRelease
```

Release 簽章必須使用自己的簽章設定：透過環境變數 `RHYTHM_CN_SIGNING_PROPERTIES` 指向本機 properties 檔，檔案需提供 `store_file`、`store_password`、`key_alias`、`key_password`。不要提交簽章檔、密碼或 `local.properties`。

`applicationIdOverride`、`versionNameOverride` 等 Gradle 屬性僅供本機測試建置使用，公開 Release 使用標準套件名稱。

## 授權條款

本專案依 **GPLv3** 發佈，SPDX 識別碼為 `GPL-3.0-or-later`，授權條款全文見 [LICENSE](LICENSE)。你可以依 GPLv3 使用、修改和散布本專案；再散布時請保留授權條款、著作權聲明和對應原始碼。

上游程式碼的著作權歸 Project Rhythm 的貢獻者所有；本儲存庫的修改部分同樣依 GPLv3 提供。第三方元件保留各自的授權條款。

## 上游與第三方來源

- [cromaguy/Rhythm](https://github.com/cromaguy/Rhythm)：來源專案，基於提交 `a5d230d5fe7dfb4b056a8158357bed826f0a84ea`，GPLv3。
- [rRemix/APlayer](https://github.com/rRemix/APlayer)：GPLv3；酷狗歌詞候選／評分與桌面歌詞懸浮互動改編自其作法和互動模型。
- [ESLyric/scripts](https://github.com/ESLyric/scripts)：`searcher/kugou.js`、`parser/krc.js` 用於核對酷狗介面和 KRC 格式。該儲存庫在核對時未見明確授權檔；本儲存庫不包含這些 JavaScript 腳本，實際授權邊界見 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- [Moriafly/SaltPlayerSource](https://github.com/Moriafly/SaltPlayerSource)：僅查閱其關於華為播控白名單的說明和系統限制，未複製其程式碼；其儲存庫內容的 MITNC-1.0 條款不適用於本專案。

完整說明見 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 相關儲存庫

- [Rhythm-CN-Extras](https://github.com/DiEr-TouShou/Rhythm-CN-Extras)：從 Rhythm CN 發佈實作中擷取、可獨立使用的 GPLv3 模組，包含 KRC 解碼／解析以及長歌詞懸浮時間計算。

## 已知限制

- 華為 HarmonyOS 4.x 的控制中心播控依賴系統白名單；標準套件未加入白名單時，不保證在原生播控卡片中顯示。
- 線上歌詞、封面等服務依賴第三方介面，可能因服務變更或網路原因失敗。
- 本專案僅提供 GPLv3 對應的原始碼和公開標準套件；裝置專用相容設定不隨公開 Release 發布。

## 致謝

感謝 Project Rhythm 的 [作者與貢獻者](https://github.com/cromaguy/Rhythm)、APlayer 的 rRemix，以及 ESLyric/scripts 的作者和社群成員。完整著作權與授權資訊以 [LICENSE](LICENSE) 和 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 為準。
