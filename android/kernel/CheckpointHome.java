package app.vivy.android;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.UUID;

/** Resolve a recorded native thread within one chat. A tool catalog change
 * changes the default directory, but never the identity of an in-flight turn. */
final class CheckpointHome {
  static File find(File chat,String nativeId) throws IOException {
    if(nativeId==null || !uuid(nativeId) || Files.isSymbolicLink(chat.toPath()))return null;
    File[] dirs=chat.listFiles();
    if(dirs==null)return null;
    File match=null;
    for(File dir:dirs) {
      if(!uuid(dir.getName()) || !Files.isDirectory(dir.toPath(),LinkOption.NOFOLLOW_LINKS))continue;
      File key=new File(dir,"thread-id");
      if(!Files.isRegularFile(key.toPath(),LinkOption.NOFOLLOW_LINKS) || key.length()!=36)continue;
      if(!nativeId.equals(new String(Files.readAllBytes(key.toPath()),java.nio.charset.StandardCharsets.US_ASCII)))continue;
      if(match!=null)return null;
      match=dir;
    }
    return match;
  }

  private static boolean uuid(String value) {
    try {return UUID.fromString(value).toString().equals(value);}
    catch(IllegalArgumentException bad){return false;}
  }
}
