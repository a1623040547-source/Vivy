package app.vivy.android;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.EditText;
import java.io.*;
import java.net.*;
import java.util.Arrays;
import javax.net.ssl.*;
import java.security.KeyStore;

/** A native owner prompt, outside the conversation, workspace and tool arguments. */
final class UpdateIdentity {
  private static final class Denied extends IOException {}
  private UpdateIdentity() {}

  static void request(Main a, boolean zh, Runnable resume) {
    int generation=a.generation;
    org.json.JSONObject task=a.task;
    a.busy=true;
    EditText field=new EditText(a);
    field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    field.setSaveEnabled(false);
    field.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
    field.setHint(zh?"Vivy 账户密码":"Vivy account password");
    AlertDialog dialog=new AlertDialog.Builder(a)
        .setTitle(zh?"允许这台手机更新 Vivy？":"Let this phone update Vivy?")
        .setMessage(zh?"首次更新需验证你的 Vivy 身份。更新后只能用本机密钥继续升级，旧安装包将无法覆盖。卸载、清除数据或丢失手机可能无法恢复。请先备份重要数据。":
          "Verify your Vivy account once. After the update only this phone can sign new updates. Old packages will no longer update it. Uninstalling, clearing data or losing the phone may prevent recovery. Back up important data first.")
        .setView(field).setNegativeButton(android.R.string.cancel,(d,w)->d.cancel())
        .setPositiveButton(zh?"验证并继续":"Verify and continue",null).create();
    dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    java.util.function.BooleanSupplier active=()->!a.isDestroyed() && !a.isFinishing()
        && task==a.task && generation==a.generation && a.running;
    dialog.setOnCancelListener(d->{
      field.getText().clear();
      if(active.getAsBoolean()) a.builder.pause(zh?"已取消更新，草稿已保留。":"Update cancelled. Draft saved.");
    });
    dialog.show();
    android.widget.Button ok=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
    ok.setOnClickListener(v->{
      if(!active.getAsBoolean()){dialog.dismiss();return;}
      if(field.length()==0 || field.length()>256){field.setError(zh?"请输入密码":"Enter your password");return;}
      byte[] secret=field.getText().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
      field.getText().clear();
      field.setEnabled(false);
      dialog.setCancelable(false);
      dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
      ok.setEnabled(false);
      ok.setText(zh?"验证中…":"Verifying…");
      new Thread(()->{
        String error=null;
        try {
          Endpoint issuer=new Endpoint(a);
          byte[] request=DeviceSigner.prepare(a,issuer.post("challenge",new byte[0]));
          byte[] body=Enrollment.pack(request,DeviceSigner.proof(a,request),secret);
          try { DeviceSigner.accept(a,request,issuer.post("approve",body)); }
          finally {Arrays.fill(body,(byte)0);}
        } catch(Denied e) {
          error=zh?"无法验证身份或账户已绑定其他设备。":"Check your password or existing device registration.";
        } catch(Exception e) {
          error=zh?"暂时无法启用更新，请稍后重试。":"Update setup unavailable. Try again later.";
        } finally {Arrays.fill(secret,(byte)0);}
        String failure=error;
        a.runOnUiThread(()->{
          if(!active.getAsBoolean()){if(!a.isDestroyed())dialog.dismiss();return;}
          if(failure!=null){
            dialog.setCancelable(true);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
            field.setEnabled(true);field.setError(failure);
            ok.setEnabled(true);ok.setText(zh?"重试":"Retry");return;
          }
          dialog.dismiss();
          a.busy=false;
          a.builder.clear();
          resume.run();
        });
      },"device-authorization").start();
    });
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
        c.setReadTimeout(20000);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type","application/octet-stream");
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(body.length);
        try(OutputStream out=c.getOutputStream()){out.write(body);}
        if (c.getResponseCode()==403) throw new Denied();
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
