package claudectl;

import mindustry.gen.*;

/** Lets the tests in another package reach what the mod keeps to itself. */
public class LifePeek{
    public static void wait(Building turret, String key){
        Lifeline.waiting.put(turret.pos(), key);
    }

    public static void calm(){
        Lifeline.waiting.clear();
    }

    public static void clear(Board b){
        b.clear();
    }

    public static void tidy(Board b){
        b.tidy();
    }

    public static Algo crew(){
        return new Crew();
    }

    public static String diary(int n){
        return Auto.diary(n);
    }
}
