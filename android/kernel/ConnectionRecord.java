package app.vivy.android;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.Key;
import java.security.SecureRandom;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.json.JSONObject;

/** The authenticated header selects the original portable format or an installation key. */
final class ConnectionRecord {
  private static final int PORTABLE=0x56435901, DEVICE=0x56435902;
  final boolean portable;
  private final byte[] salt = new byte[16];

  ConnectionRecord(boolean portable) {
    this.portable=portable;
    new SecureRandom().nextBytes(salt);
  }

  ConnectionRecord(byte[] bytes,long expected) throws IOException {
    if (bytes.length<56) throw new IOException();
    ByteBuffer header=ByteBuffer.wrap(bytes);
    int magic=header.getInt();
    if ((magic!=PORTABLE && magic!=DEVICE) || header.getLong()!=expected) throw new IOException();
    portable=magic==PORTABLE;
    header.get(salt);
  }

  Key derive(char[] password) throws Exception {
    if (!portable || password==null || password.length==0) throw new IOException();
    PBEKeySpec spec=new PBEKeySpec(password,salt,600000,256);
    try {
      return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(),"AES");
    } finally { spec.clearPassword(); }
  }

  JSONObject open(Key key,byte[] record) throws Exception {
    Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,record,28,12));
    cipher.updateAAD(record,0,28);
    return new JSONObject(new String(cipher.doFinal(record,40,record.length-40),"UTF-8"));
  }

  byte[] seal(Key key,long next,JSONObject value) throws Exception {
    byte[] header=ByteBuffer.allocate(28).putInt(portable?PORTABLE:DEVICE).putLong(next).put(salt).array();
    Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE,key);
    cipher.updateAAD(header);
    byte[] encrypted=cipher.doFinal(value.toString().getBytes("UTF-8"));
    return ByteBuffer.allocate(40+encrypted.length).put(header).put(cipher.getIV()).put(encrypted).array();
  }
}
