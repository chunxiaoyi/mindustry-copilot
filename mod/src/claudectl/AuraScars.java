package claudectl;

import arc.struct.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/**
 * Where buildings really lose health, whoever or whatever does it: a leak that burns all day hurts more than a wave that never
 * gets through, and nobody walks up to it. Reads nothing but health, which a client has too.
 */
class AuraScars{
    /** seconds until half of what was seen is forgotten */
    static final float half = 300f;
    private final IntFloatMap last = new IntFloatMap(), lives = new IntFloatMap();
    private final IntFloatMap near = new IntFloatMap();
    private final IntIntMap among = new IntIntMap();
    private float seconds;
    /** seconds it has been looking in all */
    float watched;

    /** One look at a building; every building about once a second. */
    void look(Building b){
        int at = b.pos();
        float was = last.get(at, b.maxHealth());
        //what was broken before the first look says nothing about now, and a new building starts with little
        if(b.health < was - 0.01f && seconds > 0f && (last.containsKey(at) || b.wasRecentlyDamaged() || net.client())){
            float l = (was - b.health) / b.maxHealth();
            int c = cell(b);
            if(!lives.containsKey(at)) among.increment(c, 1);
            lives.increment(at, 0f, l);
            near.increment(c, 0f, l);
        }
        if(b.health < b.maxHealth()) last.put(at, b.health);
        else if(last.size > 0) last.remove(at, 0f);
    }

    /** All have been looked at, this much time after the last look. */
    void passed(float s){
        seconds += s;
        watched += s;
        if(seconds < half) return;
        //fading once in a while is as good as fading all the time
        seconds /= 2f;
        fade(lives);
        fade(near);
    }

    private static void fade(IntFloatMap m){
        for(var e : m.entries()) m.put(e.key, e.value / 2f);
    }

    private static int cell(Building b){
        return b.tile.x / AuraDanger.cell + b.tile.y / AuraDanger.cell * 10000;
    }

    /** Lives a second it loses, or what stands beside it loses: a fire goes round. */
    float rate(Building b){
        if(seconds < 5f || near.size == 0) return 0f;
        int c = cell(b);
        float beside = near.get(c, 0f) / Math.max(1, among.get(c, 0)) / 2f;
        return Math.max(lives.get(b.pos(), 0f), beside) / seconds;
    }

    /** Whether it was seen to lose anything of late, or is broken now. */
    boolean hurt(Building b){
        return b.damaged() || lives.get(b.pos(), 0f) > 0f;
    }

    void clear(){
        last.clear();
        lives.clear();
        near.clear();
        among.clear();
        seconds = watched = 0f;
    }
}
