package claudectl;
import arc.struct.*;
/** Samples the main thread's stack: which of our methods the time goes to. */
public class Prof{
    static ObjectIntMap<String> hits = new ObjectIntMap<>();
    static volatile boolean on;
    static void start(Thread t){
        Thread p = new Thread(() -> {
            while(true){
                try{ Thread.sleep(5); }catch(InterruptedException e){ return; }
                if(!on) continue;
                var st = t.getStackTrace();
                ObjectSet<String> seen = new ObjectSet<>();
                synchronized(hits){ for(var e : st) if(e.getClassName().startsWith("claudectl") && seen.add(e.getClassName().substring(10) + "." + e.getMethodName())) hits.increment(e.getClassName().substring(10) + "." + e.getMethodName()); }
            }
        });
        p.setDaemon(true);
        p.start();
    }
    static String top(int n){
        synchronized(hits){
            Seq<String> k = hits.keys().toSeq();
            k.sort(s -> -hits.get(s));
            k.truncate(n);
            return k.toString("\n", s -> "  " + hits.get(s) * 5 + " ms " + s);
        }
    }
}
