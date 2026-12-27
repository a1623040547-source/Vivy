package app.vivy.android;

/** Eligibility to show consent, never an implicit grant. */
final class ToolPolicy {
  static boolean canAsk(String tool, boolean authorized, boolean inScope, boolean executing, boolean optedIn) {
    return authorized && inScope && executing && optedIn && tool.matches("words|bytes|upper|sort");
  }

  static boolean canReplay(String tool, boolean manual, String state, String binding, String saved) {
    return manual && state.equals("interrupted") && !binding.isEmpty() && binding.equals(saved)
        && tool.matches("get|words|bytes|upper|sort|run|wait");
  }
}
