package app.vivy.android;

import android.app.AlertDialog;
import android.widget.Toast;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only a local user gesture may start the one-shot USB pairing. */
final class SigningMigration {
  private static final AtomicBoolean busy=new AtomicBoolean();
  private SigningMigration() {}

  static void offer(Main host,boolean zh) {
    if (busy.get()) return;
    new AlertDialog.Builder(host)
        .setTitle(zh?"本机更新签名":"Device update signing")
        .setMessage(zh?"仅在可信电脑已启动签发工具时继续。设备将生成不可导出的密钥，只发送证书和持钥证明。首次安装轮换包后，旧签名不能继续更新。卸载、清除数据或丢失设备密钥可能永久失去原地更新能力。":
            "Start the issuer on a trusted computer first. Only the public certificate and proof leave this device. After installing the rotated update, old releases cannot update this installation. Losing the key, clearing data or uninstalling may permanently prevent in-place updates.")
        .setNegativeButton(android.R.string.cancel,null)
        .setPositiveButton(zh?"连接签发端":"Connect issuer",(d,w)->{
          if (busy.compareAndSet(false,true))
            new Thread(()->pair(host,zh),"device-pairing").start();
        }).show();
  }

  private static void pair(Main host,boolean zh) {
    String message;
    try (Socket socket=new Socket()) {
      socket.connect(new InetSocketAddress("127.0.0.1",Enrollment.PORT),5000);
      socket.setSoTimeout(120000);
      DataInputStream in=new DataInputStream(socket.getInputStream());
      DataOutputStream out=new DataOutputStream(socket.getOutputStream());
      byte[] request=DeviceSigner.prepare(host,Enrollment.read(in));
      Enrollment.write(out,request);
      String code=Enrollment.code(request);
      CountDownLatch latch=new CountDownLatch(1);
      AtomicBoolean confirmed=new AtomicBoolean();
      host.runOnUiThread(()->{
        if (host.isFinishing() || host.isDestroyed()) { latch.countDown(); return; }
        AlertDialog dialog=new AlertDialog.Builder(host)
            .setTitle(zh?"核对签发端配对码":"Compare issuer code")
            .setMessage(code+"\n\n"+(zh?"仅在可信签发端显示相同配对码时确认。不匹配请取消。":
                "Confirm only if the trusted issuer shows this exact code. Otherwise cancel."))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(zh?"一致":"Codes match",(d,w)->confirmed.set(true))
            .setOnDismissListener(d->latch.countDown()).show();
        host.getWindow().getDecorView().postDelayed(()->{if(dialog.isShowing())dialog.dismiss();},90000);
      });
      if (!latch.await(91,TimeUnit.SECONDS) || !confirmed.get() || host.isDestroyed()) return;
      Enrollment.write(out,DeviceSigner.proof(host,request));
      DeviceSigner.accept(host,request,Enrollment.read(in));
      message=zh?"设备授权已保存。用 /build export 验证，安装后切换签名。":
          "Device authorized. Verify with /build export. Signing changes only after installation.";
    } catch(Exception failure) {
      message=zh?"未授权。确认签发端、配对码和当前版本后重试。":
          "Not authorized. Check issuer, pairing code and installed version before retrying.";
    } finally {busy.set(false);}
    String notice=message;
    host.runOnUiThread(()->Toast.makeText(host.getApplicationContext(),notice,Toast.LENGTH_LONG).show());
  }
}
