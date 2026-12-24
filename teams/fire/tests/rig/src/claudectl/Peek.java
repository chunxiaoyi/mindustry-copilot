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
    public static void tick(){
        long t = System.nanoTime();
        Auto.tick();
        t = System.nanoTime() - t;
        sum += t; runs++; if(t > worst) worst = t;
    }
    public static int errors(){ int n = 0; for(Algo a : Auto.algos) n += a.errors + (a.on ? 0 : 100); return n; }
    public static String diary(int n){ return Auto.diary(n); }
    public static String status(){ return Auto.status(); }
    public static void hush(){ }
}
