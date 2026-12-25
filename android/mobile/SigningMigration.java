package app.vivy.android;

import android.app.AlertDialog;
import android.widget.Toast;
import java.io.*;
import java.net.*;
import javax.net.ssl.*;
import java.security.KeyStore;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Only a local user gesture may start the one-shot HTTPS pairing. */
final class SigningMigration {
  private static final AtomicBoolean busy=new AtomicBoolean();
  private SigningMigration() {}

  static void offer(Main host,boolean zh) {
    if (busy.get()) return;
    new AlertDialog.Builder(host)
        .setTitle(zh?"本机更新签名":"Device update signing")
        .setMessage(zh?"仅在可信签发端就绪时继续。设备将生成不可导出的密钥，只发送证书和持钥证明。首次安装轮换包后，旧签名不能继续更新。卸载、清除数据或丢失设备密钥可能永久失去原地更新能力。":
            "Start the issuer on a trusted computer first. Only the public certificate and proof leave this device. After installing the rotated update, old releases cannot update this installation. Losing the key, clearing data or uninstalling may permanently prevent in-place updates.")
        .setNegativeButton(android.R.string.cancel,null)
        .setPositiveButton(zh?"连接签发端":"Connect issuer",(d,w)->{
          if (busy.compareAndSet(false,true))
            new Thread(()->pair(host,zh),"device-pairing").start();
        }).show();
  }

  private static void pair(Main host,boolean zh) {
    String message;
    try {
      Endpoint issuer=new Endpoint(host);
      byte[] request=DeviceSigner.prepare(host,issuer.post("challenge",new byte[0]));
      Enrollment.check(java.util.Arrays.equals(issuer.post("review",request),Enrollment.unpack(request,5)[3]));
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
      DeviceSigner.accept(host,request,issuer.post("approve",Enrollment.pack(request,DeviceSigner.proof(host,request))));
      message=zh?"设备授权已保存。用 /build export 验证，安装后切换签名。":
          "Device authorized. Verify with /build export. Signing changes only after installation.";
    } catch(FileNotFoundException missing) {
      message=zh?"此版本未配置 HTTPS 签发端。":"No HTTPS issuer configured in this build.";
    } catch(Exception failure) {
      message=zh?"未授权。确认签发端、配对码和当前版本后重试。":
          "Not authorized. Check issuer, pairing code and installed version before retrying.";
    } finally {busy.set(false);}
    String notice=message;
    host.runOnUiThread(()->Toast.makeText(host.getApplicationContext(),notice,Toast.LENGTH_LONG).show());
  }

  private static final class Endpoint {
    final URL base;
    SSLSocketFactory tls;
    Endpoint(Main host) throws Exception {
      try(DataInputStream in=new DataInputStream(host.getAssets().open("issuer.bin"))) {
        base=new URL(in.readUTF());
        Enrollment.check("https".equals(base.getProtocol()));
        int size=in.readInt();
        Enrollment.check(size>=0 && size<=8192);
        if(size>0) {
          byte[] der=new byte[size];
          in.readFully(der);
          java.security.cert.X509Certificate cert=Enrollment.certificate(der);
          cert.checkValidity();
          KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType());
          trust.load(null,null);
          trust.setCertificateEntry("issuer",cert);
          TrustManagerFactory managers=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
          managers.init(trust);
          SSLContext context=SSLContext.getInstance("TLS");
          context.init(null,managers.getTrustManagers(),null);
          tls=context.getSocketFactory();
        }
      }
    }
    byte[] post(String route,byte[] body) throws Exception {
      HttpsURLConnection c=(HttpsURLConnection)new URL(base,route).openConnection();
      try {
        if(tls!=null)c.setSSLSocketFactory(tls);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setConnectTimeout(8000);
        c.setReadTimeout(120000);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type","application/octet-stream");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(body.length);
        try(OutputStream out=c.getOutputStream()){out.write(body);}
        Enrollment.check(c.getResponseCode()==200);
        try(DataInputStream in=new DataInputStream(c.getInputStream())){
          byte[] value=Enrollment.read(in);
          Enrollment.check(in.read()==-1);
          return value;
        }
      } finally {c.disconnect();}
    }
  }
}
