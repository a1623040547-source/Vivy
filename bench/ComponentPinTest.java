package app.vivy.android;

import static app.vivy.components.ComponentCache.Role.*;

public final class ComponentPinTest {
  public static void main(String[] args) throws Exception {
    String cert = "1".repeat(64), digest = "2".repeat(64);
    java.util.Properties index = new java.util.Properties();
    index.setProperty("runtime","2,1");
    index.setProperty("app.vivy.components.runtime.v2","50:"+cert+":"+digest);
    index.setProperty("app.vivy.components.runtime.v1","51:"+cert+":"+digest);
    ComponentPin[] ordered = ComponentPin.approved(RUNTIME,index);
    if (ordered.length!=2 || ordered[0].revision!=2 || ordered[1].bytes!=51) throw new AssertionError();
    for (String bad : new String[]{"1,1", "3", "1,2", "2,"}) {
      index.setProperty("runtime",bad);
      try { ComponentPin.approved(RUNTIME,index); throw new AssertionError(); }
      catch (java.io.IOException expected) {}
    }
    ComponentPin current = new ComponentPin(RUNTIME, 2, 50, cert, digest);
    ComponentPin prior = new ComponentPin(RUNTIME, 1, 50, cert, digest);
    ComponentPin builder = new ComponentPin(BUILDER, 2, 50, cert, digest);
    if (!current.matches(current.name,2,50,cert,digest)
        || current.matches(builder.name,2,50,cert,digest)
        || current.matches(prior.name,2,50,cert,digest)
        || current.matches(current.name,1,50,cert,digest)
        || current.matches(current.name,2,49,cert,digest)
        || current.matches(current.name,2,50,digest,digest)
        || current.matches(current.name,2,50,cert,cert)) throw new AssertionError();
    try {
      new ComponentPin(BUILDER, 1, 100, ComponentPin.DEVELOPMENT, digest);
      throw new AssertionError("Public development certificate accepted");
    } catch (IllegalArgumentException expected) {}
  }
}
