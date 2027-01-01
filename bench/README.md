# Native chat verification

Run from the repository root with JDK 17, Node.js, and an external org.json JAR. DispatchTest runs packaged scripts through Worker and NativeTools. Its preview test stops at the Android bridge. Verify rendering separately.

Desktop native checks also need Python 3 and an installed Codex CLI. Each run starts the official app-server with temporary HOME and CODEX_HOME and a loopback provider.

    python3 bench/ui_strings.py
    bash bench/protocol.sh "$JSON_JAR"
    python3 bench/update_peers.py "$JSON_JAR"
    python3 bench/update_recovery.py
    node bench/run.mjs --task=trace
    node bench/run.mjs --task=resume
    node bench/terminal.mjs
    node bench/search.cjs "$VIVY_OUT/seed/source.json"

- For an Android replacement, park B during a model wait after one recorded effect and enqueue another turn there. Update from A. Check the installer and review stay in A, B resumes with one effect and one queued turn, and reopening restores the selected chat. Repeat with a cancelled installer. The desktop migration and callback tests do not exercise Android scheduling.
- `trace` reads two files via real exec_command and checks a random marker.
- `resume` terminates after a side effect, resumes the same thread, and checks inputs, receipts, and effect count. Both use synthetic providers.
- Terminal and search test Worker behavior. verifyAgent runs packaged replays separately.

## Interaction design handoff

For a layered HTML preview, run the desktop check with the designer's existing Android surface contract before independent review. Use a trusted, self-contained synthetic fixture and a fresh private output directory outside the repository. Requires Python with Pillow and NumPy, Node with playwright-core (or set PW_CORE to its absolute path), and Chrome.

    export DESIGN_SURFACE_CHECK="$TEAM/roles/design/surface_check.py"
    python3 -B bench/test_preview_layers.py
    python3 bench/preview_layers.py --html "$FIXTURE" --output "$NEW_DIR" \
      --target button --after .scene.active --subject .art --occluder .foreground \
      --viewport 320x430 --viewport 412x760 --viewport 640x288 --settle 1200 \
      --delta 90 --minimum .95 --min-target 44 \
      --surface-check "$DESIGN_SURFACE_CHECK" "$CONTRACT" "$ANDROID_CAPTURES"

Each matched target starts in a fresh browser context. Use a shared `--after` only for equivalent actions. For different outcomes use e.g. `--target button --action '#left' '.scene.left' --action '#right' '.scene.right'` instead of `--after`. The expected selector must be absent before the tap and visible after settling. Check the actual resulting text and room receipt separately.

Review any unassigned controls. The DOM scan covers standard controls, common interactive roles, tab stops and click properties. Supply explicit selectors for custom listeners and separate state fixtures for new actions. Canvas, shadow roots, keyboard flow and device overlays require separate checks. Sampled centre spans and painted pixels catch thin interceptors and fully covered controls but cannot certify legibility. The mobile Verification resource `html_review` describes the procedure. Browser capture runs on the desktop only.

Pick thresholds and independent layer selectors for the design. All selected controls get a five-point hit and size check in screen pixels at scale 1. Only the first is tapped. Its post-tap selector must be absent at entry and visible after. Repeat for other actions. The checker masks layers in the settled scene and checks restoration at the same channel threshold. Review intentionally masked areas, transitions and actual Android behavior separately.

Keep result.json and its images for the reviewer. Exit 1 flags a check, 2 indicates incomplete evidence or setup failure. Exit 0 covers only declared rules. Omitting --surface-check runs desktop checks alone. Neither path grants visual approval.

## Device and model evidence

Install the candidate on an isolated AVD. From chat, test Skill requests, read-only operations, Plan changes, and follow-ups. Only in fully synthetic environments, save the trusted fixture’s Chat Completions request bodies as chronological `*.req` files in one directory per chat. Never capture headers or personal data.

    node bench/run.mjs --task=device --captures="$SYNTHETIC_CAPTURE_DIR" --skills=required

This matches `tool_calls` and `tool_call_id` to receipts reaching context and changes in available tools. For autonomous tasks record the actual endpoint type and model, start clean, and inspect files and builds. `direct/desktop.sh` and `direct/provider.py` provide a separate desktop baseline. `direct/verify_export.py` compares initial APK, export, and independent JSON expectations across source, identity, signer, and version.

Create test projects from `tasks.mjs` initial data and supply only the prompt. Score with observed reads, replies, build and javap results. Review unscored cases manually. Keep expected values and scoring code out of model input.

## Skill discovery

Use an authorized desktop Codex CLI and sanitized build snapshots. Each strategy gets one attempt per question in a temporary directory. Use fresh output paths because existing answers are skipped.

    results=$(mktemp -d)
    cp bench/discovery-facts.json "$results/facts.json"
    python3 bench/discovery.py "$results"

Check whether replies distinguish compilation, installation, recovery, manifests, and changes. Compare completion time, unrelated or repeated reads, and usage. For the first question, try requiring event references only for claims about records. CLI costs include startup, caching, and desktop instructions. Reading generated evidence measures retrieval only. Test real registration and permissions on Android.

## Recovery

Find the first missing receipt. Prioritize duplicated effects, lost context, and blocked development. Pin commit, device, provider, and synthetic workspace. Record request counts, timing, confirmed effects, original messages, call IDs, and order. Allow fresh system context.

| Boundary | Perturbation and evidence |
| --- | --- |
| Transport | Vary chunking, pace, UTF-8 splits, heartbeats, first token, EOF, and limits. Compare public text, HTTP status, bytes, retained characters, and failure stage. Send private continuation only to its provider. |
| Protocol | Exercise Chat Completions and Responses with truncation, refusal, mixed tools, and 502/429/400 after partial success. Reject incomplete calls, back off on transient failures, and retain completed receipts. Never retry deterministic argument errors. |
| Process | Terminate the child while waiting. Compare stop, switch, cold start, and changed revision. Resume only matching waits. Verify uncertain writes before any repeat export. |
| Project | Try duplicate names, missing history, drafts, cancelled selection, and return paths. Compare IDs, scope, cwd, guidance, tools, and actual differences. Detect unintended messages or writes. |
| Build | Fail then repair, save automatically, cancel Save As, remove cache, deny source access, cancel installation, and restart after success. Match diagnostics, version, signer, digest, and actual Android prompt. |
| Storage and UI | Rotate logs, damage tails, stream into long lists during builds, and interleave stop and late receipts. Inspect persistence, isolation, frame times, retries, executions, and redraws separately. |

Protocol tests use seeded splits and every truncated tool prefix. Run `bash bench/trace.sh "$JSON_JAR"`. On an isolated device compare an untouched run with fault injection at the same wait after a durable receipt. Keep sanitized events, video, and device and service clocks. Never inject faults on a user’s phone. See [device scenarios](device/FEATURES.md).

## Connections

Protocol checks cover single-record migration, identical names, switching, deletion, key scope, encrypted folder merge, and image model ownership. On an isolated device use two synthetic services. Verify screenshot visibility with masked secrets, reopen after switching, and check both model selections. Test endpoint change without a key, a bad fingerprint in a collapsed section, and narrow-screen keyboard focus. Use disposable directories. Bind without a passphrase, reopen after restart and verify a fresh installation cannot overwrite the unreadable file. Switch to an empty directory and check both connection IDs, the selection and unchanged source bytes. Repeat with the source revoked and expect no destination file. In another directory, cancel recovery setup and check the original bytes, then enable recovery and restore after reinstall. Test a legacy file, wrong passphrase, external changes, revoked access, deletion, and the empty collection.

Run `python3 bench/turn_outcomes.py export.jsonl` on one installation’s event exports. Terminal signals and prior errors are counted separately. An end event does not prove task success.

### Project-owned verification cases

For a network-free room repair check, run `bench/model_receipt.sh /path/to/org.json.jar` with JDK 17+, Kotlin and Node 20+, or from the Vivy root use the Verification Skill’s `model_replay` resource with `ui_preview.check`. It runs the installed decoder and retry policy on synthetic chunks. The probe supplies tool responses and a final reply. No provider, live dispatch or Android delivery is proven.

Use the existing trusted `ui_preview.check` or `ui_preview.render` with the usual source files and fully qualified entry. To replay a versioned case, add `scenario: "send"` and store the following as `files/verification/send.json` in a standalone project or `application/verification/send.json` in Vivy. Use the project root. Commit the case and its expected outcomes together. Keep fixture values synthetic.

```json
{"schema":1,"component":"demo.Send","data":{"draft":"Hello"},"width":320,"steps":[{"action":"tap","tag":"send"}],"baseline":{"visible":[{"tag":"stop"}]}}
```

Render appends unique visible tag or label assertions to the normal step sequence (16 total). Include a near miss with a different initial state and observable outcome. A check case can use this shape.

```json
{"schema":1,"function":"demo.checkRetry","data":{"_verification":{"sample":true,"faults":[{"kind":"network"},{"kind":"response","status":503}]}},"baseline":{"passed":true,"maxWallMs":500}}
```

A scripted test takes the injected `data.get("_fixture")` as `java.util.function.Function<String, JSONObject>`, handles the IOException from applying "network", then checks the next "response" and the behavior of its own retry logic. See PreviewFixtureTest.kt for additional scripted clock, storage and lifecycle cases. Use maxWallMs only with explicit sampling and a calibrated environment. Missing samples fail a requested limit. Cases cannot enable observation, select files or override the supplied entry. Supply inputs in one place. The case file and selected sources must remain unchanged until completion.

Read `ui_preview.runs` without arguments for five summaries, page with `offset`, or use `run_id` from `data.run.runId` for details. Results are scoped to the active project identity and exact folder across chats. Compare source, case and input digests plus environment. Matching revision alone cannot establish unchanged drafts. Session and task are hashed. Static renders say rendered, explicit render assertions say asserted. On-demand artifact paths are cache-relative, SHA-256 is measured at read time. No pixels are attached by this read. Index entries expire after seven days or 64 entries globally. The existing preview cache keeps up to four runs and drops previews older than one day on the next execution. Cache loss is normal. Neither model usage nor system UI behavior is inferred from these measurements.

### Android receipt fault test

In a disposable clean detached checkout run `python3 bench/device/verification/assemble_fixture.py` before building. Never distribute this APK. On a fresh isolated emulator open Connection → Custom and save `https://fixture.invalid/v1/chat/completions`, model `iris-test`, with a dummy key. In one new Vivy chat send `ReceiptTrial`, `NegativeReceiptTrial`, then `RepeatReceiptTrial`, waiting for each result. Keep all three exchanges visible. With ANDROID_SERIAL set to that emulator, capture only this run:

    adb logcat -d -s VerifyProbe:I > probe.log
    adb exec-out uiautomator dump /dev/tty > ui.xml
    python3 bench/device/verification/verify_trace.py probe.log ui.xml

The isolated model transport requests tools from the actual catalog and follows their results. The middle case changes the service receipt ID. This exercises Android tool dispatch and recovery on the next turn, without establishing autonomous model choice or an external side effect.


### Self-update observation

Run `python3 bench/update_recovery.py` with JDK 17. The foreground adapter test switches chats while an installer check is queued. The standalone Java test replaces the installer probe, delay, ownership and conditional journal write, delivering a terminal event between the probe and the write. A duplicate callback must leave the persisted outcome unchanged. Android package replacement, SQLite transactions and actual foreground restoration still need device checks.

### Independent APK availability

Run `python3 bench/device/verification/status_pair.py /path/to/vivy-reach` with JDK 17 and trusted sources. This desktop companion compiles DeviceStatus and Reach Availability unchanged, each against a substitute peer and then together. Android message delivery, package identity and local authorization state are simulated. The three-second timeout is real. STATUS_V1 uses manifest discovery, not a version field. The check does not install, bind or authorize a device. Separately verify signed packages, Applications → Reach → Return to Vivy, and, only with an existing authorized binding, the actual device.status result.

### Verification from a single checkout

Use JDK 17 and Python 3 with trusted projects only. Each command prints one JSON outcome on stdout and diagnostics on stderr. Save stdout outside source control. No device, account, Gradle build or running peer is needed.

    tool=bench/device/verification/verify.py
    python3 "$tool" host
    python3 "$tool" reach ../vivy-reach
    python3 "$tool" archive ../vivy-archive
    python3 "$tool" pair ../vivy-reach
    KOTLIN_HOME=/path/to/kotlinc python3 "$tool" probe ../vivy-archive

Reach exercises the production picker callbacks with fake controls. Archive tests the standalone reader's navigation state against published links, including missing chapters. The probe compiles a portable Boolean entry with the real reader class. For Android, include ArchiveTrailProbe.kt in the trusted standalone project snapshot alongside ReadingTrail.java, then see Verification resource isolated_checks. Desktop tests never verify the Android screen, IPC or a signed install. These examples do not execute arbitrary project test commands on a phone.

### Handoff preflight

Keep synthetic Chat Completions captures outside Git. Before building, run
`python3 bench/handoff_trace.py FILE MARKER SOURCE.json DESTINATION.json READBACK.json`
on one transfer. It checks the source chat, scope, a correction marker and an actual text tool
receipt. It cannot grade semantics or prove who chose the tool.

For local MLX, pass a trusted model directory and adjacent variants of one
request to `bench/handoff_replay.py`. Use `--expect expected.json` with
`{"name":"attachment_read","arguments":{"mode":"text","sha256":"…","ref":"…"}}`.
Only identical token prefixes are reused. Compare against `--cold` and keep
GPU runs serial. Replay never executes generated actions. Check the selected
change on Android with the real recipient and its final response.
