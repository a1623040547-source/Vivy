# Vivy

Vivy 是一个在 Android 手机上运行的个人开发环境。它把对话、工程源码和构建工具放在一起。你可以让 Agent 创建独立应用，也可以修改正在使用的 Vivy。

每个会话都在一个工程目录中工作。Agent 在这里读写源码、检查结果。手机本地完成编译和签名，安装由 Android 确认。

<p>
  <img src="docs/images/chat.png" width="32%" alt="Vivy 会话与工程选择入口">
  <img src="docs/images/core.png" width="32%" alt="Vivy Core 的工程工具">
  <img src="docs/images/verification.png" width="32%" alt="界面、交互和逻辑验证的能力说明">
</p>

*会话、Core 工具与后台验证*

## 快速开始

1. 在 ARM64 设备（Android 9 及以上）安装可信来源的开发包，或[从源码构建](BUILDING.md)。
2. 在侧栏底部打开「模型连接」，配置你使用的模型服务。
3. 点会话顶部的工程名，选择 **Vivy**，说出你想改进的地方。

> 输入长消息时，我想多看两行。保留现在的外观，先让我看看效果。

Agent 可以在后台渲染界面、检查交互，再把结果带回会话。你可以继续调整，满意后再要求安装。草稿和正在运行的版本彼此分开。

在 Git 中可以查看已保存的本机改动。例如，你可以单独撤回输入框的改动，保留同时开发的其他功能。

独立应用有自己的源码和安装包，与 Vivy 共用开发工具。

> **开发版使用提示**
>
> 当前开发包使用公开的开发签名材料，默认开启完全访问。建议在隔离设备上体验，可在会话顶部的调节菜单关闭完全访问。模型服务可能收到任务涉及的源码、附件和预览。只导入可信的原生扩展，它们与 Vivy 共享应用权限。

## Skill

Skill 可以提供独立的应用界面，也可以向 Agent 提供工具。例如，你可以在技能空间打开浏览器，也可以直接在会话里让 Agent 查阅网页。Agent 根据当前工程按需发现工具，无需在会话中手动启用。

在 Vivy 工程的会话里发送 GitHub 仓库链接，说明想引入哪个 Skill。Agent 可以通过 Skill Creator 查找扩展、核对版本，将改动写入草稿。原生扩展需要重新构建和安装才能生效。

[Skill 开发规范](skill-spec/README.md) · [机器可读索引](skill-spec/index.json) · [工程架构](ARCHITECTURE.md) · [参与开发](CONTRIBUTING.md)

## 许可

本项目的原创部分采用 [MIT + NO CLAUDE 1.0](LICENSE)（`LicenseRef-MITNC-1.0`）。该许可限制特定主体，属于源码可用许可，不属于 OSI 开源许可。[第三方组件和素材](THIRD_PARTY.md)沿用各自许可。
