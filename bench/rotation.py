"""Offline proof of certificate rotation with throwaway identities. Never installs an APK."""
import os
import secrets
import subprocess
import sys
import tempfile
from pathlib import Path


def run(*args):
    return subprocess.check_output(args, text=True, cwd=work, env=env)


def key(alias):
    return ["--ks", alias+".p12", "--ks-pass", "env:LAB_PASS"]


apk = Path(sys.argv[1]).resolve(strict=True)
env = dict(os.environ, LAB_PASS=secrets.token_hex(24))
with tempfile.TemporaryDirectory() as work:
    for alias in ("alpha", "beta"):
        run("keytool", "-genkeypair", "-alias", alias, "-keyalg", "RSA",
            "-dname", "CN="+alias, "-validity", "100", "-keystore", alias+".p12",
            "-storepass:env", "LAB_PASS")
    run("apksigner", "rotate", "--out", "proof", "--old-signer", *key("alpha"),
        "--new-signer", *key("beta"))
    run("apksigner", "sign", "--lineage", "proof", "--rotation-min-sdk-version", "33",
        "--out", "rotated.apk", *key("alpha"), "--next-signer", *key("beta"), apk)
    for api in ("32", "33", "37"):
        info = run("apksigner", "verify", "--verbose", "--print-certs",
                   "--min-sdk-version", api, "--max-sdk-version", api, "rotated.apk")
        expected = "CN=alpha" if api == "32" else "CN=beta"
        prefix = "Signer #1" if api == "32" else "Signer (minSdkVersion=33, maxSdkVersion=2147483647)"
        if prefix+" certificate DN: "+expected not in info:
            raise ValueError("Unexpected signer on API "+api)
        print(api, expected)
