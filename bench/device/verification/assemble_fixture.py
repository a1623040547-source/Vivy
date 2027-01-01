"""Stage in a clean disposable checkout only. No network service, tokens or live models."""
import json, pathlib, subprocess
p=pathlib.Path
def git(*args):
    return subprocess.check_output(['git',*args],text=True).strip()
if git('branch','--show-current') or git('status','--porcelain'):
    raise SystemExit("Expected clean detached test checkout")
main=p("android/app/Main.java")
original=main.read_text()
assert original.count("gateway = new Gateway(this);")==1
test=p("bench/device/verification/FixtureConnection.java")
target=p("android/kernel/FixtureConnection.java")
assert not target.exists()
target.write_bytes(test.read_bytes())
main.write_text(original.replace("gateway = new Gateway(this);","gateway = new Gateway(this, FixtureConnection::new);"))
case=json.loads(p("application/verification/model_receipt.json").read_text())
service=case["data"]["_verification"]["faults"][2]
service["body"]=json.dumps(dict(json.loads(service["body"]),id="wrong"))
p("application/verification/negative_receipt.json").write_text(json.dumps(case))
