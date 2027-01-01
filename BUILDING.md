# Building Vivy

Vivy targets ARM64 Android, API 28 or later. The on-device compiler needs a 64-bit process and 4 KiB or 16 KiB pages. Chat, source editing, and drafts work without an update signing identity.

## On the phone

Ask for a change and specify whether to install it on this phone. Compilation and signing are local. They require no account, desktop pairing, or signing service. Network models and uncached dependencies need connectivity.

| Command | Result |
| --- | --- |
| `/build status` | Check device, compiler, and signing support. |
| `/build check` | Compile and package the current source in an idle chat. Keep at most one unsigned candidate in the compiler cache. |
| `/build export` | Save a signed APK in the project without installing it. The Vivy source menu in Workspace can save a separate copy. |
| `/build` | Submit a same-package update with the version code incremented by one. |

For the same installation, version, and source, Vivy verifies the digest before reusing a candidate for signing. Input changes trigger resource relinking. DEX reuse requires matching Kotlin and Java sources, generated symbols, dependencies, and compiler inputs. Repeat standalone exports also check the signature and digest.

Ask the agent to inspect storage with `disk_usage`. On an explicit cleanup request, `disk_cleanup` removes expired jobs, unreferenced APKs, and rebuildable compiler and marketplace caches. It preserves current exports, source, chats, and diagnostics.

**Use development builds only for personal development.** The APK includes the public signing identity `development/public-dev.p12`. Anyone with it can sign a matching update that Android may accept. A malicious update could expose conversations and credentials. Build your own package or verify its digest through a trusted channel. Never use this identity in production or for another app. An incompatible signer cannot replace an installed app.

Android may require permission to install from this source. On Android 12 or later Vivy requests a same-package, same-signer self-update without user interaction. Android decides whether confirmation is necessary. Other apps still require confirmation. Request new dangerous permissions separately when the feature needs them.

After rejection or interruption, check the original chat before retrying. Package replacement schedules recovery. Reopen Vivy if necessary. Recovery checks the version, signer, verification ID, and source before running saved checks in the original chat. It avoids repeating external actions. To recover from a bad update, fix the source using history and install a higher version. Restoring source alone cannot replace installed binaries.

## Native dependencies

Check origin, redistribution terms, hardware features, components, and permissions first. Keep production signing material out of the development key directory.

In a Vivy chat with no pending draft:

- `/build export add com.journeyapps:zxing-android-embedded:4.3.0` stages a scanner library and exports a candidate. The library declares camera access. Export neither activates the change nor grants that permission.
- `/build add group:artifact:version` adds a pinned library and starts the update flow.
- To change call sites too, ask the agent to edit `application/native-libraries.json` alongside Kotlin or Java. Keep all required roots. Remove the old `sha256` field when changing roots and verify the new sources. The build writes the lock before verification.

In a standalone project, use `project_edit` to create or edit the same file. For a plain JAR use `{"roots":["com.google.zxing:core:3.4.1"]}`. The following AAR pulls in that JAR transitively and merges resources, camera permission, and private components. The optional budget shown increases some defaults.

```json
{
  "roots": ["com.journeyapps:zxing-android-embedded:4.3.0"],
  "budget": {"roots": 32, "fileMiB": 20, "inputMiB": 48, "networkMiB": 32}
}
```

`project_export` resolves and compiles locally. Root-level logic checks and offscreen rendering use the same lock. Subdirectories read only their own files. See `core_info(member=build)`.

The first successful unlocked resolution stores a private lock keyed by package and direct roots. Code or budget changes cannot silently replace trusted content. A different set of roots uses a different lock. Export leaves the revision unchanged. For portability, write the receipt’s `dependencyLock` object to the manifest verbatim, then export the new revision. An explicit `sha256` takes precedence. Missing entries, stale locks, or mismatches stop resolution.

Vivy uses HTTPS to Maven Central, or Google Maven for AndroidX, com.android, and com.google.android groups. Only fixed direct and transitive versions resolvable from Maven POMs are supported. The first fetch trusts the selected repository. Later builds check each POM, JAR, and AAR against locked SHA-256 values. A complete cache and lock support offline builds. The private cache deduplicates by digest and normally trims toward 64 MiB.

| Budget | Default | Maximum |
| --- | ---: | ---: |
| Direct roots | 24 | 48 |
| Single file (MiB) | 16 | 32 |
| Total input (MiB) | 32 | 64 |
| Download (MiB) | 32 | 64 |

Use positive integers. Cached artifacts count toward input only. Increasing input requires at least 256 MiB of heap. Downloads reserve 128 MiB of free storage. Individual archive entries and total expanded data remain capped at 16 and 96 MiB. APKs retain the lock, compiled output, and existing toolchain. Export receipts include size.

The mobile Kotlin, javac, AAPT2, and D8 pipeline accepts plain JARs, AAR `classes.jar`, `libs`, `res`, non-exported components, `${applicationId}`, permissions, and hardware features. Use desktop Gradle for version conflicts, complex manifests, AAR assets or JNI, BOMs, dynamic versions, custom plugins, and unsupported Java resources. Mobile resolution does not execute Gradle scripts or guarantee identical variant selection, conditional configuration, dependency management, or manifest merging. Check licenses and notices separately.

Compare baseline and scanner exports from the same host with `python3 services/verification/mobile_dependencies.py baseline.apk scanner.apk` and SDK Build Tools `apksigner` and `aapt2`. For offline tests, compile `android/compiler/MavenGraph.java` and `services/verification/MavenGraphTest.java` outside the checkout with JDK 17 and org.json 20240303, then run `app.vivy.android.MavenGraphTest`.

## Desktop build

Use an isolated checkout, JDK 17, Gradle 8.13, Android SDK 36, Build Tools 36.0.0, Node.js, and Python 3. See `build.gradle` for versions. Export all variables. Use absolute external paths, distinct `VIVY_KIT` and `VIVY_OUT` directories, and a positive `VIVY_CODE` before the first Gradle invocation. Cache the Kotlin and Android artifacts listed in `package.py`.

Prepare NDK r27d, bsdtar, and XZ for Java 1.10. Point `BIN` at a fresh directory. The ARM64 script checks Termux packages against `arm64.lock.json`, trims the JRE, and relinks libandroid-spawn with 16 KiB alignment. Preserve the digest cache for offline builds.

```sh
gradle -I services/mobile-builder/kit.gradle exportMobileKit
python3 services/mobile-builder/arm64.py --bin "$NDK_BIN" --jlink "$JDK17/bin/jlink" --cache "$CACHE" --out "$BIN"
export JRE="$BIN/jre" AAPT2="$BIN/aapt2" CC="$NDK_BIN/aarch64-linux-android28-clang"
sh services/mobile-builder/launch-build.sh "$JRE" "$BIN"
python3 services/mobile-builder/package.py --kit "$BIN/kit.xz" --libraries "$VIVY_KIT" --java "$JRE" --launcher "$BIN/libjrun.so" --aapt "$AAPT2" --xz "$XZ_JAR" --out "$EMBEDDED"
unset VIVY_KIT
export VIVY_COMPILER_INPUTS="$EMBEDDED"
```

Prepare `VIVY_CODEX_INPUTS` using the [native tool instructions](port/README.md). With the intended output directory and incremented version, run `gradle verifyArchitecture verifyProduct verifyAgent lintRelease assembleRelease`. The development APK is in `$VIVY_OUT/outputs/apk/release/`. See [Contributing](CONTRIBUTING.md) for release checks.

## Local commands

In an idle chat with no project or draft, send `/exec` to list installed Skills. Send these commands individually. Chats retain commands and output. Never enter credentials.

```text
/exec git put note hello world
/exec git upper note
/exec git define size input.length
/exec git run size note
/exec git status
```

The first command writes to the Git Skill’s text store without changing a repository. The second returns HELLO WORLD and the fourth returns 11. Try `get note`, `bytes`, `words`, `sort`, or `info`. Each space holds up to 64 texts and 64 scripts, 3,072 bytes per item, and 96 KiB per space file. Avoid untrusted expressions. System processes time out after eight seconds and JavaScript after three.

After interruption, check `/exec git status` in the original chat. For an interrupted read-only task, try `/exec git resume`. Stop cancels execution. `/exec git policy ask` requests per-call model confirmation for version-matched Skills available in the project. Filters may return full text to the model. Restore the default with `/exec git policy private`.

## Bundled modules

Clone with `--recurse-submodules`. After updating Vivy, run `git submodule update --init --checkout -- modules/matsumoto`. The default APK includes Matsumoto at the recorded commit.

For an additional reviewed module, pass `-PskillModules=<name>`. Use a separate `VIVY_OUT` per configuration. Multiple module names are comma-separated. Git and Python 3 are required. Use only the commit pinned by the host gitlink. Missing or mismatched modules, duplicate packages, and uncommitted package changes stop assembly. Test and commit module changes first, then review and advance the host gitlink. Never track a floating remote branch.

The module supplies `application/skills` and optionally `integration/android`. A module with sidebar integration supplies its capitalized `RoomModule` entry, such as `MatsumotoRoomModule`. See [Architecture](ARCHITECTURE.md). The resulting snapshot uses the same on-device compiler without a GitHub login or a fresh submodule fetch.

Modules own their pages and tests. Review every bundled file for rights and privacy. Integrated APKs contain readable module source. Only approved public sources may ship in the default build. The release owner checks pinned commits, signer, packaged source, and independent test results.

### Component builds

A light release requires reviewed pins in `development/components.properties` and
`VIVY_LIGHT=1`. No pair is approved yet. For an isolated build only, use
`VIVY_COMPONENT_TRIAL=1` and set `VIVY_COMPONENT_PINS` to the absolute path of
`components.properties` generated by vivy-toolchain's trial_pins.py. Preinstall
the two independently signed test packages on an isolated device. Trial pins
never authorize downloads. Verify the signed host (at most 30,000,000 bytes),
the three application entries, runtime handshake and an actual compiler job.
