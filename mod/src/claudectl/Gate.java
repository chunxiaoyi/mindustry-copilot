package claudectl;

import arc.struct.*;
import arc.util.*;

import static mindustry.Vars.*;

/**
 * A server drops what a player does beyond so many interactions in a few seconds (25 in 6 s by default: settings, turning,
 * taking and giving items, commanding buildings; not building, removing or commanding units) and kicks for more. All jobs
 * act as one player, so they share this one allowance.
 */
public class Gate{
    static final int window = 6000, limit = 23, kept = 5;
    /** until when to go easy, after the server complained */
    private static long tight;
    private static final LongSeq used = new LongSeq();
    private static final Seq<Runnable> later = new Seq<>();

    /** A bench that plays faster than the clock counts the seconds of the game, or everything done by hand would starve there. */
    private static final boolean fast = Boolean.getBoolean("claudectl.fast");

    private static long now(){
        return fast ? (long)(state.tick * 1000 / 60) : Time.millis();
    }

    static void reset(){
        used.clear();
        later.clear();
    }

    private static int recent(){
        long from = now() - window;
        while(used.size > 0 && used.get(0) < from) used.removeIndex(0);
        return used.size;
    }

    /** Asks for one interaction and counts it. @param urgent may use what is kept back for people's orders and emergencies */
    public static boolean pass(boolean urgent){
        if(!net.client()) return true;
        int most = now() < tight ? limit / 2 : limit;
        if(recent() >= most - (urgent ? 0 : kept)) return false;
        used.add(now());
        return true;
    }

    /** Does it now, or as soon as the server would take it. */
    public static void run(Runnable r){
        if(later.isEmpty() && pass(true)) r.run();
        else later.add(r);
    }

    /** The server said that it was too much; its limit may be lower than the usual one. */
    static void slower(){
        tight = now() + 60000;
        Auto.log("gate", "the server says we are too quick", "half as many interactions for a minute");
    }

    static int waiting(){
        return later.size;
    }

    static void frame(){
        while(later.any() && pass(true)) later.remove(0).run();
    }
}
