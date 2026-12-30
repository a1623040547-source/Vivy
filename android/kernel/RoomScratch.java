package app.vivy.android;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** A repeatable path, never shared contents. Called under the native store lease. */
final class RoomScratch {
  private RoomScratch() {}

  static File create(File cache, String store) {
    File path=new File(cache,"room-tmp-"+UUID.nameUUIDFromBytes(store.getBytes(StandardCharsets.UTF_8)));
    // Another launch, a crash survivor, or a link: do not use or remove it.
    return path.mkdir()?path:null;
  }
}
