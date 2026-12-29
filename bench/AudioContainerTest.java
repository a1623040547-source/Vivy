package app.vivy.android;

// javac -d "$out" android/environment/AudioContainer.java bench/AudioContainerTest.java
// java -cp "$out" app.vivy.android.AudioContainerTest
public final class AudioContainerTest {
  static void check(String reported, String mime, String extension) {
    AudioContainer found = AudioContainer.identify(reported,true,false);
    if (found == null || !mime.equals(found.mime) || !extension.equals(found.extension)
        || !found.mime.startsWith("audio/") || AudioContainer.identify(found.mime,true,false)!=found
        || AudioContainer.identify(reported,false,false)!=null
        || AudioContainer.identify(reported,true,true)!=null) throw new AssertionError(reported);
  }
  public static void main(String[] args) {
    check("video/mp4","audio/mp4","m4a");
    check("audio/x-m4a","audio/mp4","m4a");
    check("application/ogg","audio/ogg","ogg");
    check("audio/x-wav","audio/wav","wav");
    check("audio/mpeg","audio/mpeg","mp3");
    check("audio/flac","audio/flac","flac");
    for (String unknown : new String[]{null,"audio/aac","application/octet-stream","video/webm"})
      if (AudioContainer.identify(unknown,true,false)!=null) throw new AssertionError(unknown);
    System.out.println("PASS audio container aliases, round trips and track mismatches");
  }
}
