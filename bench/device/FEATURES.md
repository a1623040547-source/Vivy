# Android acceptance scenarios

Use the same candidate and device configuration on a dedicated emulator with synthetic data. Preserve first failures and count reruns as interventions. Keep expected outcomes separate from the driver. Independently inspect complete screens, hierarchy, motion, and persisted effects.

| ID | User action | Independent check |
| --- | --- | --- |
| 009 | Describe a UI goal in chat. Vary font, source, and resources. | Compare Core verification frames with installed UI at the same scale. Reject stale frames on bad input. Time cold and warm runs. |
| 008 | Read old images, scroll up under pressure, stay during streaming, reopen cold. | Match message IDs, offsets, images, and unavailable states. Separate missed frames, memory, and capture overhead. |
| 007 | Generate and inspect an image in chat. | Match provider request, hash, chat, and late cancellation. Separate protocol and autonomous results. |
| 006 | Pick same-name files and images from two folders. Restart and switch chats. | Check first-request metadata and bytes, on-demand reads, missing files, and scope denial. |
| 005 | Answer an inline Plan question after switching away and back. Give free text and execute. | Keep context visible. Match request and thread. Submit once, never on cancellation. Read back actual changes. |
| 004 | Choose High in Plan mode, type multiple lines, then restore default. | Keep status outside the text. Verify outbound effort and omission after invalidation. |
| 003 | Delegate one task, fail or stop, and reopen. | Check overlapping child execution, independent files, parent review, and no duplicate work. |
| 001 | Save two connections in a fresh folder, rotate one, delete the other, reinstall, restore, then move the folder. | Only new credentials work. Deleted entries stay deleted. Unavailable folders prevent false saves. Logs omit credentials. |
| Combined | Choose workspace, edit, build, install, resume. | Check directory, chat, signer, installed identity, and one verification result in the new process. Distinguish Android confirmation from adb. |

For the English IndependentQA fixture, use an isolated connection with one message sent, High available, Plan off, and Git signed out. From this directory run `python3 surface_collect.py emulator-PORT NEW_DIR` then `python3 surface_probe.py NEW_DIR APK`. Keep raw screenshots and trees local. Inspect portrait chat controls, drawer, four Skill entries, and menus. Reject manual activation and end-user debug consoles. Separately verify actual project discovery and tool calls through chat.

Use semantic device actions and read back real effects. Avoid pixel comparisons across different configurations. References include [Lauren Tan](https://ai.engineer/code/2026/talks/lauren-tan), [pstack](https://github.com/cursor/plugins/tree/main/pstack/skills/principle-test-behavior-not-implementation), [Maestro](https://github.com/mobile-dev-inc/maestro), [Now in Android](https://github.com/android/nowinandroid), and [Android screenshots](https://developer.android.com/training/testing/ui-tests/screenshot).

## Controlled conversations

Use a trusted local test certificate directory and an isolated Iris connection over emulator reverse HTTPS only. Never supply real credentials or user data. Run `python3 steer_provider.py CERT_DIR 38673 45`.

- **Overlapping responses.** Send `OverlapTrial` and steer with `CorrectionTrial` before the first delay expires. Require both requests before either reply. Check the new answer, completed turn, no Resume, and a cancelled superseded span. A streaming preview alone can match the expected text even when delivery fails.
- **Steer.** Add an instruction during WINDOW. Read back the native turn receipt and next model request. Require unique prior call IDs and one new intent. Finish during input and check that the draft stays out of the next turn.
- **Queue.** Add two tasks during execution and again while awaiting a Plan answer. Reorder, withdraw, switch chats, and restart. Compare actual order, turns, and attachments. Failure must not dispatch early.
- **Plan.** Run `python3 plan_provider.py CERT_DIR` on port 38672. Enable High and Plan. Choose Compact, enter MyChoice, leave and return. Revise plan must focus input in Plan mode. Cancel revision, reopen, then Start execution. Require one new execution turn with the final plan in the same chat. Suppress execution on interruption or incomplete output. Check effort, retained plan, and draft. Switching to undeclared levels must not carry effort over.
- **Resume.** With `python3 steer_provider.py CERT_DIR 38673 10`, send `StreamKey first`, stop during the first chunk, and wait for a full `StreamKey followup` answer before resuming the first. Append resumed output at the end. Preserve the second reply once across chat switch and restart. Capture process and crash buffers. Build 511 reproduced duplicate key `2/message/0`. Repeat with one question, another cancellation, and long-history paging.
- **Identical answers.** Use `StreamKey followup identical`. Keep two complete “First result complete.” replies plus the stopped fragment across a forced stop and restart.

From the repository root, `python3 bench/device/steer_check.py /path/to/json.jar` uses the protocol test JAR and JAVA_HOME to reorder acknowledgments and verify message, turn, and connection ownership. `python3 bench/device/steer_host.py` provides a desktop Codex baseline with temporary HOME and local Responses. Capture mobile results from the APK separately.

## Duplicate chats and installation receipts

Create two chats with `StreamKey twinsN`, replacing N with the build number. Stop each on its first chunk and leave drafts draftAN and draftBN. Switch to another chat, confirm two matching titles, and reopen the second. With SDK 36 and the public development signer, run from the repository root:

```sh
bash bench/device/build-replay.sh replay /tmp/events-qa.apk
adb -s "$ANDROID_SERIAL" install -r -t /tmp/events-qa.apk
adb -s "$ANDROID_SERIAL" shell am instrument -w -e version N -e owner app.vivy.android.TurnStore -e method publish local.qa.vivy.replay/.Replay
```

Replace N above. Replay the canonical event three times. Reopen and require both chats, both drafts, and one original event each. Keep instrumentation out of releases. Follow [install replay](install-replay/README.md) for actual cancellation, another attempt on the same artifact, late delivery, and terminal state.

On an isolated ARM64 image, run `python3 bench/device/probe_delivery.py TEST_CERT_DIR PORT`. Attach the reviewed Fluorite 1.4.5 patch to a new Vivy chat and send “Apply the attached Fluorite patch and install the update on this phone”. The provider checks the attachment digest and dispatches only for this fixture. The second compile must reach signing and Android confirmation. Cancel, reopen, and continue without applying twice. Check installed source, signer, and post-restart verification. Report scripted choices separately.

## Cache and reading position

Use a fresh Perf567 AVD only (API 37, English, 1080 × 2340, 440 dpi). Install and start the candidate. Reserve at least 10 GiB guest space. Seeding writes the database and cache with 380 × 16 MiB and 16,384 × 4 KiB files, ten chats, 2,000 long-thread messages, six attachments, and two project histories.

```sh
export ANDROID_SERIAL=emulator-5734
bash bench/device/perf-replay/run.sh "$PWD/../cold-run" seed
bash bench/device/perf-replay/run.sh "$PWD/../repeat-run"
```

For the separate chat-count test use `adb shell am instrument -w -e isolated Perf567 -e op archive local.qa.vivy.perf/.Replay` on a fresh dedicated image. Add 10,000 synthetic headers, search a common title and the final Chinese title, then clear search. Compare repeated visibility times, CPU, memory, and frame times across builds.

Match apk.sha256 to the candidate. Count logical and allocated bytes separately. detail.csv records time to first target, memory samples, page faults, and frame timing. Startup has no frame listener. Zero frames do not establish smoothness. Keep before and after screenshots for manual anchor review. Record host load, device configuration, and failures. Test media decoding and compiler contention separately.

Only on a complete synthetic history, export through Observability and run `python3 check_trace.py FILE --repair --exclude SYNTHETIC_MARKER` from this directory. Check failed turns, cross-chat repair links, task and tool counts, and redaction. Retain raw exports locally.

## Candidate changes and interaction

- In one project, chat, and turn, install A, change a visible action, build and update to B, then request B unchanged. Verify both prompts, identity, signer, readback, and behavior. Reject the third submission. Test pending installation, stop, cancellation, switching, and late callbacks.
- In an isolated project open a draggable component using a button with merged semantics. Change state only on release beyond 100 dp. Call `ui_preview.render` at 360 × 640 dp, tap a child label, drag from (40,200) to (260,200), and assert the new state. A drag ending at (80,200) must leave it unchanged. Wrong assertions should return visible nodes. An endpoint at (500,200) should produce a bounds diagnostic. Inspect display ownership, motion events, cold and warm costs, and foreground focus. Repeat both gestures in the installed app.

### Transient Compose checks before installation

Run `bench/preview_timeline.sh` for the evaluator alone. In an isolated Android project add `TransitionProbe.kt` from this directory to the working source. Discover `core_info(member=ui_preview)`, then use the existing `render` action with the actual relative source path and these inputs:

```json
{"component":"probe.TransitionProbe","files":["TransitionProbe.kt"],"width":360,"height":640,"data":{"mode":"blink"},"steps":[{"action":"tap","tag":"action","timeline":{"surface":"compose","tag":"row","phase":"stay","maxJumpDp":4,"frames":60}},{"action":"expect","label":"Unpin"}]}
```

Run stable, blink and jump modes. Expect pass, target_disappeared and position_jump respectively, even though the final frames match. A failure must stop at step 0. Check the zero-based failure index and neighboring samples in timeline.index. Repeat with images:true inside timeline only for visual inspection. The optional sheet is row-major. Set surface to popup or ime and require inconclusive. Check the actual Pin/Unpin popup separately on an authorized device, including exit and reopening. No Compose-only result certifies a system window, physical display, input focus or actual display frame rate.

For a separate Compose popup, use the same file with the following inputs.

```json
{"component":"probe.MenuProbe","files":["TransitionProbe.kt"],"width":360,"height":640,"data":{"blink":true},"steps":[{"action":"tap","tag":"pin","timeline":{"surface":"compose_windows","tag":"pin","phase":"exit","frames":90,"observeMs":430}},{"action":"expect","label":"Pinned"}]}
```

Expect one popup match before dispatch, then a disappearance and a brief return (`visibility_reversed`). Set `blink` to false to verify a single exit and the pinned row. Watch `row` with phase `stay` as a negative control. A main-view tag must yield `window_tag_on_main`, never a passing popup check.

Compare warm runs of the same stable case without timeline, with state only and with images. Alternate order and compare median render_ms and total_ms, sampleCpuUs, maxSampleUs, estimatedMissed, bitmapBytes and indexBytes plus sheetBytes. Record preview-process peak memory separately. Compare serialized tool receipt bytes and provider input usage without observe. The default returns summaries and local references, no sampled images or frame arrays. Treat gaps or budget exhaustion as incomplete coverage. Never attribute sampler overhead to UI jank.

### Agent outcomes

Use `AgentOutcome.kt` with `ui_preview.check` and the `data` from `agent-outcome.json`. The example is synthetic. Freeze the expected effects before the task. Populate run receipts from the tool boundary and observed values from an independent read of the actual files or system state. Use a digest for file contents. Replay never executes commands. Keep controlled, recorded and live cohorts separate. Count passed tasks over all attempts, including failed and incomplete attempts. Assess usefulness separately against the original request without showing the author's verdict. A passing replay cannot establish autonomous behavior.
