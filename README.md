# Vivy

*Sing my pleasure*

Vivy lets you shape the software you use through conversation on your Android phone. You can change Vivy itself or build a standalone app.

**Software as a User, Agent as a Service**

The way you organize your data, what you want to see at a glance, and how you like an app to look all reflect how you live. As your needs and tastes change, you can make Vivy your own.

Describe what you want, try the result, and say what still feels off. The agent works out what needs to change, organizes the work, writes and tests the software, and refines it with your feedback. You don’t need to learn to code or manage agents.

<p>
  <img src="docs/images/chat.png" width="32%" alt="Vivy chat with the project selector">
  <img src="docs/images/core.png" width="32%" alt="Development tools in Vivy Core">
  <img src="docs/images/verification.png" width="32%" alt="Interface, interaction, and logic checks">
</p>

*Chat, Core tools, and background verification*

## Get started

1. Install a development build from a trusted source on an ARM64 device running Android 9 or later, or [build from source](BUILDING.md).
2. Open **Connection** at the bottom of the sidebar and configure your model provider.
3. Tap the project name at the top of the chat, select **Vivy**, and describe a change.

> When I write a long message, I’d like to see two more lines as I type. Keep the current look and show me a preview first.

The agent can render the interface in the background, check interactions, and bring the result back to the chat. You can ask for changes before installing an update. Your draft stays separate from the version you’re using.

Open **Git** to review changes saved on your phone. For example, you can undo the change to the message field while keeping other work.

Standalone apps have their own source code and installation packages. They use the same development tools as Vivy.

> **Before using a development build**
>
> Development builds use a publicly available signing key and start with Full Access enabled. Use an isolated device for evaluation. You can turn off Full Access in the chat options at the top of the screen. Your model provider may receive relevant source code, attachments, and previews. Only import native extensions you trust. They share Vivy’s permissions.

## Skills

A Skill can provide an app you use directly, tools the agent can call, or both. You can open the browser from Skills or ask the agent to look something up in chat. The agent discovers tools for the current project as needed. There’s no per-chat activation step.

To add a Skill, share its GitHub repository link in a Vivy project chat and name the Skill you want. The agent can use Skill Creator to find it, check its version, and stage source changes in a draft. Native extensions take effect after you rebuild and install Vivy.

[Skill development](skill-spec/README.md) · [Machine-readable index](skill-spec/index.json) · [Architecture](ARCHITECTURE.md) · [Contributing](CONTRIBUTING.md)

## License

Original work in this project is licensed under [MIT + NO CLAUDE 1.0](LICENSE) (`LicenseRef-MITNC-1.0`). It restricts use by certain parties, so Vivy is source-available and does not meet the OSI Open Source Definition. [Third-party code and assets](THIRD_PARTY.md) retain their respective licenses.
