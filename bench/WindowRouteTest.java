package app.vivy.android;
import java.util.Arrays;

class WindowRouteTest {
  public static void main(String[] args) {
    for (String kind : new String[]{"apps","skills","connection"}) {
      for (String id : kind.equals("connection") ? new String[]{""} : new String[]{"","one","two"}) {
        for (boolean parent : new boolean[]{false,true}) {
          if (parent && id.isEmpty()) continue;
          String[] a = new WindowRoute(kind, id, id.isEmpty() ? "" : "1", parent).save(2,"t","p");
          assert Arrays.equals(a,WindowRoute.read(a,2,"t","p").save(2,"t","p"));
          assert WindowRoute.read(a,3,"t","p")==null;
          assert WindowRoute.read(a,2,"other","p")==null;
          assert WindowRoute.read(a,2,"t","other")==null;
          a[3]="install";
          assert WindowRoute.read(a,2,"t","p")==null;
        }
      }
    }
    System.out.println("Window route identity checks passed");
  }
}
