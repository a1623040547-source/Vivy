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
      Process blocked=new ProcessBuilder("cat").start();
      try {
        CountDownLatch reading=new CountDownLatch(1);
        FutureTask<Boolean> owner=new FutureTask<>(()->{
          try {
            CoreHandshake.await(io,blocked,()->{reading.countDown();return blocked.getInputStream().read();},30000);
            return false;
          } catch(InterruptedException expected){return Thread.currentThread().isInterrupted();}
        });
        Thread caller=new Thread(owner);
        caller.start();
        if(!reading.await(2,TimeUnit.SECONDS))throw new AssertionError();
        caller.interrupt();
        if(!owner.get(2,TimeUnit.SECONDS) || !blocked.waitFor(2,TimeUnit.SECONDS))throw new AssertionError();
      } finally {blocked.destroyForcibly();}
      System.out.println("PASS interrupted owner releases captured process");
      System.out.println("PASS local handshake, typed error, no late kill, stalled pipe and executor reuse");
    } finally {
      child.destroyForcibly();
      io.shutdownNow();
    }
  }
}
