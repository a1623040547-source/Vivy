package app.vivy.android;

import java.io.*;
import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.zip.CRC32;
import java.util.zip.InflaterInputStream;

/** Bounded, static PNG envelope shared by repository, patch, verifier and renderer. */
final class SkillPng {
  private SkillPng() {}
  static final int MAX_BYTES = 71994; // fits the 96,000-character source entry with its base64: prefix
  static final int MAX_EDGE = 512;

  static byte[] bytes(String source) throws IOException {
    if (source == null || source.length() > 96000 || !source.startsWith("base64:"))
      throw new IOException("Missing PNG data");
    byte[] data;
    try {
      data = Base64.getDecoder().decode(source.substring(7));
    } catch (IllegalArgumentException bad) {
      throw new IOException("Invalid PNG encoding");
    }
    if (!source.equals("base64:" + Base64.getEncoder().encodeToString(data))) throw new IOException("Noncanonical PNG");
    verify(data);
    return data;
  }

  private static void require(boolean ok) throws IOException {
    if (!ok) throw new IOException("Invalid or oversized static skill PNG");
  }

  private static void verify(byte[] data) throws IOException {
    require(data.length >= 57 && data.length <= MAX_BYTES);
    ByteBuffer buf = ByteBuffer.wrap(data);
    require(buf.getLong() == 0x89504e470d0a1a0aL);
    ByteArrayOutputStream stream = new ByteArrayOutputStream();
    CRC32 crc = new CRC32();
    int width=0, height=0;
    while (buf.remaining() >= 12) {
      int size=buf.getInt(), start=buf.position();
      require(size >= 0 && size <= buf.remaining()-8);
      int type=buf.getInt();
      crc.reset();
      crc.update(data,start,size+4);
      buf.position(start+4+size);
      require((int)crc.getValue()==buf.getInt());
      if (type==0x49484452) { // IHDR
        require(start==12 && size==13);
        width=buf.getInt(start+4);
        height=buf.getInt(start+8);
        require(width>0 && width<=MAX_EDGE && height>0 && height<=MAX_EDGE);
      } else {
        require(width!=0 && type!=0x6163544c); // no animation control
        if (type==0x49444154) stream.write(data,start+4,size);
        if (type==0x49454e44) {
          require(size==0 && !buf.hasRemaining() && stream.size()>0);
          // Bound inflation even for interlaced RGBA16. Android decodes pixels, palette and filters.
          try (InflaterInputStream input=new InflaterInputStream(new ByteArrayInputStream(stream.toByteArray()))) {
            byte[] chunk=new byte[8192];
            int count=0;
            for(int n;(n=input.read(chunk))!=-1;) {
              count+=n;
              require(count<=height*(8*width+16));
            }
            require(count>=height);
          }
          return;
        }
      }
    }
    throw new IOException("Incomplete PNG");
  }
}
