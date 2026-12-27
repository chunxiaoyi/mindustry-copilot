package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.units.*;

import static mindustry.Vars.*;

/**
 * What will come besides the waves: a base of theirs has factories of its own, and what leaves the last of them walks to
 * our core like everybody else. They are read as waves are, one more line in the same list, so that whoever reckons with
 * the waves reckons with them too.
 */
final class Broods{
    static boolean on = !Boolean.getBoolean("claudectl.nobroods");
    private static final Seq<SpawnGroup> all = new Seq<>(), extra = new Seq<>();
    private static final ObjectMap<UnitType, SpawnGroup> known = new ObjectMap<>();
    private static Object map;
    private static double at = -1e9;

    private Broods(){
    }

    // Identity only. Do not refresh the factory survey while iterating all().
    static boolean synthetic(SpawnGroup group){
        return on && map==world.tiles && extra.contains(group,true);
    }

    /** The waves of this map and what their factories add to them. */
    static Seq<SpawnGroup> all(){
        if(!on) return state.rules.spawns;
        if(map != world.tiles){
            map = world.tiles;
            known.clear();
            at = -1e9;
        }
        if(state.tick < at || state.tick - at > 60 * 15){
            at = state.tick;
            look();
            all.clear();
            all.addAll(state.rules.spawns).addAll(extra);
        }
        return all;
    }

    static Seq<SpawnGroup> extra(){
        all();
        return extra;
    }

    private static void look(){
        extra.clear();
        Team mine = player.team();
        ObjectSet<UnitType> now = new ObjectSet<>();
        for(var d : state.teams.active) if(d.team != mine && d.team != Team.derelict){
            Seq<Reconstructor.ReconstructorBuild> next = new Seq<>();
            for(Building b : d.buildings) if(b instanceof Reconstructor.ReconstructorBuild r && works(r)) next.add(r);
            //the small ones hand over to the big ones
            next.sort(r -> ((Reconstructor)r.block).constructTime);
            for(Building b : d.buildings) if(b instanceof UnitFactory.UnitFactoryBuild f && f.currentPlan >= 0 && works(f)){
                var plan = ((UnitFactory)f.block).plans.get(f.currentPlan);
                UnitType u = plan.unit;
                float all = plan.time, slowest = plan.time;
                Building from = f;
                for(var r : next){
                    UnitType up = r.upgrade(u);
                    if(up == null || r.dst(from) > 20 * tilesize) continue;
                    float t = ((Reconstructor)r.block).constructTime;
                    all += t;
                    slowest = Math.max(slowest, t);
                    u = up;
                    from = r;
                }
                if(!u.canAttack || !u.targetGround) continue;
                float speed = Math.max(0.1f, state.rules.unitBuildSpeed(d.team)), gap = Math.max(60 * 20f, state.rules.waveSpacing);
                SpawnGroup g = known.get(u);
                if(g == null){
                    g = new SpawnGroup(u);
                    //the first one leaves when it has been through all of them, those after it as fast as the slowest works
                    g.begin = state.wave + (int)(all / speed / gap);
                    g.spacing = Math.max(1, (int)(slowest / speed / gap));
                    g.unitScaling = SpawnGroup.never;
                    g.spawn = Point2.pack(f.tile.x, f.tile.y);
                    known.put(u, g);
                    now.add(u);
                    g.unitAmount = 1;
                }else if(now.add(u)) g.unitAmount = 1;
                else g.unitAmount++;
            }
        }
        for(UnitType u : now) extra.add(known.get(u));
    }

    /** it may stand idle for want of something, then nothing comes out of it */
    private static boolean works(Building b){
        return b.enabled && (b.cheating() || b.potentialEfficiency > 0);
    }
}
