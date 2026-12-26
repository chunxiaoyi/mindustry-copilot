//守家
package claudectl;

import arc.math.*;
import arc.struct.*;
import mindustry.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/**
 * Who walks through the line, and where. Guns that were lost say little about a line: whoever runs past them loses none.
 * Each way in keeps its own book. The one that lets somebody in has to hold more than was reckoned from then on, by more
 * the more came through, and goes back to what was reckoned while nobody does.
 */
final class Leaks{
    static final boolean on = !Boolean.getBoolean("claudectl.noleaks");
    /** the most that one of them is asked for, in times of what was reckoned */
    static final float most = 3f;

    /** seen on their side, and those of them that got through */
    private static final IntSet outside = new IntSet(), through = new IntSet();
    private static double next;

    /** one of them, from the first shot that hit it on */
    private static class Foe{
        Neck at;
        float full, last;
        double hit = -1, seen;
        /** ticks that it stood before the wall */
        float stood;
        int x, y;
        boolean in;
        mindustry.world.Tile previous, entry;
    }

    private static final IntMap<Foe> foes = new IntMap<>();

    static mindustry.world.Tile entry(Unit u){
        Foe f=foes.get(u.id);
        if(f==null || f.entry==null) return world.tileWorld(u.x,u.y);
        return f.entry;
    }
    /** per way in: what was shot down there in this wave in health, and that times how long it took */
    private static final ObjectFloatMap<Neck> down = new ObjectFloatMap<>(), took = new ObjectFloatMap<>();
    /** as long as they may take to die: the wall has to stand that long */
    static final float fine = Float.parseFloat(System.getProperty("claudectl.fine", "10"));

    private static final boolean steps = !Boolean.getBoolean("claudectl.nosteps");
    private static final boolean crowd = !Boolean.getBoolean("claudectl.nocrowd");

    private static void over(Foe f, double end){
        if(f.hit < 0 || f.in || f.at == null) return;
        down.increment(f.at, 0, f.full);
        took.increment(f.at, 0, f.full * (float)(end - f.hit) / 60f);
    }
    private static Object map;
    /** what came at all since the wave began, and what got in, in health */
    private static float came;
    /** in this wave and in the match */
    static int now, all;
    /** where the last one got through, in world units, -1 for never */
    static float x = -1, y;

    private Leaks(){
    }

    /** Credit a bypass only to the corresponding approach. A ship never
     * crosses a land cut just because it enters an adjacent deep tile. */
    static Neck nearest(Unit u,Seq<Neck> ways){
        Neck nearest=null;
        float distance=Float.MAX_VALUE;
        for(Neck n:ways) if(n.takes(u.type)){
            float d=Mathf.dst2(n.x,n.y,u.tileX(),u.tileY());
            if(d<distance){ nearest=n; distance=d; }
        }
        return nearest;
    }

    static Neck bypass(Unit u,Seq<Neck> ways){
        if(Neck.kind(u.type)==1 || u.isFlying() || through.contains(u.id)) return null;
        var c=state.rules.defaultTeam.core();
        if(c==null || !u.within(c,36*tilesize)) return null;
        Neck nearest=nearest(u,ways);
        if(nearest==null) return null;
        float bank=c.dst(nearest.px*tilesize,nearest.py*tilesize);
        return u.dst(c)+6*tilesize<bank ? nearest : null;
    }

    static void reset(){
        DefenseSectors.reset();
        outside.clear();
        through.clear();
        foes.clear();
        down.clear();
        took.clear();
        next = 0;
        came = 0;
        now = all = 0;
        x = -1;
    }

    /** @return the first one of this wave that got through just now, null when there is none */
    static Unit tick(){
        if(map != world.tiles || state.tick < next - 60){
            reset();
            map = world.tiles;
        }
        if(state.tick < next) return null;
        next = state.tick + 15;
        Seq<Neck> l = Neck.found();
        Unit first = null;
        for(Unit u : Groups.unit){
            if(u.team != state.rules.waveTeam) continue;
            Foe f = foes.get(u.id);
            float hp = u.health + u.shield;
            if(f == null){
                foes.put(u.id, f = new Foe());
                f.full = f.last = hp;
            }
            f.seen = state.tick;
            if(!f.in && world.tileWorld(u.x,u.y)!=null && (f.previous==null || !u.within(f.previous,9*tilesize))){
                f.entry=f.previous;
                f.previous=world.tileWorld(u.x,u.y);
            }
            if(u.type.flying || u.isFlying()) continue;
            if(hp > f.full) f.full = hp;
            //in a crowd the guns shoot at one after the other: who waits at the wall for his turn counts from when he got there
            if(f.hit < 0){
                Neck n = nearest(u,l);
                if(n != null && Mathf.dst(n.x, n.y, u.tileX(), u.tileY()) < (hp < f.full - 1f ? 45 : crowd ? 12 : -1)){
                    f.hit = state.tick;
                    f.at = n;
                }
            }
            if(f.x == u.tileX() && f.y == u.tileY()) f.stood += 15;
            f.x = u.tileX();
            f.y = u.tileY();
            Neck bypass = bypass(u,l);
            if(bypass==null && (Neck.kind(u.type)!=1 || Neck.outside(u.tileX(), u.tileY()))){
                if(outside.add(u.id)) came += u.health + u.shield;
                continue;
            }
            if(bypass!=null && outside.add(u.id)) came+=u.health+u.shield;
            if(!outside.contains(u.id) || through.contains(u.id)) continue;
            Neck n = bypass!=null ? bypass : nearest(u,l);
            if(n==null) continue;
            through.add(u.id);
            if(world.tileWorld(u.x,u.y)!=null) DefenseSectors.fail(Mobility.of(u.type),world.tileWorld(u.x,u.y),entry(u),null);
            f.in = true;
            //stopped by the wall and in after all, or no wall in the way at all
            if(Neck.kind(u.type) == 1){
                if(f.stood >= 90) n.broke++;
                else n.ran++;
            }
            n.got++;
            n.gotHealth += u.health + u.shield;
            if(now++ == 0) first = u;
            all++;
            x = u.x;
            y = u.y;
        }
        for(var i = foes.values().iterator(); i.hasNext(); ){
            Foe f = i.next();
            if(f.seen >= state.tick - 1) continue;
            over(f, f.seen);
            i.remove();
        }
        return first;
    }

    /** The books of the wave that is over. @return what changed, empty when nothing did */
    static String settle(){
        var s = new StringBuilder();
        //who still stands there under fire has taken at least so long
        for(Foe f : foes.values()) if(f.hit >= 0 && state.tick - f.hit > 60 * fine){
            over(f, state.tick);
            f.hit = state.tick;
        }
        for(Neck n : Neck.found()){
            float was = n.extra, d = down.get(n, 0f);
            n.seconds = d <= 0 ? 0 : took.get(n, 0f) / d;
            //one leg that steps over the wall says nothing about the wall
            if(n.got > 0 && ((n.kinds & 1) == 0 || n.broke > 0)) n.extra = Math.min(most, n.extra * (1.25f + 0.75f * Mathf.clamp(n.gotHealth / Math.max(1f, came))));
            else if(came > 0) n.extra = Math.max(1f, n.extra * 0.93f);
            int over = n.got - n.broke - n.ran;
            if(steps && (n.kinds & 1) != 0){
                float part = Mathf.clamp(n.gotHealth / Math.max(1f, came));
                if(over > 0 && part > 0.03f) n.step = Math.min(most, n.step * (1.1f + 0.9f * part));
                else if(came > 0) n.step = Math.max(1f, n.step * 0.93f);
            }
            if(n.got > 0) s.append(s.length() == 0 ? "" : "; ").append(n.got).append(" got in at ").append(n.x).append(',').append(n.y).append(", asked for ").append(Mathf.round(n.extra * 100) / 100f).append(" times now (").append(Mathf.round(was * 100) / 100f).append(')').append(n.step > 1f ? ", guns " + Mathf.round(n.step * 100) / 100f + " times" : "");
            if(n.broke > 0 || n.ran > 0) s.append(s.length() == 0 ? "" : ", ").append(n.broke).append(" broke the wall, ").append(n.ran).append(" never stopped");
            n.leaked = came <= 0 ? 0 : Mathf.clamp(n.gotHealth / came);
            n.got = 0;
            n.gotHealth = 0;
            n.broke = n.ran = 0;
        }
        came = 0;
        now = 0;
        down.clear();
        took.clear();
        return s.toString();
    }
}
