package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/**
 * Where what flies will come from. The game leaves nothing to chance there: a flyer starts at the edge of the map, on the
 * line from its middle through the ground spawn, and flies straight at the closest building of the kind its type goes for.
 * So the line is known before the first wave, and it bends as soon as another such building stands closer. Guns against
 * them belong on that line, on our side of the wall, where they reach the most of it.
 */
final class Skies{
    static final int ahead = 8;
    static final boolean on = !Boolean.getBoolean("claudectl.nosky");

    /** One way that some of them take. */
    static final class Line{
        UnitType type;
        float x, y, tx, ty, weight;

        /** How much of the way lies within that circle, before the target. */
        float within(float cx, float cy, float r){
            float len = Mathf.dst(x, y, tx, ty);
            if(len < 1f) return Mathf.dst(cx, cy, tx, ty) < r ? r : 0;
            float ux = (tx - x) / len, uy = (ty - y) / len, along = (cx - x) * ux + (cy - y) * uy, off = Math.abs((cx - x) * uy - (cy - y) * ux);
            if(off >= r) return 0;
            float half = Mathf.sqrt(r * r - off * off);
            float way = Math.max(0, Math.min(len, along + half) - Math.max(0, along - half));
            //there they stay and circle until it is down
            return way + (first && Mathf.dst(cx, cy, tx, ty) < r ? r : 0);
        }
    }

    private static final Seq<Line> lines = new Seq<>();
    private static double at = -1e9;
    private static Object map;

    /** The ways of the next waves, by how much of what comes takes them. */
    static Seq<Line> lines(Team us){
        if(map == world.tiles && Math.abs(state.tick - at) < 300) return lines;
        map = world.tiles;
        at = state.tick;
        lines.clear();
        ObjectFloatMap<String> seen = new ObjectFloatMap<>();
        ObjectMap<String, Line> by = new ObjectMap<>();
        for(SpawnGroup g : Broods.all()){
            if(!g.type.flying) continue;
            float hp = 0;
            for(int w = state.wave; w <= state.wave + ahead; w++) hp += (g.type.health + WorldTimeline.shield(g,w)) * WorldTimeline.count(g,w);
            if(hp <= 0) continue;
            for(Tile s : spawner.getSpawns()){
                if(g.spawn != -1 && g.spawn != s.pos()) continue;
                Vec2 v = start(s);
                Position t = target(g.type, v.x, v.y, us);
                if(t == null) continue;
                Line l = by.get(g.type.name + s.pos(), Line::new);
                l.type = g.type;
                l.x = v.x;
                l.y = v.y;
                l.tx = t.getX();
                l.ty = t.getY();
                l.weight += hp;
            }
        }
        for(Line l : by.values()) lines.add(l);
        return lines;
    }

    static void reset(){
        lines.clear();
        at = -1e9;
        map = null;
    }

    /** Where flyers of that ground spawn appear, as WaveSpawner.eachFlyerSpawn has it. */
    static Vec2 start(Tile s){
        float ww = world.width() * tilesize, wh = world.height() * tilesize;
        if(state.rules.airUseSpawns) return new Vec2(s.worldx(), s.worldy());
        float a = Angles.angle(ww / 2f, wh / 2f, s.worldx(), s.worldy()), far = Math.max(ww, wh) * Mathf.sqrt2;
        return new Vec2(Mathf.clamp(ww / 2f + Angles.trnsx(a, far), -40f, ww + 40f), Mathf.clamp(wh / 2f + Angles.trnsy(a, far), -40f, wh + 40f));
    }

    static final boolean first = !Boolean.getBoolean("claudectl.nofirst");

    /** Some shoot at whatever they come past: the first of ours beside their way to the core. */
    private static @Nullable Building met(UnitType u, float x, float y, Team us){
        CoreBuild c = us.data().cores.min(o -> o.dst2(x, y));
        if(c == null) return null;
        float len = Mathf.dst(x, y, c.x, c.y), ux = (c.x - x) / Math.max(1f, len), uy = (c.y - y) / Math.max(1f, len), wide = Math.max(u.range, 4 * tilesize), near = len;
        Building best = null;
        for(Building b : us.data().buildings){
            float along = (b.x - x) * ux + (b.y - y) * uy, off = Math.abs((b.x - x) * uy - (b.y - y) * ux);
            if(along < 0 || off > wide + b.hitSize() / 2f || along >= near) continue;
            near = along;
            best = b;
        }
        return best;
    }

    /** What a flyer there goes for: the closest building of the first kind on its list that runs, else the core. */
    static @Nullable Position target(UnitType u, float x, float y, Team us){
        if(u.targetFlags != null) for(BlockFlag f : u.targetFlags){
            if(f == null){
                Building met = first ? met(u, x, y, us) : null;
                if(met != null) return met;
                continue;
            }
            Building best = null;
            for(Building b : indexer.getFlagged(us, f)) if((b.items == null || b.items.any() || b.status() != BlockStatus.noInput) && (best == null || b.dst2(x, y) < best.dst2(x, y))) best = b;
            if(best != null) return best;
        }
        return us.data().cores.min(c -> c.dst2(x, y));
    }

    /** How much of what it could do such a gun does there against one type: 1 when the way leads right through its middle. */
    static float share(Team us, UnitType type, float x, float y, float range){
        float got = 0, all = 0;
        for(Line l : lines(us)) if(l.type == type){
            got += l.weight * l.within(x, y, range) / (1.2f * range);
            all += l.weight;
        }
        return all <= 0 ? 1f : Math.min(1f, got / all);
    }

    /**
     * The place for the next guns: where they reach the most of the ways that the ones that stand don't reach yet, on our side
     * and not too far from the core, whose store feeds them until a belt does. Null when nothing that flies is coming.
     */
    static @Nullable Tile best(Team us, float range, Seq<? extends Building> guns, CoreBuild core){
        Seq<Line> l = lines(us);
        if(l.isEmpty()) return null;
        float all=0, value=0;
        float[] weights=new float[l.size];
        for(int i=0;i<l.size;i++){
            Line path=l.get(i);
            int pressure=0;
            for(var s:DefenseSectors.active()) if(s.mode==Mobility.air &&
                path.within(s.breach.worldx(),s.breach.worldy(),12*tilesize)>0)
                pressure=Math.max(pressure,s.failures);
            all+=weights[i]=path.weight*(1+pressure);
        }
        float[] has = new float[l.size];
        for(int i = 0; i < l.size; i++) for(Building b : guns) has[i] += l.get(i).within(b.x, b.y, range) / (1.2f * range);
        Tile best = null;
        for(int x = 3; x < world.width() - 3; x += 3) for(int y = 3; y < world.height() - 3; y += 3){
            Tile t = world.rawTile(x, y);
            float home = t.dst(core) / tilesize;
            if(home > 60 || Neck.outside(x, y) || t.solid() && t.build == null) continue;
            float v = 0;
            for(int i = 0; i < l.size; i++) v += weights[i] / all * l.get(i).within(t.worldx(), t.worldy(), range * 0.9f) / (1.8f * range) / (1f + 0.25f * has[i]);
            v -= 0.006f * home;
            if(v > value){
                value = v;
                best = t;
            }
        }
        return best;
    }
}
