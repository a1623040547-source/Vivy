package app.vivy.android;

import java.nio.file.*;
import java.util.*;
import org.json.*;

public final class CheckoutTest {
  public static void main(String[] args) throws Exception {
    Path root=Paths.get(args[0]);
    String image="android/app/res/drawable/sample.png", path="android/app/Test.java";
    JSONObject source=new JSONObject().put(image,"base64:iVBORw0KGgo=").put(path,"class Test {}");
    for(String name:new String[]{image,path})SourceTree.write(root.resolve(name),name,source.getString(name));
    List<String> notes=new ArrayList<>();
    Files.createDirectories(root.resolve("build"));
    Files.writeString(root.resolve("build/log.txt"),"x".repeat(4096));
    if(javax.tools.ToolProvider.getSystemJavaCompiler().run(null,null,null,"-d",root.resolve("build").toString(),root.resolve(path).toString())!=0)throw new AssertionError();
    if(SourceTree.diff(root,source,200,notes::add).length()!=0 || Files.size(root.resolve(image))!=8)throw new AssertionError();
    if(!SourceTree.editable("ARCHITECTURE.md") || !SourceTree.editable("application/skills/example/AGENTS.md") ||
        SourceTree.editable("application/../AGENTS.md"))throw new AssertionError();
    Files.writeString(root.resolve("Extra.kt"),"class Extra");
    Files.writeString(root.resolve("android/app/New.kt"),"class New");
    Files.delete(root.resolve(path));
    Files.write(root.resolve(image),new byte[]{-1,-2});
    JSONObject changed=SourceTree.diff(root,source,200,notes::add);
    if(changed.length()!=3 || !changed.isNull(path) || !"base64://4=".equals(changed.getString(image))
        || notes.size()!=1 || !Files.isRegularFile(root.resolve("build/Test.class")))throw new AssertionError(changed);
    Path project=Files.createTempDirectory(root.getParent(),"project");
    Path live=project.resolve("files/note.txt");
    SourceTree.write(live,"files/note.txt","old");
    Path other=root.resolve("unrelated");
    Files.createLink(other,live);
    SourceTree.write(live,"files/note.txt","new");
    if(!Files.readString(other).equals("old"))throw new AssertionError("Hardlink write");
    SourceTree.write(project.resolve("README.md"),"README.md","scratch");
    JSONObject delta=SourceTree.diff(project,new JSONObject().put("files/lost.txt","gone"),128,
        notes::add,key -> key.startsWith("files/"));
    JSONArray edits=SourceTree.projectChanges(delta,"files/",new JSONArray("[{path:'files/other.txt'}]"));
    if(edits.length()!=2 || !edits.toString().contains("remove") || !edits.toString().contains("new") ||
        edits.toString().contains("README"))throw new AssertionError(edits);
    for(String bad:new String[]{"../a","files/../AGENTS.md","files2/b","/files/a","files/./a"})
      try {SourceTree.projectChanges(new JSONObject().put(bad,"bad"),"files/",null);throw new AssertionError();}
      catch(java.io.IOException expected){}
    try {SourceTree.projectChanges(delta,"",new JSONArray("[{path:'files/note.txt'}]"));throw new AssertionError();}
    catch(java.io.IOException expected){}
    for(int i=0;i<33;i++)delta.put("files/"+i,"change");
    try {SourceTree.projectChanges(delta,"",null);throw new AssertionError();}
    catch(java.io.IOException expected){}
    Files.createSymbolicLink(root.resolve("escape"),root.getParent());
    try {SourceTree.diff(root,source,200,notes::add);throw new AssertionError();}
    catch(java.io.IOException expected){if(!expected.getMessage().contains("escape"))throw expected;}
    System.out.println("checkout: real javac, generated files, image roundtrip, edit/add/delete, unknown source and symlink checked");
  }
}
