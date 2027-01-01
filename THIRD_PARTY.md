# Third-party components and redistribution

The root license covers only original work the rights holders may license. Each contributor grants rights only to material they may license. Upstream licenses and copyright notices remain in effect.

| Component | Sources and notices |
| --- | --- |
| Codex app-server | [Pinned OpenAI Codex revision](https://github.com/openai/codex/tree/f8cc658d4616a071489aa0d2d67a04b57cb20412), Apache-2.0. See the [port](port/README.md) for Android changes and dependency collection, and `assets/CODEX-NOTICES.txt` in the package. |
| [JSch 2.28.10](https://github.com/mwiede/jsch) | SSH client. Revised BSD and ISC notices from the pinned JAR are included in `assets/COMPONENTS.txt`, including on-device rebuilds. |
| Git 2.49.1 | [Upstream COPYING](https://github.com/git/git/blob/v2.49.1/COPYING), GPLv2. Keep `assets/GIT-COPYING.txt` in the package. Before distributing binaries, verify obligations for corresponding source, modifications and build materials. |
| Mobile toolchain | The [packaging script](services/mobile-builder/arm64.py) uses Termux packages under their respective upstream terms. See `assets/NOTICE-AAPT2.txt` for AAPT2. The root license does not relicense the Android SDK, JDK or other build inputs. |
| UI and dependencies | The [icon implementation](android/skills/icons/SkillIcon.kt) retains Lucide and Feather notices. Check AndroidX, Compose, Kotlin and transitive dependencies against the [actual build](build.gradle) and respective versions. |
| External extensions | Rights holders license imported Skills, images, animations, fonts and other content. Loading a resource does not grant redistribution rights. |

Binaries in the development toolchain and APK have separate distribution requirements. Check the license, modification notices and corresponding source for each version before redistribution.

## Icon notices

ISC License

Copyright (c) for portions of Lucide are held by Cole Bemis 2013-2022 as part of Feather (MIT). All other copyright (c) for Lucide are held by Lucide Contributors 2022.

Permission to use, copy, modify, and/or distribute this software for any
purpose with or without fee is hereby granted, provided that the above
copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
