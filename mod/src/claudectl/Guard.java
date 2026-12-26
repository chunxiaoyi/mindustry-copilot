package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.bullet.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * The last one at the door. Wherever the line stands and whatever was reckoned about it, this asks one thing only: does
 * anybody who is on the map right now get through to the core alive? Every enemy is walked ahead along the game's own path,
 * past every gun that has something to shoot; each gun fires at the one that is closest, as they do. Who is still alive at
 * the core gets guns put into his way, as many as are missing, at a place where they stand loaded before he is there. And a
 * few loaded guns always cover the core, even when nobody is coming.
 */
final class Guard extends Algo{
    static final boolean off = Boolean.getBoolean("claudectl.noguard");
    /** seconds ahead, and how long one step of them is */
    static final int horizon = 75;
    static final float step = 1f;
    /** what the reckoning promises is taken for less: shells miss, guns get shot */
    static final float trust = 0.6f;

    /** one that gets through */
    private static final class Leak{
        Unit u;
        float hp;
        /** where he will be, one entry a step, and at which of them he shoots at the core */
        FloatSeq way;
        int at;
    }

    private Ctl.Batch sent;
    private double wait = -1e9;
    private int stopped, lastLeaks;
    /** guns that this one put up: they get their shells before all others */
    private final IntSet mine = new IntSet();

    Guard(){
        super("guard", 60, "walks every enemy ahead along the game's own path and puts guns in the way of whoever would reach the core alive");
        on = false;
    }

    @Override
    public void reset(){
        sent = null;
        wait = -1e9;
        stopped = lastLeaks = 0;
        mine.clear();
        Pilot.urgent.clear();
    }

    @Override
    public String line(){
        return (lastLeaks == 0 ? "nobody gets through" : lastLeaks + " would get through") + ", " + mine.size + " guns put up";
    }

    @Override
    public void run(Board board){
        CoreBuild core = player.team().core();
        if(off || core == null || player.dead()) return;
        for(IntSet.IntSetIterator i = mine.iterator(); i.hasNext;){
            Building b = world.build(i.next());
            if(!(b instanceof ItemTurret.ItemTurretBuild t) || t.team != player.team()) continue;
            Pilot.urgent.add(t);
            Item a = shell((ItemTurret)t.block, core);
            if(a != null && !t.hasAmmo() && !Pilot.supplies.containsKey(t)) Pilot.supplies.put(t, Seq.with(a));
        }
        Pilot.urgent.removeAll(Pilot.urgent.toSeq().select(b -> !b.isValid()));
        if(sent != null){
            if(sent.done.getCount() > 0) return;
            if(sent.failed) wait = state.tick + 60 * 4;
            sent = null;
        }
        Seq<Leak> l = state.enemies == 0 ? new Seq<>() : walk(core, guns(null));
        lastLeaks = l.size;
        if(state.tick < wait) return;
        if(l.any()) meet(core, l);
        else if(state.wave >= 2 && core.items.get(Items.copper) > 150) garrison(core);
    }

    // ---- ahead in time ----

    private static Seq<Turret.TurretBuild> guns(@Nullable CoreBuild near){
        Seq<Turret.TurretBuild> l = new Seq<>();
        for(Building b : player.team().data().buildings) if(b instanceof Turret.TurretBuild t && t.hasAmmo() && t.peekAmmo() != null && (near == null || t.within(near, t.range() + near.hitSize() / 2f))) l.add(t);
        return l;
    }

    /** Where he goes, a point a second, until he can shoot at the core. */
    private static @Nullable Leak ahead(Unit u, CoreBuild core){
        float speed = Math.max(0.05f, u.speed()) * 60f * step, reach = Math.max(u.type.maxRange, tilesize * 2) * 0.9f + core.hitSize() / 2f;
        Leak k = new Leak();
        k.u = u;
        k.hp = u.health + u.shield;
        k.way = new FloatSeq();
        float x = u.x, y = u.y;
        Pathfinder.Flowfield f = u.isFlying() ? null : pathfinder.getField(u.team, u.type.flowfieldPathType < 0 ? Pathfinder.costGround : u.type.flowfieldPathType, Pathfinder.fieldCore);
        Tile t = u.tileOn();
        for(int i = 0; i < horizon; i++){
            k.way.add(x, y);
            if(core.within(x, y, reach)){
                k.at = i;
                return k;
            }
            float left = speed;
            if(f == null){
                Tmp.v1.set(core.x - x, core.y - y).limit(left);
                x += Tmp.v1.x;
                y += Tmp.v1.y;
                continue;
            }
            while(left > 0){
                Tile n = t == null ? null : pathfinder.getTargetTile(t, f);
                //stands where no way is known: he isn't coming, or the game is still thinking
                if(n == null || n == t) return null;
                left -= Mathf.dst(t.worldx(), t.worldy(), n.worldx(), n.worldy());
                t = n;
            }
            x = t.worldx();
            y = t.worldy();
        }
        return null;
    }

    /** All of them at once past all guns: who is left at the end. */
    private static Seq<Leak> walk(CoreBuild core, Seq<Turret.TurretBuild> guns){
        Seq<Leak> l = new Seq<>();
        for(Unit u : Groups.unit) if(u.team != player.team() && !u.dead && !u.spawnedByCore && u.type.canAttack && u.type.targetGround){
            Leak k = net.client() && !u.isFlying() ? null : ahead(u, core);
            if(k != null) l.add(k);
        }
        if(l.isEmpty()) return l;
        int last = 0;
        for(Leak k : l) last = Math.max(last, k.at);
        for(int i = 0; i <= last; i++) for(Turret.TurretBuild t : guns){
            Turret b = (Turret)t.block;
            BulletType a = t.peekAmmo();
            float range = t.range() + a.rangeChange, close = range * range;
            Leak pick = null;
            for(Leak k : l){
                if(k.hp <= 0 || i > k.at || (k.u.isFlying() ? !b.targetAir || !a.collidesAir : !b.targetGround || !a.collidesGround)) continue;
                float d = Mathf.dst2(t.x, t.y, k.way.get(i * 2), k.way.get(i * 2 + 1));
                if(d < close){
                    close = d;
                    pick = k;
                }
            }
            if(pick != null) pick.hp -= AmmoWorth.against(b, a, pick.u.type) * step * trust;
        }
        l.removeAll(k -> k.hp <= 0);
        return l;
    }

    // ---- in his way ----

    static @Nullable Item shell(ItemTurret t, CoreBuild core){
        if(GunRow.glass(core,t)) return Items.metaglass;
        Item best = null;
        float top = 0;
        ObjectIntMap<UnitType> foes = AmmoWorth.foes(player.team(), 2);
        for(Item i : t.ammoTypes.keys()) if(core.items.get(i) >= 20){
            float w = 0.01f + AmmoWorth.worth(t, t.ammoTypes.get(i), foes);
            if(w > top){
                top = w;
                best = i;
            }
        }
        return best;
    }

    /** seconds until so many of them stand and the first shells are in */
    private static float ready(ItemTurret t, int n, float far){
        Unit u = player.unit();
        float build = t.buildTime / 60f / Math.max(0.1f, u.type.buildSpeed * state.rules.buildSpeed(player.team()));
        return n * build + far / Math.max(0.5f, u.speed() * 60f) + 3f;
    }

    private void meet(CoreBuild core, Seq<Leak> l){
        //the ones that come first, and all that come the same way soon after
        l.sort(k -> k.at);
        Leak first = l.first();
        float need = 0;
        for(Leak k : l) if(k.at < first.at + 15 && k.u.isFlying() == first.u.isFlying()) need += k.hp;
        boolean air = first.u.isFlying();
        ItemTurret kind = null;
        Item with = null;
        int many = 0;
        float px = 0, py = 0, value = -1;
        for(Block b : content.blocks()){
            if(!(b instanceof ItemTurret t) || t.size > 2 || (air ? !t.targetAir : !t.targetGround) || Plan.available(t) != null) continue;
            Item a = shell(t, core);
            if(a == null) continue;
            BulletType with_ = t.ammoTypes.get(a);
            if(air ? !with_.collidesAir : !with_.collidesGround) continue;
            float dps = AmmoWorth.against(t, with_, first.u.type) * trust;
            if(dps <= 0) continue;
            int can = 12;
            for(ItemStack s : t.requirements) can = Math.min(can, (int)(core.items.get(s.item) / Math.max(1f, s.amount * state.rules.buildCostMultiplier)));
            if(can < 1) continue;
            //from the core outwards: the furthest place where they stand before he is in their range
            for(int i = first.at; i >= 0; i--){
                float x = first.way.get(i * 2), y = first.way.get(i * 2 + 1), far = core.dst(x, y);
                if(far < (core.block.size / 2f + 4) * tilesize) continue;
                if(far > 26 * tilesize) break;
                //the time in their range, on the way in and as long as he is busy with the core
                int in = i;
                while(in > 0 && Mathf.dst(first.way.get(in * 2 - 2), first.way.get(in * 2 - 1), x, y) < t.range) in--;
                float under = (first.at - in) * step + 6f;
                int n = Mathf.clamp(Mathf.ceil(need / (dps * under)), 1, can);
                float late = ready(t, n, player.unit().dst(x, y)) - in * step;
                float v = Math.min(1f, n * dps * under / need) * 100f - Math.max(0, late) * 6f + far / tilesize * 0.4f - n * 0.5f;
                if(v > value){
                    value = v;
                    kind = t;
                    with = a;
                    many = n;
                    px = x;
                    py = y;
                }
            }
        }
        //no time for a place on the way: right beside the core then
        if(kind == null){
            kind = (ItemTurret)Blocks.duo;
            with = shell(kind, core);
            if(with == null || !core.items.has(kind.requirements, 1)) return;
            many = 2;
            float a = core.angleTo(first.u);
            px = core.x + Angles.trnsx(a, core.hitSize() / 2f + 5 * tilesize);
            py = core.y + Angles.trnsy(a, core.hitSize() / 2f + 5 * tilesize);
        }
        //a step off the way, towards the core, so that nobody walks into them
        Tmp.v1.set(core.x - px, core.y - py).setLength(3 * tilesize);
        Seq<Tile> at = free(kind, many, World.toTile(px + Tmp.v1.x), World.toTile(py + Tmp.v1.y), core, 9);
        if(at.isEmpty()) return;
        stopped++;
        Auto.log(name, l.size + " would get through", "first a " + first.u.type.name + " from " + first.u.tileX() + "," + first.u.tileY() + " in " + Math.round(first.at * step) + " s with " + Math.round(need) + " health left: " + at.size + " " + kind.name + " with " + with.name + " at " + at.first().x + "," + at.first().y);
        put(kind, at, 60 * 5);
    }

    private void put(ItemTurret kind, Seq<Tile> at, float pause){
        for(Tile t : at) mine.add(t.pos());
        sent = new Ctl.Batch(at.toString("\n", t -> "build " + kind.name + " " + t.x + "," + t.y + " first"));
        Ctl.submit(sent);
        wait = state.tick + pause;
    }

    /** Free places for them, close together but not wall to wall. */
    private static Seq<Tile> free(ItemTurret k, int n, int gx, int gy, CoreBuild core, int reach){
        Seq<Tile> at = new Seq<>();
        for(int r = 0; r <= reach && at.size < n; r++) for(int x = gx - r; x <= gx + r; x++) for(int y = gy - r; y <= gy + r; y++){
            if(at.size >= n || Math.max(Math.abs(x - gx), Math.abs(y - gy)) != r) continue;
            Tile t = world.tile(x, y);
            if(t == null || t.build != null || Math.max(Math.abs(x - core.tile.x), Math.abs(y - core.tile.y)) < core.block.size / 2 + 2 + k.size) continue;
            if(at.contains(o -> Math.max(Math.abs(o.x - t.x), Math.abs(o.y - t.y)) < k.size) || Plan.whyNot(k, x, y, 0, null) != null) continue;
            at.add(t);
        }
        return at;
    }

    // ---- the few that are always there ----

    /** A stray of the coming waves: the toughest single one or a sixth of the whole wave, whichever is more, dead within six seconds. */
    private void garrison(CoreBuild core){
        for(boolean air : new boolean[]{false, true}){
            UnitType worst = null;
            float hp = 0, all = 0;
            for(int w = state.wave; w <= state.wave + 2; w++){
                float sum = 0;
                for(SpawnGroup g : Broods.all()) if(g.type.flying == air) sum += (g.type.health + g.getShield(w)) * g.getSpawned(w);
                all = Math.max(all, sum);
            }
            for(SpawnGroup g : Broods.all()) if(g.type.flying == air) for(int w = state.wave; w <= state.wave + 2; w++) if(g.getSpawned(w) > 0){
                float h = Math.max((g.type.health + g.getShield(w)) * 1.5f, all / 6f);
                if(h > hp){
                    hp = h;
                    worst = g.type;
                }
            }
            if(worst == null) continue;
            UnitType u = worst;
            float has = 0;
            for(Turret.TurretBuild t : guns(core)){
                BulletType a = t.peekAmmo();
                if(u.flying ? !((Turret)t.block).targetAir || !a.collidesAir : !((Turret)t.block).targetGround || !a.collidesGround) continue;
                has += AmmoWorth.against((Turret)t.block, a, u) * trust;
            }
            //still being built or empty counts as there: it only needs a moment
            ItemTurret k = (ItemTurret)Blocks.duo;
            Item a = shell(k, core);
            if(a == null || Plan.available(k) != null) return;
            float each = AmmoWorth.against(k, k.ammoTypes.get(a), u) * trust;
            for(Building b : player.team().data().buildings) if(b instanceof Turret.TurretBuild t && !t.hasAmmo() && t.within(core, t.range())) has += each;
            for(BuildPlan p : Pilot.waiting) if(p.block instanceof Turret && !p.breaking && core.within(p.drawx(), p.drawy(), 14 * tilesize)) has += each;
            int n = Mathf.clamp(Mathf.ceil((hp / 6f - has) / Math.max(0.1f, each)), 0, 3);
            if(n == 0 || !core.items.has(k.requirements, n + 1)) continue;
            //where they come in, each time the side that has the fewest
            float ang = air || state.hasSpawns() && spawner.getSpawns().isEmpty() ? core.angleTo(world.unitWidth() / 2f, world.unitHeight() / 2f) : side(core);
            Seq<Tile> at = free(k, n, World.toTile(core.x + Angles.trnsx(ang, core.hitSize() / 2f + 5 * tilesize)), World.toTile(core.y + Angles.trnsy(ang, core.hitSize() / 2f + 5 * tilesize)), core, 7);
            if(at.isEmpty()) continue;
            Auto.log(name, "home guard", at.size + " more " + k.name + " beside the core, against a " + u.name + " that slips through");
            put(k, at, 60 * 20);
            return;
        }
    }

    /** From which side the path of the first spawn reaches the core. */
    private static float side(CoreBuild core){
        for(Tile s : spawner.getSpawns()){
            Pathfinder.Flowfield f = net.client() ? null : pathfinder.getField(state.rules.waveTeam, Pathfinder.costGround, Pathfinder.fieldCore);
            Tile t = s;
            for(int i = 0; f != null && i < 6000 && t != null; i++){
                if(t.within(core, core.hitSize() / 2f + 8 * tilesize)) return core.angleTo(t);
                Tile n = pathfinder.getTargetTile(t, f);
                if(n == t) break;
                t = n;
            }
        }
        return core.angleTo(world.unitWidth() / 2f, world.unitHeight() / 2f);
    }
}
