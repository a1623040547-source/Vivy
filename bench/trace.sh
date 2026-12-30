set -eu
out=$(mktemp -d)
printf '%s\n' 'package app.vivy.android; class Main {org.json.JSONObject task; String thread; String getPackageName(){return "mock";} Main versions;long code;}' > "$out/Main.java"
javac -cp "$1" -d "$out" "$out/Main.java" android/kernel/SessionLog.java android/kernel/LogRetention.java android/kernel/TaskTrace.java android/kernel/ModelFailure.java bench/TraceTest.java bench/LogRetentionTest.java
java -cp "$out:$1" app.vivy.android.LogRetentionTest "$out"
python3 bench/log_retention.py "$(java -cp "$out:$1" app.vivy.android.LogRetentionTest)"
java -cp "$out:$1" app.vivy.android.TraceTest "$out" write
printf '{"bad":' >> "$(ls "$out"/diagnostics/*.jsonl|tail -1)"
java -cp "$out:$1" app.vivy.android.TraceTest "$out" read

mkdir "$out/crash"
java -cp "$out:$1" app.vivy.android.TraceTest "$out/crash" crash
grep '"kind":"crash"' "$out"/crash/diagnostics/*.jsonl | grep '"code":"crash_state"' | grep -q '"build":946'
! grep -q 'private-data-must-not-appear' "$out"/crash/diagnostics/*.jsonl
