package app.vivy.android;

import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

public final class SourceBudgetTest {
  static void check(boolean ok) { if (!ok) throw new AssertionError(); }
  public static void main(String[] args) throws Exception {
    JSONObject files = new JSONObject();
    for (int i=0;i<SourceTree.MAX_FILES;i++) files.put("p"+i,"test");
    check(SourceTree.fits(files));
    files.put("overflow","test");
    check(!SourceTree.fits(files));
    JSONObject content = new JSONObject().put("title","文");
    int room = SourceTree.MAX_BYTES - content.toString().getBytes(StandardCharsets.UTF_8).length;
    content.put("title","文"+"a".repeat(room));
    check(SourceTree.fits(content));
    content.put("title","文"+"a".repeat(room+1));
    check(!SourceTree.fits(content));
    check(SkillImport.LIMIT == 4*1024*1024);
    System.out.println("PASS combined file and UTF-8 boundaries, unchanged download ceiling");
  }
}
