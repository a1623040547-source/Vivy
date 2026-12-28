package app.vivy.android;

import java.io.*;
import java.nio.file.*;
import java.util.Properties;

/** One private unsigned preflight, valid only for this installation, version and exact source.
 * Only the compiler owns this cache. Publication, consumption and cleanup share its job lock. */
final class CheckedBuild {
  final File dir,apk,receipt;
  final String key;
  CheckedBuild(File cache,String key){
    dir=new File(cache,"review");
    apk=new File(dir,"candidate.apk");
    receipt=new File(dir,"receipt");
    this.key=key;
  }
  boolean take(File output) {
    try {
      if(!apk.isFile() || !receipt.isFile() || Files.isSymbolicLink(apk.toPath()))return false;
      Properties p=new Properties();
      try(InputStream in=new FileInputStream(receipt)){p.load(in);}
      if(!key.equals(p.getProperty("input")) || !BuildArtifacts.digest(apk).equals(p.getProperty("sha")))return false;
      Files.move(apk.toPath(),output.toPath(),StandardCopyOption.ATOMIC_MOVE);
      return true;
    }catch(Exception miss){return false;}
    finally {clear();}
  }
  void clear(){receipt.delete();apk.delete();}
  void save(File file){
    try {
      Files.createDirectories(dir.toPath());
      Properties p=new Properties();
      p.setProperty("input",key);
      p.setProperty("sha",BuildArtifacts.digest(file));
      receipt.delete();
      Files.move(file.toPath(),apk.toPath(),StandardCopyOption.ATOMIC_MOVE);
      try(FileOutputStream out=new FileOutputStream(receipt)){p.store(out,null);out.getFD().sync();}
    }catch(Exception evicted){clear();}
  }
}
