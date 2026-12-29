package app.vivy.android;

import java.util.Locale;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** A task may narrow delivery, never grant OS permission. Only direct user
 * instructions can change an existing hold. A tool call, resume, build receipt
 * or a model's summary of the goal is not a new instruction. */
final class InstallScope {
  private InstallScope() {}
  private static final Pattern QUOTED = Pattern.compile(
      "(?s)```.*?```|`[^`]*`|“[^”]*”|「[^」]*」|\"[^\"]*\"|‘[^’]*’|(?<![a-z])'[^']*'(?![a-z])");
  private static final Pattern HISTORY = Pattern.compile(
      "^(?:我之前说|我说过)\\s*(?:"+QUOTED.pattern()+")\\s*[，,]\\s*");
  private static final String INSTALL = "(?:安装(?!包)|装上|装(?=$|[，。！,!.\\s])|部署)";
  // An instruction to inspect a build before installation is not a request
  // to wait for personal approval. Keep the surrounding clauses intact.
  private static final Pattern TECHNICAL_CHECK = Pattern.compile(
      "((?:^|[。！？,，;；])(?:帮我)?(?:安装前)?(?:先)?)(?:确认|确定)(?:一下)?(?:预览|测试|验证|编译|构建|依赖|签名|版本|兼容性)"
      + "(?:结果|是否|已经|都|能否|可以){0,3}(?:正常|正确|一致|无误|成功|兼容|通过|有效|没问题)"
      + "(?=再|之后|后|然后|并|就|[，,。！.;；\\s]|$)");
  private static final Pattern PERSONAL_CHECK = Pattern.compile(
      "(?:(?<!帮)我|您|本人|用户|客户|他|她|你们)[^。！？]{0,8}(?:确认|确定)");
  private static final Pattern HOLD = Pattern.compile(
      "(?:不要|禁止|无需|不必|不用|不需要|切勿|暂不|不许|不允许|别|不)"
      + "(?:再|自动|直接|帮我|给我|现在|急着|进行|马上|立即|先|去|\\s){0,5}"+INSTALL
      + "|(?:等|待|经|需|先|如果我).{0,16}(?:说可以|确认|确定|同意|批准|允许|授权|通知|我说|我明确|我答复).{0,12}"+INSTALL
      + "|"+INSTALL+"前.{0,8}(?:确认|同意|问我|批准|授权)"
      + "|(?:只|仅)(?:需|要|想|需要)?(?:重新)?(?:编译|构建|打包|导出|保存|生成|提供|给我)?\\s*(?:安装包|apk|包(?!含|括))(?:文件)?"
      + "|(?:只|仅)(?:需|要|想|需要)?(?:重新)?(?:编译|构建|打包|(?:导出|保存)(?=到|至|为|一下|即可|就行|就好|[^，。！？,!.;；]{0,10}(?:版本|产物|构建|文件|应用|工程|包|apk)|[，。！,!.;；\\s]|$))"
      + "|\\b(?:do not|don['’]t|never|without|no|skip|hold off on)\\s+(?:auto[- ]?|automatically\\s+)?(?:install(?:ation|ing)?|deploy(?:ment|ing)?)\\b"
      + "|\\b(?:wait for|ask(?! (?:the )?agent to (?:install|deploy))|(?:after|until|before|when).{0,16}(?:consent|confirm|approv(?:e|al)|i agree|i say)).{0,32}\\b(?:install(?:ing)?|deploy(?:ing)?)\\b"
      + "|\\b(?:(?:build|export|apk) only|only (?:build|export))\\b");
  // Release is deliberately narrower than a hold. Mentions, questions,
  // quoted history and conditional permission never grant a release.
  private static final Pattern RELEASE = Pattern.compile(
      "(?:请你?|现在|好[的了]?|我|已|确认|同意|可以|允许|直接|继续|立即|马上|帮我|给我|开始|重新|执行|再|进行|\\s){0,9}"
      + INSTALL+"(?:它|这个包|这个版本|上次的包|最新版|apk|vivy|了|吧|到手机上?|\\s){0,5}"
      + "|(?:please |now |go ahead and |you (?:may|can) |i approve |continue (?:with )?)*(?:install|deploy)(?: it| the (?:apk|app|build)| now| on (?:my|this) phone)*");

  static boolean begin(JSONObject prior,boolean sameTarget,JSONObject link,boolean manual,String request) {
    // A transferred requirement is replayed verbatim. It predates any accepted steer.
    if(link!=null && request.equals(link.optString("request")) && link.has("installExcluded"))
      return link.optBoolean("installExcluded");
    boolean inherited=sameTarget && held(prior);
    return manual ? inherited : apply(inherited,request,prior.has("projectId"));
  }

  static boolean allowsSkillOperation(JSONObject task,String operation) {
    return !"install_device".equals(operation) || !held(task);
  }

  static boolean held(JSONObject task) {
    return task.has("installExcluded") ? task.optBoolean("installExcluded")
        : apply(false,task.optString("requirement"));
  }

  static boolean apply(boolean held,String message) {
    return apply(held,message,false);
  }

  static boolean apply(boolean held,String message,boolean external) {
    String raw=message.toLowerCase(Locale.ROOT);
    // Quoted names must not disappear and turn a different target into
    // an unqualified instruction to release the current task.
    String text=QUOTED.matcher(raw).replaceAll(" ");
    // Treat a user turn as one instruction. A trailing clause is never independent consent.
    String direct=HISTORY.matcher(raw).replaceFirst("")
        .replaceFirst("[。.!！\\s]+$","").trim();
    if(RELEASE.matcher(direct).matches())return held && external && direct.contains("vivy");
    // Exclude only the question, never a second instruction in the same turn.
    text=text.replaceAll("(?m)(^|[。！？!?，,;；])\\s*(?:为什么|why )[^。！？!?，,;；\\n]*","$1");
    if(!PERSONAL_CHECK.matcher(text).find()) text=TECHNICAL_CHECK.matcher(text).replaceAll("$1检查");
    return held || HOLD.matcher(text.replaceAll("\\s+"," ")).find();
  }
}
