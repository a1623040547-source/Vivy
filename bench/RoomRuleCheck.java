package app.vivy.android;

/** Run against actual Kotlin release classes with kotlin-stdlib, without Android or a provider. */
public final class RoomRuleCheck {
  static void check(boolean ok) { if(!ok)throw new AssertionError(); }
  public static void main(String[] ignored) {
    String sample="This is a synthetic assertion";
    boolean[] grant={true};
    RoomRules rules=new RoomRules("v","- "+sample+".\nNo "+sample+" here.",()->grant[0]);
    check(rules.containsClause(sample));
    check(!rules.containsClause("synthetic assertion"));
    check(!rules.containsClause("This is"));
    check(!new RoomRules("v","Do not "+sample+".",()->true).containsClause(sample));
    check(!new RoomRules("v","",()->true).containsClause(sample));
    check(!new RoomRules("v",sample+"\n"+"x".repeat(96000),()->true).containsClause(sample));
    grant[0]=false;
    check(!rules.containsClause(sample));
    int[] reads={0};
    check(!new RoomRules("v",sample,()-> ++reads[0]==1).containsClause(sample));
    System.out.println("PASS exact clause, missing, substring, negation, bounds and revocation during lookup");
  }
}
