package app.vivy.android;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONObject;

/** Standalone APK export never creates a Vivy update or enters its installation journal. */
final class ProjectBuild {
  private static final int BUILD = 42, SOURCE = 745;
  private String revision, digest, chat, task;
  private JSONObject installRecord;
  private String permissionWorkspace;
  private int installGeneration;

  static JSONObject last(android.content.Context context,String chat,JSONObject workspace) {
    try {
      if(workspace==null)return null;
      String id=WorkspacePath.resolve(workspace.getString("path")).project;
      if(!validId(id))return null;
      SharedPreferences prefs=context.getSharedPreferences("project.signing",0);
      JSONObject row=new JSONObject(prefs.getString("install:"+id,""));
      if(!id.equals(row.getString("packageId")) || !chat.equals(row.getString("chat")) || !workspace.getString("revision").equals(row.getString("revision"))
          || !row.getString("sha256").equals(prefs.getString("export:"+id,""))
          || row.getInt("versionCode")!=prefs.getInt("saved:"+id,0))return null;
      row.remove("chat");
      row.remove("task");
      int session=row.getInt("session");
      // A previous attempt may already have installed identical bytes. Package
      // presence says nothing about the result of this particular confirmation.
      if ("pending".equals(row.optString("status")) &&
          !Updates.projectPending(context,id,session,false))
        row.put("status","unconfirmed");
      return row;
    } catch(Exception missing){return null;}
  }

  static boolean matchesExport(android.content.Context context,JSONObject workspace,JSONObject receipt) {
    try {
      WorkspacePath path=WorkspacePath.resolve(workspace.getString("path"));
      String id=path.project;
      if (!validId(id) || !id.equals(receipt.getString("packageId")) ||
          !receipt.optBoolean("saved") || !receipt.optBoolean("verified") || !receipt.optBoolean("installAvailable"))
        return false;
      SharedPreferences prefs=context.getSharedPreferences("project.signing",0);
      String scope=prefs.getString("owner:"+id,"");
      String revision=workspace.getString("revision");
      File apk=saved(context,id);
      String sha=prefs.getString("export:"+id,"");
      String suffix=path.path.substring(path.mount.length());
      return !scope.isEmpty() && (scope+"/"+id+suffix).equals(workspace.getString("id"))
          && revision.equals(receipt.getString("revision")) && revision.equals(prefs.getString("rev:"+id,""))
          && receipt.getInt("versionCode")==prefs.getInt("saved:"+id,0)
          && apk.isFile() && apk.length()==receipt.getLong("bytes")
          && sha.equals(receipt.optString("sha256",prefs.getBoolean("managed:"+id,false)?"":sha))
          && Updates.apkDigest(apk).equals(sha);
    } catch(Exception missing){return false;}
  }

  private int session=-1;
  private static File saved(android.content.Context context,String id) throws IOException {
    SharedPreferences prefs=context.getSharedPreferences("project.signing",0);
    if (!prefs.getBoolean("managed:"+id,false))
      return new File(context.getCacheDir(),"export-"+id+".apk");
    return BuildArtifacts.file(context.getNoBackupFilesDir(),id,prefs.getInt("saved:"+id,0),
        prefs.getString("export:"+id,""));
  }

  boolean available(String owner,String id,String rev) {
    SharedPreferences prefs=signing();
    return owner.equals(prefs.getString("owner:"+id,"")) && rev.equals(prefs.getString("rev:"+id,""))
        && prefs.getInt("saved:"+id,0)>0;
  }

  void saveAs(String owner,String id,String rev) throws Exception {
    if (!available(owner,id,rev)) throw new IOException("No build for this revision");
    Delivery.saveAs(a,saved(a,id),id+"-"+signing().getInt("saved:"+id,0)+".apk",
        signing().getString("export:"+id,""));
  }

  void install(String workspace,String id,String rev,java.util.function.Consumer<JSONObject> done) {
    if(target!=null || !validId(id) || !a.access.automatic()){done.accept(problem("Project unavailable or busy."));return;}
    String owner=a.thread, turn=a.task.optString("taskId");
    target=id;
    chat=owner;
    task=turn;
    installGeneration=a.generation;
    completion=done;
    a.io.execute(()->{
      try {
        SharedPreferences prefs=signing();
        File apk=saved(a,id);
        if(!workspace.equals(prefs.getString("owner:"+id,"")) || !apk.isFile()
            || !rev.equals(prefs.getString("rev:"+id,"")))throw new IOException();
        String sha=Updates.apkDigest(apk);
        int code=prefs.getInt("saved:"+id,0);
        if(code<=0 || !sha.equals(prefs.getString("export:"+id,"")) ||
            !DeviceSigner.ownsProject(a,apk,id))throw new IOException();
        JSONObject record=new JSONObject().put("packageId",id).put("versionCode",code).put("revision",rev)
            .put("sha256",sha).put("chat",owner).put("task",turn).put("status","pending");
        a.runOnUiThread(()->{
          if(completion!=done)return;
          installRecord=record;
          version=code;
          digest=sha;
          launch(workspace,true);
        });
      } catch(Exception stale) {
        a.runOnUiThread(()->{if(completion==done)fail("No verified export for this revision. Use project_export first.");});
      }
    });
  }

  private void launch(String workspace,boolean ask) {
    try {
      // Revalidate after hashing and again on return from Android source settings.
      if(!a.running || a.isFinishing() || a.isDestroyed() || a.generation!=installGeneration
          || !a.access.automatic() || !a.thread.equals(chat)){
        fail("Project installation interrupted.");return;
      }
      JSONObject current=a.space.target();
      SharedPreferences prefs=signing();
      String rev=installRecord.getString("revision");
      if(!ProjectInstall.authorized(a.task,chat,task,workspace+"/"+target,current.getString("id"))
          || current.optBoolean("unavailable") || !rev.equals(current.getString("revision"))
          || !available(workspace,target,rev) || version!=prefs.getInt("saved:"+target,0)
          || !digest.equals(prefs.getString("export:"+target,""))){
        fail("Project, export or installation authorization changed. No installation started.");return;
      }
      JSONObject prior=new JSONObject(prefs.getString("install:"+target,"{}"));
      int priorId=prior.optInt("session",-1);
      boolean pending="pending".equals(prior.optString("status")) && priorId>=0 &&
          Updates.projectPending(a,target,priorId,true);
      String refusal=ProjectInstall.refusal(prior,installRecord,pending);
      if(refusal!=null){fail(refusal);return;}
      if(!a.getPackageManager().canRequestPackageInstalls()){
        if(!ask){
          // Settings returned without permission. No PackageInstaller session will
          // deliver a cancellation, so remember the refusal for this turn here.
          installRecord.put("session",-1).put("status","cancelled");
          prefs.edit().putString("install:"+target,installRecord.toString()).apply();
          fail("Android source permission not granted. Do not retry automatically.");return;
        }
        permissionWorkspace=workspace;
        a.startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:"+a.getPackageName())),SOURCE);
        return;
      }
      session=Updates.installProject(a,target,saved(a,target),digest,installRecord);
    }catch(Exception failed){fail("Android could not start installation.");}
  }

  void stopInstall() {
    if(session>=0 && a.thread.equals(chat) && task.equals(a.task.optString("taskId")))
      Updates.stopProject(a,session);
  }

  void installed(int id,String state,String detail) {
    if(session!=id || session<0)return;
    JSONObject result=new JSONObject();
    try {
      result.put("packageId",target).put("versionCode",version).put("sha256",digest)
          .put("status",state).put("installed",state.equals("installed"));
      if(!state.equals("installed"))result.put("error",detail+" Do not retry automatically.");
    }catch(Exception invalid){fail("Invalid system receipt.");return;}
    finish(result);
  }
  private final Main a;
  private volatile File job;
  private volatile String target;

  boolean using(String pkg) { return pkg.equals(target); }

  void forgetLocalExport(String pkg) {
    SharedPreferences prefs = signing();
    if (!WorkspacePath.DEVICE.equals(prefs.getString("owner:"+pkg,""))) return;
    prefs.edit().remove("export:"+pkg).remove("rev:"+pkg).remove("saved:"+pkg)
        .remove("inputs:"+pkg).remove("lock:"+pkg).remove("install:"+pkg).remove("managed:"+pkg).apply();
    new File(a.getCacheDir(),"export-"+pkg+".apk").delete();
  }
  private String buildKey;
  private int version;

  ProjectBuild(Main host) {
    a = host;
  }

  static boolean validId(String id) {
    if (id == null
        || id.length() > 160
        || !id.matches("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z][A-Za-z0-9_]*)+")
        || id.equalsIgnoreCase(AppIdentity.NAMESPACE)
        || id.regionMatches(true, 0, AppIdentity.NAMESPACE + ".", 0, AppIdentity.NAMESPACE.length() + 1))
      return false;
    for (String part : id.split("[.]"))
      if (part.matches(
          "abstract|as|assert|boolean|break|byte|case|catch|char|class|const|continue|default|do|double|else|enum|extends|false|final|finally|float|for|fun|goto|if|implements|import|in|instanceof|int|interface|is|long|native|new|null|object|package|private|protected|public|return|short|static|strictfp|super|switch|synchronized|this|throw|throws|transient|true|try|typealias|typeof|val|var|void|volatile|when|while"))
        return false;
    return true;
  }

  static JSONObject starter(String packageId, String title) throws Exception {
    if (!validId(packageId)) throw new IllegalArgumentException("Invalid project package");
    String name =
        title.trim().replaceAll("[\\p{Cntrl}]+", " ").replace("\\", "\\\\").replace("\"", "\\\"");
    return new JSONObject()
        .put("AGENTS.md","Standalone Android application "+packageId+". Use project_list, project_read and project_edit with root-relative paths. Main screen: android/app/MainActivity.kt. Resources: android/app/res. Keep screens callable independently of the Activity. Choose checks from the requested behavior: compare expected and observed results, including a boundary or recovery case. For trusted Compose source see core_info(member=ui_preview). Use project_export for an APK, not as evidence of interaction. For external libraries edit application/native-libraries.json roots (group:artifact:fixed-version). Export resolves supported Maven transitive JAR/AAR inputs on device. Preserve dependencyLock for portable pins. No arbitrary Gradle scripts.")
        .put(MavenGraph.PATH,"{\"roots\":[]}\n")
        .put(
            "android/app/AndroidManifest.xml",
            "<manifest xmlns:android=\"http://schemas.android.com/apk/res/android\">\n"
                + "    <application android:label=\"@string/app_name\""
                + " android:allowBackup=\"false\""
                + " android:theme=\"@android:style/Theme.Material.Light.NoActionBar\">\n"
                + "        <activity android:name=\".MainActivity\" android:exported=\"true\">\n"
                + "            <intent-filter>\n"
                + "                <action android:name=\"android.intent.action.MAIN\"/>\n"
                + "                <category android:name=\"android.intent.category.LAUNCHER\"/>\n"
                + "            </intent-filter>\n"
                + "        </activity>\n"
                + "    </application>\n"
                + "</manifest>\n")
        .put(
            "android/app/res/values/strings.xml",
            "<resources>\n    <string name=\"app_name\" formatted=\"false\">\""
                + TextUtils.htmlEncode(name)
                + "\"</string>\n</resources>\n")
        .put(
            "android/app/MainActivity.kt",
            "package "
                + packageId
                + "\n\n"
                + "import android.os.Bundle\n"
                + "import androidx.activity.ComponentActivity\n"
                + "import androidx.activity.compose.setContent\n"
                + "import androidx.compose.foundation.layout.*\n"
                + "import androidx.compose.material3.*\n"
                + "import androidx.compose.runtime.*\n"
                + "import androidx.compose.runtime.saveable.rememberSaveable\n"
                + "import androidx.compose.ui.Alignment\n"
                + "import androidx.compose.ui.Modifier\n"
                + "import androidx.compose.ui.unit.dp\n\n"
                + "class MainActivity : ComponentActivity() {\n"
                + "    override fun onCreate(state: Bundle?) {\n"
                + "        super.onCreate(state)\n"
                + "        setContent {\n"
                + "            MaterialTheme {\n"
                + "                MainScreen()\n"
                + "            }\n"
                + "        }\n"
                + "    }\n"
                + "}\n\n"
                + "@Composable fun MainScreen() {\n"
                + "                var count by rememberSaveable { mutableStateOf(0) }\n"
                + "                Column(Modifier.fillMaxSize().safeDrawingPadding(),\n"
                + "                    verticalArrangement = Arrangement.spacedBy(24.dp,"
                + " Alignment.CenterVertically),\n"
                + "                    horizontalAlignment = Alignment.CenterHorizontally) {\n"
                + "                    Text(androidx.compose.ui.res.stringResource(R.string.app_name), style ="
                + " MaterialTheme.typography.titleLarge)\n"
                + "                    Text(count.toString(), style ="
                + " MaterialTheme.typography.displayLarge)\n"
                + "                    Button(onClick = { count++ }) { Text(\"+1\") }\n"
                + "                }\n"
                + "}\n");
  }

  private String text(String en, String zh) {
    return "zh".equals(a.getResources().getConfiguration().getLocales().get(0).getLanguage())
        ? zh
        : en;
  }

  private SharedPreferences signing() {
    return a.getSharedPreferences("project.signing", 0);
  }

  private java.util.function.Consumer<JSONObject> completion;

  void start(String workspace, String packageId, String rev, JSONObject files, java.util.function.Consumer<JSONObject> done) {
    if (target != null || done==null && (a.running || a.busy)) {
      if(done!=null){done.accept(problem("Another export is active."));return;}
      a.message(text("Wait for the current task to finish.", "请先等待当前任务结束。"));
      return;
    }
    completion=done;
    revision=rev;
    if (!LocalBuild.available(a)) {
      if(done!=null){fail("Android compiler unavailable");return;}
      a.message(
          text(
              "This build requires the ARM64 compiler and 4 or 16 KiB memory pages.",
              "构建需要 ARM64 编译器和 4 或 16 KiB 内存页。"));
      return;
    }
    if (!validId(packageId) || files == null || !files.has("android/app/AndroidManifest.xml")) {
      if(done!=null){fail("Check the package ID and Android manifest.");return;}
      a.message(text("Check the package ID and Android manifest.", "请检查应用包名与清单文件。"));
      return;
    }
    target = packageId;
    String origin=a.thread;
    a.io.execute(() -> prepare(workspace,packageId,files,origin));
  }

  private void prepare(String workspace, String packageId, JSONObject files, String origin) {
    File inputFile = null;
    try {
      String owner = "owner:" + packageId;
      if (workspace.isEmpty() || !workspace.equals(signing().getString(owner, workspace)))
        throw new IOException(
            text(
                "This package ID belongs to a different workspace. Use the original folder or"
                    + " another package ID.",
                "此包名已绑定其他工作空间。请使用原目录或其他包名。"));
      String pin = signing().getString("pin:" + packageId, "");
      if (!pin.isEmpty() && !pin.equals(DeviceSigner.fingerprint(packageId)))
        throw new IOException("Signing key mismatch");
      String key=Gateway.hash((a.getApplicationInfo().sourceDir+"\n"+packageId+"\n"+
          UpgradeJournal.digest(files)).getBytes(StandardCharsets.UTF_8));
      if(!pin.isEmpty() && available(workspace,packageId,revision)
          && key.equals(signing().getString("inputs:"+packageId,""))){
        File existing=saved(a,packageId);
        String sha=signing().getString("export:"+packageId,"");
        if(existing.isFile() && sha.equals(Updates.apkDigest(existing))
            && DeviceSigner.ownsProject(a,existing,packageId)){
          JSONObject receipt=receipt(packageId,signing().getInt("saved:"+packageId,0),sha,
              revision,existing.length(),signing().getString("lock:"+packageId,"")).put("reused",true);
          a.runOnUiThread(()->{
            if(target!=packageId || a.isDestroyed())return;
            boolean manual=completion==null;
            finish(receipt);
            if(manual)a.message(text("Existing APK verified","已核验现有安装包"));
          });
          return;
        }
      }
      buildKey=key;
      int code = signing().getInt("code:" + packageId, 0) + 1;
      byte[] input =
          new JSONObject()
              .put("project", packageId)
              .put("code", code)
              .put("source", files)
              .toString()
              .getBytes(StandardCharsets.UTF_8);
      if (input.length > 2300000)
        throw new IOException(text("Project exceeds the 2.3 MB build limit.", "项目超出 2.3 MB 构建上限。"));
      if (!signing().edit().putString(owner, workspace).commit())
        throw new IOException(text("Could not bind the signing identity.", "无法保存签名归属。"));
      inputFile = CompileService.createJob(a);
      Files.write(inputFile.toPath(), input);
      File prepared = inputFile;
      a.runOnUiThread(() -> {
        if (target != packageId || a.isDestroyed()) { prepared.delete(); return; }
        job = prepared;
        version = code;
        try { a.buildTip.launch(CompileService.request(a, prepared), BUILD,origin); }
        catch (Exception failure) { fail(failure.getMessage()); }
      });
    } catch (Exception e) {
      if (inputFile != null) inputFile.delete();
      a.runOnUiThread(() -> { if (target == packageId) fail(e.getMessage()); });
    }
  }

  boolean handles(int code) {
    return code == BUILD || code == SOURCE;
  }

  void result(int code, int result, Intent data) {
    if(code==SOURCE){
      String workspace=permissionWorkspace;
      permissionWorkspace=null;
      if(workspace!=null && installRecord!=null && session<0)launch(workspace,false);
      return;
    }
    File file = job;
    String id = target;
    int number = version;
    if (file == null || id == null) return;
    if (result != Activity.RESULT_OK) {
      if (result == Activity.RESULT_CANCELED) finish(problem("Cancelled. Do not retry automatically."));
      else fail(data == null ? null : data.getStringExtra("diagnostic"));
      return;
    }
    String rev = revision;
    a.io.execute(
        () -> {
          try {
            if (!DeviceSigner.ownsProject(a,file,id)) throw new IOException("APK verification failed");
            String cert=DeviceSigner.fingerprint(id);
            if (cert.isEmpty() || !cert.equals(signing().getString("pin:"+id,cert)))
              throw new IOException("Signing key mismatch");
            String sha=Updates.apkDigest(file);
            File output=BuildArtifacts.promote(a.getNoBackupFilesDir(),id,number,sha,file);
            if (job!=file || a.isDestroyed()) return;
            String lock=data!=null && data.hasExtra("dependencyLock")?data.getStringExtra("dependencyLock"):"";
            JSONObject receipt=receipt(id,number,sha,rev,output.length(),lock).put("reused",false);
            if (!signing().edit().putString("pin:"+id,cert).putInt("code:"+id,number)
                .putString("export:"+id,sha).putString("rev:"+id,rev)
                .putString("inputs:"+id,buildKey).putString("lock:"+id,lock)
                .putBoolean("managed:"+id,true).putInt("saved:"+id,number).commit())
              throw new IOException("Could not record APK");
            a.runOnUiThread(()->{
              if (job!=file || a.isDestroyed()) return;
              boolean manual=completion==null;
              finish(receipt);
              if (manual) a.message(text("APK saved in project","APK 已保存到项目"));
            });
          } catch (Exception e) {
            a.runOnUiThread(
                () -> {
                  if (job == file) fail(e.getMessage());
                });
          }
        });
  }

  private static JSONObject receipt(String id,int number,String sha,String rev,long bytes,String lock)
      throws Exception {
    JSONObject result=new JSONObject().put("saved",true).put("storage","managed")
        .put("packageId",id).put("versionCode",number).put("sha256",sha)
        .put("revision",rev).put("bytes",bytes).put("verified",true)
        .put("installAvailable",true).put("installTool","project_install")
        .put("requiresSystemConfirmation",true);
    if(!lock.isEmpty()){
      JSONObject spec=new JSONObject(lock);
      if(spec.getJSONArray("roots").length()>0)result.put("dependencyLock",spec);
    }
    return result;
  }

  private static JSONObject problem(String error) {
    return new JSONObject(java.util.Collections.singletonMap("error",error==null?"APK export failed":error));
  }

  private void finish(JSONObject receipt) {
    java.util.function.Consumer<JSONObject> callback=completion;
    clear();
    if(callback!=null)callback.accept(receipt);
  }

  void clear() {
    completion=null;
    if (job != null) job.delete();
    job = null;
    target = null;
    session=-1; digest=null; chat=null; revision=null; installRecord=null; permissionWorkspace=null; task=null;
  }

  private void fail(String error) {
    if(completion!=null){finish(problem(error));return;}
    clear();
    DialogStyle.builder(a)
        .setTitle(text("APK export failed", "APK 导出失败"))
        .setMessage(error == null ? text("Check your source and storage.", "请检查源码和存储空间。") : error)
        .setPositiveButton(text("Close", "关闭"), null)
        .show();
  }
}
