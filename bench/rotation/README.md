# Android v3 signing experiment

This standalone debuggable fixture has no Internet permission. It is excluded from the Vivy application. Use a disposable, read-only Android 37 AVD named VivyRelease on emulator-5604 with no lab.vivy.rotation package installed. Use JDK 17+, build-tools 36.0.0 on PATH, ANDROID_HOME and the project's VIVY_COMPILER_INPUTS (including apksig.jar). Pass a new, absolute scratch path for each run.

```sh
bash bench/rotation/build.sh "$OUT"
ANDROID_SERIAL=emulator-5604 bash bench/rotation/run.sh "$OUT"
```

The host builds three APKs. It signs only v1 with a disposable issuer key. The app generates a non-exportable EC signing key in its own AndroidKeyStore. The host supplies unsigned test inputs and retrieves the public certificate, reports and signed APKs via run-as. Installing the unrelated signer must fail. Grant constructs a v3 lineage using only the issuer key and device certificate. The device signs v2 with the lineage and v3 without it. Both APKs must verify, install in place and retain the same UID and private marker. The scripted installs use adb in the lab. This does not test interactive installer approval.

Production use would require authenticating the public certificate and device request, binding consent to the app and approved release, verifying the signed lineage, and updating certificate checks that currently require an exact match. After rotation an old-signer desktop release is not a normal forward update. Preserve a recovery plan before any migration. Do not reuse this fixture, its temporary keys or its debug file transport for distribution.

## Vivy HTTPS enrollment

Use a clean API 37 arm64 emulator named VivyHttps on emulator-5616, with a synthetic, old-signed Vivy installation. Use a per-run scratch directory outside this repo. Set VIVY_ISSUER_URL=https://10.0.2.2:38741/ and VIVY_ISSUER_CERT to the public X.509 certificate of a disposable IP-SAN 10.0.2.2 TLS identity. Build the next version with the same synthetic signer. Verify the old permission is gone with aapt before upgrading. No USB forwarding or OS trust changes are needed.

Compile EnrollmentLab.java alongside the issuer per services/signing/README.md. The lab driver pins the test issuer certificate. Pass the synthetic store path, installed version, disposable TLS store (alias tls, lab-only password test-only), then one of negative, cancel, deny, allow. The negative mode runs signing protocol assertions. For each other mode use a new issuer process, enter /build sign from Vivy, compare both screens, and stop the test process on cancellation. In allow mode the lab driver requires the exact phone code on stdin after confirmation. Verify status after restarting and stopping the issuer. Exercise /build via Android's normal install confirmation only when authorized. Record source permission refusal separately from package installation refusal. Retain signed artifacts, device metadata, screenshots and transcript evidence outside the repo. Never include the signing stores.

Run bash bench/rotation/permissions.sh with a fresh output directory to check old and new callers against the same signature-protected permission in separate synthetic packages. This is an OS permission control, not an app-install UI test.
