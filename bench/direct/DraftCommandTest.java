package app.vivy.android;

/** Run against the Android compiler's output before R8. */
public final class DraftCommandTest {
  public static void main(String[] args) {
    for (String text : new String[]{"/build export draft"," /BUILD  Export   draft ", "/build\texport draft"}) {
      if (!Distribution.requested(text) || !Distribution.exportsDraft(text)) throw new AssertionError(text);
    }
    for (String text : new String[]{"/build", "/build export", "/build export draft install",
        "please /build export draft", "/build export drafts", "/build add group:name:1"}) {
      if (Distribution.exportsDraft(text)) throw new AssertionError(text);
    }
    System.out.println("Draft command scope verified");
  }
}
