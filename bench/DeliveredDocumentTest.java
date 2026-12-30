package app.vivy.android;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.json.JSONObject;

final class DeliveredDocumentTest {
  private static void check(boolean result) {
    if (!result) throw new AssertionError();
  }
  interface Attempt { void run() throws Exception; }
  static void reject(Attempt task) throws Exception {
    try { task.run(); throw new AssertionError("unexpected document accepted"); }
    catch (IOException expected) { }
  }
  public static void main(String[] args) throws Exception {
    check(DeliveredDocument.text(DeliveredDocument.inline("light.html", "<b>灯</b>")).equals("<b>灯</b>"));
    String result = "<output data-vivy-result>Dusk 942</output>";
    check(DeliveredDocument.replyHint(result).isEmpty());
    check(DeliveredDocument.replyHint("<OUTPUT HIDDEN='false' data-vivy-result></output>").contains("hidden"));
    check(DeliveredDocument.replyHint("<output data-vivy-result hidden></output>").contains("hidden"));
    check(DeliveredDocument.replyHint(result + result).contains("Multiple"));
    String example = "<output hidden data-vivy-result></output>";
    check(DeliveredDocument.replyHint("<!--"+example+"--><script>let s='"+example+"'</script>"+result).isEmpty());
    check(DeliveredDocument.replyHint("<output title='> hidden' data-vivy-result>").isEmpty());
    check(DeliveredDocument.replyHint("<output aria-hidden data-vivy-result-x>").isEmpty());
    for (String bad : new String[]{"../light.html", "a\\b.md", "a.png", ".html", "file.md "})
      reject(() -> DeliveredDocument.inline(bad, "x"));
    reject(() -> DeliveredDocument.inline("a.md", " "));
    reject(() -> DeliveredDocument.inline("a.md", "灯".repeat(90000)));
    check(DeliveredDocument.extension("delivery","brief.Markdown").equals("md"));
    check(DeliveredDocument.extension("delivery","brief.HTM").equals("html"));
    check(DeliveredDocument.extension("upload","brief.html").isEmpty());
    check(DeliveredDocument.extension("attachment_read","brief.md").isEmpty());
    check(DeliveredDocument.extension("delivery","brief.html.bin").isEmpty());
    check(!DeliveredDocument.label("md","private\u202e.md").contains("\u202e"));
    byte[] text="\ufeff# Title\r\n🌊".getBytes(StandardCharsets.UTF_8);
    MessageDigest hash=MessageDigest.getInstance("SHA-256");
    DeliveredDocument.bind(hash,"room",4,"md");
    String name="delivery."+HexFormat.of().formatHex(hash.digest(text))+".md";
    check(DeliveredDocument.verified(text,"room",4,name).equals("# Title\n🌊"));
    reject(()->DeliveredDocument.verified(text,"room",5,name));
    reject(()->DeliveredDocument.verified(text,"other",4,name));
    reject(()->DeliveredDocument.verified(text,"room",4,"../"+name));
    reject(()->DeliveredDocument.verified(text,"room",4,name.replace(".md",".html")));
    text[5]++;
    reject(()->DeliveredDocument.verified(text,"room",4,name));
    reject(()->DeliveredDocument.text(new byte[]{65,0,66}));
    reject(()->DeliveredDocument.text(new byte[]{(byte)0x80}));
    reject(()->DeliveredDocument.text(new byte[DeliveredDocument.MAX+1]));
    String html="<head><title>hidden</title></head><p>Once</p><script>alert(1)</script>"+
        "<style>oops</style><img src='https://example.test'><a href='file:///private'>Read</a><p>Twice</p>";
    String safe=PublicSource.stripMarkup(html,true);
    check(safe.contains("Once") && safe.contains("Twice") && safe.contains("Read"));
    check(!safe.matches("(?s).*(hidden|oops|alert|https|private|[<>]).*"));
    String report=PublicSource.stripMarkup("<h2 title='a > HiddenAttr'>Costs</h2>"+
        "<p>Price < 40 and distance > 2</p><!-- a > HiddenComment -->"+
        "<script>if (x < 4) alert(1)</script><p>Fin<b>ish</b></p>",true,"H");
    check(report.contains("H2 Costs") && report.contains("Price &lt; 40 and distance > 2"));
    check(report.contains("Finish") && !report.contains("Hidden") && !report.contains("alert"));
    JSONObject task=new JSONObject("{taskId:job,thread:chat,planMode:true,historyEnd:4,finalPlanSeq:6,targetId:target,status:Running}");
    check(PlanHandoff.document(task,"chat",6) && !PlanHandoff.available(task,"chat","job",6));
    check(PlanHandoff.available(task.put("status","Answered"),"chat","job",6));
    check(!PlanHandoff.document(task,"other",6) && !PlanHandoff.document(task,"chat",8));
    check(!PlanHandoff.document(task.put("userStopped",true),"chat",6));
    System.out.println("PASS explicit document, UTF-8, scope, tamper, static HTML and plan identity");
  }
}
