package app.vivy.android;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.attribute.BasicFileAttributes;

/** The working directory captured before Core starts, not a later symlink target. */
final class CheckoutDirectory {
  final File path;
  private final Object identity;

  CheckoutDirectory(File root,String relative) throws IOException {
    if(Files.isSymbolicLink(root.toPath()))throw new IOException("Invalid checkout root");
    File base=root.getCanonicalFile();
    path=relative.isEmpty()?base:new File(base,relative);
    if(!path.toPath().startsWith(base.toPath()) || !path.equals(path.getCanonicalFile()))
      throw new IOException("Invalid checkout path");
    identity=key();
  }

  private Object key() throws IOException {
    BasicFileAttributes attr=Files.readAttributes(path.toPath(),BasicFileAttributes.class);
    if(!attr.isDirectory() || attr.fileKey()==null)throw new IOException("Missing checkout");
    return attr.fileKey();
  }

  boolean unchanged() {
    try{return path.equals(path.getCanonicalFile()) && identity.equals(key());}
    catch(IOException ignored){return false;}
  }
}
