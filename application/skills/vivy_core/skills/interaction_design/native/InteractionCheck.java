package app.vivy.android;

import java.util.*;
import org.json.*;

/** Pure consistency checks over the room's projections. Never read a file, dispatch or infer consent. */
final class InteractionCheck {
  static JSONObject inspect(JSONObject input) throws JSONException {
    try {
      Object version=input.opt("version");
      require("1".equals(version) || Integer.valueOf(1).equals(version) || Long.valueOf(1).equals(version),"version");
      JSONObject source=input.getJSONObject("source");
      JSONObject receipt=input.has("receipt")?input.getJSONObject("receipt"):null;
      require(source.has("interaction")!=source.has("revision"),"source");
      return source.has("interaction")?card(source,receipt):comparison(source,receipt);
    } catch(Invalid e) {
      return new JSONObject().put("valid",false).put("reason",e.getMessage());
    } catch(JSONException e) {
      return new JSONObject().put("valid",false).put("reason","shape");
    }
  }

  private static final class Invalid extends RuntimeException {
    Invalid(String reason){super(reason);}
  }
  private static void require(boolean ok,String reason){if(!ok)throw new Invalid(reason);}
  private static String label(Object value,int limit) {
    require(value instanceof String,"text");
    String text=(String)value;
    require(text.length()<=limit && !text.isBlank() && text.equals(text.trim()),"text");
    return text;
  }
  private static String uid(Object value) {
    String id=label(value,36);
    require(id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"),"identity");
    return id;
  }
  private static JSONObject result(String type,boolean detail,String receipt)throws JSONException {
    return new JSONObject().put("valid",true).put("type",type)
        .put("presentation",detail?"detail":"inline").put("receipt",receipt);
  }

  private static JSONObject card(JSONObject source,JSONObject answer)throws JSONException {
    JSONObject c=source.getJSONObject("interaction");
    String origin=uid(source.opt("uid")),id=uid(c.opt("id")),type=label(c.opt("type"),16);
    JSONArray fields=c.getJSONArray("fields"), ids=c.getJSONArray("optionIds");
    int n=fields.length(),length=0;
    boolean choice=type.equals("choice") || type.equals("multiple"),detail=type.equals("detail");
    require(choice || detail || type.equals("flip") || type.equals("checklist"),"type");
    require(n>=2 && n<=12 && ids.length()==n && (choice?n>=3 && n<=9:type.equals("checklist") || n==2),"fields");
    Set<String> identities=new HashSet<>(),options=new HashSet<>(),labels=new HashSet<>();
    identities.add(origin);
    require(identities.add(id),"identity");
    for(int i=0;i<n;i++) {
      String field=label(fields.get(i),detail?(i==0?100:12000):240);
      length+=field.length();
      if(!detail)require(field.chars().noneMatch(Character::isISOControl),"text");
      if((choice && i>0) || type.equals("checklist"))require(labels.add(field),"duplicate_label");
      String option=uid(ids.get(i));
      require(identities.add(option),"identity");
      options.add(option);
    }
    if(c.has("answeredBy"))require(choice && identities.add(uid(c.opt("answeredBy"))),"answer_identity");
    if(answer!=null){
      require(choice && origin.equals(answer.opt("sourceUid")) && id.equals(answer.opt("responseTo"))
          && type.equals(answer.opt("responseType")),"source");
      require(uid(answer.opt("uid")).equals(c.opt("answeredBy")),"answer_identity");
      JSONArray selected=answer.getJSONArray("options");
      int count=selected.length();
      require(count>0 && count<n && (type.equals("multiple") || count==1),"cardinality");
      // Slot zero represents None. It cannot accompany a positive selection.
      for(int i=0;i<count;i++){
        String option=uid(selected.get(i));
        require(options.remove(option) && (count==1 || !option.equals(ids.get(0))),"selection");
      }
    }
    return result(type,detail || !type.equals("flip") && (n>5 || length>260),answer==null?"absent":"matched");
  }

  // ComparisonSource supplies two ordered, versioned images. Only the room
  // can reopen them under the original owner and thread before publication.
  private static JSONObject comparison(JSONObject source,JSONObject answer)throws JSONException {
    String id=label(source.opt("id"),160),revision=label(source.opt("revision"),160);
    label(source.opt("prompt"),12000);
    JSONArray images=null;
    if(answer!=null){
      require(id.equals(answer.opt("interaction")) && revision.equals(answer.opt("revision")),"revision");
      images=answer.getJSONArray("images");
      require(images.length()==2 && answer.has("selected"),"shape");
    }
    Set<String> options=new HashSet<>(),labels=new HashSet<>(),refs=new HashSet<>();
    for(int i=0;i<2;i++){
      JSONObject option=source.getJSONObject(i==0?"a":"b");
      String key=label(option.opt("id"),160),ref=label(option.opt("reference"),160);
      String version=label(option.opt("version"),160);
      require(options.add(key) && labels.add(label(option.opt("label"),160)),"duplicate_option");
      if(ref.startsWith("sent:")){
        require(ref.matches("sent:[a-f0-9-]{36}/[0-5]") && version.matches("[a-f0-9]{64}"),"media");
        uid(ref.substring(5,41));
      }else{
        require(ref.equals("render:"+version),"media");
        uid(version);
      }
      require(refs.add(ref),"duplicate_source");
      if(images!=null){
        JSONObject image=images.getJSONObject(i);
        require(key.equals(image.opt("id")) && ref.equals(image.opt("ref"))
            && version.equals(image.opt("version")),"media_binding");
      }
    }
    if(answer==null)return result("comparison",true,"absent");
    if(answer.isNull("selected"))return result("comparison",true,"withdrawal_intent");
    require(options.contains(answer.opt("selected")),"selection");
    return result("comparison",true,"matched");
  }
}
