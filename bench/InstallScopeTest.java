package app.vivy.android;

import org.json.*;

final class InstallScopeTest {
  static void check(boolean ok,String text) { if(!ok)throw new AssertionError(text); }
  public static void main(String[] args) throws Exception {
    JSONObject task = new JSONObject().put("requirement","Build only");
    java.util.function.BooleanSupplier current = () -> InstallScope.allowsSkillOperation(task,"install_device");
    check(!current.getAsBoolean() && InstallScope.allowsSkillOperation(task,"inspect_skill"),"inspection during installation hold");
    task.put("installExcluded",false);
    check(current.getAsBoolean(),"permitted download");
    task.put("installExcluded",true);
    check(!current.getAsBoolean(),"steer during download must prevent Android handoff");
    for(String text:new String[]{"仅编译","先不要安装","先编译，等我确认再安装","改好后先别安装",
        "只要 APK 文件，暂不安装到手机","Build only","Check it. Do not install yet.",
        "等我同意，再安装","Wait for my approval before installing","只要 APK 文件","请不要自动安装"})
      check(InstallScope.apply(false,text),text);
    for(String text:new String[]{"为什么不安装","修复安装包检查","我之前说“不要安装”，现在继续安装",
        "After tests install it","The text is \"Do not install\"","这个页面只包含标题"})
      check(!InstallScope.apply(false,text),text);
    for(String text:new String[]{"先不要安装，等我明确允许后，再安装。","先别装，交给我看",
        "为什么没改好？修好先不要安装。","先编译，等我确定之后，安装。","Only after I approve, install.",
        "等我说“安装”再安装",
        "Don't install now. When I say so, install."})
      for(boolean prior:new boolean[]{false,true}) check(InstallScope.apply(prior,text),text);
    for(String text:new String[]{"先确认预览无误再安装","帮我先确认编译通过再安装","安装前确认编译通过","先确认依赖兼容，编译并安装",
        "只保存最近一局，安装后试试","修改后只导出日志，再安装","Ask the agent to install it"}) {
      check(!InstallScope.apply(false,text),"spurious hold: "+text);
      check(InstallScope.apply(true,text),"not an explicit release: "+text);
    }
    for(String text:new String[]{"先确认测试通过，等我同意再安装","等我确认预览无误再安装",
        "等产品经理确认测试通过再安装","等项目负责人确认预览无误再安装","安装前先问我","Ask before installing","只编译工程","仅导出安装包","只保存到手机","只导出最终版本","仅保存构建产物"})
      check(InstallScope.apply(false,text),"lost hold: "+text);
    JSONObject old=new JSONObject().put("requirement","先确认预览无误再安装");
    check(!InstallScope.held(old),"legacy task without a stored decision");
    old.put("installExcluded",true);
    check(InstallScope.held(old),"persisted steer outranks ambiguous history");
    JSONObject other=new JSONObject().put("projectId","local/example").put("installExcluded",true);
    check(InstallScope.begin(other,true,null,false,"安装 Vivy"),"different package released");
    check(InstallScope.apply(true,"安装 Vivy",true),"different package steer released");
    check(!InstallScope.begin(old,true,null,false,"安装 Vivy"),"host release");
    check(InstallScope.held(other),"parallel project changed");
    JSONObject state=new JSONObject("{\"installExcluded\":true}");
    for(String text:new String[]{"继续","通过了吗？","安装好了吗？","为什么不安装","可以安装吗？",
        "请解释“现在安装”","请安装“另一个工程”","Install \"another package\"","only build","Install?","Run the tests again.","`install`"})
      check(InstallScope.begin(state,true,null,false,text),text);
    for(String text:new String[]{"确认安装","现在可以安装了","请安装","Install it now.","go ahead and install",
        "我之前说“不要安装”，现在继续安装"})
      check(!InstallScope.begin(state,true,null,false,text),text);
    check(!InstallScope.begin(state,false,null,false,"继续"),"cross-target hold");
    check(InstallScope.begin(state,false,state.put("request","安装"),false,"安装"),"steer lost on handoff");
    for(boolean external:new boolean[]{false,true}) {
      NativeTools tool=new NativeTools(true,external,false,new JSONArray());
      for(boolean hold:new boolean[]{false,true,false}) {
        tool.installExcluded=hold;
        JSONObject request=new JSONObject().put("tools",new JSONArray(tool.definitions.toString()));
        tool.scope(request);
        String names=""; JSONArray exposed=request.getJSONArray("tools");
        for(int i=0;i<exposed.length();i++)names+=exposed.getJSONObject(i).getString("name")+" ";
        check(hold==request.optString("instructions").contains("installation hold"),"wrong reason");
        check(hold!=names.contains(external?"project_install":"install_update"),"install scope");
        check(names.contains(external?"project_export":"export_apk"),"export lost");
      }
    }
    System.out.println("Installation hold, direct release, task isolation, transfer and both tool catalogs passed");
  }
}
