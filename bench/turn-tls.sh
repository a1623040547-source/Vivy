#!/bin/bash
# Run against a public test certificate. No key, endpoint or network access required.
set -eu
cert=${1:?Path to a currently valid test certificate}
out=$(mktemp -d)
source=$(dirname "$0")/../android/kernel/Gateway.java
{
  echo 'import java.net.URL; import javax.net.ssl.*; import java.security.MessageDigest; import java.security.cert.*; class Gateway {'
  sed -n '/^  static String hash(byte\[\] bytes)/,/^  }/p; /^  static boolean matches(X509Certificate/,/^  }/p; /^  private static final class TurnTls {/,/^  }/p' "$source"
  cat <<'JAVA'
  public static void main(String[] args) throws Exception {
    X509Certificate cert;
    try(var file=new java.io.FileInputStream(args[0])){
      cert=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(file);
    }
    String pin=hash(cert.getEncoded());
    if(!matches(cert,pin) || matches(cert,"different"))throw new AssertionError();
    URL first=java.net.URI.create("https://example.invalid/one").toURL();
    TurnTls turn=new TurnTls();
    SSLSocketFactory pending=turn.factory(first,pin);
    SSLSocketFactory ready=turn.factory(first,pin);
    if(ready==pending)throw new AssertionError("Reused before handshake");
    // Simulate successful certificate validation. Exercise actual sockets on Android.
    turn.leaf.set(cert);
    if(ready!=turn.factory(java.net.URI.create("https://example.invalid/two").toURL(),pin))
      throw new AssertionError("Lost eligible connection");
    if(ready==new TurnTls().factory(first,pin))throw new AssertionError("Shared across turns");
    for(URL other:new URL[]{java.net.URI.create("https://other.invalid/").toURL(),java.net.URI.create("https://example.invalid:9000/").toURL(),first}){
      turn.leaf.set(cert);
      var previous=turn.sockets;
      if(turn.factory(other,pin)==previous)throw new AssertionError("Shared across origins");
    }
    turn.leaf.set(cert);
    var previous=turn.sockets;
    if(turn.factory(first,"other")==previous)throw new AssertionError("Shared across pins");
    System.out.println("PASS pending, eligible, new turn, host, port and pin boundaries");
  }
}
JAVA
} > "$out/Gateway.java"
java "$out/Gateway.java" "$cert"
