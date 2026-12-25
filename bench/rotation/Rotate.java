package lab.vivy.rotation;

import android.app.Activity;
import android.os.Bundle;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import com.android.apksig.ApkSigner;
import com.android.apksig.SigningCertificateLineage;
import java.io.*;
import java.nio.file.Files;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.UUID;

// Isolated, offline fixture. Never linked into the product.
public final class Rotate extends Activity {
  private File file(String name) { return new File(getFilesDir(), name); }
  private void report(String value) throws IOException {
    Files.write(file("result").toPath(),value.getBytes("UTF-8"));
  }
  @Override public void onCreate(Bundle saved) {
    super.onCreate(saved);
    new Thread(() -> {
      try {
        int v = getPackageManager().getPackageInfo(getPackageName(),0).versionCode;
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (v==1 && !ks.containsAlias("local")) {
          KeyPairGenerator k=KeyPairGenerator.getInstance("EC","AndroidKeyStore");
          k.initialize(new KeyGenParameterSpec.Builder("local",KeyProperties.PURPOSE_SIGN)
              .setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA512).build());
          k.generateKeyPair();
          Files.write(file("marker").toPath(),UUID.randomUUID().toString().getBytes("UTF-8"));
        }
        X509Certificate cert=(X509Certificate)ks.getCertificate("local");
        PrivateKey key=(PrivateKey)ks.getKey("local",null);
        if(key.getEncoded()!=null) throw new IllegalStateException("exportable");
        Files.write(file("device.der").toPath(),cert.getEncoded());
        String result="version="+v+" marker="+new String(Files.readAllBytes(file("marker").toPath()),"UTF-8")
            +" uid="+android.os.Process.myUid()+" nonexportable=true";
        if(file("in"+(v+1)).exists()) {
          ApkSigner.SignerConfig signer=new ApkSigner.SignerConfig.Builder("local",key,Collections.singletonList(cert)).build();
          ApkSigner.Builder b=new ApkSigner.Builder(Collections.singletonList(signer))
              .setInputApk(file("in"+(v+1))).setOutputApk(file("out"+(v+1)))
              .setMinSdkVersion(28).setV1SigningEnabled(false).setV2SigningEnabled(false)
              .setV3SigningEnabled(true).setV4SigningEnabled(false);
          if(v==1 && file("lineage").exists())
            b.setMinSdkVersionForRotation(28).setSigningCertificateLineage(SigningCertificateLineage.readFromFile(file("lineage")));
          b.build().sign();
          result+=" signed="+(v+1);
        }
        report(result);
      } catch(Exception e) {
        try {report("ERROR "+android.util.Log.getStackTraceString(e));} catch(Exception ignored) {}
      }
    }).start();
  }
}
