package app.vivy.android;
import java.nio.file.*;
import java.util.UUID;

public class CheckpointHomeTest {
  public static void main(String[] args)throws Exception {
    Path chat=Files.createTempDirectory(Paths.get(args[0]),"chat");
    String id=UUID.randomUUID().toString();
    Path original=Files.createDirectory(chat.resolve(UUID.randomUUID().toString()));
    Files.writeString(original.resolve("thread-id"),id);
    Path fresh=Files.createDirectory(chat.resolve(UUID.randomUUID().toString()));
    Files.writeString(fresh.resolve("thread-id"),UUID.randomUUID().toString());
    Files.createSymbolicLink(chat.resolve(UUID.randomUUID().toString()),original);
    if(!original.toFile().equals(CheckpointHome.find(chat.toFile(),id)))throw new AssertionError();
    if(CheckpointHome.find(chat.toFile(),UUID.randomUUID().toString())!=null)throw new AssertionError();
    Files.writeString(fresh.resolve("thread-id"),id);
    if(CheckpointHome.find(chat.toFile(),id)!=null)throw new AssertionError();
    System.out.println("Checkpoint selection: new catalog, foreign id, symlink and ambiguity passed");
  }
}
