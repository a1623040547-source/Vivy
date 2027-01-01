package app.vivy.android;

import java.util.*;
import org.json.*;

final class ResearchRouteTest {
  static int requests;
  static void check(boolean valid){if(!valid)throw new AssertionError();}

  // Scripted protocol control. No live provider. Derive the answer from the actual inspection receipt.
  static byte[] control(String model,JSONObject request,ChatWire wire)throws Exception {
    requests++;
    JSONArray offered=request.getJSONArray("tools");
    check(offered.length()==3);
    for(int i=0;i<offered.length();i++){
      JSONObject tool=offered.getJSONObject(i),schema=tool.getJSONObject("parameters");
      JSONObject fields=schema.getJSONObject("properties");
      check(fields.length()==schema.getJSONArray("required").length() && !schema.getBoolean("additionalProperties"));
      check(!fields.has("offset") && !fields.has("also") && !tool.getString("description").contains("also"));
    }
    JSONArray history=wire.encode(request,model).getJSONArray("messages");
    String prompt=history.getJSONObject(1).getString("content");
    JSONObject reply=new JSONObject().put("role","assistant");
    if(history.length()==2){
      JSONObject args=new JSONObject();
      String name;
      if(prompt.startsWith("List"))name="project_list";
      else if(prompt.startsWith("Read")){
        name="project_read";
        args.put("path",prompt.split(" ")[1]).put("offset",0);
      }else{
        name="project_search";
        args.put("query",prompt.split("\"")[1]);
      }
      JSONObject fn=new JSONObject().put("name",name).put("arguments",
          model.equals("broken") && name.equals("project_list") ? "{" : args.toString());
      reply.put("tool_calls",new JSONArray().put(new JSONObject().put("id","a").put("function",fn)));
    }else{
      JSONObject receipt=new JSONObject(history.getJSONObject(3).getString("content"));
      String value=receipt.has("matches")?receipt.getJSONArray("matches").getJSONObject(0).getString("text").split("=")[1]:
          receipt.has("body")?receipt.getString("body").split("\n")[0].split("=")[1]:receipt.getString("revision");
      if(model.equals("labeled") && receipt.has("matches"))
        value=receipt.getJSONArray("matches").getJSONObject(0).getString("text");
      reply.put("content",model.equals("base")?"wrong":value);
    }
    return wire.decode(new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("message",reply)
        .put("finish_reason",reply.has("tool_calls")?"tool_calls":"stop"))));
  }

  static JSONObject row(String id)throws Exception{
    return new JSONObject("{pricing:{prompt:0,completion:'0.0',request:0},input_modalities:[text]}").put("id",id);
  }

  static void savedConnections()throws Exception {
    var message=new JSONObject("{type:message,content:[{type:output_text,text:'north'}]}");
    var items=new JSONArray().put(new JSONObject("{type:reasoning}")).put(message);
    var response=new JSONObject("{id:'sample',status:'completed'}").put("output",items);
    byte[] answer=ChatWire.events(response.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    check(!ChatWire.textOnly(answer));
    check(RoutingTrial.exactAnswer(answer,"north"));
    check(!RoutingTrial.exactAnswer(answer,"east"));
    items.put(new JSONObject("{type:function_call}"));
    check(!RoutingTrial.exactAnswer(ChatWire.events(response.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)),"north"));
    items.put(2,new JSONObject("{type:message,content:[]}"));
    check(!RoutingTrial.exactAnswer(ChatWire.events(response.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)),"north"));
    var book=new ConnectionBook(null);
    var plan=new JSONObject("{model:'gpt-test',chatgpt:true,background:true,pin:'',token:'fixture-sub',displayName:'ChatGPT'}")
        .put("url",PlanTransport.RESPONSES);
    var api=new JSONObject("{model:'deepseek-chat',pin:'',token:'fixture-api',displayName:'DeepSeek'}")
        .put("url",ConnectionBook.DEEPSEEK_URL);
    book.update(plan,true,null);
    String subscription=book.active();
    book.update(new JSONObject("{model:'n/a',url:'https://offline.invalid',token:'fixture-off'}"),true,null);
    book.update(api,true,null);
    String original=book.active();
    var planRows=PlanTransport.visible(new JSONObject("{models:[{slug:'gpt-test',visibility:'list'},{slug:'hidden',visibility:'hide'}]}"));
    var apiRows=new JSONObject("{data:[{id:'deepseek-chat'},{id:'gpt-test'},{id:'deepseek-reasoner'},{id:'image',output_modalities:['image']}]}");
    List<String> queries=new ArrayList<>();
    ResearchRoute.Fetch fetch=cfg->{
      queries.add(cfg.getString("url"));
      if(cfg==plan)return new JSONObject().put("data",planRows);
      if(cfg==api)return apiRows;
      throw new java.io.IOException();
    };
    var all=ResearchRoute.discover("profile",book,fetch,10,null);
    check(all.candidates().size()==3 && all.unavailable()==1 && queries.size()==3);
    check(all.label(all.current()).equals("DeepSeek · deepseek-chat") && all.cost(all.current()).equals("unknown"));
    String ref=all.candidates().stream().filter(k->all.cost(k).equals("subscription")).findFirst().orElseThrow();
    check(all.label(ref).equals("ChatGPT · gpt-test"));
    check(all.target(ref).resolve(book)==plan && all.target(ref).model().equals("gpt-test"));
    check(!all.toString().contains("fixture-"));
    String same=all.candidates().stream().filter(k->all.label(k).equals("DeepSeek · gpt-test")).findFirst().orElseThrow();
    check(!same.equals(ref) && all.target(same).resolve(book)==api);
    queries.clear();
    var fresh=ResearchRoute.discover("profile",book,fetch,11,all.target(ref).account());
    check(queries.equals(List.of(ConnectionBook.DEEPSEEK_URL,PlanTransport.RESPONSES)));
    int[] sent={0,0};
    var result=ResearchTrial.compare(all.current(),ref,(id,request,wire)->{
      var target=fresh.target(id);
      var cfg=target.resolve(book);
      check(cfg==(id.equals(ref)?plan:api));
      sent[cfg==api?0:1]++;
      return control(cfg==api?"base":"candidate",request,wire);
    });
    check(sent[0]==12 && sent[1]==12 && book.active().equals(original));
    var evidence=new ResearchRoute.Evidence(all,result);
    check(ResearchRoute.enabled("profile",11)==null);
    check(ResearchRoute.enable(evidence,fresh,"profile",12));
    check(ResearchRoute.select(evidence,"profile",13,true,()->fresh).target().resolve(book)==plan);
    var memory=new HashMap<String,String>();
    var source=new ChatWire();
    source.state=new ChatWire.Continuation(){
      public String read(String id){return memory.get(id);}
      public void write(String id,String text){memory.put(id,text);}
    };
    source.state.write("one","default");
    check(evidence.scopedWire(source).state.read("one")==null);
    evidence.scopedWire(source).state.write("one","candidate");
    check(source.state.read("one").equals("default") && evidence.scopedWire(source).state.read("one").equals("candidate"));
    apiRows.getJSONArray("data").getJSONObject(0).put("pricing",new JSONObject("{prompt:'0.01'}"));
    var changed=ResearchRoute.discover("profile",book,fetch,14,subscription);
    check(changed.cost(changed.current()).equals("paid") && !changed.candidates().contains(ref));
    check(ResearchRoute.select(evidence,"profile",15,true,()->changed)==null && evidence.revoked());
    apiRows.getJSONArray("data").getJSONObject(0).remove("pricing");
    plan.put("token","fixture-rotated");
    try{all.target(ref).resolve(book);throw new AssertionError();}catch(ModelFailure expected){}
    check(!ResearchRoute.discover("profile",book,fetch,16,null).candidates().contains(ref));
    book.update(null,false,subscription);
    var reverse=ResearchRoute.discover("reverse",book,fetch,17,null);
    check(reverse.cost(reverse.current()).equals("subscription"));
    check(reverse.candidates().size()==3 && reverse.target(reverse.candidates().get(0)).resolve(book)==api);
    check(book.active().equals(subscription));
    requests=0;
  }

  static void refreshedCapabilities(JSONObject cfg,ResearchTrial.Pair passed)throws Exception {
    JSONObject base=row("base").put("context_window",8192);
    JSONObject alt=row("candidate").put("context_length",8192);
    JSONArray rows=new JSONArray().put(base).put(alt);
    JSONObject raw=new JSONObject().put("data",rows);
    var tested=ResearchRoute.catalog("A",cfg,raw,1).checkedAt(1);
    var proof=new ResearchRoute.Evidence(tested,passed);
    var missing=new ResearchRoute.Catalog("A","base",List.of("candidate"),2);
    check(proof.available(missing,"A",2));
    check(missing.retainWindows("candidate",8192,8192).window("candidate")==8192);
    // Unknown optional declarations are not a negative capability signal.
    alt.put("supported_parameters",new JSONArray()).put("output_modalities",JSONObject.NULL);
    check(proof.available(ResearchRoute.catalog("A",cfg,raw,2),"A",2));
    alt.put("supported_parameters",new JSONArray("[temperature]"));
    check(!proof.available(ResearchRoute.catalog("A",cfg,raw,2),"A",2));
    alt.put("supported_parameters",new JSONArray("[temperature,tools]"));
    alt.put("output_modalities",new JSONArray("[image]"));
    check(!proof.available(ResearchRoute.catalog("A",cfg,raw,2),"A",2));
    alt.remove("output_modalities");
    alt.put("architecture",new JSONObject("{output_modalities:[audio]}"));
    check(!proof.available(ResearchRoute.catalog("A",cfg,raw,2),"A",2));
    alt.put("architecture",new JSONObject("{output_modalities:[audio,text]}"));
    alt.put("context_length",16384);
    rows.put(row("unrelated").put("context_window",256));
    check(ResearchRoute.enable(proof,ResearchRoute.catalog("A",cfg,raw,2),"A",2));
    base.put("context_window",4096);
    check(!proof.available(ResearchRoute.catalog("A",cfg,raw,2),"A",2));
    base.put("context_window",8192);
    alt.put("context_length",512);
    var reduced=ResearchRoute.catalog("A",cfg,raw,3);
    check(reduced.candidates().contains("candidate") && !reduced.covers("candidate",8192));
    try {
      reduced.retainWindows("candidate",8192,8192);
      throw new AssertionError("A saved comparison requires the original capacity");
    } catch(IllegalArgumentException expected) {}
    check(ResearchRoute.select(proof,"A",3,true,()->reduced)==null);
    check(proof.revoked() && ResearchRoute.enabled("A",3)==null);
  }

  static void lookupRecovery(NativeTools research,ResearchRoute.Evidence proof)throws Exception {
    JSONObject files=new JSONObject().put("settings/prints.conf","ink=umber");
    JSONObject query=new JSONObject("{action:search,query:'ink color'}");
    JSONObject miss=ProjectInspection.inspect("prints","r51","Print",files,query);
    JSONObject hit=ProjectInspection.inspect("prints","r51","Print",files,query.put("query","ink"));
    JSONObject user=new JSONObject("{type:message,role:user,content:'Find the ink and cite its line'}");
    JSONObject call=new JSONObject("{type:function_call,call_id:q,name:project_search}");
    JSONObject result=new JSONObject("{type:function_call_output,call_id:q}");
    JSONArray input=new JSONArray().put(user).put(call).put(result.put("output",miss.toString()));
    JSONObject request=new JSONObject().put("tools",research.definitions).put("input",input);
    String before=request.toString();
    check(ResearchRoute.select(proof,"A",3,ResearchRoute.eligible(research,"",request,false),null)==null);
    check(request.toString().equals(before) && ResearchRoute.enabled("A",3)==proof);
    JSONObject part=new JSONObject().put("type","input_text").put("text",miss.toString());
    result.put("output",new JSONArray().put(part));
    check(!ResearchRoute.eligible(research,"",request,false));
    part.put("text",hit.toString());
    check(ResearchRoute.eligible(research,"",request,false));
    JSONObject grouped=ProjectInspection.roomSearch("r51",files,
        query.put("revision","r51").put("also",new JSONArray().put("missing")), "settings/");
    part.put("text",grouped.toString());
    check(!ResearchRoute.eligible(research,"",request,false));
    query.put("also",new JSONArray().put("prints.conf"));
    part.put("text",ProjectInspection.roomSearch("r51",files,query,"settings/").toString());
    check(!ResearchRoute.eligible(research,"",request,false));
    query.put("also",new JSONArray().put("umber"));
    part.put("text",ProjectInspection.roomSearch("r51",files,query,"settings/").toString());
    check(ResearchRoute.eligible(research,"",request,false));
    part.put("text",hit.toString());
    // Parallel lookups may finish out of order, but each ID must resolve once.
    JSONObject other=new JSONObject(call.toString()).put("call_id","other");
    JSONObject reply=new JSONObject(result.toString()).put("call_id","other");
    JSONArray parallel=new JSONArray().put(user).put(call).put(other).put(reply).put(result);
    request.put("input",parallel);
    check(ResearchRoute.eligible(research,"",request,false));
    for(JSONArray broken:List.of(new JSONArray().put(user).put(result),
        new JSONArray().put(user).put(call),new JSONArray().put(user).put(call).put(reply),
        new JSONArray().put(user).put(result).put(call),
        new JSONArray().put(user).put(call).put(result).put(result),
        new JSONArray().put(user).put(call).put(call).put(result),
        new JSONArray().put(user).put(call).put(result).put(call).put(result))){
      check(!ResearchRoute.eligible(research,"",request.put("input",broken),false));
    }
    request.put("input",input);
    for(Object id:List.of(JSONObject.NULL," ",42)){
      result.put("call_id",id);
      check(!ResearchRoute.eligible(research,"",request,false));
    }
    result.remove("call_id");
    check(!ResearchRoute.eligible(research,"",request,false));
    result.put("call_id","q");
    part.put("text",hit.put("more",true).toString());
    check(!ResearchRoute.eligible(research,"",request,false));
    call.put("name","project_read");
    for(String value:List.of("{error:'file missing'}","{partial:true}","{next:12000}")){
      result.put("output",value);
      check(!ResearchRoute.eligible(research,"",request,false));
    }
    result.put("output",new JSONObject().put("body",miss.toString()).toString());
    check(ResearchRoute.eligible(research,"",request,false));
    result.put("output",miss.toString());
    call.put("name","project_search");
    input.put(user);
    check(ResearchRoute.eligible(research,"",request,false));
  }

  static void delegation() throws Exception {
    JSONObject parent=new JSONObject().put("effort","high");
    JSONObject saved=new JSONObject(), replay=new JSONObject(), legacy=new JSONObject();
    ResearchRoute.bindEffort(saved,parent,null);
    ResearchRoute.bindEffort(replay,parent.put("effort","low"),saved.toString());
    check(saved.toString().equals(replay.toString()));
    check("high".equals(ResearchRoute.workerEffort(replay,"")));
    check("medium".equals(ResearchRoute.workerEffort(replay,"medium")));
    ResearchRoute.bindEffort(legacy,parent,"{}");
    check(legacy.length()==0 && ResearchRoute.workerEffort(legacy,"").isEmpty());
    ResearchRoute.bindEffort(legacy,parent.put("effort",""),null);
    check(legacy.length()==0);
  }

  public static void main(String[] a)throws Exception{
    savedConnections();
    delegation();
    JSONObject sample=new JSONObject().put("a/theme.xml","warm").put("b/theme.xml","cool");
    JSONObject search=new JSONObject().put("action","search").put("query","theme.xml");
    JSONObject paths=ProjectInspection.inspect("app","rev","title",sample,search);
    check(paths.getJSONArray("matches").length()==0 && paths.getJSONArray("paths").length()==2);
    check(paths.getJSONArray("paths").getString(0).equals("a/theme.xml"));
    check(paths.getString("hint").contains("project_read"));
    JSONObject missing=ProjectInspection.inspect("app","rev","title",sample,search.put("query","warm or cool"));
    check(missing.getJSONArray("matches").length()==0 && missing.getString("hint").contains("project_list"));
    JSONObject text=ProjectInspection.inspect("app","rev","title",sample,search.put("query","cool"));
    check(!text.has("hint") && !text.has("paths") && text.getJSONArray("matches").getJSONObject(0).getString("path").equals("b/theme.xml"));
    for(int i=0;i<33;i++)sample.put("z/"+i+"/theme.xml","neutral");
    paths=ProjectInspection.inspect("app","rev","title",sample,search.put("query","theme.xml"));
    check(paths.getBoolean("morePaths") && paths.getJSONArray("paths").length()==30);
    JSONObject cfg=new JSONObject("{model:base,token:dummy,pin:''}");
    JSONArray rows=new JSONArray().put(row("base")).put(row("candidate"));
    JSONObject raw=new JSONObject().put("data",rows);
    ResearchRoute.Catalog list=ResearchRoute.catalog("A",cfg,raw,1);
    check(list.candidates().equals(List.of("candidate")));
    JSONObject mixed=new JSONObject("{data:[{id:base},null,{id:null},{id:3},{id:alt}],nextPageToken:null}");
    check(ResearchRoute.catalog("A",cfg,mixed,1).candidates().equals(List.of("alt")));
    mixed.put("nextPageToken","next");
    try { ResearchRoute.catalog("A",cfg,mixed,1); throw new AssertionError(); }
    catch(ModelFailure expected) {}
    check(ResearchRoute.enabled("A",2)==null);
    ResearchTrial.Pair result=ResearchTrial.compare("base","candidate",ResearchRouteTest::control);
    check(requests==24 && result.qualified() && result.baseline().correct()==0 && result.alternative().correct()==6);
    check(result.baseline().receipts()==6 && result.alternative().receipts()==6);
    refreshedCapabilities(cfg,result);
    JSONArray saved=new JSONArray();
    int prior=requests;
    try {
      ResearchTrial.compare("base","candidate",ResearchRouteTest::control,saved,steps->{
        if(steps.length()==5)throw new InterruptedException();
      });
      throw new AssertionError();
    } catch (InterruptedException expected) {}
    check(saved.length()==5 && !saved.toString().contains("content"));
    JSONArray restored=new JSONArray(saved.toString());
    var resumed=ResearchTrial.compare("base","candidate",ResearchRouteTest::control,restored,steps->{});
    check(requests-prior==prior && resumed.alternative().correct()==result.alternative().correct());
    check(resumed.baseline().receipts()==6 && resumed.alternative().receipts()==6);
    for(Object bad:new Object[]{false,"true",JSONObject.NULL}){
      JSONArray invalid=new JSONArray(saved.toString());
      invalid.getJSONObject(1).put("passed",true).put("receipt",bad);
      try {
        ResearchTrial.compare("base","candidate",(m,r,w)->{throw new AssertionError();},invalid,steps->{});
        throw new AssertionError();
      } catch(IllegalArgumentException expected) {}
    }
    for(int i=0;i<restored.length();i++)restored.getJSONObject(i).remove("receipt");
    var legacy=ResearchTrial.compare("base","candidate",(m,r,w)->{throw new AssertionError();},restored,steps->{});
    check(legacy.baseline().receipts()==-1 && legacy.alternative().receipts()==-1);
    check(legacy.alternative().correct()==6 && !legacy.qualified());
    requests=prior;
    ResearchRoute.Evidence evidence=new ResearchRoute.Evidence(list,result);
    check(ResearchRoute.enabled("A",2)==null);
    // A later availability check can remove a candidate despite a still-valid score.
    var unavailable=new ResearchRoute.Catalog("A","base",List.of(),2);
    var changed=new ResearchRoute.Catalog("A","other",List.of("candidate"),2);
    var refreshed=new ResearchRoute.Catalog("A","base",List.of("candidate"),2);
    check(evidence.ready("A",2) && !evidence.available(unavailable,"A",2));
    check(!ResearchRoute.enable(evidence,unavailable,"A",2));
    check(!ResearchRoute.enable(evidence,changed,"A",2));
    check(!ResearchRoute.enable(evidence,null,"A",2));
    check(!ResearchRoute.enable(evidence,refreshed,"A",600001));
    check(ResearchRoute.enabled("A",2)==null && evidence.available(refreshed,"A",2));
    check(!ResearchRoute.enable(evidence,list,"B",2) && ResearchRoute.enable(evidence,list,"A",2));
    check(ResearchRoute.enabled("A",3)==evidence && ResearchRoute.enabled("B",3)==null);
    check(ResearchRoute.enabled("A",600001)==null);
    NativeTools research=new NativeTools(false,true,true,false,null);
    research.restrictResearch();
    lookupRecovery(research,evidence);
    JSONObject input=new JSONObject().put("tools",research.definitions);
    check(ResearchRoute.eligible(research,"",input,false));
    var scoped=new JSONObject(input.toString());
    research.scope(scoped);
    check(scoped.getString("instructions").contains("path, line and text"));
    check(!scoped.getString("instructions").contains("start through line"));
    check(!ResearchRoute.eligible(research,"high",input,false));
    check(!ResearchRoute.eligible(research,"",input,true));
    check(!ResearchRoute.eligible(new NativeTools(true,true,false,null),"",input,false));
    research.definitions.put(new JSONObject("{type:function,name:project_edit}"));
    check(!ResearchRoute.eligible(research,"",input,false));
    check(ResearchRoute.select(evidence,"A",3,true,()->list)==evidence);
    check(ResearchRoute.select(evidence,"A",3,false,()->{throw new AssertionError();})==null);
    check(ResearchRoute.select(evidence,"A",3,true,()->{throw new java.io.IOException();})==null);
    check(ResearchRoute.enabled("A",3)==null);
    check(evidence.revoked() && !ResearchRoute.enable(evidence,list,"A",3));
    var offer=new ResearchRoute.Evidence(list,result);
    check(ResearchRoute.enable(offer,refreshed,"A",3));
    check(ResearchRoute.select(offer,"A",3,true,()->refreshed)==offer);
    check(ResearchRoute.select(offer,"A",3,true,()->new ResearchRoute.Catalog("A","base",List.of(),4))==null);
    check(ResearchRoute.enabled("A",4)==null);
    check(!offer.available(refreshed,"A",5) && !ResearchRoute.enable(offer,refreshed,"A",5));
    check(ResearchRoute.select(offer,"A",5,true,null)==null);
    var next=new ResearchRoute.Evidence(offer.catalog(),offer.pair());
    var freeAgain=new ResearchRoute.Catalog("A","base",List.of("candidate"),6);
    check(ResearchRoute.enable(next,freeAgain,"A",6));
    check(ResearchRoute.select(offer,"A",6,true,null)==null);
    ResearchRoute.disable(offer);
    check(ResearchRoute.enabled("A",6)==next);
    check(ResearchRoute.select(next,"A",6,true,()->freeAgain)==next);
    ResearchRoute.disable(next);
    check(!ResearchRoute.enable(next,freeAgain,"A",7) && ResearchRoute.enabled("A",7)==null);
    rows.getJSONObject(1).getJSONObject("pricing").put("completion","0.01");
    check(ResearchRoute.catalog("A",cfg,raw,1).cost("candidate").equals("paid"));
    rows.getJSONObject(1).getJSONObject("pricing").remove("completion");
    check(ResearchRoute.catalog("A",cfg,raw,1).cost("candidate").equals("unknown"));
    rows.put(row("candidate"));
    check(ResearchRoute.catalog("A",cfg,raw,1).candidates().isEmpty());
    check(!ResearchTrial.compare("candidate","base",ResearchRouteTest::control).qualified());
    JSONArray scores=new JSONArray();
    int start=requests;
    var malformed=ResearchTrial.compare("base","broken",ResearchRouteTest::control,scores,steps->{});
    check(!malformed.qualified() && malformed.alternative().correct()==4);
    check(malformed.alternative().receipts()==4 && malformed.baseline().receipts()==6);
    check(scores.length()==12 && requests-start==22);
    ResearchTrial.compare("base","broken",ResearchRouteTest::control,scores,steps->{});
    check(requests-start==22);
    // A correct lookup with its original key still attached fails a raw-value request.
    var labeled=ResearchTrial.compare("base","labeled",ResearchRouteTest::control);
    check(labeled.alternative().receipts()==6 && labeled.alternative().correct()==4);
    var labeledCatalog=new ResearchRoute.Catalog("A","base",List.of("labeled"),9);
    check(!labeled.qualified() && !ResearchRoute.enable(new ResearchRoute.Evidence(labeledCatalog,labeled),labeledCatalog,"A",9));
    JSONArray interrupted=new JSONArray();
    try {
      ResearchTrial.compare("base","candidate",(model,req,wire)->{ throw new java.io.InterruptedIOException(); },
          interrupted,steps->{throw new AssertionError();});
      throw new AssertionError();
    } catch(java.io.InterruptedIOException expected) { check(interrupted.length()==0); }
    System.out.println("Scripted only: exact paired receipts, separate consent, price, scope, expiry and manual precedence passed");
  }
}
