# Two installation attempts for the same APK

Use an exclusive, disposable emulator, synthetic chats, and the public development identity. This separate instrumentation APK replays late Android broadcasts. It does not edit receipts, approve installations, or change the host.

1. Set `ANDROID_SERIAL`. Verify the installed candidate’s SHA-256 and signer. Build outside the source tree and confirm both APKs use the same signer. Record the original installation permission.

```sh
bash bench/device/build-replay.sh install-replay /tmp/receipt-qa.apk
adb -s "$ANDROID_SERIAL" install -r /tmp/receipt-qa.apk
adb -s "$ANDROID_SERIAL" shell cmd appops get app.vivy.android.dev REQUEST_INSTALL_PACKAGES
```

2. Create a previously uninstalled app such as `local.qa.receipt515` from Workspace. In its chat, call `project_export` once and record `verified` and the SHA-256. Explicitly request `project_install`. If necessary, allow this source only on the emulator. Cancel attempt A in Android. Require `cancelled`, `installed=false`, and an empty `pm path`.
3. Reopen the host with the command below. In the same chat, send a new explicit request to install the saved APK. Do not edit, rebuild, or confirm yet.

```sh
adb -s "$ANDROID_SERIAL" shell am instrument -w -e id local.qa.receipt515 qa.vivy.receipts/.Replay
```

4. At `pending verified`, use another terminal to capture the checks below. Keep the recording and broadcast history. Match sender, time, `ordered=true`, and two `DELIVERED` entries for Updates. A completion notification alone cannot prove delivery. Android must still show B’s prompt, with no terminal receipt and no installed app.

```sh
adb -s "$ANDROID_SERIAL" shell dumpsys activity broadcasts app.vivy.android.dev
adb -s "$ANDROID_SERIAL" shell pm path local.qa.receipt515
```

5. Confirm B in Android. Only now should its receipt change to `installed`. Compare the installed `base.apk` digest with the export and both tool receipts. Expect one chat and artifact, distinct tasks and installer sessions, no change to B after A’s late success and cancellation, and a terminal result for B. Require `terminal` and `INSTRUMENTATION_CODE: 0` with no `FAIL` or `shortMsg`. Treat timeout or missing delivery evidence as a failure.
6. Once instrumentation exits, restore and verify the original permission. Revoking it earlier terminates the process. Remove the test packages or shut down the disposable read-only emulator.

Only A’s late results are synthetic broadcasts. Distinguish scripted tool dispatch from autonomous model decisions.
