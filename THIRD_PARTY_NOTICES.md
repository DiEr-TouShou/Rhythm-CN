# Third-Party Notices and Source Attribution

Rhythm CN is a modified GPLv3 distribution based on Project Rhythm. This file records the origin of the code and the repositories used for technical reference. It does not replace the copyright or license terms of any upstream project.

## Project Rhythm (upstream)

- Repository: https://github.com/cromaguy/Rhythm
- License: GNU General Public License v3.0 (SPDX `GPL-3.0-or-later` in source headers; the repository `LICENSE` contains GPLv3)
- Base commit: `a5d230d5fe7dfb4b056a8158357bed826f0a84ea`
- Copyright and credits belong to Team ChromaHub and the upstream contributors. The upstream README and commit history are retained.

Rhythm CN modifications include the application identity, Simplified/Traditional Chinese localizations, lyric-source handling, word-by-word Kugou lyrics, desktop/status-bar lyric presentation, playback fixes, and Android integration changes. These modifications are distributed under the same GPLv3 terms.

## APlayer

- Repository: https://github.com/rRemix/APlayer
- License: GNU General Public License v3.0 (repository LICENSE)
- Used by: `ManualLyrics.kt` (Kugou ESLyric candidate search and score behavior), `KugouKrc.kt` (KRC decoding approach), and the desktop lyric overlay interaction model in `DesktopLyrics.kt` / `OverlayLine.kt`.
- APlayer is GPLv3; its copyright and attribution remain with its authors.

## ESLyric scripts

- Repository: https://github.com/ESLyric/scripts
- Files reviewed: `searcher/kugou.js` and `parser/krc.js` (local ESLyric copy and public repository).
- License status: At the time of review, the repository had no license file and GitHub reported no license metadata. This notice is an attribution/reference record and does **not** claim that ESLyric's scripts are GPLv3-licensed.
- Use: The scripts were consulted for the Kugou search/download endpoint behavior and the KRC container layout, XOR key, timing-tag interpretation, and translation handling. No ESLyric JavaScript files are bundled in this repository. If ESLyric scripts themselves are redistributed, their authors' permission and terms must be determined separately.

## References not incorporated as code

- https://github.com/Moriafly/SaltPlayerSource — README and issue information about Huawei's HarmonyOS 4.x media-control whitelist. Salt Player's MITNC-1.0 repository license is not applied to this GPLv3 project; no Salt Player source code is intentionally incorporated.
- https://github.com/soyilai/mediacontroller-mirror and the public EMUI media-control write-up — behavior research only; no code from that project is included.

## Third-party libraries

The app depends on third-party libraries declared in `gradle/libs.versions.toml` (for example AndroidX/Media3/Compose, Kotlin coroutines, OkHttp/Retrofit, Gson, Coil, and Room). Those libraries retain their own licenses. Nothing in this repository's GPLv3 notice overrides their license terms.

## License boundary

Except for third-party components that retain their own licenses, the work in this repository is distributed under the GNU General Public License v3.0 (GPL-3.0-or-later). No MITNC-licensed code is intentionally included. The referenced scripts that are not included remain the property of their respective authors.
