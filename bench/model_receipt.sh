#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
json=${1:?pass org.json jar}
d=application/skills/vivy_core/skills/ui_preview/native
{
 echo 'package app.vivy.android; import java.security.MessageDigest; final class Gateway {'
 sed -n '/^  static String hash(byte\[\] bytes)/,/^  }/p' android/kernel/Gateway.java
 echo '}'
} > "$out/Gateway.java"
node <<'JS'
const fs = require('node:fs'), assert = require('node:assert/strict')
const read = path => fs.readFileSync(path, 'utf8')
const source = JSON.parse(read('application/worker.json')).map(f => read('application/' + f)).join('\n;\n')
const catalog = new Function('prompt','setTimeout',source + '\n;return skillCatalog')(() => {}, () => {})
const files = {}
for (const name of fs.readdirSync('application/skills', {recursive:true})) {
  const path = 'application/skills/' + name
  if (fs.statSync(path).isFile())
    files[path] = path.endsWith('.png') ? 'base64:' + fs.readFileSync(path).toString('base64') : read(path)
}
const entry = catalog(files).find(item => item.id === 'ui_preview')
assert(entry.resources.isolated_checks && entry.resources.model_replay && entry.actions.includes('check'))
const doc = JSON.parse(files['application/skills/vivy_core/skills/ui_preview/resources/model_replay.json'])
const call = JSON.parse(doc.entries[0].text)
assert(call.namespace === entry.id && call.action === 'check' && files[call.args.files[0]])
console.log('Verified worker catalog and replay entry')
JS
javac -encoding UTF-8 -cp "$json" -d "$out" "$out/Gateway.java" android/features/ModelAdapter.java android/kernel/ModelFailure.java "$d/PreviewCase.java"
{
 echo 'package app.vivy.android; import org.json.JSONObject'
 sed -n '/^internal class FrameGaps/,$p' "$d/PreviewMetrics.kt"
} > "$out/FrameGaps.kt"
if [[ -f "${KOTLIN_HOME:-}/lib/kotlin-compiler.jar" ]]; then
  kotlinc() { java -cp "$KOTLIN_HOME/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -kotlin-home "$KOTLIN_HOME" "$@"; }
  kotlin() { java -classpath "$2:$KOTLIN_HOME/lib/kotlin-stdlib.jar" "$3"; }
fi
kotlinc "$out/FrameGaps.kt" -classpath "$out:$json" "$d"/{PreviewFixture,ModelStreamFixture,ReceiptProbe}.kt bench/{PreviewFixtureTest,ModelReceiptTest}.kt -d "$out/cases.jar"
kotlin -classpath "$out:$json:$out/cases.jar" app.vivy.android.PreviewFixtureTestKt
kotlin -classpath "$out:$json:$out/cases.jar" app.vivy.android.ModelReceiptTestKt
