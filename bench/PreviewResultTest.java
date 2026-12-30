package app.vivy.android;

public final class PreviewResultTest {
  public static void main(String[] args) {
    for (String invalid : new String[]{null,"null","{}","42","[]","\"a\" true","\"  \"",
        "\"hidden\\nbreak\"","\"a\\u202eb\"","\"\\uD800\"","\""+ "A".repeat(161)+"\""}) {
      if (PreviewResult.decode(invalid)!=null) throw new AssertionError(invalid);
    }
    if (!"蓝色 🌙".equals(PreviewResult.decode("\"蓝色 🌙\""))) throw new AssertionError();
    if (!PreviewResult.valid("A".repeat(160))) throw new AssertionError();
    System.out.println("Preview: optional bounded single-line draft data passed");
  }
}
