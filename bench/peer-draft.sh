#!/usr/bin/env bash
# Offline only. Run the production Sessions import and queued saves with a transactional stand-in.
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
{
cat <<'JAVA'
package app.vivy.android;
import java.util.*;
class WorkspacePath {
 String path; static WorkspacePath resolve(String p){var w=new WorkspacePath();w.path=p;return w;}
}
class Fixture {
 Fixture a=this,live=this,tasks=this,queue=this,versions=this,space=this,attachments=this,db=this;
 String thread="A",draft="",path="/vivy",recoveryThread;
 int size,rows;boolean busy,running,trial,attached,failed,success,visible=true;
 Runnable pending; java.util.concurrent.Executor workspace=r->pending=r;
 HashMap<String,String> store=new HashMap<>(Map.of("context.id","A")), prior;
 void beginTransactionNonExclusive(){prior=new HashMap<>(store);success=false;}
 void setTransactionSuccessful(){success=true;}
 void endTransaction(){if(!success)store=prior;}
 void put(String k,String v){if(failed&&k.startsWith("peer.accepted:"))throw new IllegalStateException();store.put(k,v);}
 String get(String k,String v){return store.getOrDefault(k,v);}
 void execSQL(String sql,Object... args){if(sql.startsWith("DELETE"))store.remove("composer");}
 void delete(String t,String w,String[] args){}
 boolean current(){return true;}boolean visible(){return visible;}
 boolean selecting(){return false;}boolean hasDraft(){return attached;}
 boolean getWorking(){return false;}boolean getRevisingPlan(){return false;}
 boolean getSaving(){return false;}boolean sending(){return false;}
 List<String> entries(){return List.of();}
 String currentProject(){return path;} int length(String t){return rows;}
 String getDraft(){return draft;}void setDraft(String d){draft=d;}
 Fixture getResources(){return this;}Fixture getConfiguration(){return this;}
 List<Locale> getLocales(){return List.of(Locale.US);}
 String title(String t){return t;}void changed(){}void runOnUiThread(Runnable r){r.run();}
JAVA
sed -n '/^  private volatile long composerEpoch;/,/^  private boolean switchable()/p' android/kernel/Sessions.java | sed '$d'
echo '}'
} > "$out/Fixture.java"
javac --release 17 -d "$out" android/bridge/PeerDraft.java "$out/Fixture.java" bench/PeerDraftTest.java
java -ea -cp "$out" app.vivy.android.PeerDraftTest

# Only the latest user row can supply a draft. Run the actual SQL across two chats.
python3 - <<'PYTHON'
from pathlib import Path
import sqlite3,re
s=Path("android/kernel/Sessions.java").read_text().split("String peerText(",1)[1]
sql=re.search(r'"(SELECT [^"]+)"',s)[1]
db=sqlite3.connect(":memory:")
db.execute("CREATE TABLE turns(thread TEXT,seq INTEGER,role TEXT,body TEXT)")
db.executemany("INSERT INTO turns VALUES (?,?,?,?)", [
    ("a",1,"user","prior"), ("a",2,"user","visible"), ("a",3,"assistant","response"),
    ("b",4,"user","other")])
assert db.execute(sql,("a",)).fetchall()==[(2,"visible")]
assert not db.execute(sql,("c",)).fetchall()
print("PASS preview source excludes earlier requests, assistant answers and other chats")
PYTHON

# With the same org.json jar used by protocol.sh, also exercise Agent preparation.
if [ -n "${1:-}" ]; then
  cache="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
  cp=$(find "$cache"/org.jetbrains.kotlin/{kotlin-compiler-embeddable,kotlin-stdlib,kotlin-script-runtime,kotlin-reflect} "$cache"/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm "$cache"/org.jetbrains/annotations -name '*.jar'|paste -sd: -)
  java -Xmx384m -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -jvm-target 17 -no-stdlib -no-reflect -cp "$1:$out:$cp" android/bridge/PeerSummary.kt bench/PeerSummaryTest.kt -d "$out"
  java -cp "$1:$out:$cp" app.vivy.android.PeerSummaryTestKt
fi
