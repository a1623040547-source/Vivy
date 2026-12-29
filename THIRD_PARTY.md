# 第三方组件与再分发

根许可仅涉及权利人有权许可的原创部分。贡献者仅就各自有权授权的部分许可。各上游作品的原许可和版权声明继续适用。

| 组件 | 来源及声明 |
| --- | --- |
| Codex app-server | [OpenAI Codex 固定版本](https://github.com/openai/codex/tree/f8cc658d4616a071489aa0d2d67a04b57cb20412)，Apache-2.0。Android 移植和依赖收集见 [port](port/README.md)，包内见 `assets/CODEX-NOTICES.txt`。 |
| [JSch 2.28.10](https://github.com/mwiede/jsch) | SSH client. Revised BSD and ISC notices from the pinned JAR are included in `assets/COMPONENTS.txt`, including on-device rebuilds. |
| Git 2.49.1 | [上游 COPYING](https://github.com/git/git/blob/v2.49.1/COPYING)，GPLv2。包内保留 `assets/GIT-COPYING.txt`。分发二进制须另核对对应源码、修改和构建材料的提供义务。 |
| 手机工具链 | [打包脚本](services/mobile-builder/arm64.py) 使用 Termux 仓库中的软件包。逐包适用其上游条款。AAPT2 声明见 `assets/NOTICE-AAPT2.txt`。Android SDK、JDK 及其他构建输入不随根许可重新授权。 |
| UI 与依赖 | [图标实现](android/skills/icons/SkillIcon.kt) 保留 Lucide、Feather 相关声明。AndroidX、Compose、Kotlin 及传递依赖按[实际构建](build.gradle)和各自版本核对。 |
| 外部扩展 | 导入的 Skill、图片、动画、字体与其他内容由各自权利人授权。宿主能载入某项资源不代表获得再分发许可。 |

开发工具链和 APK 中的二进制组件有独立的分发要求。再分发时请核对实际版本的许可、修改声明和对应源码。

## 图标声明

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
