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

Protocol checks cover single-record migration, identical names, switching, deletion, key scope, encrypted folder merge, and image model ownership. On an isolated device use two synthetic services. Verify screenshot visibility with masked secrets, reopen after switching, and check both model selections. Test endpoint change without a key, a bad fingerprint in a collapsed section, and narrow-screen keyboard focus. Use a disposable directory for recovery, wrong passphrase, external changes, revoked access, deletion, and the empty collection.

Run `python3 bench/turn_outcomes.py export.jsonl` on one installation’s event exports. Terminal signals and prior errors are counted separately. An end event does not prove task success.
