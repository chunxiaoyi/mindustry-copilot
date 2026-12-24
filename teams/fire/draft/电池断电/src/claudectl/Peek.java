package claudectl;

import arc.struct.*;

/** Test helper: lets the rig run the switchboard. Not part of the mod. */
public class Peek{
    public static void set(Algo... l){
        Auto.algos.clear();
        Auto.board.clear();
        for(Algo a : l){ a.on = true; a.next = 0; a.errors = 0; a.reset(); Auto.algos.add(a); }
        Auto.on = true;
    }
    public static Algo crew(){ return new Crew(); }
    public static long worst, sum, runs;
    public static final Seq<String> slow = new Seq<>();
    public static void zero(){ worst = sum = runs = 0; slow.clear(); }
    static final java.lang.management.ThreadMXBean cpu = java.lang.management.ManagementFactory.getThreadMXBean();
    /** time this thread worked: pauses of the garbage collector and other programs on the machine left out */
    public static void tick(){
        long t = cpu.getCurrentThreadCpuTime();
        Auto.tick();
        t = cpu.getCurrentThreadCpuTime() - t;
        sum += t; runs++; if(t > worst) worst = t;
        if(t > 3_000_000) slow.add((long)mindustry.Vars.state.tick + ":" + t / 1000 + "us");
    }
    public static int errors(){ int n = 0; for(Algo a : Auto.algos) n += a.errors + (a.on ? 0 : 100); return n; }
    public static String diary(int n){ return Auto.diary(n); }
    public static String status(){ return Auto.status(); }
    public static void stop(Algo a){ Auto.set(a, false); }
    public static Board board(){ return Auto.board; }
    public static void hush(){ }
}
