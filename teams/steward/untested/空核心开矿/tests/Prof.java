package claudectl;
import java.util.*;
class Prof{
    static Map<String,Integer> hits = new HashMap<>();
    static void on(String thread){
        Thread t = new Thread(() -> { while(true){ try{ Thread.sleep(3); }catch(InterruptedException e){}
            for(Thread q : Thread.getAllStackTraces().keySet()) if(q.getName().equals(thread) && q.getState() == Thread.State.RUNNABLE){ StackTraceElement[] st = q.getStackTrace(); int k = 0; StringBuilder s = new StringBuilder(); for(StackTraceElement e : st) if(e.getClassName().startsWith("claudectl.")){ s.append(e.getClassName().substring(10)).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber()).append(" < "); if(++k == 4) break; } synchronized(hits){ hits.merge(s.toString(), 1, Integer::sum); } } } });
        t.setDaemon(true); t.start();
    }
    static void show(){ synchronized(hits){ hits.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(14).forEach(e -> System.out.println("  " + e.getValue() + " " + e.getKey())); } }
}
