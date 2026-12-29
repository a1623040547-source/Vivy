package app.vivy.android;

import java.util.*;
import org.json.*;
import static app.vivy.android.RoutingReview.*;

public final class RoutingReviewTest {
  static void check(boolean ok){if(!ok)throw new AssertionError();}
  static JSONObject config(String name,String model)throws Exception{
    return new JSONObject().put("displayName",name).put("model",model)
        .put("url","https://offline.invalid/v1/chat/completions").put("token","fixture-secret");
  }
  public static void main(String[] args)throws Exception{
    ConnectionBook book=new ConnectionBook(null);
    check(new RoutingReview(List.of(),null).gap==Gap.CURRENT_DEFAULT);
    book.update(config("First","same"),true,null);
    var single=new ArrayList<>(book.defaults().values());
    check(new RoutingReview(single,null).gap==Gap.ALTERNATIVE);
    book.update(config("Second","same"),true,null);
    String before=book.data.toString();
    var entries=new ArrayList<>(book.defaults().values());
    check(entries.size()==2 && entries.get(0).current() && !entries.toString().contains("fixture-secret"));
    JSONArray catalog=new JSONArray("[{id:same,input_modalities:[text]},{id:images,input_modalities:[image]}]");
    var two=new RoutingReview(entries,catalog);
    check(two.rows.get(0).input()==Input.TEXT && two.rows.get(1).input()==Input.UNKNOWN);
    check(two.gap==Gap.TEXT_INPUT && two.additional.isEmpty());
    catalog.put(new JSONObject("{id:other,input_modalities:[text]}"));
    catalog.put(new JSONObject("{id:other,input_modalities:[text]}"));
    var reviewed=new RoutingReview(entries,catalog);
    check(reviewed.gap==Gap.PAIRED_RESULTS && reviewed.additional.equals(List.of("other")));
    check(new RoutingReview(entries,null).rows.get(0).input()==Input.UNKNOWN);
    check(before.equals(book.data.toString()));
    book.update(config("Broken","fixture-secret"),true,null);
    var invalid=new RoutingReview(new ArrayList<>(book.defaults().values()),catalog);
    check(invalid.gap==Gap.CURRENT_DEFAULT && invalid.rows.get(0).input()==Input.NO_DEFAULT);
    check(!invalid.rows.toString().contains("fixture-secret"));
    System.out.println("Local routing: saved defaults, matching cache only, missing pairs and unchanged selection passed");
  }
}
