import java.io.*;
import java.security.*;
import java.security.cert.*;
import com.android.apksig.SigningCertificateLineage;
import com.android.apksig.SigningCertificateLineage.SignerConfig;

class Grant {
  public static void main(String[] args) throws Exception {
    KeyStore ks=KeyStore.getInstance("PKCS12");
    char[] pass=System.getenv("LAB_PASS").toCharArray();
    try(InputStream in=new FileInputStream(args[0])) {ks.load(in,pass);}
    X509Certificate device;
    try(InputStream in=new FileInputStream("device.der")) {
      device=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in);
    }
    SignerConfig parent=new SignerConfig.Builder((PrivateKey)ks.getKey("fixture",pass),
        (X509Certificate)ks.getCertificate("fixture")).build();
    SignerConfig child=new SignerConfig.Builder((com.android.apksig.KeyConfig)null,device).build();
    new SigningCertificateLineage.Builder(parent,child).setMinSdkVersion(28).build().writeToFile(new File("lineage"));
  }
}
