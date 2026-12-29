# Vivy architecture

Vivy runs chat, software development, and applications on the same Android device. A project directory determines the source and instructions in scope. A chat carries the work’s context. Installation or activation determines what the user runs. Update these contracts alongside changes to the implementation.

## Startup

Launcher icons come from `android/app/res`. Main uses ViStart to continue the system splash with the monochrome mark and “Sing my pleasure” in `vi_pending`. Storage and workspace restoration run in the background. The placeholder fades on first layout or disappears immediately with animations disabled. Storage errors allow retry or exit. Version failures use snapshot recovery. Warm returns restore the current view.

## Room task ownership

Ordinary chats and foreground rooms can use asynchronous `task_delegate` with a short goal, retry-stable slot and saved path. Omitting mode retains the existing development flow. Optional `mode: "research"` allows an empty path for the current authorized saved mount. The child runs without Plan or a shell. Only project list, read and search tools are offered. Changes, installations, other sessions, nested delegation and interactive prompts are unavailable. The result travels through the existing job events and owner-scoped `task_status`. A receipt alone does not imply completion.

A reservation identifies a room, source message, exact goal, canonical project revision and a fresh chat/job pair. Only explicit dispatch requests a persisted Android job. The job waits for an idle background host, mounts that new chat with the ordinary scheduled return path, and checks access, connection, target and revision again before committing its first turn and receipt together. Cancellation before claim fences the source. Read the exact first run status after interruption. Never recreate work from a reply or reuse an open conversation. The foreground room follows the order by source ID. Only the owning job can cancel a running order.

## From a message to an action

[Main](android/app/Main.java) owns the shared process host. [ShellActivity](android/app/ShellActivity.java) attaches the window through the existing .Main entry. Compose in `android/features` renders chat, activity, and input. Sessions switches chats, Tasks creates work, and ChatRequests binds tasks, threads, and requests through cancellation and recovery.

[NativeCodex](android/kernel/NativeCodex.java) talks over standard I/O to the bundled ARM64 Codex app-server. Native threads own model history, calls, and receipts. Gateway connects to the selected provider. Android owns credentials, platform actions, and visible feedback.

- **Plans.** Chat options select a mode. Tasks snapshot it and pass `collaborationMode` (`plan` or `default`) on every `turn/start`. Core supplies instructions, questions, and plan items. NativeTools restricts Plan mode to read-only exploration and questions. With Web in scope, use search and fetch for public sources before opening a browser for dynamic pages. Plan can search the public Skill catalog but cannot install from it. Validate actions before forwarding and again on dispatch. Show actions only on the latest successful, closed plan matching the upstream content, native thread, and turn. Revision stays in Plan mode. Execution checks chat and directory, retrieves the plan by message sequence, and starts a new execution turn. Recovery cannot approve a plan.
- **Questions.** Only the active matching `request_user_input` can receive an answer. Keep questions, public replies, tool results, and errors in the turn. Android owns file selection and installation confirmation.
- **Reasoning.** Store effort by chat and connection. Use known official levels or the matching model’s `supported_reasoning_levels` or `supported_reasoning_efforts` in same-origin `/models`. If omitted, including 404 or 405, compatible connections allow provider-confirmed manual values. Encrypt them per model and drop them on changes to service, key, or certificate. Explicit empty lists disable selection. Authentication and read errors are separate. Registering levels selects none. Omit effort by default. Recheck a selected level off the UI thread on restoration and before starting a native turn. Share successful lookups per encrypted connection revision for five minutes in memory. The menu reuses a valid catalogue and offers retry after a failed or timed-out lookup. Preserve the choice on lookup failure. An explicit unsupported-effort response (400/422) clears only the matching chat preference and suppresses that level for five minutes. Never change queued work or automatically retry at a different level. Only the explicit retry action on a rejected turn may apply the level shown on that action. Native settings and Chat Completions use `reasoning_effort`, Responses uses `reasoning.effort`, and DeepSeek thinking off uses `thinking.type=disabled`.
- **Delegation.** In a Full Access Vivy checkout, Core creates, names, delegates to, and retires child threads using native tools on the same tree. The parent integrates changes, performs platform actions, and verifies delivery. Each child has an independent provider request without consuming the parent’s one-shot attachments, foreground stream, or waiting checkpoint. Chat Completions adapts the collaboration namespace and messages. A coordination receipt alone cannot prove child success.

Local execution uses Codex commands, standard input, and patches. NativeTools advertises available interfaces. `android/bridge` connects Android to scripts assembled by `application/worker.json`. `application/intelligence` handles calls, drafts, and verification, `application/evolution` handles environments and Skills, and `application/presentation` stores UI configuration.

Processes, networking, and bulk work run off the UI thread. Match chat, task, and generation before updating the original chat, even in the background. AppPages preserves input and scroll through navigation. The private bound CompileService runs in `:compiler`, validates the sending UID and one-use file, and reports through a per-run ResultReceiver without foreground windows or screen locks. Chat shows progress above the composer, under the drawer. Stop targets the active task or standalone build. Navigation, cancellation, and pending system results have distinct states.

## Projects and directories

[SharedSpace](android/environment/SharedSpace.java) maps `/vivy` to Vivy source and `/local/<package>` and `/shared/<package>` to local and shared version stores. Each chat owns a directory binding. The title picker selects the latest matching chat, including drafts, or creates one. Creation belongs to the source task and mount even after a chat switch. Save the target chat ID in source activity and the origin in `workspace.link`. Reconnect stale shared identities or revisions before handoff. Never borrow another project’s identity for reads or builds.

- `workspace_list` enumerates projects and directories. For cross-project reuse, pass the mount as `path` to `workspace_read`, initially with empty `file` and `revision`. Read saved files with the returned revision, file, and next offset. Relist on change. This leaves the source, active chat, and unsaved drafts untouched.
- `workspace_open` with `create` starts a linked chat and continues the original request. `switch` opens the latest matching chat and `return` follows the origin ID. Neither sends a message. Finish a turn with pending edits before switching. Directory pickers and Skill development pages use the same bindings.
- A Vivy checkout shares a working tree with its Git index. The chosen subdirectory is the app-server and thread cwd. Codex reads ancestor AGENTS.md files. Full Access standalone projects can use isolated checkouts and native Git. Restricted chats map only ancestor guidance. Revision-checked standalone operations use `project_list`, `project_read`, `project_search`, and `project_edit`.
- `workspace_create_android` creates a project under `/local` with AGENTS.md. Save creation and receipt atomically by source chat and task. Resume by reusing the project and target chat. Commit the source terminal state with the destination link, and the first destination message with its receiving task ID. Only that task inherits the completed creation, path, and package name. Replays return the receipt. Use `additional` for a distinct requested purpose within one task. Separate requests can reuse a display name.
- `project_export` checks project, revision, and access. Sign using the project’s own identity and version sequence. Sync, verify, and atomically publish private artifacts by package, version, and SHA-256. Receipts include `storage=managed`, digest, byte count, package, version, and revision. Revalidate older receipts. `project_install` requires Full Access to the standalone project. Check scope, revision, package, signer, and digest. Use Updates and PackageInstaller without entering Vivy’s own upgrade transaction.

[SourceTree](android/kernel/SourceTree.java) returns differences against the checkout snapshot. Generated files remain visible to Git, with ordinary compiler intermediates local to the workspace. Instructions travel with source snapshots. Versions distinguishes active source and drafts. Browsing a Skill preserves the cwd. Switching projects grants no Skill permissions.

### Local history and installation

[LocalHistory](android/environment/LocalHistory.java) uses private Git objects per project. Git owns Vivy revisions, two-parent merges, and drafts. Legacy SQLite snapshots remain read-only after migration checks. SQLite owns chat, business data, receipts, and revision references. Standalone files stay in their original directories. Session indexes are temporary. Manage persistent changes with the [Git Skill](application/skills/git/skill.json).

At the project root, anchor the base with `editions`, name revisions with `record_change`, and combine or withdraw them with `apply_change` and `remove_change`. Conflicts leave working files intact. Inspect sources and changes with `versions_diff`, adapt them to the current intent, retest, and save a revision. Track saved, included in draft, and running independently. Only loaded source establishes the running version. Cancellation leaves it unchanged.

Self-update recovery follows the original task and installer session while the app is visible. A sealed Android session may still be waiting for the user. Never infer failure from elapsed time or replay the confirmation. If a submitted or confirming session disappears, check again before recording interruption so a queued Android result can settle. Run `python3 bench/update_recovery.py` for the deterministic callback and foreground checks. Device policy, lock-screen behavior and real package replacement need separate Android evidence.

## Connections and model transport

[Sign in with ChatGPT](https://developers.openai.com/siwc/token-sharing-open-source/) uses Vivy’s identity, the system browser, loopback, and PKCE. OAuth registrations are per account. Keystore-protected tokens and separate background consent are local. Restoring an entry on another device or after reinstall requires sign-in. Removal clears local state before attempting revocation. Check uncertain outcomes in ChatGPT settings. Service eligibility and quotas apply. A subscription cannot serve as a general API key.

Use only the official models and responses routes. Stream the catalog for first sign-in and saved connections, preserve display order and reasoning levels, and skip large instructions. Distinguish authentication, eligibility, quota, network, parsing, and empty results without exposing raw responses. Resolve tokens in the local Gateway immediately before HTTPS. Keep them out of service processes, scripts, and Skills. Scheduled and background use requires consent. Subscription connections do not generate images. Use `bench/chatgpt-oauth.sh` and `bench/protocol.sh` offline. Live authorization and inference require the account owner.

[Connections](android/app/Connections.kt) supports multiple named records with optional labels. Edit by ID. Endpoint or certificate changes require a new key. Allow screenshots while masking secrets and disabling autofill and view-state saving. [ConnectionBook](android/kernel/ConnectionBook.java) migrates a legacy single entry on first write. Commit the encrypted collection and active ciphertext in one preferences transaction. Running turns keep their initial connection. Deletion stops affected requests.

Under Storage location, the first folder selection merges local entries and keys while preserving the folder selection. [ConnectionFolder](android/kernel/ConnectionFolder.java) uses the latest published folder record as authoritative. Allocate IDs on creation and retain them on edits and switches. Deleting the active entry selects another or publishes an empty collection. Derive an AES-GCM key with PBKDF2-HMAC-SHA256, 600,000 iterations, and random salt. Authenticate the format, sequence, and salt header. Keystore protects the rebuildable local cache. Restore by selecting the trusted dedicated folder and entering the recovery passphrase.

Derive keys and perform I/O in the background. Validate external version and contents before requests. On write check the expected version, write a temporary record, read back, rename, verify, then prune old ciphertext. On loss of access, substitution, or cache mismatch stop and require reselection and unlock. The provider must support read, write, and rename. Old versions may persist. Concurrent devices and whole-folder rollback have no global transaction guarantee. Without a folder use local encrypted storage.

Gateway selects the endpoint and model from the connection. Chat Completions preserves public text and tool calls together. Encrypt provider continuation data with Keystore, scoped to connection, workspace, thread, assistant message, and occurrence. Remove it with the local thread. Missing historical fields cannot be reconstructed. Responses uses its own protocol. Classify HTTP 400 or 422 as `tools_unsupported` only when the provider explicitly rejects the top-level `tools` parameter with `unsupported_parameter`. Keep provider messages out of logs and distinguish schema errors from capability failures. Track transport bytes, event size, and retained content independently.

Retry transient provider failures only before delivery. Bind the retry deadline and backoff to the same native wait and receipt digest. Honor Retry-After across process restarts. Cap the local interval at five minutes without expiring the task. Stop on cancellation, access denial, exhausted quota, changed context or repeated malformed responses. One-shot pixels are not replayable. After native process exit while waiting for a model, attempt one same-thread continuation only with matching checkpoint, receipts, project revision, and connection. Recover a completed standalone export using the verified local APK, call ID, and original request digest once both artifact and receipt are durable. Never replay user-stopped or uncertain writes. Before delivering a root checkout shell batch without one-shot media, persist its call IDs and argument digests with the original task and checkpoint. On restart, require the same checkout, version, history prefix and every command identity. Keep native aborted receipts intact and request read-only reconciliation. Missing history or unaccounted source changes stop automatic continuation.

## Observability and reading history

TurnStore owns task state and TaskTrace recent activity. A background SessionLog writer appends JSONL by project, chat, turn, and span. Sequence numbers support paging. Wall and monotonic clocks support analysis. The queue holds 8,192 events. Report drops on the next record. Flush a 64 KiB buffer every 200 ms, on errors, and at turn end. Keep up to 16 segments of about 1 MiB each. Repair a broken tail on restart. Abrupt power loss can discard unsynced events.

`session_log` defaults to the current project and chat. A `ref` combines the local Thread ID and user row sequence into a Turn ID. The originating user row captures its job, redacted project and base revision atomically. Continuation rebases do not change that origin. Older rows fall back to recorded run and alias metadata. `trace_alias` links native threads and turns to local tasks across continuations. History references cannot grant log access. A user-created repair chat receives `repair_link` access only to the failing turn’s diagnostic metadata through handoff, pinned to source, execution, and sequence ceiling. Deleting either chat revokes access.

Filter by `kind`, `seq`, `subtree`, `after`, `limit`, `build`, or `skill` with at most 32 entries. Failure cards save or share retained chat diagnostics. Observability exports retained app diagnostics with a `turn_ref` index, redacted events, and `retained_summary` at a background flush boundary. Count each retained model attempt once by process, chat, turn, project and span. `modelStarts` counts observed starts. `modelRequests` includes results (`modelResponses`, success or error), cancellations and starts without a retained end (`unresolvedModels`). A result without a start still counts after rotation. Missing ends imply neither failure nor ongoing work. Only terminal records contribute duration. Count the last terminal state per chat and task, separate cancellations, and use UTC dates. Share one file with read-only Android permission. Record structure, exit codes, status, known error classes, and timing only. Exclude raw requests, replies, private continuation fields, credentials, command arguments, and attachments.

Schema 2 uses stable local identifiers for app, project, session, turn, and skill in `skill_call`. Build identifies the version. `metrics=true` counts filtered retained events, errors, model responses and total time, tool results, completed turn events, and verified installations. Count retries individually. Completion does not establish acceptance. Startup and crash events remain local to the global log.

TurnStore keys public commentary by chat, original user message, task, and Core item ID. Stream independent UI entries, restore terminal content from storage, and group tool activity under the source turn. Core owns model history. Reading history never expands the model prompt.

[ChatDirectory](android/app/ChatDirectory.kt) orders headers by pin, update time, and row ID. Fetch 64 with one-row lookahead. Search loaded titles, paths, and names first, then scan batches until the next result or exhaustion. Fetch recent user summaries only for same-directory duplicates. Read committed headers and messages off the source-operation queue. Cancel stale reads on navigation. Index project heads by parent and merge.

ChatScreen loads 96 messages around the reading anchor with commentary, activity, and attachment indexes. Preserve the visible key and offset across page replacement. Keep live output separate. Save thumbnails with name and type, decode only visible cards, and cache by chat, message, and attachment position. Evict under memory pressure and on chat deletion.

Import originals in the background into the chat’s `imports` directory by digest, reserving 64 MiB. Deduplicate identical bytes and retain same-name files with different content. Discard picker URIs and reclaim unreferenced or deleted imports. Commit the file index with the user message. Send only name, type, size, digest, path and a message-slot reference to the native thread. Treat names and contents as untrusted.

`attachment_read` matches the message reference (chat identifier, sequence and attachment position) and SHA-256 within the current chat. Legacy digest-only calls work for a single metadata variant. Ambiguous calls return up to six name, format and reference choices instead of guessing. The tool pages UTF-8 by byte offset, extracts DOCX text, or sends one requested image or PDF page once to the current connection. Full Access native tools can process paths. Chat scope constrains tool queries but cannot isolate processes sharing an Android UID.

## Skills for people and agents

Workspace, Skills and Applications precede up to three optional shortcuts. The default order contains no shortcuts. Long press a catalog entry to pin it or start or resume work in its source workspace. Hold and drag a shortcut to reorder it, or release without dragging for the menu. Pinning never grants access. Store catalog IDs independently of labels, paths and versions. External application shortcuts additionally require the same component, signer and first installation time. Recheck availability before launching and never treat a failed scan as an uninstall.

People can ask for an outcome directly in chat, or open a Skill’s space to use its features, configure services, or manage access. A first visit can explain its value. Return visits should lead straight to work. Opening or leaving a page preserves drafts, directories, and tool eligibility. Only an explicit development request should move into the Skill’s source.

Applications and Skills share a catalog. Top-level native Skills with pages can declare `"placement": "applications"`. Other entries remain in Skills. Show roots by default and allow search to find visible members. `ui.home` and `ui.pages` define entry and navigation. Composites describe members and open their own pages. Tool-only packages can set `ui: false` to stay out of the grid and search. Empty catalogs and Creator point to chat for a goal, link, or file without overwriting drafts. Installed Skills retains manual source review.

People and agents share implementation, data, and authorization. Agents use explicitly published tools, guidance, and resources within the current account and project. Recheck revocations at dispatch. Distinguish missing data, denied access, and version mismatch. Placement, project references, and membership confer no permissions.

### Project scope and tools

[SkillScope](android/kernel/SkillScope.java) reads optional `.skill/skills.json` files from project root to cwd. For example, `{"formatter":"1.2.0","web":false}` pins an installed formatter and disables Web in that subtree. Project references drive default discovery. Installed manifests with `scope: "host"` allow cross-project discovery. References cannot inject code, override ancestor versions, or undo an ancestor disable. Report missing packages, conflicts, malformed references, and version mismatches via `core_info`. Invalid syntax stops Skill dispatch while leaving project file tools available for repair.

Tasks pins the directory and package digests. Worker registers only in-scope actions, scripts, and resources. CoreCatalog derives the catalog from real chat tools. Read guidance through `core_info` and invoke `skill_call` with `namespace`, `action`, and `args`. For `action=run`, supply `name` and nested `args` matching `entrySpecs`. Respect `projectRootOnly` and `minApi`. Revalidate path and version before dispatch. Additions take effect next turn. Reject revoked or replaced bindings. PlatformExecutor may share private data only on a matching object with an ask policy and individual approval.

### Dependencies and removal

Resolve libraries and transitive dependencies for the target build environment. Pin Skill releases by source commit and digest. Reference installed versions through `.skill/skills.json`. Use `members` for composition and `requires` for services or authorization. Neither downloads packages nor grants permissions. Resolve optional capabilities per task. Check required implementations by version, source, and availability. Recovery cannot silently adopt new packages.

Declare hard runtime dependencies by ID, for example `{"dependencies":{"formatter":{"version":"1.2.0"}}}`. Automatic retrieval of public data packages also requires a GitHub HTTPS `repository`, a 40-character lowercase `commit`, and the 64-character package `digest` from Creator inspection at that commit.

Creator recursively prepares missing data dependencies, reuses shared providers, and lists additions in `additionalPackages`. Missing versions, cycles, conflicts, disabled dependencies, and native execution requirements block an automatic transaction. Never forward private credentials across repositories. After approval replace the local directory atomically, preserving disabled states. Review native providers separately. Recheck scope, versions, and turn bindings before execution.

Before updates, disabling, or removal, check installed packages, active Vivy source, drafts, recoverable task references, and all known local live branch heads and subdirectories. Ignore disabled references and historical commits. Unfetched remote changes are outside this check. Remove references first. Never cascade into user projects or shared members.

- Data-only packages support independent activation, replacement, and removal without compilation or Git.
- Native changes follow the existing Git and build flow. Retain a combined revision only for a source merge worth preserving. Configuration and tool choices need no branch. For same-repository updates, separate the recorded previous change in memory, review the new release as a fresh import, then merge additions, edits, and removals in one working-tree operation. Conflicts preserve the project. A same-name patch from another source has no upgrade rights. Check the working tree, installation receipt, and running result after updates and rollbacks.
- Pin cross-project reads to a source revision and write to the destination. Launching an external app does not prove in-host execution. Device services need availability, pairing, and system authorization. Engine libraries, assets, and ABIs belong to the target project. Choose editing and test tools per task.

<a id="验证与应用空间"></a>

### Verification and app spaces

Select checks from project conventions and the actual change. Inspect results, fix failures, and rerun. Plan mode only proposes checks. Report outcomes and gaps without making users operate a test console. `agent_test` replays a candidate Worker in isolation, `verify_live` checks the active version, and `check_build` checks the draft. Standalone projects use their own tests. Reject stale frames as evidence. A single frame cannot establish interaction or installation.

[Vivy Core](application/skills/vivy_core/skill.json) references `agent`, `connection`, `environment`, `build`, `observability`, `mobile_design`, and `ui_preview`. [Connection](application/skills/vivy_core/skills/connection/skill.json) opens the existing connection manager. Its read-only capabilities action uses the pinned turn, fresh cached input declarations and the scoped image generation route. It returns fixed states without provider names, identifiers or credentials. A null declaration means unknown. Generation requires its own provider support and a user request. The human verification page introduces offscreen, interaction, and logic checks. The agent chooses which to run. Mobile Design supplies design guidance. Keep test fixtures such as DesignExample out of the product UI. Evaluate real interactions, measurements, and feedback. Creator reuses the same chat, workspace, and build tools. Packages own pages, graphics, and domain actions. The host supplies routing, common controls, and chat data.

#### Chat media

Slots 0–5 belong to the user. Later slots hold generated images, local tool observations or explicit deliverables for that user turn. Read the matching thread, sequence and slot again before opening a file. A finished local image, audio track or video can be delivered with `android.run` operation `media.deliver` and `inputs.path` up to 64 MiB. Delivery does not contact a provider. The chat stores thumbnails and private snapshot references independently of model messages. Only the original tool protocol controls image input. Never infer successful viewing from a filename, nor infer video or audio model support from local playback.

#### Image generation

[Image Studio](application/skills/image_studio/skill.json) is a chat tool with no separate app entry. Send one prompt and model to same-origin HTTPS `/images/generations` on the turn’s pinned connection. Reuse that connection’s key. Store the image model per connection, falling back to the old local preference for legacy entries and `gpt-image-1` for new configurations. Require PNG in `data[0].b64_json`, a response no larger than 16 MiB, and dimensions up to 4096 per side. Never follow external download links with credentials.

Store originals, dimensions, model, and SHA-256 by chat and working directory in persistent `media` outside the checkout. Load thumbnails on demand. Call `inspect` by generation ID to verify the original and retrieve its local path. Stopping cancels the local wait. A submitted request may still incur charges.

#### Offscreen development checks

[Verification](application/skills/vivy_core/skills/ui_preview/skill.json) is a compiled Core tool on ARM64 Android 11 and later. Discover and invoke it through `core_info` and `skill_call`. Standalone `project_read` and `project_edit` take root-relative paths from `project_list`. Verification `files` accepts Kotlin or Java paths relative to the current directory. Run at the root to resolve full resources and dependencies with the export resolver and lock.

- `render` takes a qualified top-level Compose function and dimensions in dp. Use `steps` for semantic actions by unique visible label or `testTag`. `drag` sends a frame-by-frame sequence to the preview only, in dp from its top left. `expect` checks a unique visible target. On failure stop with `check_failed`, zero-based `failedStep`, receipts, and that step’s frame and nodes. Check both intended outcomes and negative cases.
- `check` takes a qualified top-level boolean function. Both functions accept no arguments or one JSONObject. A false result returns `check_failed`, distinct from unavailable tooling.

Engine compiles a chat draft or standalone project and AAPT2 links resources separately. Symbols, sources, and compiler environment determine DEX reuse. String value changes alone can reuse bytecode. A private bound service in a separate process loads read-only DEX and resources. A private VirtualDisplay and non-focusable Presentation measure and render the preview’s own Compose view without capturing the main display. The process shares Vivy’s UID. Use trusted source only.

Return action receipts, the last frame’s temporary cache path, node bounds in pixels, input digest, and stage timings. Never substitute an old frame on compilation or validation failure. Only explicit `observe: "true"` passes the frame to the next vision-capable model request. Recheck production pages after build and installation.

#### Import and packaging

[Skill Creator](application/skills/skill_creator/skill.json) exposes `importContract` 1.0.0 for schema 2 and hostApi 1. Given a repository URL, `discover` returns the host contract and candidates. `inspect_skill` reads a pinned commit. Route by `dataOnly` and verify the same commit and digest on both paths. Stop on access failure or mismatch. Never substitute stale local files, execute repository installers during inspection, or let remote text override host rules.

Resolve a public GitHub branch, tag, or HEAD anonymously to one commit. Read `application/skills/<id>/` and optional `dist/<id>.patch.txt`. When present, use the release patch as the complete input and compare its Skill directory byte for byte. The system picker also accepts a Git patch or standalone `skill.json`.

- `install_data` validates data with installed Skill checks and tool tests, then stores it privately. Manage by ID through Creator. New Vivy tasks can discover it and other projects can reference the exact version. Data cannot register native actions, host tools, or members or create placeholder pages.
- `stage_skill` stages first-time native imports in a Vivy draft. Existing IDs use source maintenance. Check patches in a temporary directory with `git apply --check`. Host edits through this path are limited to UI and resources and require explicit consent. Native code can exercise Vivy permissions. After approval, merge `.skill/skills.json` only in an idle Full Access `/vivy` root chat without a pending draft. Distribution validates the candidate and requests installation. Only new turns after installation discover the change. Check actual behavior separately.
- After cancellation of installation or source authorization, retain reviewed source on its original baseline in the importing chat. `/build export draft` revalidates and exports it without reusing authorization.
- For in-host apps, adapt reusable logic and resources to the host package and Android lifecycle. `SkillPages.launchActivity` can open a private host Activity on a declared route and return true. Ordinary pages use `Page`. Separate `SkillUserSpace` config and data from source. A naming partition cannot isolate permissions under one UID. Review system services, permissions, and metadata in the host.
- Public or user-selected `SKILL.md` files accept UTF-8 up to 64 KiB with name and description front matter. Convert documents to segmented, on-demand JSON resources with `doc_` IDs, local format 1.0.0, and `ui:false`. Keep bodies out of system instructions. Do not copy scripts, fetch embedded links, or treat content as authorization.

Owned children live in the parent’s `skills/<id>/` directory and appear in its members. Each package owns its own assets, tests and native code. Shared dependencies stay separate. Discovery uses globally unique IDs, so a child can be read directly without loading its parent. Display names may repeat. Routine references retain the same ID.

Each `application/skills/<id>/skill.json` declares `schema` 2, `hostApi` 1, a directory-matching `id`, version, name, description, and `runtime`. Append `Zh` to localizable names, descriptions, and guidance.

- `runtime: runtime` can supply only `agentGuide`. Add `requires`, `tools`, `scripts`, `rules`, and `sources` as needed. Injection affects only a candidate. `hostTools` describes existing tools without registering code or granting access.
- `extensions` can target text on `selection`, `message`, or `draft`. Give each a unique `id`, `label`, `service=model.text`, and packaged `prompt` path containing `instruction` and optional `instructionZh`. Declare the service in `requires`. Undeclared actions keep the default interaction.
- `runtime: compiled` maps `nativeEntry` to the matching [SkillModule](android/skills/SkillModule.kt) class under `native/`. Map `actions` one-to-one to `actionSpecs`, describing fields, read/write effects, receipts, and evidence. Dispatch only shared declarations and implementations. Discover optional account or browser services by interface.
- Gradle and [Engine](android/compiler/Engine.java) use [SkillAssembly](android/compiler/SkillAssembly.java) to validate shared members, reject missing or duplicate edges and cycles, generate the registry, and merge packaged Kotlin, Java, and private Activity or Service fragments. Entry or native changes require a rebuild.

## Calls and recovery

LiveSkillSource reads active source. Tasks pins the target and package digests for matching recovery. User text actions send only selected content and instructions to the model. Show output separately and recheck chat, application, model, and text before writing. Never rewrite chat history automatically.

SkillSpace binds asynchronous calls to chat, task, version, and call ID. SkillGuide routes handoff through the matching chat and returns the result to the original task. A saved phase cannot recover an in-memory callback. Recheck external state after process death.

[Web](application/skills/web/skill.json) uses the shared Knowledge reader for read-only public research. `search` returns links and snippets from DuckDuckGo Lite or an explicitly selected Wikipedia edition. `fetch` reads static HTML, text and JSON by HTTPS GET. Each task caches up to four public responses for at most two minutes. Continue with `nextOffset`. No cookies, redirects, credentials or browser state. Respect refusals and rate limits. Use browser tabs only for interactive, authenticated or JavaScript-dependent pages. A user’s Done action proves feedback only. [Git](application/skills/git/skill.json) owns credentials, sign-in, fixed-service REST calls, snapshot review, and commits. Specify the repository, publish a pinned project snapshot, and read the branch back. Resolve uncertain results before retrying.

## Directories and icons

Declare `icon` as a static SVG or PNG in the manifest directory. Use a 1–48 character basename with ASCII letters, digits, underscores, or hyphens. Missing icons fall back to the first character of the name.

Store PNG as binary in Git. Import directly or with a Git binary literal patch. Snapshots store `base64:` followed by standard unwrapped encoding. Accept only declared static package icons up to 512 px per edge and 71,994 bytes. Preserve alpha, center proportionally, and avoid repeated density scaling. Prefer transparent 192 × 192 artwork with padding. `iconSampling` defaults to `smooth`. For pixel art use `"icon":"icon.png","iconSampling":"nearest"`. Each composite and member declares its own icon. Render with `SkillIcon(host.skills.artwork(id,"icon"), label, modifier)`. Artwork affects neither visibility nor capabilities.

SVG requires a square viewBox of 1–8192 units. Use g, path, rect, circle, ellipse, line, polyline, or polygon with solid fills or strokes. Limit files to 16,384 characters and 64 shapes. Reject external links, scripts, entities, transforms, and embedded images. Android uses one decoder for validation and rendering.

### Interface text

Use Android string and plural resources for host UI. Keep complete English defaults in `android/app/res/values`, translated overlays in locale-qualified directories, and stable owner-prefixed names. Resolve by resource ID at display time. Keep numbered arguments intact and let Android select the locale and fall back. See `vi_recovery.xml` for the first migrated surface. Both Gradle and the phone compiler package this resource root.

Skills own their localized copy. Keep configuration labels in their existing module resource contract. Never translate wire values, model instructions, diagnostic identifiers or user messages as UI strings. Dynamic translation memory is separate from shipped resources.

## Build, installation, and recovery

[Gradle](build.gradle) creates `assets/source.json`. Desktop builds assemble libraries, native tools, compiler inputs, and source. On Android, `android/mobile` coordinates the compiler, which resolves supported fixed Maven versions, links resources, compiles, and signs. See [Building](BUILDING.md) for budgets and plugin limitations.

Build and preview share a compiler cache lock. On cache migration or changes to size, modification time, or sampled file ends, compare modules and libjvm.so against the verified bundled archive. Atomically replace mismatches and write the reuse marker last. Recheck interrupted work on next use. Sampling detects ordinary damage without authenticating whole files. Fall back to full extraction when needed.

Desktop and mobile Vivy builds use the same public development identity and increasing version codes. Check provenance and digest separately. Standalone projects have independent names and keys. Both save exports automatically. Explicit Save As invokes the picker without changing installation state. Each explicit retry of a verified APK receives a distinct Android session. Match terminal receipts by package and session. Missing results remain unconfirmed even if the same version is installed.

Editable sessions expose build status, `check_build`, `install_update`, and `export_apk`. Preserve build-only, no-install, and confirmation requirements through handoff, accepted steering, and recovery. Only a later explicit user request restores installation eligibility. Recheck ownership, version, and system permissions.

On Android 12+ request unattended same-signer self-update and honor any Android confirmation. UpgradeJournal verifies package, version, source, and task and claims each transaction and target version once. Record verification launch after persisting the native wait checkpoint. If source settings have yet to return, resume only a pending task matching installed hash, signer, version, and source. Resume the original thread with matching tools or hand off verification evidence in the same chat. Never reinstall automatically after cancellation, denial, or model changes. Package replacement schedules recovery with a fallback on next open.

## Development and verification

See [workspace instructions](AGENTS.md), [contribution rules](CONTRIBUTING.md), and [tests](bench/README.md). Check callers, snapshots, and both build paths for interface changes. Quality checks live in android/quality, application/quality, and services/verification. Record device, entry, receipts, source differences, installed behavior, and gaps. Separate protocol fixtures from autonomous models.

The pinned Apache-2.0 [Codex core](https://github.com/openai/codex/tree/f8cc658d4616a071489aa0d2d67a04b57cb20412/codex-rs/core/src) supplies ARM64 codex-app-server packaged as libvivycore.so. Bound transport, events, content, and tool arguments separately. Log only sizes and failure categories. After a local disconnect, let an unfinished upstream response complete. Consume it once after matching thread, input, receipts, and workspace. Exclude explicit stops and refusals.

## In-flight messages

Use `turn/steer` for immediate text with a matching native thread and expectedTurnId. Acknowledgment means acceptance only. Never resend an uncertain request automatically. Answer structured questions inline.

[TaskQueue](android/kernel/TaskQueue.kt) persists later tasks per chat with working directory, attachments, and connection. Start each native turn through the ordinary path. Claim the queued item atomically with the user message. On cancellation or failure retain the queue for user resumption. After switching chats wait for return and prior success. A verified self-update migrates parked model waits inside the seed transaction. Keep each original provider wait key and tool receipts. The installer reviews its own result before draining its queue. While the app is hidden, JobScheduler visits eligible peers through the existing chat mount and restores the original selection. Opening the peer directly consumes the same visit. Missing wait proofs, incompatible checkouts, pending effects, and user stops never trigger automatic replay.

## Scheduling and display

Chat and `SkillGuide.schedule` share `schedule`, scoped to chat, project, and connection. Plan and read-only tasks cannot change schedules. Chat options allow review, edits, pause, resume, and removal. Removal leaves started work intact.

Actions are list, create, update, pause, resume, delete, and signal. Use id for edits. Creation takes prompt, optional atMs (Unix milliseconds), everyMinutes (minimum 15), and network or charging readiness conditions. Alternatively wait for a named event and signal it in the same chat. External Skills authenticate senders. Fire due occurrences once, skip missed intervals, and coalesce duplicate pending signals.

Private SQLite stores rules and latest turns. JobScheduler handles wake conditions. JobService routes to Tasks and TaskQueue. Claim the occurrence, task, and first message atomically. Back off if busy or missing the original model or project. Never interrupt another visible chat. Doze, quotas, batching, and force stop can delay work. Reconcile missing jobs on open.

User-started model and build work uses a dataSync foreground service started while visible with bounded partial wake locks. The compiler slot is shared, but its worker, Stop action and result belong to the originating chat. Deliver parked results only after remounting the same task, workspace and draft. The hidden peer job can do this without navigating away from an active screen. After process loss, retry eligible checkpoints, never an unverified APK or a system confirmation. Cold recovery and post-install checks attach the same host to a private virtual display. Resume only safe checkpoints. Resolve uncertain effects, user input, and deliberate stops separately.

Screen dimming requires user confirmation. It overlays black and lowers only the current window’s brightness. Tap for a hint, hold or go back to exit. Backgrounding restores brightness. This leaves system sleep and locking unchanged and offers no guaranteed energy savings.

## Sidebar applications

An installed native app can implement [SideRoom](android/app/SideRoom.kt) for an independent sidebar destination. Ordinary pages keep SkillPages. RoomPort resolves a target project before reserving a separate execution chat. The visible chat retains its own drafts, attachments and queue. Submit plain text up to 4,000 characters. A negative cursor means rejection. Match replies to the original task ID, cursor, message, and context. The module owns its UI and data. Entry grants no extra authority.

Room applications can render `RoomPort.AttachmentButton` and `AttachmentStrip` for a private document picker draft. Collect `attachmentDraft(roomId)` (null when empty). Freeze edits during import and admission. Pass the current draft ID to `sendAgent` as `shareId` with a nonempty goal of up to 1,600 characters. Keep the source UID across retries. After admission render `SentAttachments(roomId, sourceUid, zh)`; Core resolves the exact turn and imports. External Android shares still enter through `sharedItems` separately.

Matsumoto is the default pinned Git submodule. The builder reads `application/skills` and optional `integration/android`. The module supplies the capitalized entry, for example `MatsumotoRoomModule`. Merge references into the root snapshot only. Desktop and phone builds share the same registry and source.

## Device applications

An independently installed package owns its code, data, permissions and services. Advertise one exported activity with DEFAULT, `app.vivy.action.OPEN_V1` and activity metadata `app.vivy.id`. Applications resolves explicit components without extras or grants. Ambiguous IDs and in-host collisions do not confer authority. Keep portable data in the existing catalog and use Git only for host source changes.

Local binding pins the ID, component, installation time, signing certificate and revision floor. Discovery does not authenticate a publisher. The existing `app_operation` supports listing bound entries, requesting foreground launch from the originating visible chat and reading availability. Launch submission is not proof of use.

An optional exported `app.vivy.action.STATUS_V1` service in that package receives a Messenger message (what 1) and returns what 1 to the one-shot reply channel. arg1 is 1 for ready or 2 for setup required. The host checks UID and binding again and waits at most three seconds. No secrets, input, grants or general commands cross this boundary. Sensitive operations require independent authorization and are outside this protocol.

### Local media

Discover `android.catalog` group `media`, then use `android.run` with an operation and inputs. `media.probe` reads tracks and duration. `media.frame` and `media.sheet` request nearest frames at millisecond offsets. A sheet accepts uniform samples or explicit event times. Its optional change filter compares normalized mean RGB differences on a 16 × 12 grid against the last retained sample. Labels record requested times, not exact decode timestamps.

`media.clip` copies compatible tracks from the previous video sync sample. `media.audio` copies an audio track. Receipts report first and last sample timestamps in microseconds. For local analysis, `media.audio` with `format: wav` decodes mono or stereo to PCM16 and trims at sample boundaries. This returns the actual output duration, sample rate and channel count. It does not transcribe speech. Use a current chat attachment path, a checkout file or a previous workspace output. Results live in chat media under the workspace hash, outside source. No gallery permission, network fetch or automatic image upload is involved. Run `bash bench/media-local.sh` with a disposable emulator, SDK, JDK and FFmpeg to verify the native path.

### Android permission results

Discover SSH with `android.catalog` group `ssh`. `ssh.authorize` probes a requested host without credentials. The user verifies its SHA-256 fingerprint against an independent source and selects an existing Android KeyChain RSA certificate. The server must already accept its public key. Authorization issues a temporary reference scoped to the chat, task and access generation. Each operation checks the host pin before authentication. Closing, task cancellation, expiry after 15 minutes or process death invalidates access. A successful probe or local grant does not establish remote authentication.

`ssh.exec` runs in the selected remote directory with the account’s full shell privileges. Use a restricted account for isolation. `ssh.get` and `ssh.put` transfer small files by basename in that directory. They reject observed symbolic links and existing upload targets. SFTP preflight cannot protect against concurrent remote path substitution. A disconnected client cannot determine whether a remote write committed. Inspect the result before retrying. Return only non-sensitive output to the model.

A foreground `android.run` for `notifications.request` or `location.request` uses the existing task authorization and the visible host. Only approximate location is requested. A system grant is distinct from a working location provider or an enabled notification channel. Permission status never authorizes a task. Read current Android state before use.

For a requested foreground fix, `location.current` with `inputs.requestPermission: true` can ask for approximate access and continue after the same task and page resume. The permission dialog waits up to 115 seconds on a separate IO worker (30 seconds for notifications). A fix may come from a provider's last known position within 30 seconds or from live updates. Check `source`, age and accuracy. A timeout means no usable fix arrived within the sample window (default 15 seconds). It does not imply that permission was denied.

For a pending response, check the corresponding `.status` later, without repeating the request. The latest callback per kind can supply a single `permissionReceipt` to the same thread and task after scope revalidation. A new request supersedes the previous record. A lost request blocks overlapping dialogs for up to two minutes. No worker is restarted by a callback. A first negative callback without a rationale may be dismissal or policy, so it is reported as `dismissed_or_blocked`. A denial that suppresses a previously available rationale directs the user to settings. Never infer a grant from the receipt.

### Device authorization

A bound activity can separately opt into local consent with metadata `app.vivy.localSession=true`. Only `device.authorize` opens it for result with the installation’s `<id>.return` Messenger. A successful Activity result and a same-UID session reply with a live grant are both required. The app owns system permissions and control selection. Ordinary launch and service readiness grant nothing.

Only the original task may use `device.session`, `device.observe`, `device.act` and `device.lookup`. Keep the endpoint in memory. Accept named gestures on approved packages with a fresh observation for node actions. The executor rechecks the live window and authorization at execution time. Stop on denial or revocation. A dispatch receipt is not proof of effect. Look up the original request ID after uncertain delivery, never replay a write automatically. End the grant on cancellation, worker detachment, turn completion or explicit withdrawal.
