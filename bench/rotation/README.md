# Android v3 signing experiment

This standalone debuggable fixture has no Internet permission. It is excluded from the Vivy application. Use a disposable, read-only Android 37 AVD named VivyRelease on emulator-5604 with no lab.vivy.rotation package installed. Use JDK 17+, build-tools 36.0.0 on PATH, ANDROID_HOME and the project's VIVY_COMPILER_INPUTS (including apksig.jar). Pass a new, absolute scratch path for each run.

```sh
bash bench/rotation/build.sh "$OUT"
ANDROID_SERIAL=emulator-5604 bash bench/rotation/run.sh "$OUT"
```

The host builds three APKs. It signs only v1 with a disposable issuer key. The app generates a non-exportable EC signing key in its own AndroidKeyStore. The host supplies unsigned test inputs and retrieves the public certificate, reports and signed APKs via run-as. Installing the unrelated signer must fail. Grant constructs a v3 lineage using only the issuer key and device certificate. The device signs v2 with the lineage and v3 without it. Both APKs must verify, install in place and retain the same UID and private marker. The scripted installs use adb in the lab. This does not test interactive installer approval.

Production use would require authenticating the public certificate and device request, binding consent to the app and approved release, verifying the signed lineage, and updating certificate checks that currently require an exact match. After rotation an old-signer desktop release is not a normal forward update. Preserve a recovery plan before any migration. Do not reuse this fixture, its temporary keys or its debug file transport for distribution.

## First-use test

Use an isolated owner account, local HTTPS issuer and a disposable device. The lab host pins its synthetic signing identity. The account verifier takes the digest of a random synthetic password and a separate registration ledger outside the repository. Never use production credentials. Open the candidate through Android Downloads over the previous test version. Request an update in ordinary chat. Verify the original draft, source diff, owner confirmation, system installation, restart and second update. Keep the production gate separate from lab evidence. See services/signing/README.md.

For a repeatable issuer regression, use JDK 17+, the isolated lab PKCS12 (the lab checks its public fingerprint) and the compiler's apksig.jar. Run from the project root with LAB_STORE and APKSIG set to those two file paths. This test only binds an ephemeral loopback port.

```sh
testdir=$(mktemp -d)
javac -cp "$APKSIG" -d "$testdir" android/compiler/Enrollment.java services/signing/Issuer.java bench/rotation/EnrollmentLab.java bench/rotation/OwnerTest.java
for name in first other; do
  keytool -genkeypair -alias tls -keyalg EC -keystore "$testdir/$name.p12" -storepass test-only -dname CN=localhost -validity 1 -ext SAN=IP:127.0.0.1
done
java -cp "$testdir:$APKSIG" OwnerTest "$LAB_STORE" "$testdir/first.p12" "$testdir/other.p12"
java -cp "$testdir:$APKSIG" EnrollmentLab "$LAB_STORE" 126 "$testdir/first.p12" negative
```

The checks cover denial before enrollment, replay, an unrelated second certificate, restart and recovery after a missing response. They do not establish a production identity or authorize a real device.
