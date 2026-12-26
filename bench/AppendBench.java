import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.util.*;
import java.util.concurrent.*;
public class AppendBench {
 public static void main(String[] args)throws Exception {
  File f=new File(args[0]); int mode=Integer.parseInt(args[1]), n=50000;
  byte[] row=("{\"type\":\"request\",\"data\":\""+"x".repeat(208)+"\"}\n").getBytes();
  long[] costs=new long[n];
  ArrayBlockingQueue<Integer> q=new ArrayBlockingQueue<>(8192);
  Thread w=new Thread(()->{
   try(RandomAccessFile file=new RandomAccessFile(f,"rw");
       BufferedOutputStream sink=new BufferedOutputStream(new FileOutputStream(file.getFD()),65536)){
    int len=row.length*n;
    MappedByteBuffer b=mode==2?file.getChannel().map(FileChannel.MapMode.READ_WRITE,0,len):null;
    for(int i=0;i<n;i++) {
     q.take();
     if(mode==2)b.put(row);
     if(mode==1)sink.write(row);
     if(i%256==255 && mode!=0) {
      if(mode==1){sink.flush();file.getFD().sync();} else b.force();
     }
    }
    if(mode==1){sink.flush();file.getFD().sync();} else if(mode==2)b.force();
   } catch(Exception e){throw new RuntimeException(e);}
  });
  long start=System.nanoTime();w.start();
  for(int i=0;i<n;i++){long t=System.nanoTime();q.put(i);costs[i]=System.nanoTime()-t;}
  w.join();Arrays.sort(costs);
  System.out.printf("mode %d rows/s %d enqueue p95/p99 ns %d %d bytes %d ",mode,(long)n*1000000000L/(System.nanoTime()-start),costs[47500],costs[49500],f.length());
  try(BufferedReader r=new BufferedReader(new FileReader("/proc/self/status"))){r.lines().filter(s->s.startsWith("VmHWM")).forEach(System.out::println);}
 }
}
