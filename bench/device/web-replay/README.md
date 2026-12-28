# Web tool replay

Use a disposable AVD without private data. This test clears agent browser sessions and caches and visits five public HTTPS sites. Install the development candidate, set `ANDROID_SERIAL`, and follow [Building Vivy](../../../BUILDING.md).

```sh
bash bench/device/build-replay.sh web-replay "$PWD/../web-replay.apk"
adb install -t -r ../web-replay.apk
adb shell am instrument -w -e isolated true local.qa.vivy.web/.Replay
node bench/device/web-replay/targets.cjs
```

The probe crosses the real non-exported service boundary. Plan one snapshot and one read per site (`planned=10`). Report `firstOK / firstCalls` and `completeSites / 5` separately. Allow ten seconds for the first observation and one safe navigation retry only for transient network errors without HTTP status. Report `retries` and `recoveredSites` separately. On denial, stop and identify the skipped read. Exclude skipped calls from actual attempts. Keep incomplete sites marked FAIL and preserve first-attempt failures.

Use `-e loopback true` only if 127.0.0.1:39888 is unused and 127.0.0.1:38491 runs your isolated untrusted TLS fixture. Report refusal, certificate failure, and renavigation separately. The offline Playwright and Chrome script checks false actions and false rejections in the same DOM code.

From a fresh chat, ask the agent to open example.org, follow the information link, and inspect its destination. Verify the site, body, and reply. Observation blocks page input. Taking control pauses the agent. On handback check new site authorization. Never resubmit after refusal. External apps require foreground confirmation and cancelling must keep the page open. Separate controlled and autonomous runs.
