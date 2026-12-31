package app.vivy.android;

import static app.vivy.components.ComponentCache.Role.*;

public final class ComponentPinTest {
  public static void main(String[] args) {
    String cert = "1".repeat(64), digest = "2".repeat(64);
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
