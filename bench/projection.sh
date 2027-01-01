#!/bin/bash
# Compile the actual Gateway copy and first-byte boundary without Android networking.
set -eu
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cd "$(dirname "$0")/.."
{
  echo 'package app.vivy.android; import org.json.*; import java.io.*; final class Gateway {'
  sed -n '/^  interface WriteBarrier /p; /^  WriteBarrier modelWrite;/p; /^  volatile boolean pendingPost;/p; /^  volatile boolean cancelled;/p' android/kernel/Gateway.java
  echo 'JSONObject copy(JSONObject request,RequestProjection projection)throws Exception {'
  sed -n '/^    request=new JSONObject(request.toString());/,/^    if(projection!=null)projection.accept/p' android/kernel/Gateway.java
  echo 'return request;}'
  echo 'void post(JSONObject obj,RequestProjection projection,java.net.HttpURLConnection h)throws Exception {'
  sed -n '/^        byte\[\] payload=obj.toString()/,/^          out.write(payload);/p' android/kernel/Gateway.java
  echo '}}}'
} > "$out/Gateway.java"
javac -cp "$1" -d "$out" "$out/Gateway.java" android/kernel/RequestProjection.java bench/ProjectionTest.java
java -cp "$1:$out" app.vivy.android.ProjectionTest
