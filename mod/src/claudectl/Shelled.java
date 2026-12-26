//守家
package claudectl;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.game.Teams.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/**
 * Ground on which a building only gives the enemy something to shoot at. Whether a builder comes back from there is another
 * question: a ripple can't touch a unit in the air and flattens everything that it puts down.
 * Three things tell: a gun of theirs reaches it, a wave comes out of the ground there and flattens everything around, or
 * what stood there fell again and again in the last minutes.
 */
class Shelled{
    static boolean on = true;
    /** so many falls on one tile within so many ticks, and it waits; for how long after the last one nearby, doubled with each more */
    static final int often = 2, window = 5 * 3600, rest = 20 * 60, longest = 160 * 60;

    private static long[] reach;
    private static int w, words, guns;
    private static double at = -1;
    private static boolean listening;

    private static class Falls{
        /** a gun that stands did it, not somebody passing through */
        boolean gun;
        int n;
        double last;
    }

    private static final IntMap<Falls> falls = new IntMap<>();

    /** After so many blows by turrets to one patch of ground within the window it is given up, until what did it is dealt with. */
    static final int strikes = 3, patch = 6;
    /** one blow takes down many things at once, what falls within so many ticks belongs to the same */
    private static final int blow = 10 * 60;

    private static class Patch{
        int n;
        double last = -1e9, first;
        /** what our guns could do there when it was given up; negative as long as it isn't */
        float cover = -1;
        /** the turret that did it, when that is known */
        Building by;
    }

    /** Turrets that have taken something down already, whether they can be seen or not. */
    private static final Seq<Building> shooters = new Seq<>();

    private static final IntMap<Patch> patches = new IntMap<>();

    private static int patchOf(int x, int y){
        return Point2.pack(x / patch, y / patch);
    }

    /** What our loaded guns that reach this place take off per second, all together. */
    private static float cover(int x, int y){
        float sum = 0;
        for(Building b : indexer.getFlagged(player.team(), BlockFlag.turret)) if(b instanceof Turret.TurretBuild t && t.hasAmmo() && t.within(x * tilesize, y * tilesize, ((Turret)t.block).range)) sum += t.peekAmmo() == null ? 0 : t.peekAmmo().estimateDPS() / Math.max(1f, ((Turret)t.block).reload) * 60f;
        return sum;
    }

    private static void struck(int x, int y){
        Patch p = patches.get(patchOf(x, y), Patch::new);
        if(state.tick - p.last > window || p.n == 0){
            p.n = 0;
            p.first = state.tick;
            p.last = -1e9;
        }
        if(state.tick - p.last > blow) p.n++;
        p.last = state.tick;
        if(p.n >= strikes) p.cover = Math.max(p.cover, cover(x, y));
    }

    /** Given up: it fell there again and again, and nothing has changed about the reason. */
    static boolean lost(int x, int y){
        if(!on) return false;
        Patch p = patches.get(patchOf(x, y));
        if(p == null || p.cover < 0) return false;
        if(p.by != null){
            if(standing(p.by)) return true;
            patches.remove(patchOf(x, y));
            return false;
        }
        //half as many guns again are a reason to try once more, one more blow and it is given up at the new strength
        if(cover(x, y) < p.cover * 1.5f + 30f) return true;
        p.cover = -1;
        p.n = strikes - 1;
        p.last = state.tick;
        return false;
    }

    private static boolean standing(Building b){
        return b.isValid() && b.team != player.team() && b.team != Team.derelict;
    }

    /** what broke ours since somebody last asked, and how much of it */
    static final ObjectIntMap<String> by = new ObjectIntMap<>();

    static void listen(){
        if(listening) return;
        listening = true;
        DefenseSectors.listen();
        Events.on(WorldLoadEvent.class, e -> reset());
        Events.on(BlockDestroyEvent.class, e -> {
            if(e.tile == null || player == null || e.tile.team() != player.team()) return;
            if(e.tile.block() instanceof Turret) gunsLost++;
            else if(!(e.tile.block() instanceof mindustry.world.blocks.defense.Wall)) othersLost++;
            boolean gun = reached(e.tile.x, e.tile.y);
            fell(e.tile.pos(), gun);
            if(!gun && Neck.outside(e.tile.x, e.tile.y)){
                Raid r = raids.get(patchOf(e.tile.x, e.tile.y), Raid::new);
                if(r.wave != state.wave){
                    //a quiet while and it may be tried again
                    r.n = state.wave - r.wave > 6 ? 1 : r.n + 1;
                    r.wave = state.wave;
                }
            }
            if(gun) struck(e.tile.x, e.tile.y);
        });
        //units come, get shot and are gone, so what they break is put back; a turret stays and breaks it again
        Events.on(BuildingBulletDestroyEvent.class, e -> {
            //who does the damage says what is missing: guns against what flies, or a stronger line
            if(e.build != null && e.bullet != null && player != null && e.build.team == player.team()){
                String who = e.bullet.owner instanceof Unit u ? u.type.name : e.bullet.owner instanceof Building o ? o.block.name : "else";
                by.increment(who + (Neck.outside(e.build.tile.x, e.build.tile.y) ? " outside" : ""), 0, 1);
            }
            if(e.build == null || e.bullet == null || player == null || e.build.team != player.team() || !(e.bullet.owner instanceof Turret.TurretBuild by)) return;
            Falls f = falls.get(e.build.pos());
            if(f != null) f.gun = true;
            //once is enough: it stays where it is and reaches as far as it did
            if(!shooters.contains(by)){
                shooters.add(by);
                at = -1;
            }
            Patch p = patches.get(patchOf(e.build.tile.x, e.build.tile.y), Patch::new);
            p.by = by;
            p.cover = Math.max(0, p.cover);
            p.last = state.tick;
        });
    }

    /** What lies outside the line and is run over wave after wave: putting it back feeds nobody but them. It waits until the line has moved past it. */
    static boolean raided(int x, int y){
        if(!on || !raidsOn || !Neck.outside(x, y)) return false;
        Raid r = raids.get(patchOf(x, y));
        return r != null && r.n >= 2 && state.wave - r.wave <= 6;
    }

    private static final class Raid{
        int wave = -99, n;
    }

    private static final IntMap<Raid> raids = new IntMap<>();
    static boolean raidsOn = !Boolean.getBoolean("claudectl.noraids");

    static void reset(){
        falls.clear();
        raids.clear();
        patches.clear();
        shooters.clear();
        gunsLost = othersLost = 0;
        reach = null;
        at = -1;
        guns = 0;
    }

    /** turrets lost since the world was loaded */
    static int gunsLost;
    /** and everything else but walls */
    static int othersLost;

    static void fell(int pos, boolean gun){
        Falls f = falls.get(pos, Falls::new);
        f.gun = gun;
        f.n = state.tick - f.last > window ? 1 : f.n + 1;
        f.last = state.tick;
    }

    private static void look(){
        if(reach != null && w == world.width() && reach.length == words * world.height() && state.tick >= at && state.tick - at < 120) return;
        at = state.tick;
        w = world.width();
        words = w + 63 >> 6;
        reach = new long[words * world.height()];
        guns = 0;
        shooters.removeAll(b -> !standing(b));
        Team mine = player.team();
        for(TeamData d : state.teams.active) if(d.team != mine && d.team != Team.derelict) for(Building b : indexer.getFlagged(d.team, BlockFlag.turret)){
            if(!(b.block instanceof Turret t) || !t.targetGround || b.inFogTo(mine) && !shooters.contains(b)) continue;
            float r = (t.range + splash(t)) / tilesize + 1f;
            //a gun that reaches the core itself leaves nowhere to go
            if(mine.cores().contains(c -> c.within(b, t.range + c.hitSize() / 2f))) continue;
            disc(b.x / tilesize, b.y / tilesize, r);
        }
        //every wave that starts there destroys whatever stands in the circle
        if(state.rules.waves && state.hasSpawns()) spawner.eachGroundSpawn((x, y) -> {
            float r = state.rules.dropZoneRadius;
            if(!mine.cores().contains(c -> c.within(x, y, r + c.hitSize() / 2f))) disc(x / tilesize, y / tilesize, r / tilesize + 1f);
        });
    }

    private static void disc(float cx, float cy, float r){
        guns++;
        for(int y = Math.max(0, Mathf.ceil(cy - r)); y <= Math.min(world.height() - 1, Mathf.floor(cy + r)); y++){
            float s = Mathf.sqrt(Math.max(0, r * r - (y - cy) * (y - cy)));
            for(int x = Math.max(0, Mathf.ceil(cx - s)); x <= Math.min(w - 1, Mathf.floor(cx + s)); x++) reach[x / 64 + y * words] |= 1L << x;
        }
    }

    /** How far around the place that it hits a shell still does harm. */
    private static float splash(Turret t){
        float m = 0;
        if(t instanceof ItemTurret i) for(var b : i.ammoTypes.values()) m = Math.max(m, Math.max(b.splashDamageRadius, b.fragBullet == null ? 0 : b.fragBullet.splashDamageRadius));
        else if(t instanceof PowerTurret p && p.shootType != null) m = p.shootType.splashDamageRadius;
        return m;
    }

    /** Whether a gun of theirs, as far as we see it, hits this tile. */
    static boolean reached(int x, int y){
        if(!on || player == null) return false;
        look();
        return guns > 0 && x >= 0 && y >= 0 && x < w && y < world.height() && (reach[x / 64 + y * words] >> x & 1) != 0;
    }

    static boolean reached(Block b, int x, int y){
        if(!on || player == null) return false;
        look();
        if(guns == 0) return false;
        for(int i = Plan.lo(b, x); i <= Plan.hi(b, x); i++) for(int j = Plan.lo(b, y); j <= Plan.hi(b, y); j++) if(reached(i, j)) return true;
        return false;
    }

    /** Whether things fell there so often lately that the next one had better wait. */
    static boolean sore(int x, int y){
        if(!on) return false;
        Falls f = falls.get(Point2.pack(x, y));
        if(f == null || f.n < often || state.tick - f.last > window) return false;
        if(!f.gun) return state.tick - f.last < rest;
        return state.tick - f.last < Math.min(longest, (long)rest << Math.min(10, f.n - often));
    }

    /** Why nothing should be put there now, null when nothing speaks against it. */
    static @Nullable String why(Block b, int x, int y){
        if(reached(b, x, y)) return "enemy turrets or a wave coming out of the ground reach " + x + "," + y;
        if(b instanceof mindustry.world.blocks.power.PowerNode && Neck.exposedRelay(b,x,y))
            return "power relay on the exposed side of the line at " + x + "," + y;
        //what holds the line is there to be shot at
        if(GunRow.line(b, x, y)) return null;
        if(Neck.exposed(x, y)) return x + "," + y + " lies outside, on the enemy's side of the turrets";
        if(raided(x, y)) return x + "," + y + " lies outside, and every wave runs it over: the line has to move out first";
        if(lost(x, y)) return "given up: a turret of theirs shoots down what stands round " + x + "," + y;
        return sore(x, y) ? "what stands at " + x + "," + y + " gets shot down again and again" : null;
    }
}
