package claudectl;

import arc.struct.*;
import mindustry.gen.*;

/** Test helper: lets the rig run the switchboard and times every algorithm. Not part of the mod. */
public class Peek{
    /** One algorithm with a stopwatch around it. Thread time leaves out waiting for the processor and for the garbage collector. */
    static class Timed extends Algo{
        final Algo a;
        long runs, sum, worst, first = -1;
        Timed(Algo a){ super(a.name, a.every, a.what); this.a = a; }
        @Override public void reset(){ a.reset(); }
        @Override public void stop(){ a.stop(); }
        @Override public String line(){ return a.line(); }
        @Override public void run(Board board){
            long w = System.nanoTime(), c = cpu();
            in = a.name; since = w;
            try{
                a.run(board);
            }catch(Throwable t){
                StringBuilder s = new StringBuilder(a.name + " " + t);
                for(int i = 0; i < Math.min(6, t.getStackTrace().length); i++) s.append(" < ").append(t.getStackTrace()[i]);
                thrown.increment(s.toString());
                throw t;
            }finally{
                since = 0;
                c = cpu() - c; w = System.nanoTime() - w;
                if(first < 0) first = c;
                else{ runs++; sum += c; worst = Math.max(worst, c); }
                tick += c;
                if(c > 8_000_000L){
                    String m = null; int most = 0;
                    synchronized(seen){ for(var e : seen) if(e.value > most){ most = e.value; m = e.key; } }
                    slow.add(a.name + " " + c / 1000 / 1000f + "ms (wall " + w / 1000 / 1000f + ") in " + m + (first == c ? " FIRST" : ""));
                }
                synchronized(seen){ seen.clear(); }
            }
        }
    }

    static final ObjectIntMap<String> seen = new ObjectIntMap<>();
    static volatile long since; static volatile String in;
    static long tick;
    public static final Seq<String> slow = new Seq<>();
    public static final ObjectIntMap<String> thrown = new ObjectIntMap<>();
    static final java.lang.management.ThreadMXBean mx = java.lang.management.ManagementFactory.getThreadMXBean();
    static long cpu(){ return mx.getCurrentThreadCpuTime(); }

    /** looks over the shoulder of a call that takes long and writes down where it is */
    private static boolean on;
    public static void sample1(){ if(!on){ on = true; sample(); } }
    static void sample(){
        Thread main = Thread.currentThread();
        Thread t = new Thread(() -> {
            while(true){
                try{ Thread.sleep(1); }catch(InterruptedException e){ return; }
                long s = since;
                if(s == 0 || System.nanoTime() - s < 3_000_000L) continue;
                for(StackTraceElement e : main.getStackTrace()) if(e.getClassName().startsWith("claudectl.") && !e.getClassName().contains("Peek") && !e.getClassName().contains("Auto")){
                    synchronized(seen){ if(since == s) seen.increment(e.getClassName().substring(10) + "." + e.getMethodName() + ":" + e.getLineNumber()); }
                    break;
                }
            }
        });
        t.setDaemon(true); t.start();
    }

    public static void set(Algo... l){
        Auto.algos.clear();
        Auto.board.clear();
        Pilot.waiting.clear();
        for(Algo a : l){ Timed t = new Timed(a); t.on = true; t.next = 0; t.errors = 0; t.reset(); Auto.algos.add(t); }
        Auto.on = true;
    }
    public static Algo crew(){ return new Crew(); }
    public static long worst, sum, runs;
    public static void tick(){
        tick = 0;
        Auto.tick();
        sum += tick; runs++; if(tick > worst) worst = tick;
    }
    public static void clock(){ worst = sum = runs = 0; slow.clear(); for(Algo a : Auto.algos){ Timed t = (Timed)a; t.runs = t.sum = t.worst = 0; } }
    /** name avg worst first of each, in microseconds */
    public static String times(){
        StringBuilder s = new StringBuilder();
        for(Algo a : Auto.algos){ Timed t = (Timed)a; s.append(a.name).append(" ").append(t.runs == 0 ? 0 : t.sum / t.runs / 1000).append("/").append(t.worst / 1000).append("/").append(t.first / 1000).append(" "); }
        return s.toString().trim();
    }
    public static int errors(){ int n = 0; for(Algo a : Auto.algos) n += a.errors + (a.on ? 0 : 100); return n; }
    public static String diary(int n){ return Auto.diary(n); }
    public static String status(){ return Auto.status(); }
    public static void hush(){ }

    // ---- for Pool ----
    /** a number that a test may change: java -Dname=value */
    public static float opt(String name, float def){ String v = System.getProperty(name); return v == null ? def : Float.parseFloat(v); }
    public static Seq<Board.Need> needs(String by){ return Auto.board.all(null).select(n -> n.by.equals(by)); }
    public static String lineOf(String name){ Algo a = Auto.algos.find(x -> x.name.equals(name)); return a == null ? "" : a.line(); }
    public static String last(String by){ String[] l = Auto.diary(30).split("\n"); for(int i = l.length - 1; i >= 0; i--) if(l[i].contains(" " + by + ": ")) return l[i].trim(); return ""; }
    public static float heat(Building b){ return Blaze.heat(b); }
    public static boolean carrier(Building b){ return Blaze.carrier(b.block); }
    public static boolean possible(){ return Blaze.possible(); }
    public static int entries(){ return Auto.entries; }
}
