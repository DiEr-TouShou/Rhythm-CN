# Rhythm CN

Rhythm CN 是基于 [Project Rhythm](https://github.com/cromaguy/Rhythm) 的 GPLv3 修改版，面向中文用户维护。它不是上游官方发行版；上游作者、贡献者和第三方来源均予以保留和注明。

当前预发行版为 **5.7.521.1434-CN-RC2.1**（版本码 575211443），安装包与发布说明见 [Releases](https://github.com/DiEr-TouShou/Rhythm-CN/releases)。

## 构建

项目使用 Gradle Wrapper、JDK 21 和 Android SDK 37.2。Debug 构建与单元测试：

```powershell
.\gradlew.bat :app:testGithubDebugUnitTest
.\gradlew.bat :app:assembleGithubRelease
```

Release 必须使用自己的签名配置（环境变量 `RHYTHM_CN_SIGNING_PROPERTIES` 指向本机 properties 文件，提供 `store_file`、`store_password`、`key_alias`、`key_password`）。签名文件、密码和 `local.properties` 不得提交到仓库。`applicationIdOverride` / `versionNameOverride` 仅用于本地测试构建；公共 Release 使用标准包名。

源码中包含本地化、歌词搜索/解析、播放控制和桌面/状态栏歌词等修改。本仓库不发布设备特定的第三方包名兼容包。

## 许可证

本项目按 **GPLv3** 发布，SPDX 标识为 `GPL-3.0-or-later`，许可证全文见 [LICENSE](LICENSE)。上游版权与修改说明、第三方参考和许可证边界见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 上游与参考来源

- [cromaguy/Rhythm](https://github.com/cromaguy/Rhythm)：本项目基于提交 `a5d230d5fe7dfb4b056a8158357bed826f0a84ea`，上游代码按 GPLv3 授权。
- [rRemix/APlayer](https://github.com/rRemix/APlayer)：GPLv3；酷狗歌词候选/评分和桌面歌词悬浮交互参考并改编了其实现。
- [ESLyric/scripts](https://github.com/ESLyric/scripts)：`searcher/kugou.js`、`parser/krc.js` 用于核对酷狗接口和 KRC 格式；仓库中未见明确许可证文件，本仓库不包含这些 JavaScript 脚本，具体边界见第三方说明。
- [Moriafly/SaltPlayerSource](https://github.com/Moriafly/SaltPlayerSource)：仅查阅其关于华为播控白名单的说明和系统限制，未复制其代码；其仓库内容的 MITNC-1.0 条款不适用于本项目。

完整的问题分析、兼容性测试和发布前评估请结合对应 Release 的说明与仓库历史查看。本项目不冒充上游 Rhythm，也不代表上游作者或华为、酷狗、ESLyric、APlayer 的立场。
