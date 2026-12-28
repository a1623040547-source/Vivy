package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Optional last successful Kotlin + javac + D8 stage per package, never a signed APK.
 * Resource linking and dependency resolution always run first. Android can evict this at any time. */
final class DexReuse {
  private final Path slot;
  private final byte[] key;
  static final long MAX=96L<<20;
  DexReuse(File cache,String target,File job,File kit,List<String> inputs,String cp,List<String> program)
      throws Exception {
    slot=cache.toPath().resolve("dex-reuse").resolve(target+".bin");
    MessageDigest hash=MessageDigest.getInstance("SHA-256");
    try(DataOutputStream data=new DataOutputStream(new DigestOutputStream(new OutputStream(){
      public void write(int b){}
      public void write(byte[] b,int off,int len){}
    },hash))){
      data.writeUTF("v1:k2-compose,javac17,d8-release-api28");
      data.writeUTF(kit.getName());
      data.writeUTF(target);
      for(String file:inputs){
        Path path=Paths.get(file);
        data.writeUTF(job.toPath().relativize(path).toString());
        data.writeLong(Files.size(path));
        Files.copy(path,data);
      }
      data.writeUTF("classpath");
      for(String file:cp.split(":")){
        Path p=Paths.get(file);
        if(p.startsWith(kit.toPath()))data.writeUTF(kit.toPath().relativize(p).toString());
        else {
          data.writeUTF(p.getFileName().toString());
          data.writeBoolean(program.contains(file));
          data.writeLong(Files.size(p));
          Files.copy(p,data);
        }
      }
    }
    key=hash.digest();
  }

  boolean restore(File dex) throws IOException {
    if(!Files.isRegularFile(slot,LinkOption.NOFOLLOW_LINKS))return false;
    // Never unpack into the final directory until every byte has been checked.
    Path temp=Files.createTempDirectory(dex.getParentFile().toPath(),"dex-read");
    try(DataInputStream in=new DataInputStream(new BufferedInputStream(Files.newInputStream(slot)))){
      byte[] saved=new byte[32];
      in.readFully(saved);
      if(!MessageDigest.isEqual(saved,key))return false;
      int count=in.readInt();
      if(count<1 || count>256)return false;
      long budget=MAX;
      byte[] buf=new byte[65536];
      for(int i=1;i<=count;i++){
        int left=in.readInt();
        if(left<=0 || (budget-=left)<0)return false;
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(OutputStream out=Files.newOutputStream(temp.resolve(name(i)))){
          while(left>0){
            int n=Math.min(left,buf.length);
            in.readFully(buf,0,n);
            digest.update(buf,0,n);
            out.write(buf,0,n);
            left-=n;
          }
        }
        in.readFully(saved);
        if(!MessageDigest.isEqual(saved,digest.digest()))return false;
      }
      if(in.read()!=-1)return false;
      Files.move(temp,dex.toPath());
      return true;
    } catch(Exception miss){return false;}
    finally {
      File[] files=temp.toFile().listFiles();
      if(files!=null)for(File file:files)file.delete();
      temp.toFile().delete();
    }
  }

  private static String name(int index){return index==1?"classes.dex":"classes"+index+".dex";}

  void remember(File dex) throws Exception {
    File[] files=dex.listFiles((d,n)->n.endsWith(".dex"));
    if(files==null || files.length==0)return;
    Files.createDirectories(slot.getParent());
    Path temp=Files.createTempFile(slot.getParent(),"writing-",".tmp");
    try {
      try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))){
        out.write(key);
        out.writeInt(files.length);
        long budget=MAX;
        for(int i=1;i<=files.length;i++){
          Path file=dex.toPath().resolve(name(i));
          long size=Files.size(file);
          if(size<=0 || (budget-=size)<0)return;
          out.writeInt((int)size);
          MessageDigest digest=MessageDigest.getInstance("SHA-256");
          Files.copy(file,new DigestOutputStream(out,digest));
          out.write(digest.digest());
        }
      }
      Files.move(temp,slot,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    } finally { Files.deleteIfExists(temp); }
  }
}
