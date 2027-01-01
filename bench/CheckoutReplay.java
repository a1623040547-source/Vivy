package app.vivy.android;

import java.nio.file.*;
import org.json.*;

// Local synthetic first requests only. Keep every message unchanged.
final class CheckoutReplay {
  public static void main(String[] args)throws Exception {
    if(args.length!=2)throw new IllegalArgumentException("mode, input");
    JSONObject packet=new JSONObject(Files.readString(Path.of(args[1])));
    JSONArray messages=packet.getJSONArray("messages"), tools=new JSONArray();
    if(!"user".equals(messages.getJSONObject(messages.length()-1).getString("role")))
      throw new IllegalArgumentException("Expected first request of a turn");
    JSONArray offered=packet.getJSONArray("tools");
    for(int i=0;i<offered.length();i++)tools.put(offered.getJSONObject(i).getJSONObject("function"));
    JSONObject source=new JSONObject().put("input",messages).put("tools",tools);
    switch(args[0]){
      case "room" -> NativeTools.RoomTools.ENTRY.project(source);
      case "checkout","transfer" -> NativeTools.projectCheckout(source,args[0].equals("transfer"),false);
      default -> throw new IllegalArgumentException("Unknown projection");
    }
    // Return just the menu, never the conversation or credentials.
    System.out.println(source.getJSONArray("tools"));
  }
}
