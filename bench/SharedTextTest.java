package app.vivy.android;

import org.json.JSONObject;

public class SharedTextTest {
  public static void main(String[] args) throws Exception {
    JSONObject item = new JSONObject().put("name", "潮汐 1.md");
    assert SharedText.valid("files.read", item);
    assert !SharedText.valid("files.create", item);
    item.put("text", "水".repeat(5461) + ".");
    assert SharedText.valid("files.create", item);
    assert !SharedText.valid("files.read", item);
    assert !SharedText.valid("files.create", item.put("text", "水".repeat(5462)));
    for (String text : new String[]{"\0", "\ud800", "\udfff"})
      assert !SharedText.valid("files.create", item.put("text", text));
    assert !SharedText.valid("files.create", item.put("text", "ok").put("project","other"));
    for (String name : new String[]{"../x.txt", "a/b.md", "a\\b.json", ".private.txt",
        "x\n.txt", "a.vivy", "x.html", "_pending-x.txt", "a\u202etxt.txt"})
      assert !SharedText.allowed(name);
    assert SharedText.valid("files.list", new JSONObject());
    assert SharedText.valid("files.list", new JSONObject().put("offset", 64));
    for (Object bad : new Object[]{-1, 2.4, "4", true, Integer.MAX_VALUE + 1L})
      assert !SharedText.valid("files.list", new JSONObject().put("offset", bad));
  }
}
