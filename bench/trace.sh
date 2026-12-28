set -eu
out=$(mktemp -d)
printf '%s\n' 'package app.vivy.android; class Main {org.json.JSONObject task; String thread; String getPackageName(){return "mock";} Main versions;long code;}' > "$out/Main.java"
javac -cp "$1" -d "$out" "$out/Main.java" android/kernel/SessionLog.java android/kernel/TaskTrace.java android/kernel/ModelFailure.java bench/TraceTest.java
java -cp "$out:$1" app.vivy.android.TraceTest "$out" write
printf '{"bad":' >> "$(ls "$out"/diagnostics/*.jsonl|tail -1)"
java -cp "$out:$1" app.vivy.android.TraceTest "$out" read
