# ChatGPT subscription replay

Run only on a disposable SDK emulator with synthetic history, no linked accounts and a development-signed Vivy candidate. The test signs no one in. It exercises the installed app's Gateway with isolated preferences, Android Keystore, and a process-local HTTPS connection double. It never opens a browser or changes a production URL. Android terminates that process after instrumentation.

From the repository root, set ANDROID_SERIAL to the dedicated emulator and use a new output directory.

```bash
out=$(mktemp -d)
bash bench/chatgpt-oauth.sh "$JSON_JAR"
bash bench/device/build-replay.sh oauth-replay "$out/check.apk"
adb install -t -r "$out/check.apk"
adb shell am instrument -w -e fixture synthetic local.qa.vivy.oauth/.Replay
```

Require the JVM loopback and signed synthetic OIDC test to pass, then require catalog, session and cancel results with INSTRUMENTATION_CODE -1. The device replay starts at a synthetic grant and verifies account binding, encrypted local storage, tool and stream handling, subscription failures, consent withdrawal, rotating tokens, sign-out and cancellation racing a late exchange. The last case fails on 584.

These tests establish neither eligibility nor live browser consent, account-specific catalog availability, metering, remote revocation or real inference. Never include authorization URLs, credentials or real identifiers in test fixtures.
