<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/icon.png">
  <source media="(prefers-color-scheme: light)" srcset="assets/icon.png">
  <img src="assets/icon_full.png" alt="Rhythm CN" width="180">
</picture>

# Rhythm CN

**基于 Project Rhythm 的 GPLv3 中文修改版**

简体中文 | [繁體中文](README_zh-Hant.md)

[![License](https://img.shields.io/badge/License-GPL_v3-4285f4?style=flat-square)](LICENSE)
[![Release](https://img.shields.io/github/v/release/DiEr-TouShou/Rhythm-CN?include_prereleases&style=flat-square&logo=github&color=673ab7)](https://github.com/DiEr-TouShou/Rhythm-CN/releases)
[![Downloads](https://img.shields.io/github/downloads/DiEr-TouShou/Rhythm-CN/total?style=flat-square&logo=download&color=00bcd4)](https://github.com/DiEr-TouShou/Rhythm-CN/releases)
[![Platform](https://img.shields.io/badge/Android-8.0%2B-34A853?style=flat-square&logo=android)](https://developer.android.com/)

[下载](https://github.com/DiEr-TouShou/Rhythm-CN/releases) · [源码](https://github.com/DiEr-TouShou/Rhythm-CN) · [许可证](LICENSE) · [第三方说明](THIRD_PARTY_NOTICES.md)

</div>

---

> **说明：** Rhythm CN 是基于 [Project Rhythm](https://github.com/cromaguy/Rhythm) 的社区修改版，**不是上游官方发行版**，也不代表上游作者或华为、酷狗、ESLyric、APlayer 的官方立场。

## 当前版本

最新预发行版为 **5.7.521.1434-CN-RC3.2**（版本码 575211448），安装包见 [RC3.2 Pre-Release](https://github.com/DiEr-TouShou/Rhythm-CN/releases/tag/v5.7.521.1434-CN-RC3.2)。

本版新增实验性的 Lyricon 歌词中继：用户阅读须知并等待 10 秒后主动开启，即可向本机兼容 Lyricon 的服务发送播放信息与同步歌词。背屏歌词卡片等显示效果需要另行安装相应服务与卡片；Rhythm CN 不包含这些组件，也不保证第三方模块的兼容性。

## 功能与改动

- 基于 Project Rhythm 的本地音乐播放器，保留 Material 3 Expressive 界面、本地媒体库、播放队列和系统媒体控制。
- 简体 / 繁体中文界面与本地化；应用标识为 `io.diertoushou.rhythm`。
- 酷狗歌词搜索：优先获取 KRC 逐字歌词，支持逐句 LRC 回退；保留 Better Lyrics、Lyrically、LRCLib、酷狗等来源和手动查询。
- 桌面歌词与状态栏歌词：支持长句随播放进度横向滚动，保留字体、颜色、描边、阴影、位置和同步调整。
- 实验性背屏歌词中继：通过 Lyricon Provider 向兼容服务提供同步歌词；默认关闭，开启前需确认共享信息须知。
- 播放历史持久化采用串行写盘和原子刷盘，修复并发写入、清空和强制刷盘之间的竞态。
- 其他本地化、播放控制和稳定性修改，详见 [提交历史](https://github.com/DiEr-TouShou/Rhythm-CN/commits/main)。

## 下载与安装

- 标准包名：`io.diertoushou.rhythm`。
- 推荐使用 ARM64 包；其他 ABI 可使用通用包。
- 当前为 **Pre-Release**，属于测试版本，可能存在未覆盖的问题；反馈时请附设备型号、Android 版本和问题日志。
- 公开 Release 只提供标准包，不包含设备特定的第三方包名兼容包。

## 从源码构建

需要 Gradle Wrapper、JDK 21 和 Android SDK 37.2。Debug 单元测试与 Release 构建：

```powershell
.\gradlew.bat :app:testGithubDebugUnitTest
.\gradlew.bat :app:assembleGithubRelease
```

Release 签名必须使用自己的签名配置：通过环境变量 `RHYTHM_CN_SIGNING_PROPERTIES` 指向本机 properties 文件，文件需提供 `store_file`、`store_password`、`key_alias`、`key_password`。不要提交签名文件、密码或 `local.properties`。

`applicationIdOverride`、`versionNameOverride` 等 Gradle 属性只用于本地测试构建，公共 Release 使用标准包名。

## 许可证

本项目按 **GPLv3** 发布，SPDX 标识为 `GPL-3.0-or-later`，许可证全文见 [LICENSE](LICENSE)。你可以按 GPLv3 使用、修改和分发本项目；再分发时请保留许可证、版权声明和对应源码。

上游代码的版权归 Project Rhythm 的贡献者所有；本仓库的修改部分同样按 GPLv3 提供。第三方组件保留各自的许可证。

## 上游与第三方来源

- [cromaguy/Rhythm](https://github.com/cromaguy/Rhythm)：来源项目，基于提交 `a5d230d5fe7dfb4b056a8158357bed826f0a84ea`，GPLv3。
- [rRemix/APlayer](https://github.com/rRemix/APlayer)：GPLv3；酷狗歌词候选/评分和桌面歌词悬浮交互参考并改编了其实现。
- [ESLyric/scripts](https://github.com/ESLyric/scripts)：`searcher/kugou.js`、`parser/krc.js` 用于核对酷狗接口和 KRC 格式。该仓库在核对时未见明确许可证文件；本仓库不包含这些 JavaScript 脚本，具体边界见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
- [Moriafly/SaltPlayerSource](https://github.com/Moriafly/SaltPlayerSource)：仅查阅其关于华为播控白名单的说明和系统限制，未复制其代码；其仓库内容的 MITNC-1.0 条款不适用于本项目。

完整说明见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

## 相关仓库

- [Rhythm-CN-Extras](https://github.com/DiEr-TouShou/Rhythm-CN-Extras)：从 Rhythm CN 发布实现中提取的可独立使用的 GPLv3 模块，包含 KRC 解码/解析以及长歌词悬浮时间计算。

## 已知限制

- 华为 HarmonyOS 4.x 的控制中心播控依赖系统白名单；标准包未加入白名单时不保证在原生播控卡片中显示。
- 在线歌词、封面等服务依赖第三方接口，可能因服务变更或网络原因失败。
- 本项目仅提供 GPLv3 对应的源码和公开标准包；设备特定兼容配置不随公开 Release 发布。

## 致谢

感谢 Project Rhythm 的 [作者与贡献者](https://github.com/cromaguy/Rhythm)、APlayer 的 rRemix，以及 ESLyric/scripts 的作者和社区成员。完整版权与许可证信息以 [LICENSE](LICENSE) 和 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 为准。
