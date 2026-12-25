package app.vivy.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.widget.Toast;
import java.io.*;

final class SigningMigration {
  static final int REQUEST = 6051;
  private SigningMigration() {}

  static void offer(Main host, boolean zh) {
    new AlertDialog.Builder(host)
        .setTitle(zh ? "迁移本机开发签名" : "Import local development identity")
        .setMessage(zh ? "仅选择你保存的旧版 Vivy APK（如 Build 59）。验证后将旧版公开测试签名导入本机 Android 密钥库，不上传，也不写入新包。无需安装旧版。" :
            "Choose your saved Vivy APK (e.g. Build 59). After verification its public test signing identity will be imported into Android Keystore on this device only. No upload or reinstall.")
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(zh ? "选择旧版 APK" : "Choose old APK", (dialog, which) -> {
          Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
              .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
              .setType("application/vnd.android.package-archive");
          try {
            host.startActivityForResult(pick, REQUEST);
          } catch (android.content.ActivityNotFoundException missing) {
            Toast.makeText(host, zh ? "无法打开文件选择器" : "Document picker unavailable",
                Toast.LENGTH_LONG).show();
          }
        }).show();
  }

  static void result(Main host, int result, Intent data) {
    if (result != Activity.RESULT_OK || data == null || data.getData() == null
        || !"content".equals(data.getData().getScheme())) return;
    boolean zh = host.outcomes.chinese();
    android.content.Context app = host.getApplicationContext();
    new Thread(() -> {
      File apk = null;
      String message;
      try {
        apk = File.createTempFile("legacy-", ".apk", app.getCacheDir());
        try (InputStream in = app.getContentResolver().openInputStream(data.getData());
             OutputStream out = new FileOutputStream(apk)) {
          byte[] block = new byte[65536];
          long total = 0;
          for (int n; (n = in.read(block)) != -1;) {
            if ((total += n) > 128L * 1024 * 1024) throw new IOException();
            out.write(block, 0, n);
          }
        }
        DeviceSigner.migrate(app, apk);
        message = zh ? "签名已迁移，请重新发送构建命令。" : "Identity imported. Retry the build command.";
      } catch (Exception error) {
        message = zh ? "迁移失败，请选择原始 Vivy Build 59 安装包。" : "Import failed. Choose the original Vivy Build 59 APK.";
      } finally {
        if (apk != null) apk.delete();
      }
      String notice = message;
      host.runOnUiThread(() -> Toast.makeText(app, notice, Toast.LENGTH_LONG).show());
    }, "local-identity").start();
  }
}
