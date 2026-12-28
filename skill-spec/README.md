# Vivy Skill specification

[People and agents](../ARCHITECTURE.md#skills-for-people-and-agents) · [Project scope](../ARCHITECTURE.md#project-scope-and-tools) · [Dependencies](../ARCHITECTURE.md#dependencies-and-removal) · [Verification and app spaces](../ARCHITECTURE.md#verification-and-app-spaces) · [Calls and recovery](../ARCHITECTURE.md#calls-and-recovery) · [SVG and PNG icons](../ARCHITECTURE.md#directories-and-icons)

[Git example](../application/skills/git/skill.json) · [Native interface](../android/skills/SkillModule.kt) · [Creator validation](../android/skills/SkillImport.java)

## Machine discovery

Read the [index](index.json) from the trusted repository’s raw file tree. Resolve paths relative to the containing JSON file. Pin the version and manifest SHA-256. Verify the manifest against that pin and each resource against its raw bytes at `sourceCommit`. The [641.1 manifest](641.1.json) targets host build 641. Specification and Skill versions are independent. Trust comes from the reviewed repository and revision.

Publish a public repository with the GitHub topic `vivy-skill` and a concise description of its capabilities. Without a URL, `skill_search` ranks these public leads locally. Topic membership does not imply compatibility or trust.

Skill Creator uses `discover` to read the host’s `importContract` and `inspect_skill` to inspect the same commit. For `dataOnly` packages, `install_data` applies an atomic data update. Otherwise `stage_skill` prepares a source draft. Both paths verify the commit and digest. Stop on access failure, incompatibility, or mismatch. Never substitute an older release.

Follow the [source review process](../ARCHITECTURE.md#verification-and-app-spaces). The [local discovery test](../bench/skill_discovery.py) checks the index and an external release patch without running extension code.
