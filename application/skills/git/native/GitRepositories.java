package app.vivy.android;

import java.io.IOException;
import java.util.Locale;
import org.json.*;

/** Expose a page of writable repository names without forwarding raw records. */
final class GitRepositories {
  private GitRepositories() {}

  static JSONObject list(String token, String query, int page) {
    try {
      String filter = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
      if (page < 1 || page == Integer.MAX_VALUE || filter.length() > 140)
        throw new GitHub.Failure("invalid");
      JSONObject result = GitHub.repositories(token, page);
      JSONArray input = result.getJSONArray("items"), visible = new JSONArray();
      for (int i = 0; i < input.length(); i++) {
        JSONObject item = input.getJSONObject(i);
        JSONObject permissions = item.optJSONObject("permissions");
        if (permissions == null || !Boolean.TRUE.equals(permissions.opt("push"))
            || item.optBoolean("archived") || item.optBoolean("disabled")
            || !(item.opt("private") instanceof Boolean)) continue;
        String name = item.optString("full_name");
        if (!GitHub.validName(name) || !name.toLowerCase(Locale.ROOT).contains(filter)) continue;
        try {
          GitFiles.publicText(name, token);
        } catch (GitHub.Failure unsafe) {
          continue;
        }
        visible.put(new JSONObject().put("name", name)
            .put("private", item.getBoolean("private")));
      }
      boolean more = result.getBoolean("more");
      return new JSONObject().put("ok", true).put("status", "repositories")
          .put("repositories", visible).put("page", page)
          .put("more", more);
    } catch (GitHub.Failure error) {
      return GitHub.error(error.code, error.http);
    } catch (IOException transport) {
      return GitHub.error("network", 0);
    } catch (Exception malformed) {
      return GitHub.error("api", 0);
    }
  }
}
