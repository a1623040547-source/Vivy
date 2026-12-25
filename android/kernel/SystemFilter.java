package app.vivy.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** Closed command set. No user strings in shell source, environment, file names or arguments. */
final class SystemFilter {
  private volatile Process process;
  private volatile boolean stopped;

  void cancel() {
    stopped=true;
    Process p=process;
    if (p!=null) p.destroyForcibly();
  }

  String execute(String tool,String text) throws Exception {
    String command;
    switch(tool) {
      case "bytes": command="wc -c"; break;
      case "words": command="wc -w"; break;
      case "upper": command="tr a-z A-Z"; break;
      case "sort": command="sort"; break;
      case "wait":
        if (!text.matches("[1-9]|1[0-5]")) throw new IllegalArgumentException();
        command="sleep "+Integer.parseInt(text);
        text="";
        break;
      default: throw new SecurityException();
    }
    byte[] input=text.getBytes(StandardCharsets.UTF_8);
    if (input.length>3072) throw new IllegalArgumentException("quota");
    ProcessBuilder builder=new ProcessBuilder("/system/bin/sh","-c","exec /system/bin/toybox "+command);
    builder.environment().clear();
    builder.environment().put("PATH","/system/bin");
    builder.directory(new File("/"));
    builder.redirectErrorStream(true);
    Process p=process=builder.start();
    try {
      if (stopped || Thread.currentThread().isInterrupted()) throw new InterruptedException();
      // Fixed filters produce at most input size plus one newline, below the 4 KiB pipe floor.
      try(OutputStream out=p.getOutputStream()) { out.write(input); }
      if (!p.waitFor(8,TimeUnit.SECONDS)) throw new TimeoutException();
      if (p.exitValue()!=0) throw new IOException("process");
      try (InputStream in=p.getInputStream()) {
        byte[] bytes=new byte[4096];
        int n=0;
        while(n<bytes.length) {
          int r=in.read(bytes,n,bytes.length-n);
          if(r<0) break;
          n+=r;
        }
        if(n==bytes.length) throw new IllegalArgumentException("quota");
        return tool.equals("wait") ? "done" : new String(bytes,0,n,StandardCharsets.UTF_8);
      }
    } finally {
      if (p.isAlive()) p.destroyForcibly();
      process=null;
    }
  }
}
