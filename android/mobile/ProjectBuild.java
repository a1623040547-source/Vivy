package app.vivy.android;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONObject;

/** Standalone APK export never creates a Vivy update or enters its installation journal. */
final class ProjectBuild {
  private static final int BUILD = 42, SAVE = 43;
  private static final int ACCESS =
      Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
  private final Main a;
  private File job;
  private Uri exchange;
  private String target;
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
                + "                var count by rememberSaveable { mutableStateOf(0) }\n"
                + "                Column(Modifier.fillMaxSize().safeDrawingPadding(),\n"
                + "                    verticalArrangement = Arrangement.spacedBy(24.dp,"
                + " Alignment.CenterVertically),\n"
                + "                    horizontalAlignment = Alignment.CenterHorizontally) {\n"
                + "                    Text(getString(R.string.app_name), style ="
                + " MaterialTheme.typography.titleLarge)\n"
                + "                    Text(count.toString(), style ="
                + " MaterialTheme.typography.displayLarge)\n"
                + "                    Button(onClick = { count++ }) { Text(\"+1\") }\n"
                + "                }\n"
                + "            }\n"
                + "        }\n"
                + "    }\n"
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

  void start(String workspace, String packageId, String title, JSONObject files) {
    if (target != null || a.running || a.busy) {
      a.message(text("Wait for the current task to finish.", "请先等待当前任务结束。"));
      return;
    }
    if (!LocalBuild.available(a)) {
      a.message(
          text(
              "This build requires the ARM64 compiler and 4 KiB memory pages.",
              "构建需要 ARM64 编译器和 4 KiB 内存页。"));
      return;
    }
    if (!validId(packageId) || files == null || !files.has("android/app/AndroidManifest.xml")) {
      a.message(text("Check the package ID and Android manifest.", "请检查应用包名与清单文件。"));
      return;
    }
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
      target = packageId;
      version = code;
      if (signing().edit().putString(owner, workspace).commit()) launch(input);
      else fail(text("Could not bind the signing identity.", "无法保存签名归属。"));
    } catch (Exception e) {
      fail(e.getMessage());
    }
  }

  private void launch(byte[] input) {
    try {
      File folder = new File(a.getCacheDir(), "shared/compile");
      if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException();
      job = File.createTempFile("job-", ".bin", folder);
      Files.write(job.toPath(), input);
      exchange = FileProvider.getUriForFile(a, a.getPackageName() + ".files", job);
      a.startActivityForResult(
          new Intent(a, CompileActivity.class)
              .setData(exchange)
              .putExtra("standalone", true)
              .addFlags(ACCESS),
          BUILD);
    } catch (Exception failure) {
      fail(failure.getMessage());
    }
  }

  boolean handles(int code) {
    return code == BUILD || code == SAVE;
  }

  void result(int code, int result, Intent data) {
    File file = job;
    String id = target;
    int number = version;
    if (file == null || id == null) return;
    if (result != Activity.RESULT_OK) {
      if (result == Activity.RESULT_CANCELED) clear();
      else fail(data == null ? null : data.getStringExtra("diagnostic"));
      return;
    }
    Uri uri = data == null ? null : data.getData();
    a.io.execute(
        () -> {
          try {
            if (code == BUILD) {
              if (!DeviceSigner.ownsProject(a, file, id))
                throw new IOException("APK verification failed");
              String cert = DeviceSigner.fingerprint(id);
              if (cert.isEmpty()
                  || !cert.equals(signing().getString("pin:" + id, cert))
                  || !signing()
                      .edit()
                      .putString("pin:" + id, cert)
                      .putInt("code:" + id, number)
                      .commit()) throw new IOException("Signing key mismatch");
              a.runOnUiThread(
                  () -> {
                    if (job != file || a.isDestroyed()) return;
                    try {
                      a.startActivityForResult(
                          new Intent(Intent.ACTION_CREATE_DOCUMENT)
                              .addCategory(Intent.CATEGORY_OPENABLE)
                              .setType("application/vnd.android.package-archive")
                              .putExtra(Intent.EXTRA_TITLE, id + "-" + number + ".apk"),
                          SAVE);
                    } catch (Exception e) {
                      fail(e.getMessage());
                    }
                  });
            } else {
              if (uri == null || !"content".equals(uri.getScheme())) throw new IOException();
              try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null || Files.copy(file.toPath(), out) != file.length())
                  throw new IOException();
              }
              a.runOnUiThread(
                  () -> {
                    if (job != file) return;
                    clear();
                    a.message(text("APK saved", "APK 已保存"));
                  });
            }
          } catch (Exception e) {
            a.runOnUiThread(
                () -> {
                  if (job == file) fail(e.getMessage());
                });
          }
        });
  }

  void clear() {
    if (exchange != null) a.revokeUriPermission(exchange, ACCESS);
    if (job != null) job.delete();
    exchange = null;
    job = null;
    target = null;
  }

  private void fail(String error) {
    clear();
    DialogStyle.builder(a)
        .setTitle(text("APK export failed", "APK 导出失败"))
        .setMessage(error == null ? text("Check your source and storage.", "请检查源码和存储空间。") : error)
        .setPositiveButton(text("Close", "关闭"), null)
        .show();
  }
}
