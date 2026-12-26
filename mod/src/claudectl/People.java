package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** When each of the other players last did something: moved, built, shot, spoke, gave an order. */
public class People{
    /** Trusted local seats only. A matching display name never grants control of a person's buildings. */
    static final Seq<Player> crew = new Seq<>();

    static boolean ours(@Nullable Player p){
        return p != null && (p == player || crew.contains(p, true));
    }

    private static class Seen{
        float x, y;
        UnitType type;
        Tile dug;
        long at = Time.millis();
    }

    private static final IntMap<Seen> seen = new IntMap<>();
    private static long looked;

    static void reset(){
        seen.clear();
    }

    static void frame(){
        if(!net.active() || Time.timeSinceMillis(looked) < 500) return;
        looked = Time.millis();
        for(Player p : Groups.player){
            if(ours(p)) continue;
            Seen s = seen.get(p.id, Seen::new);
            Unit u = p.dead() ? null : p.unit();
            if(u == null) continue;
            //a unit without a pilot's hand drifts a little and is carried by nothing, so two tiles are a real move
            boolean moved = Math.abs(u.x - s.x) + Math.abs(u.y - s.y) > 16f;
            if(moved || u.type != s.type || u.activelyBuilding() || p.shooting || p.typing || u.mineTile != s.dug) s.at = Time.millis();
            if(moved){
                s.x = u.x;
                s.y = u.y;
            }
            s.type = u.type;
            s.dug = u.mineTile;
        }
    }

    /** Somebody spoke or gave an order. */
    static void acted(@Nullable Player p){
        if(p != null && !ours(p)) seen.get(p.id, Seen::new).at = Time.millis();
    }

    static void acted(String name){
        acted(Groups.player.find(p -> NetCtl.name(p).equals(name)));
    }

    /** Seconds since this player did anything. */
    public static float idle(Player p){
        Seen s = seen.get(p.id);
        return s == null ? 0f : Time.timeSinceMillis(s.at) / 1000f;
    }

    /** Seconds since any of the others on our team did anything; infinite when nobody is there. */
    public static float quiet(){
        float q = Float.POSITIVE_INFINITY;
        if(net.active()) for(Player p : Groups.player) if(!ours(p) && p.team() == player.team()) q = Math.min(q, idle(p));
        return q;
    }

    static String text(){
        Seq<String> l = new Seq<>();
        if(net.active()) for(Player p : Groups.player) if(!ours(p) && p.team() == player.team()) l.add(NetCtl.name(p) + " " + (idle(p) < 10 ? "active" : "idle for " + View.time(idle(p) * 60)));
        return l.toString(", ");
    }
}
