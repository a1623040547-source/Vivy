package app.vivy.android;

import java.io.*;
import java.util.concurrent.*;

public class CoreHandshakeTest {
  public static void main(String[] args) throws Exception {
    ExecutorService io=Executors.newSingleThreadExecutor();
    Process child=new ProcessBuilder("cat").start();
    try {
      IOException marker=new IOException();
      try {
        CoreHandshake.await(io,child,()->{throw marker;},1000);
        throw new AssertionError();
      } catch(IOException expected){if(expected!=marker)throw new AssertionError();}
      if(CoreHandshake.await(io,child,()->42,500)!=42)throw new AssertionError();
      Thread.sleep(550);
      if(!child.isAlive())throw new AssertionError();
      try {
        CoreHandshake.await(io,child,()->child.getInputStream().read(),250);
        throw new AssertionError();
      } catch(TimeoutException expected){
        if(!child.waitFor(2,TimeUnit.SECONDS) || io.submit(()->1).get(2,TimeUnit.SECONDS)!=1)
          throw new AssertionError();
      }
      System.out.println("PASS local handshake, typed error, no late kill, stalled pipe and executor reuse");
    } finally {
      child.destroyForcibly();
      io.shutdownNow();
    }
  }
}
