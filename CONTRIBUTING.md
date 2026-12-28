# Contributing to Vivy

Vivy 1.0.0 is in development. A Gradle Release build is still a development build. Increment the Android `versionCode` and record the commit, build number, and package name.

## Working with Git

`dev` is the only long-lived branch. For small changes, sync, verify, and commit on `dev`, including when publishing from the phone.

- Isolate refactors and experiments on a local `feat/topic`, `fix/topic`, or `test/topic` branch. Prefer a fast-forward after verification.
- Give each parallel writer its own worktree and branch. Integrate one change at a time and retest the combined result.
- For collaboration or independent review, push a feature branch and open a pull request against `dev`.
- Read back the remote commit after merging. Remove temporary worktrees and branches only when clean and fully merged. Preserve shared history. Never force-push a public branch.

Keep each commit independently verifiable. A useful subject is `fix(agent) restore interrupted tool receipts`. Describe reproduction, behavior changes, and migration impact. Include the goal, affected workspaces, test environments, gaps, and rollback path in reviews. Review changes to storage, sign-in, cross-package updates, and tool permissions separately.

## Engineering boundaries

Follow the [architecture](ARCHITECTURE.md). Keep interaction in the UI, task ownership in the scheduler, and observed results in the host. Enforce behavior in code and test the contract. For recurring issues, add positive and negative cases and an actionable diagnostic. Scope adapter exceptions to a path and responsibility and cover them with a regression test.

Give each Skill a stable ID, version, manifest, dependencies, and a reproducible acceptance case. Declare pages, tools, resources, and members as needed. Each member references a complete Skill. Keep domain behavior, native code, UI, and guidance in its package. Stage source changes in drafts.

When changing host interfaces, test all extensions together, each in isolation, and the host alone. Check removal, stale guidance, version mismatches on recovery, cancellation, and uncertain write outcomes.

## Evidence

| Layer | What to verify |
| --- | --- |
| Contracts | Run `verifyArchitecture`, `verifyProduct`, `verifyAgent`, and `lintRelease`. Check package identity, bridges, manifests, dependencies, and replays. |
| Sandbox | Record the candidate, inputs, observations, and gaps. Confirm the active version stays unchanged after exit. |
| Android | Test concurrent chats, cancellation, process death, and recovery. Check Web navigation and data isolation. For Git, exercise real files, conflicts, sign-in cancellation, offline use, and duplicate submissions. |
| Update | Record compilation, signature, installation receipt, installed version, first launch, and functional retest separately. Export confirms only file creation. |
| Remote | Compare commits, branches, and trees in a dedicated repository. Preserve remote-only files. Distinguish simulations from real remotes. |

Report pass, fail, or untested with the environment and evidence. If blocked, prepare the smallest runnable case and keep a recoverable candidate. Isolated previews can continue. Read the remote state before retrying any uncertain external write.

For new capabilities, include a task with no dedicated action. Check whether the agent discovers interfaces, reads resources, and adapts to real results. Separate scripted model responses from independent model decisions. Test repeated reads, different targets, reordered arguments, refusals, uncertain writes, recovery, and readback.

Repeat a file operation in ordinary source, a Skill directory, and a standalone app. Check snapshot-relative paths, directory changes, batch rollback on out-of-bounds access, and missing projects. Tool selection must preserve the working directory.

## Repository hygiene and releases

Write documentation in English by default. Commit source, distributable assets, configuration, and reusable tests. The public development key is for personal development only. Keep production keys, credentials, cookies, caches, APKs, external toolchains, private workspaces, real conversations, model requests, and temporary evidence outside the repository. If secrets enter history, revoke and rotate them before coordinating cleanup. Never paste them into issues or logs.

Retain development labeling until on-device iteration, data migration, recovery, real authorization, and Git publication have passed. The first stable release also needs signing isolation, an upgrade path, a license inventory, reproducible builds, compatibility checks, release notes, and a rollback rehearsal. After maintainer approval, create `main` from the verified release commit, sign its tag, and publish the release page. Continue development on `dev`.
