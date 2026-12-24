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
                var st = Slice.late(-1e6f);
                if(st == null) st = t.getStackTrace();
                ObjectSet<String> seen = new ObjectSet<>();
                synchronized(hits){ for(var e : st) if(e.getClassName().startsWith("claudectl") && seen.add(e.getClassName().substring(10) + "." + e.getMethodName())) hits.increment(e.getClassName().substring(10) + "." + e.getMethodName()); }
            }
        });
        p.setDaemon(true);
        p.start();
    }
    static ObjectIntMap<String> late = new ObjectIntMap<>();
    /** Collects where slices are when they are over their time. */
    static void lates(float ms){
        Thread p = new Thread(() -> {
            while(true){
                try{ Thread.sleep(2); }catch(InterruptedException e){ return; }
                var st = Slice.late(ms);
                if(st == null) continue;
                StringBuilder s = new StringBuilder();
                int k = 0;
                for(var e : st) if(e.getClassName().startsWith("claudectl") && k++ < 3) s.append(s.length() > 0 ? " < " : "").append(e.getClassName().substring(10)).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber());
                synchronized(late){ late.increment(s.toString()); }
            }
        });
        p.setDaemon(true);
        p.start();
    }
    static String lates(int n){
        synchronized(late){
            Seq<String> k = late.keys().toSeq();
            k.sort(s -> -late.get(s));
            k.truncate(n);
            return k.toString("\n", s -> "  " + late.get(s) + " × " + s);
        }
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
