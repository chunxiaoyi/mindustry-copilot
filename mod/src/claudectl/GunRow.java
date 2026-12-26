//守家
package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Turrets in two rows with a belt between them that feeds both. The place is chosen once, across the way of the enemy and
 * on free ground, then it fills up from the end where the belt comes in: every new turret stands in line, and none needs a
 * belt of its own.
 */
class GunRow{
    static final Seq<GunRow> all = new Seq<>();
    /** tiles of a lane at most, and how few are still worth one */
    static final int most = 15, least = 6;
    private static Object map;
    private static double refusedAt;
    /** while it plans for itself its own ground is free */
    private static boolean own;

    /** first tile of the lane, where it runs to, how wide its turrets are, how many tiles it has, and after how many it repeats */
    final int x, y, d, size, period;
    int length;
    /** what the belt brings, null as long as there is none */
    @Nullable Item item;
    private double since;
    /** the narrow way in that it holds, null for one that stands at the core */
    @Nullable Neck neck;
    /** guns on both sides of the belt, or on one of them only where there is no room for more */
    int side;
    private GunRow alternate;
    private int seaSide(){
        if(neck==null || (neck.kinds&4)==0) return 0;
        int k=(d+1)%4;
        return neck.face(tx(length/2,0),ty(length/2,0),k);
    }
    /** it looks after something that lies outside the line, and nothing else */
    boolean post;

    GunRow(int x, int y, int d, int size, int length){
        this.x = x;
        this.y = y;
        this.d = d;
        this.size = size;
        this.length = length;
        period = period(size);
    }

    private boolean covers(int across, int more){
        return across <= (side < 0 ? 0 : size) + more && across >= -(side > 0 ? 0 : size) - more;
    }

    /** its belt is being laid right now: the place where that comes in is free for it */
    private static GunRow comesIn;

    static void reset(){
        all.clear();
        Neck.reset();
        map = null;
        refusedAt = -1e9;
    }

    private static void look(){
        if(map != world.tiles) all.clear();
        map = world.tiles;
    }

    private static boolean gates(){
        return Plan.available(Blocks.underflowGate) == null;
    }

    private static int period(int size){
        return size == 1 ? gates() ? 3 : 2 : size;
    }

    private int tx(int along, int across){
        return x + Geometry.d4x(d) * along + Geometry.d4x((d + 1) % 4) * across;
    }

    private int ty(int along, int across){
        return y + Geometry.d4y(d) * along + Geometry.d4y((d + 1) % 4) * across;
    }

    /** Ground that is kept for turrets still to come. */
    static boolean holds(int x, int y){
        return holds(x, y, false);
    }

    /** Probe a shorter row on this planning thread only. The other rows, ammo
     * inlet, core ports, seal and payload exits all retain their reservations. */
    private static final ThreadLocal<GunRow> probingEnd = new ThreadLocal<>();

    static boolean cap(Block wall,int x,int y,Seq<BuildPlan> plans,boolean commit){
        if((commit ? Plan.whyNot(wall,x,y,0,plans) : Plan.survey(wall,x,y,0,plans))==null) return true;
        if(!(wall instanceof mindustry.world.blocks.defense.Wall) || map!=world.tiles) return false;
        for(GunRow row:all){
            if(row.item==null || row.size<2 || row.length<3*row.period) continue;
            int last=row.length-row.period;
            boolean touches=false;
            for(int a=last;a<row.length;a++) for(int c=-row.size;c<=row.size;c++)
                if(row.covers(c,0) && Plan.overlap(wall,x,y,Blocks.copperWall,row.tx(a,c),row.ty(a,c))) touches=true;
            if(!touches || row.many()<2 || row.guns().contains(g->!Deed.holds(g))) continue;
            // Only a disused end is negotiable. Do not order removal of wrecks
            // in the abandoned pitch outside the final wall footprint.
            boolean empty=true;
            for(int a=last;a<row.length && empty;a++) for(int c=-row.size;c<=row.size;c++) if(row.covers(c,0)){
                int tx=row.tx(a,c),ty=row.ty(a,c);
                if(!SiteClearance.space(world.tile(tx,ty)) || WallContinuity.reserved(Blocks.copperWall,tx,ty)){
                    empty=false;
                    break;
                }
            }
            if(!empty) continue;
            probingEnd.set(row);
            try{
                if((commit ? Plan.whyNot(wall,x,y,0,plans) : Plan.survey(wall,x,y,0,plans))!=null) continue;
            }finally{
                probingEnd.remove();
            }
            if(commit) row.length=last;
            return true;
        }
        return false;
    }

    private static boolean holds(int x, int y, boolean restoringWall){
        if(CoreSide.holds(x, y) || Depot.holds(x, y)) return true;
        if(carrierExit(x, y)) return true;
        if(!own && !restoringWall && Seal.holds(x, y)) return true;
        if(own || all.isEmpty() || map != world.tiles) return false;
        for(GunRow b : all){
            int ox = x - b.x, oy = y - b.y, a = ox * Geometry.d4x(b.d) + oy * Geometry.d4y(b.d), c = ox * Geometry.d4x((b.d + 1) % 4) + oy * Geometry.d4y((b.d + 1) % 4);
            //and the two tiles where its belt comes in
            if(a >= 0 && a < b.length && b.covers(c, 0) && (a < b.length-b.period || probingEnd.get()!=b)
                || c == 0 && a < 0 && a >= -2 && b.item == null && b != comesIn) return true;
        }
        return false;
    }

    /** Keep the actual payload output free, including while reserving a new belt or gun row. */
    private static boolean carrierExit(int x, int y){
        int r = Blocks.airFactory.size / 2 + 1;
        for(int d = 0; d < 4; d++){
            int cx = x - Geometry.d4x(d) * r, cy = y - Geometry.d4y(d) * r;
            Building b = world.build(cx, cy);
            if(b != null && b.block == Blocks.airFactory && b.team == player.team() && b.rotation == d && b.tile.x == cx && b.tile.y == cy) return true;
        }
        return false;
    }

    /** So close to a row that a wall there would shut out its belt or the guns still to come. */
    static boolean crowds(int x, int y){
        if(all.isEmpty() || map != world.tiles) return false;
        for(GunRow b : all){
            int ox = x - b.x, oy = y - b.y, a = ox * Geometry.d4x(b.d) + oy * Geometry.d4y(b.d), c = ox * Geometry.d4x((b.d + 1) % 4) + oy * Geometry.d4y((b.d + 1) % 4);
            if(a >= -4 && a <= b.length && b.covers(c, 1) || a < 0 && a >= -8 && Math.abs(c) <= 1) return true;
        }
        return false;
    }

    /** Rows at a narrow way in that was given up stay as they are, nobody mends them first any more. */
    private boolean held(){
        CoreBuild core = player.team().core();
        return neck == null || core != null && Neck.all(core).contains(neck);
    }

    /** What the line has lost and nobody is on the way to put back. */
    static Seq<BuildPlan> gaps(){
        look();
        Seq<BuildPlan> l = new Seq<>();
        // Placement checks can yield for several ticks. A respawn needs a fresh scan.
        Unit builder = player.unit();
        if(builder == null || player.dead()) return l;
        int id = builder.id;
        for(var p : player.team().data().plans){
            if(player.unit() != builder || builder.id != id || player.dead()) return l.clear();
            if(!line(p.block, p.x, p.y) || Shelled.reached(p.block, p.x, p.y)) continue;
            arc.func.Boolf<BuildPlan> same = q -> q.x == p.x && q.y == p.y && !q.breaking;
            if(Pilot.waiting.contains(same) || Pilot.held.contains(same) || builder.plans.indexOf(same) >= 0) continue;
            //its own ground is free for it, a wall of the first row that lies where the second one stands is not
            //A seal reserves land FOR walls. A different row or a core port still owns its entire footprint.
            boolean wall = p.block instanceof mindustry.world.blocks.defense.Wall;
            if(wall && conflicts(p.block, p.x, p.y)) continue;
            if(mine(() -> Plan.whyNot(p.block, p.x, p.y, p.rotation, l)) == null)
                l.add(new BuildPlan(p.x, p.y, p.rotation, p.block, p.config));
        }
        if(player.unit() != builder || builder.id != id || player.dead()) return l.clear();
        //Close a breach and reconnect the surviving guns before replacing expensive turrets.
        l.sort(p -> p.block instanceof mindustry.world.blocks.defense.Wall ? 0 : p.block instanceof Turret ? 2 : 1);
        funded(l, 12);
        return l;
    }

    private static boolean conflicts(Block block, int x, int y){
        for(int cx = Plan.lo(block, x); cx <= Plan.hi(block, x); cx++)
            for(int cy = Plan.lo(block, y); cy <= Plan.hi(block, y); cy++)
                if(holds(cx, cy, true)) return true;
        return false;
    }

    // Judge development by the battery already in service. A temporary
    // shortage of graphite does not make a developed base an opening again.
    static boolean established(CoreBuild core){
        if(core==null) return false;
        int heavy=0;
        for(Building b:core.team.data().buildings) if(b instanceof ItemTurret.ItemTurretBuild && b.block.size>=2){
            if(++heavy>=6 || state.wave>=10 && heavy>=2) return true;
        }
        return false;
    }

    static boolean starter(Block b){
        return b instanceof ItemTurret && b.size==1;
    }

    /** Never queue repairs behind a gun that needs graphite we no longer have. Leave deferred plans in team history. */
    static void funded(Seq<BuildPlan> plans, int limit){
        CoreBuild core = player.team().core();
        if(plans.contains(p -> starter(p.block)) && established(core)) plans.removeAll(p -> starter(p.block));
        if(core == null || state.rules.infiniteResources || plans.isEmpty()) return;
        ItemSeq used = new ItemSeq();
        float scale = state.rules.buildCostMultiplier;
        int n = 0;
        next: for(BuildPlan p : plans){
            for(ItemStack k : p.block.requirements)
                if(used.get(k.item) + Math.round(k.amount * scale) > core.items.get(k.item)) continue next;
            for(ItemStack k : p.block.requirements) used.add(k.item, Math.round(k.amount * scale));
            plans.set(n++, p);
            if(n == limit) break;
        }
        plans.truncate(n);
    }

    /** How many guns stand at the narrow way in that is held now, -1 when none is held. */
    static int ahead(){
        look();
        int n = 0;
        boolean any = false;
        for(GunRow b : all) if(b.neck != null && b.held()){
            any = true;
            n += b.guns().size;
        }
        return any ? n : -1;
    }

    /** Part of a row, or a wall right before one. */
    static boolean line(Block k, int x, int y){
        if(k instanceof mindustry.world.blocks.defense.Wall && Seal.wall(k, x, y)) return true;
        if(all.isEmpty() || map != world.tiles) return false;
        for(GunRow b : all) if(b.held()){
            int ox = x - b.x, oy = y - b.y, a = ox * Geometry.d4x(b.d) + oy * Geometry.d4y(b.d), c = ox * Geometry.d4x((b.d + 1) % 4) + oy * Geometry.d4y((b.d + 1) % 4);
            if(a >= -2 && a < b.length + 2 && b.covers(c, k instanceof mindustry.world.blocks.defense.Wall ? 5 : 0)) return true;
        }
        return false;
    }

    static @Nullable String why(Block k, int x, int y){
        if(Depot.meant(k, x, y)) return null;
        for(int cx = Plan.lo(k, x); cx <= Plan.hi(k, x); cx++) for(int cy = Plan.lo(k, y); cy <= Plan.hi(k, y); cy++) if(holds(cx, cy)){
            if(k == Blocks.additiveReconstructor && carrierExit(cx, cy) && aligned(x, y, cx, cy)) continue;
            return "that ground is kept for something else at " + cx + "," + cy;
        }
        return null;
    }

    private static boolean aligned(int x, int y, int tx, int ty){
        for(int d = 0; d < 4; d++){
            int dx = Geometry.d4x(d), dy = Geometry.d4y(d);
            if(x != tx + dx || y != ty + dy) continue;
            Building f = world.build(tx - 2 * dx, ty - 2 * dy);
            if(f != null && f.block == Blocks.airFactory && f.rotation == d && f.team == player.team() && Deed.holds(f)) return true;
        }
        return false;
    }

    /** What lies on this tile of the lane: belts take things on, routers and gates in between hand them to both sides. */
    private BuildPlan lane(int a){
        int k = a % period;
        Block b = Blocks.conveyor;
        //two gates in a row hand things on, a third would not take them any more; unlike routers they never push anything back
        if(size == 1) b = k == 0 ? Blocks.conveyor : gates() || k == 2 ? Blocks.underflowGate : Blocks.router;
        else if(k == 1) b = gates() ? Blocks.underflowGate : Blocks.router;
        return new BuildPlan(tx(a, 0), ty(a, 0), b == Blocks.conveyor ? d : 0, b);
    }

    /** Places for turrets in the order in which they get filled, with the last lane tile that each one needs. */
    private Seq<int[]> slots(){
        Seq<int[]> l = new Seq<>();
        for(int a = 0; a + period <= length; a += period){
            if(size == 1){
                for(int k = 1; k < period; k++) for(int s = -1; s <= 1; s += 2) if(side * s >= 0) l.add(new int[]{tx(a + k, s), ty(a + k, s), a + k});
                continue;
            }
            for(int s = 0; s < 2; s++){
                if(side != 0 && (s == 0) != (side > 0)) continue;
                int near = s == 0 ? 1 : -size, far = near + size - 1;
                int x0 = Math.min(Math.min(tx(a, near), tx(a, far)), Math.min(tx(a + size - 1, near), tx(a + size - 1, far)));
                int y0 = Math.min(Math.min(ty(a, near), ty(a, far)), Math.min(ty(a + size - 1, near), ty(a + size - 1, far)));
                l.add(new int[]{x0 + (size - 1) / 2, y0 + (size - 1) / 2, a + 1});
            }
        }
        return l;
    }

    Seq<Turret.TurretBuild> guns(){
        Seq<Turret.TurretBuild> l = new Seq<>();
        for(int[] s : slots()) if(world.build(s[0], s[1]) instanceof Turret.TurretBuild t && t.team == player.team()) l.addUnique(t);
        return l;
    }

    private Seq<int[]> free(Block gun){
        own = true;
        try{
            Seq<int[]> l = slots().select(s -> SiteClearance.space(world.tile(s[0], s[1])) && Plan.survey(gun, s[0], s[1], 0, null) == null);
            //at a narrow way in the first ones stand in the middle of it
            if(neck != null){
                Front f = cover && !post ? Front.of(neck) : null;
                int bank=seaSide(), k=(d+1)%4;
                boolean first=bank!=0 && many()<2;
                l.sort(s -> {
                    int across=(s[0]-x)*Geometry.d4x(k)+(s[1]-y)*Geometry.d4y(k);
                    // Do not offer a bare belt to the enemy while the front row is empty.
                    float behind=across*bank<0 && first ? 64 : 0;
                    return behind+Math.abs(s[2]-middle())-(f==null ? 0 : 60f*f.worth(s[0],s[1],gun instanceof Turret t?t.range/tilesize-1:12));
                });
            }
            return l;
        }finally{
            own = false;
        }
    }

    /** The tile of the lane that lies in the middle of the way in. */
    private int middle(){
        return Mathf.clamp((neck.px - x) * Geometry.d4x(d) + (neck.py - y) * Geometry.d4y(d), 0, length - 1);
    }

    private boolean suits(ItemTurret t){
        return t.size == size && (item == null ? !onsite || post || many() < 2 : t.ammoTypes.containsKey(item));
    }

    /** tiles between the outermost gun and the line: as many as three layers of large walls take, and one to spare */
    static final int room = 7;

    /** Where the enemy comes close to the core, one place for each way in. */
    static Seq<Tile> doors(CoreBuild core){
        Seq<Tile> from = new Seq<>(), at = new Seq<>();
        for(Tile t : spawner.getSpawns()) from.add(t);
        if(from.isEmpty()){
            CoreBuild foe = state.teams.closestEnemyCore(core.x, core.y, core.team);
            if(foe != null) from.add(foe.tile);
        }
        float near = (core.block.size / 2f + 9) * tilesize;
        for(Tile s : from){
            Tile door = null;
            try{
                var field = pathfinder.getField(s.build == null ? state.rules.waveTeam : s.build.team, Pathfinder.costGround, Pathfinder.fieldCore);
                Tile t = s;
                for(int i = 0; i < 3000 && !t.within(core, near); i++){
                    Tile n = pathfinder.getTargetTile(t, field);
                    if(n == null || n == t) break;
                    t = n;
                }
                if(t.within(core, near + 8)) door = t;
            }catch(Throwable ignored){
            }
            if(door == null){
                float a = core.angleTo(s.worldx(), s.worldy());
                door = world.tileWorld(core.x + Angles.trnsx(a, near), core.y + Angles.trnsy(a, near));
            }
            Tile f = door;
            if(f != null && !at.contains(o -> o.within(f, 8 * tilesize))) at.add(f);
        }
        if(at.isEmpty()) at.add(core.tile);
        return at;
    }

    static final boolean cover = !Boolean.getBoolean("claudectl.nocover");

    /** Where they stand before the wall, and how much each of those tiles still needs a gun that reaches it. */
    private static class Front{
        final int[] x, y;
        final float[] need;
        float all;

        Front(IntSeq l, boolean bank){
            int step = Math.max(1, l.size / 48), n = (l.size + step - 1) / step, w = world.width();
            x = new int[n];
            y = new int[n];
            need = new float[n];
            Seq<Turret.TurretBuild> guns = new Seq<>();
            for(Building b : player.team().data().buildings) if(b instanceof Turret.TurretBuild t &&
                (!bank || !(t.block instanceof ItemTurret k) || k.targetGround && t.hasAmmo())) guns.add(t);
            for(int i = 0; i < n; i++){
                x[i] = l.get(i * step) % w;
                y[i] = l.get(i * step) / w;
                float has = 0;
                for(Turret.TurretBuild t : guns) if(Mathf.dst(t.x, t.y, x[i] * tilesize, y[i] * tilesize) < t.range() - tilesize) has += t.block.size * t.block.size;
                all += need[i] = 1f / (1f + has / 3f);
            }
        }

        static @Nullable Front of(Neck n){
            IntSeq l = Seal.front(n);
            if(l.isEmpty()) return null;
            Front f = new Front(l,(n.kinds & 4) != 0);
            f.bank = (n.kinds & 1) == 0;
            if(f.bank && (!n.approach.isEmpty() || !n.water.isEmpty())) f.approach = n;
            return f;
        }

        boolean bank;
        @Nullable Neck approach;
        @Nullable ItemTurret gun;

        /** The part of it that is within reach from there, 0 to 1. */
        float worth(float gx, float gy, float range){
            float sum = 0;
            for(int i = 0; i < x.length; i++) if(Mathf.dst2(gx, gy, x[i], y[i]) < range * range) sum += need[i];
            return sum / Math.max(0.001f, all);
        }
    }

    /** What the best free place of this row reaches of it. */
    private float reaches(Front f, ItemTurret t){
        float best = 0;
        for(int[] s : free(t)) best = Math.max(best, f.worth(s[0], s[1], t.range / tilesize - 1));
        return best;
    }

    /** Behind every narrow way in, for guns against what walks. What flies doesn't care for walls, it comes straight to the core. */
    private static @Nullable GunRow ahead(ItemTurret t, CoreBuild core){
        int size = t.size;
        GunRow best = null;
        int few = 0;
        for(Neck n : Neck.all(core)){
            Tile at = world.tile(n.px, n.py);
            int there = all.count(b -> b.neck == n && b.size == size);
            if(at == null || there >= rows(n, core) || best != null && there >= few) continue;
            Front f = cover ? Front.of(n) : null;
            if(f != null) f.gun = t;
            Neck.Bearing threat=n.from(n.px,n.py,n.kinds);
            GunRow b = site(size,core,Seq.with(at),threat.dx(),threat.dy(),f,t.range/tilesize-1);
            if(b == null) continue;
            b.neck = n;
            best = b;
            few = there;
        }
        return best;
    }

    /** A new one where the longest lane fits close to a door that has the fewest. */
    private static @Nullable GunRow site(int size, CoreBuild core, Seq<Tile> doors, float outx, float outy){
        return site(size, core, doors, outx, outy, null, 0);
    }

    /** @param front what it has to reach, null when that isn't known */
    private static @Nullable GunRow site(int size, CoreBuild core, Seq<Tile> doors, float outx, float outy, @Nullable Front front, float range){
        int per = period(size), w = world.width(), h = world.height();
        IntIntMap known = new IntIntMap();
        Screen screen = front != null && front.approach != null ? new Screen(core) : null;
        GunRow best = null;
        float value = 0;
        for(Tile g : doors){
            int there = all.count(b -> b.size == size && Mathf.dst(b.tx(b.length / 2, 0), b.ty(b.length / 2, 0), g.x, g.y) < 14);
            float wx = outx == 0 && outy == 0 ? g.x - core.tile.x : outx, wy = outx == 0 && outy == 0 ? g.y - core.tile.y : outy, wl = Math.max(1f, Mathf.len(wx, wy));
            int wide = front == null ? 10 : 14;
            for(int cx = g.x - wide; cx <= g.x + wide; cx++) for(int cy = g.y - wide; cy <= g.y + wide; cy++) for(int d = 0; d < 4; d++) for(int side = 0; side < (front == null ? 1 : 3); side++){
                int dx = Geometry.d4x(d), dy = Geometry.d4y(d), px = Geometry.d4x((d + 1) % 4), py = Geometry.d4y((d + 1) % 4);
                //the tile before the lane is where the belt arrives
                if(!open(cx - dx, cy - dy, core, known, w, h)) continue;
                //Leave a straight approach where possible. Otherwise the first belt needs a side turn or a bridge.
                float access = open(cx - 2 * dx, cy - 2 * dy, core, known, w, h) ? 0f : 4f;
                int n = 0;
                float ore = 0;
                along:
                for(; n < most; n++) for(int c = side == 1 ? 0 : -size; c <= (side == 2 ? 0 : size); c++){
                    int tx = cx + dx * n + px * c, ty = cy + dy * n + py * c;
                    if(!open(tx, ty, core, known, w, h)) break along;
                    if(world.rawTile(tx, ty).drop() != null && world.rawTile(tx, ty).overlay().itemDrop != null) ore++;
                }
                n = n / per * per;
                if(n < Math.max(least, per * 2)) continue;
                float mx = cx + dx * n / 2f, my = cy + dy * n / 2f;
                //the wall and everything behind it stay on our side of the narrow place
                if((outx != 0 || outy != 0) && (front == null || !front.bank)
                    && ((mx - g.x - outx) * outx + (my - g.y - outy) * outy) / Mathf.len(outx, outy) > -(size + 3)) continue;
                //three layers of large walls fit in between, the whole length of it: a row that runs up to the line keeps the wall thin there
                float tight = access;
                if(Seal.squares && (outx != 0 || outy != 0)){
                    float gap = Seal.off(cx, cy, cx + dx * (n - 1), cy + dy * (n - 1)) - size;
                    if(gap < 3) continue;
                    tight += Math.max(0, room - gap) * 2.5f;
                }
                if(front != null){
                    float sees = 0;
                    for(int k = 0; k < 5; k++) sees += front.worth(cx + dx * (n - 1) * k / 4f, cy + dy * (n - 1) * k / 4f, range);
                    if(sees <= 0.2f) continue;
                    //what counts is who stands before the wall within reach of it; a long one has room for more guns
                    float u = 12f * sees + (side == 0 ? 0.4f : 0.2f) * n - (side == 0 ? 0f : 3f) - tight * 0.6f - 0.25f * ore - 0.03f * Mathf.dst(cx, cy, core.tile.x, core.tile.y) - 4f * there + 20f;
                    if(u <= value) continue;
                    GunRow row = new GunRow(cx, cy, d, size, n);
                    row.side = side == 0 ? 0 : side == 1 ? 1 : -1;
                    if(screen != null){
                        // Keep the inlet inland. A one-sided battery must stand BETWEEN
                        // its supply lane and the enemy, never on the far side of the lane.
                        // Match the exact centre and the route used when the
                        // wall is actually ordered, including bends in a bank.
                        int ax=row.tx(n/2,0), ay=row.ty(n/2,0);
                        Neck.Bearing bearing=front.approach.from(ax,ay,front.approach.kinds);
                        float ex = bearing.dx(), ey = bearing.dy();
                        float facing = ex*px+ey*py, endOn = ex*dx+ey*dy;
                        if(row.side*facing < 0 || facing==0) continue;
                        if(!broadside(facing,endOn)) u-=10f;
                        if(endOn < 0) u -= 4f * -endOn / Math.max(1,Mathf.len(ex,ey));
                        int breaks = screen.solve(row, front.approach, null);
                        // Prefer continuous screens. Leave at most one gap
                        // in a long frontage if no better site exists.
                        if(breaks > 0){
                            if(breaks>1 || n<6) continue;
                            u-=16f;
                        }
                        if(screen.thin(row,facing >= 0 ? 1 : -1)) u -= 4f;
                        // A bend can put navigable water behind a one-sided
                        // row as well. Prefer a bank with room for its belt screen.
                        if(row.side!=0 && (front.approach.kinds&Mobility.ship.bit)!=0){
                            for(int a=0;a<n;a+=2) if(row.openWater(a,false) &&
                                (screen.cell(row.tx(a,-row.side),row.ty(a,-row.side))==0 ||
                                 screen.cell(row.tx(a,-2*row.side),row.ty(a,-2*row.side))==0)) u-=4f;
                        }
                        // A route approaching from inland should reach the
                        // inlet without having to go around the entire row.
                        float skew=(cx-core.tile.x)*dx+(cy-core.tile.y)*dy;
                        if(skew<0) u-=Math.min(9f,-skew*0.3f);
                    }
                    if(u > value && (screen == null || front.gun == null || row.buildable(front.gun))){
                        if(best!=null && screen!=null)
                            row.alternate=Mathf.dst2(best.x,best.y,row.x,row.y)>=9?best:best.alternate;
                        value = u;
                        best = row;
                    }
                    continue;
                }
                float v = n - tight - 0.6f * Mathf.dst(mx, my, g.x, g.y) - 4f * Math.abs(dx * wx + dy * wy) / wl - 0.25f * ore - 0.1f * Mathf.dst(cx, cy, core.tile.x, core.tile.y) - 12f * there + 20f;
                if(v > value){
                    value = v;
                    best = new GunRow(cx, cy, d, size, n);
                }
            }
        }
        return best;
    }

    static boolean broadside(float normal,float along){
        return normal!=0 && Math.abs(normal)>=Math.abs(along);
    }

    boolean buildable(ItemTurret gun){
        if(gun.size != size || Plan.survey(Blocks.conveyor,tx(-1,0),ty(-1,0),d,null) != null) return false;
        for(int a = 0; a < length; a++){
            BuildPlan p = lane(a);
            if(Plan.survey(p.block,p.x,p.y,p.rotation,null) != null) return false;
        }
        for(int[] slot : slots()) if(Plan.survey(gun,slot[0],slot[1],0,null) != null) return false;
        return true;
    }

    private static boolean open(int x, int y, CoreBuild core, IntIntMap known, int w, int h){
        if(x < 1 || y < 1 || x >= w - 1 || y >= h - 1) return false;
        int k = x + y * w, v = known.get(k, -1);
        if(v < 0){
            Tile t = world.rawTile(x, y);
            v = SiteClearance.space(t) && Math.max(Math.abs(x - core.tile.x), Math.abs(y - core.tile.y)) > core.block.size / 2 + 3 && Plan.survey(Blocks.conveyor, x, y, 0, null) == null ? 1 : 0;
            known.put(k, v);
        }
        return v == 1;
    }

    /** the way in that needs guns most, whoever counts them says so */
    static @Nullable Neck aim;

    /** Short-range shrapnel only earns a bonus if the bank overlooks most of the actual approach. */
    static float bankCoverage(Neck n, ItemTurret gun){
        if(n == null || (n.kinds & 1) != 0 || n.approach.isEmpty()) return -1;
        int in = 0;
        float reach = gun.range / tilesize - 1;
        for(int j = 0; j < n.approach.size; j++){
            int at = n.approach.get(j);
            if(Mathf.dst2(n.px, n.py, at % world.width(), at / world.width()) <= reach * reach) in++;
        }
        return in / (float)n.approach.size;
    }

    /** The one that has room for this turret, a new one when there is none. */
    static @Nullable GunRow room(ItemTurret t, CoreBuild core, boolean air){
        look();
        boolean out = !air && Neck.all(core).any();
        //guns against what flies stand on its way, and that way can be reckoned
        Tile sky = air && Skies.on ? Skies.best(core.team, t.range, player.team().data().buildings.select(o -> o instanceof ItemTurret.ItemTurretBuild k && ((ItemTurret)k.block).targetAir), core) : null;
        Neck to = out && aim != null && Neck.all(core).contains(aim) ? aim : null;
        GunRow b = to == null ? null : all.find(o -> o.suits(t) && o.neck == to && o.free(t).any());
        Front front = cover && to != null ? Front.of(to) : null;
        if(front != null) front.gun = t;
        float reach = 0;
        if(front != null){
            b = null;
            for(GunRow o : all) if(o.suits(t) && o.neck == to){
                float r = o.reaches(front, t);
                if(r <= reach) continue;
                reach = r;
                b = o;
            }
        }
        if((b == null || front != null && reach < 0.3f) && to != null && all.count(o -> o.neck == to && o.size == t.size) < rows(to, core)){
            Tile at = world.tile(to.px, to.py);
            GunRow was = b;
            Neck.Bearing threat=to.from(to.px,to.py,to.kinds);
            b = at == null ? null : site(t.size, core, Seq.with(at), threat.dx(), threat.dy(), front, t.range / tilesize - 1);
            if(b != null && was != null){
                b.neck = to;
                if(b.reaches(front, t) < reach * 1.4f) return was;
            }else if(b == null && was != null) return was;
            if(b != null){
                b.neck = to;
                all.add(b);
            }
        }
        if(b != null) return b;
        b = all.find(o -> !o.post && o.suits(t) && (o.neck != null) == out && o.held() && o.free(t).any() && (sky == null || Mathf.dst(o.tx(o.length / 2, 0), o.ty(o.length / 2, 0), sky.x, sky.y) * tilesize < t.range));
        if(b == null){
            b = out ? ahead(t, core) : sky != null ? site(t.size, core, Seq.with(sky), 0, 0) : null;
            if(b == null && !out) b = site(t.size, core, doors(core), 0, 0);
            if(b != null) all.add(b);
        }
        //no room there any more: then as it was without
        if(b == null && out) b = all.find(o -> !o.post && o.suits(t) && o.held() && o.free(t).any());
        return b;
    }

    static final boolean plenty = !Boolean.getBoolean("claudectl.noplenty");

    /** How many rows of one size a way in may have: more where they get in, and when the store is so full that nothing is taken from anybody. */
    private static int rows(Neck n, CoreBuild core){
        int k = n.extra > 1.15f || n.step > 1.15f ? 5 : 3;
        if(plenty && core.items.get(Items.copper) > Math.min(5000, core.storageCapacity * 0.6f)) k += 3;
        return k;
    }

    /** Guns that stand with something outside the line, between it and the way the enemy takes. */
    static @Nullable GunRow post(ItemTurret t, int x, int y, CoreBuild core){
        look();
        GunRow b = all.find(o -> o.post && o.suits(t) && o.by(x, y) && o.free(t).any());
        Tile at = world.tile(x, y), foe = Seal.passes(x, y);
        if(b != null || at == null) return b;
        float ox = foe == null ? x - core.tile.x : foe.x - x, oy = foe == null ? y - core.tile.y : foe.y - y, l = Math.max(1f, Mathf.len(ox, oy));
        b = site(t.size, core, Seq.with(at), ox / l * 12f, oy / l * 12f);
        if(b == null) return null;
        b.post = true;
        all.add(b);
        return b;
    }

    /** A short section at a bend when the full battery won't fit. A real source,
     * both ports and the protected lane must be accepted as one construction order. */
    static boolean pair(ItemTurret t,Tile near,int dir,CoreBuild core,Tile threat){
        if(dir<0 || t.size<2 || !Plan.pays(t,2)) return false;
        int tries=0;
        for(int r=0;r<=4;r++) for(int dx=-r;dx<=r;dx++) for(int dy=-r;dy<=r;dy++){
            if(Math.max(Math.abs(dx),Math.abs(dy))!=r) continue;
            int x=near.x+dx, y=near.y+dy;
            if(core.within(x*tilesize,y*tilesize,(core.block.size/2f+t.size+3)*tilesize)) continue;
            for(int sign:new int[]{1,-1}){
                int d=(dir+(sign>0?3:1))%4;
                GunRow row=new GunRow(x,y,d,t.size,t.size);
                boolean ok=true;
                for(int a=-1;a<t.size && ok;a++) for(int b=a<0?0:-t.size;b<=(a<0?0:t.size);b++){
                    Tile tile=world.tile(row.tx(a,b),row.ty(a,b));
                    if(!SiteClearance.space(tile) || tile.drop()!=null && !tile.drop().lowPriority ||
                        tile.floor().attributes.get(mindustry.world.meta.Attribute.heat)>0 ||
                        tile.within(core,(core.block.size/2f+2.5f)*tilesize)){ok=false;break;}
                }
                if(!ok || !row.buildable(t)) continue;
                int[] gun=row.slots().get(sign>0?0:1);
                if(threat!=null && Mathf.dst(gun[0],gun[1],threat.x,threat.y)>t.range/tilesize-1) continue;
                Seq<BuildPlan> walls=new Seq<>();
                if(new Screen(core).solve(row,sign,walls)!=0) continue;
                thicken(walls,0,dir,core);
                // A distant pair cannot draw from the core. Test a short
                // local mine with the wall, both guns and the inlet reserved.
                boolean local=!core.within(near,40*tilesize) || !Plan.pays(Blocks.unloader,2);
                Seq<BuildPlan> batch;
                if(local){
                    for(int[] slot:row.slots()) walls.add(new BuildPlan(slot[0],slot[1],0,t));
                    try{
                        // A two-gun pair needs both lane cells, including the
                        // distributing gate after the inlet conveyor.
                        batch=row.dug(new Seq<>(),null,each*2,walls,1);
                    }catch(CmdError noOre){
                        if(++tries>=4) return false;
                        continue;
                    }
                    if(batch.size>walls.size+40){
                        if(++tries>=4) return false;
                        continue;
                    }
                }else batch=row.grow(t,2);
                if(row.item!=null && batch.count(p->p.block==t)==2){
                    if(!local) batch.addAll(walls);
                    if(row.serves(core,batch,row.slots()) && Pilot.queueEmpty()){
                        if(Auto.board.clearance.defer(batch)) return false;
                        if(Plan.order(batch,false,"cmd","pair")==null){
                            row.post=true;
                            all.add(row);
                            Auto.log("solo","bank pair","served "+t.name+" at "+x+","+y);
                            return true;
                        }
                    }
                }
                if(++tries>=2) return false;
            }
        }
        return false;
    }

    private boolean by(int x, int y){
        return Mathf.dst(tx(length / 2, 0), ty(length / 2, 0), x, y) < 24;
    }

    /** What guns stand at such a place, in the smallest ones. */
    static int posted(int x, int y){
        look();
        int n = 0;
        for(GunRow b : all) if(b.post && b.by(x, y)) n += b.guns().size * (b.size == 1 ? 1 : 3);
        return n;
    }

    /** Walls in front of a post, on the side they would come from, as far as its guns go. */
    private Seq<BuildPlan> shield(CoreBuild core){
        Seq<BuildPlan> l = new Seq<>();
        int mx = tx(length / 2, 0), my = ty(length / 2, 0), px = Geometry.d4x((d + 1) % 4), py = Geometry.d4y((d + 1) % 4);
        Tile foe = Seal.passes(mx, my);
        float ox = foe == null ? mx - core.tile.x : foe.x - mx, oy = foe == null ? my - core.tile.y : foe.y - my;
        int side = ox * px + oy * py >= 0 ? 1 : -1, far = -1;
        for(int[] s : slots()) if(world.build(s[0], s[1]) instanceof Turret.TurretBuild g && g.team==player.team()) far = Math.max(far, s[2] + size - 1);
        Block k = wallOf(core);
        for(int a = 0; a <= Math.min(far, length - 1); a++){
            int x = tx(a, side * (size + 1)), y = ty(a, side * (size + 1));
            Tile t = world.tile(x, y);
            if(SiteClearance.space(t) && t.drop() == null && Plan.survey(k, x, y, 0, null) == null) l.add(new BuildPlan(x, y, 0, k));
        }
        return l;
    }

    /** A row that has guns but gaps in front of them. */
    static @Nullable GunRow bare(){
        look();
        return all.find(b -> (b.neck != null || b.post) && b.held() && b.guns().size >= 2 && b.wall().any());
    }

    /** What is missing of the wall in the place that it holds, from where they come outwards. The way itself stays open until the others are shut. */
    Seq<BuildPlan> wall(){
        Seq<BuildPlan> l = new Seq<>();
        CoreBuild core = player.team().core();
        if(post && core != null) return shield(core);
        if(neck == null || core == null) return l;
        if(hasScreen()) return screen(core,new Seq<>());
        l.addAll(Seal.missing(core, true));
        l.removeAll(p -> Mathf.dst(p.x, p.y, neck.x, neck.y) > 40);
        l.sort(p -> Mathf.dst2(p.x, p.y, neck.x, neck.y));
        if(neck.ajar || Seal.missing(core, false).any() || Seal.thickOn && Seal.layers(core, false, 1 + Seal.spareRows, false).any()) l.removeAll(p -> Mathf.dst(p.x, p.y, neck.x, neck.y) < 1.5f);
        return l;
    }

    /** A narrow strip of three legal depths along a battery. Each column has one cell per
     * depth plus an emergency gap. A turn must include the elbow, not just touch diagonally.
     * Solve the same strip before committing the site and again when ordering actual walls. */
    static final class Screen{
        private final IntIntMap tiles = new IntIntMap();
        private final Block wall;
        private final Seq<BuildPlan> reserved;
        private final int[] cost = new int[4 * most], prev = new int[4 * most], masks = new int[most];
        static final int gap = 3, broken = 128, missing = 256;
        Screen(CoreBuild core){
            this(wallOf(core),null);
        }

        Screen(Block wall, @Nullable Seq<BuildPlan> reserved){
            this.wall = wall;
            this.reserved = reserved;
        }

        private int cell(int x, int y){
            Tile t = world.tile(x,y);
            if(t == null) return 0;
            int key = t.pos(), known = tiles.get(key,-1);
            if(known >= 0) return known;
            // 0 blocked, 1 reusable, 2 new, 3 ordinary sand. Avoid covering deposits or a thermal vent.
            int v = 0;
            if(reserved != null && reserved.contains(p -> p.block instanceof mindustry.world.blocks.defense.Wall &&
                Plan.overlap(Blocks.copperWall,x,y,p.block,p.x,p.y))){
                v = 1;
            }else if(!SiteClearance.space(t)){
                if(t.team() == player.team() && t.block() instanceof mindustry.world.blocks.defense.Wall) v = 1;
            }else if(!t.floor().isDeep() && (t.drop() == null || t.drop() == Items.sand && t.floor() == Blocks.sand)
                && t.floor().attributes.get(mindustry.world.meta.Attribute.heat) <= 0
                && Plan.survey(wall,x,y,0,reserved) == null) v = t.drop() == null ? 2 : 3;
            tiles.put(key,v);
            return v;
        }

        boolean thin(GunRow row, int sign){
            int edge = sign*(row.size+1);
            for(int a=0;a<row.length;a++) if(cell(row.tx(a,edge),row.ty(a,edge))==0 ||
                cell(row.tx(a,edge+sign),row.ty(a,edge+sign))==0) return true;
            return false;
        }

        /** Number of exposed or disconnected columns. Optional output contains only missing pieces. */
        int solve(GunRow row, Neck neck, @Nullable Seq<BuildPlan> out){
            int mid=row.length/2;
            int sign=neck.face(row.tx(mid,0),row.ty(mid,0),(row.d+1)%4);
            return solve(row,sign,out);
        }

        /** Project the exact footprint of an isolated gun onto the same strip as a battery.
         * Only the front edge is used. The imaginary supply lane is never built. */
        int single(Block gun, int x, int y, int dir, @Nullable Seq<BuildPlan> out){
            int d = (dir+3)%4;
            int x0 = dir == 2 || d == 2 ? Plan.hi(gun,x) : Plan.lo(gun,x);
            int y0 = dir == 3 || d == 3 ? Plan.hi(gun,y) : Plan.lo(gun,y);
            GunRow row = new GunRow(x0-Geometry.d4x(dir),y0-Geometry.d4y(dir),d,gun.size,gun.size);
            row.side = 1;
            return solve(row,1,out);
        }

        private int solve(GunRow row, int sign, @Nullable Seq<BuildPlan> out){
            int edge = (sign * row.side < 0 ? 0 : row.size) + 1;
            int end = -1;
            for(int a = 0; a < row.length; a++){
                masks[a] = 0;
                end = a*4 + gap;
                for(int r = 0; r <= gap; r++){
                    int i = a*4 + r;
                    cost[i] = 1_000_000;
                    int off = sign * (edge+r);
                    int tile = r == gap ? -1 : cell(row.tx(a,off),row.ty(a,off));
                    if(tile == 0) continue;
                    if(r != gap) masks[a] |= 1<<r;
                    int add = r == gap ? missing : tile-1;
                    if(a == 0){
                        cost[i] = add;
                        continue;
                    }
                    for(int s = 0; s <= gap; s++){
                        int score = cost[i-r-4+s] + add;
                        if(s != gap && r != gap && s != r){
                            int lo = Math.min(s,r), hi = Math.max(s,r);
                            int mask = (2<<hi) - (1<<lo);
                            boolean elbow = (masks[a-1]&mask) == mask || (masks[a]&mask) == mask;
                            score += elbow ? (hi-lo)*2 : broken;
                        }
                        if(score < cost[i]){
                            cost[i] = score;
                            prev[i] = s;
                        }
                    }
                }
                for(int i = a*4+2; i >= a*4; i--) if(cost[i] < cost[end]) end = i;
            }
            int units = cost[end]/broken;
            if(out == null) return units;
            int r = end%4;
            for(int a = row.length-1; a >= 0; a--){
                int s = prev[a*4+r];
                if(r != gap){
                    emit(row,a,sign*(edge+r),out);
                    if(a > 0 && s != gap && s != r){
                        int lo = Math.min(s,r), hi = Math.max(s,r), mask = (2<<hi) - (1<<lo);
                        int bend = (masks[a]&mask) == mask ? a : a-1;
                        if((masks[bend]&mask) == mask) for(int k = lo; k <= hi; k++) emit(row,bend,sign*(edge+k),out);
                    }
                }
                r = s;
            }
            out.reverse();
            return units;
        }

        private void emit(GunRow row, int a, int c, Seq<BuildPlan> plans){
            int x = row.tx(a,c), y = row.ty(a,c);
            if(cell(x,y) > 1 && !plans.contains(p -> p.x == x && p.y == y)) plans.add(new BuildPlan(x,y,0,wall));
        }
    }

    private boolean hasScreen(){
        return neck!=null && (neck.kinds&1)==0 && (!neck.approach.isEmpty() || !neck.water.isEmpty());
    }

    /** A second firing direction may be absent from today's shortest path.
     * Check the unoccupied side of the lane and its far end independently.
     * Neither an isolated pond nor a channel behind an existing screen counts. */
    private boolean openWater(int a,boolean end){
        for(int r=1;r<=9;r++){
            int x=tx(end?a+r:a,end?0:-side*r),y=ty(end?a+r:a,end?0:-side*r);
            Tile t=world.tile(x,y);
            if(t==null || t.solid() && t.build==null) return false;
            if(t.team()==player.team() && (t.block() instanceof mindustry.world.blocks.defense.Wall ||
                t.block() instanceof Turret)) return false;
            if(t.floor().isDeep() && SeaLanes.connected(x,y)) return true;
        }
        return false;
    }

    /** Same 2x2 layout for the first order and later repairs. No overlap
     * with the entrance, weapon pitches or the last reserved lane tile. */
    @Nullable BuildPlan feedWall(Block large,Seq<BuildPlan> plans){
        if(side==0 || size<2 || length<2 || large.size!=2) return null;
        for(int pair=0;pair<=(length+1)/2;pair++){
            int a=Math.min(length,2*pair);
            boolean end=a==length;
            if(end ? !openWater(length-1,true) : !openWater(a,false) && (a+1>=length || !openWater(a+1,false))) continue;
            int x=Math.min(tx(a,end?0:-side),tx(a+1,end?-side:-2*side));
            int y=Math.min(ty(a,end?0:-side),ty(a+1,end?-side:-2*side));
            if(WallContinuity.clear(large,x,y) && Plan.survey(large,x,y,0,plans)==null)
                return new BuildPlan(x,y,0,large);
        }
        return null;
    }

    // The same footprint must constrain the thin screen, large walls, bends and
    // end caps. A 2x2 may overhang its original wall tile on *either* side.
    private Seq<BuildPlan> screen(CoreBuild core,Seq<BuildPlan> reserved){
        Seq<BuildPlan> plans = new Seq<>(reserved), front = new Seq<>();
        Screen scan = new Screen(wallOf(core),reserved);
        scan.solve(this,neck,front);
        plans.addAll(front);
        int dir = (d+1)%4, m = length/2;
        int sign = neck.face(tx(m,0),ty(m,0),dir);
        thicken(plans,reserved.size,sign>0 ? dir : (dir+2)%4,core);
        // Reinforce only a functioning, closed frontage. One layer is a full 2x2 wall.
        if(seaSide()!=0 && item!=null && many()>=2 && Plan.pays(scan.wall,80)){
            int layers=many()>=4 && Plan.pays(scan.wall,160)?3:2;
            reinforce(core,plans,sign,layers);
        }
        // Protect both ends, leaving the two inlet tiles and the entire central lane free.
        for(int a : new int[]{-1,length}){
            int start = plans.size;
            for(int c=1;c<=size+1;c++){
                int x=tx(a,c*sign), y=ty(a,c*sign);
                if(scan.cell(x,y)>1 && Plan.survey(scan.wall,x,y,0,plans)==null)
                    plans.add(new BuildPlan(x,y,0,scan.wall));
            }
            thicken(plans,start,a<0 ? (d+2)%4 : d,core);
        }
        if(side!=0 && (neck.kinds&Mobility.ship.bit)!=0){
            Block large=WallContinuity.largeWall(core);
            while(Plan.pays(large,plans.size-reserved.size+1)){
                BuildPlan next=feedWall(large,plans);
                if(next==null) break;
                plans.add(next);
            }
        }
        if(reserved.any()) plans.removeRange(0,reserved.size-1);
        return plans;
    }

    void reinforce(CoreBuild c,Seq<BuildPlan> plans,int sign,int layers){
        Block small=wallOf(c);
        Block big=small==Blocks.thoriumWall?Blocks.thoriumWallLarge:
            small==Blocks.titaniumWall?Blocks.titaniumWallLarge:Blocks.copperWallLarge;
        if(Plan.available(big)!=null) return;
        for(int depth=2;depth<2*layers;depth+=2){
            next: for(int a=0;a+1<length;a+=2){
                // Only the columns behind this pair can shift its base layer.
                int first=(size+1+depth)*sign;
                for(int u=a;u<=a+1;u++){
                    Building b=world.build(tx(u,(size+1)*sign),ty(u,(size+1)*sign));
                    if(b!=null && b.team==c.team && b.block.hasLiquids){ first+=sign; break; }
                }
                for(int u=a;u<=a+1;u++) for(int v=0;v<2;v++){
                    int x=tx(u,first-v*sign-sign),y=ty(u,first-v*sign-sign);
                    Building prior=world.build(x,y);
                    // Wait until the supporting layer has actually been built.
                    if(prior==null || prior.team!=c.team || !(prior.block instanceof mindustry.world.blocks.defense.Wall)) continue next;
                    Tile t=world.tile(tx(u,first+v*sign),ty(u,first+v*sign));
                    if(!SiteClearance.space(t) || t.floor().isDeep() || t.drop()!=null && !t.drop().lowPriority ||
                        t.floor().attributes.get(mindustry.world.meta.Attribute.heat)>0) continue next;
                }
                int x=Math.min(tx(a,first),tx(a+1,first+sign)), y=Math.min(ty(a,first),ty(a+1,first+sign));
                if(Plan.survey(big,x,y,0,plans)==null) plans.add(new BuildPlan(x,y,0,big));
            }
        }
    }

    // A local pump touching the barrel needs neither a router nor a clear
    // six-tile run. Try each bank independently, including later additions.
    private void cool(CoreBuild core,Seq<int[]> at,int sign,Seq<BuildPlan> planned){
        if(size<2 || sign*side<0) return;
        int k=(d+1)%4, c=(size+1)*sign, want=0, before=planned.size;
        for(int[] s:at){
            if(((s[0]-x)*Geometry.d4x(k)+(s[1]-y)*Geometry.d4y(k))*sign<=0) continue;
            want++;
            for(int i=0;i<size;i++){
                int a=s[2]-1+(size/2+i)%size;
                int px=tx(a,c), py=ty(a,c);
                if(!coolantCell(px,py,Blocks.mechanicalPump,0,planned)) continue;
                planned.add(new BuildPlan(px,py,0,Blocks.mechanicalPump));
                if(sign!=seaSide() || new Screen(wallOf(core),planned).solve(this,sign,null)==0) break;
                planned.pop();
            }
        }
        if(planned.size-before==want) return;
        // One inlet can also feed a dry bank. Keep a viable partial solution
        // if the longer route would open a hole or hit the previous row.
        Seq<BuildPlan> strip=water(sign);
        if(strip==null) return;
        Seq<BuildPlan> trial=new Seq<>(planned);
        trial.truncate(before);
        trial.addAll(strip);
        if(sign==seaSide() && new Screen(wallOf(core),trial).solve(this,sign,null)!=0) return;
        planned.truncate(before);
        planned.addAll(strip);
    }

    private static boolean coolantCell(int x,int y,Block b,int dir,Seq<BuildPlan> planned){
        Tile t=world.tile(x,y);
        if(!SiteClearance.space(t) || b==Blocks.mechanicalPump && t.floor().liquidDrop!=Liquids.water ||
            t.drop()!=null && !t.drop().lowPriority || t.floor().attributes.get(mindustry.world.meta.Attribute.heat)>0 ||
            Plan.survey(b,x,y,dir,planned)!=null) return false;
        for(int r=0;r<4;r++){
            Building o=SiteClearance.standing(world.build(x+Geometry.d4x(r),y+Geometry.d4y(r)));
            if(o!=null && o.block.hasLiquids && (!(o instanceof Turret.TurretBuild) || o.team!=player.team() ||
                o.liquids!=null && o.liquids.currentAmount()>0 && o.liquids.current()!=Liquids.water)) return false;
        }
        return true;
    }

    /** A short line from an independent water pump. No tapping existing liquid networks. */
    Seq<BuildPlan> water(int sign){
        if(sign==0 || size<2 || sign*side<0) return null;
        int c=(size+1)*sign;
        for(int step:new int[]{1,-1}){
            int inlet=step==1?-1:length;
            Tile t=world.tile(tx(inlet,c),ty(inlet,c));
            if(t==null || !coolantCell(t.x,t.y,Blocks.mechanicalPump,0,null)) continue;
            var l=Seq.with(new BuildPlan(t.x,t.y,0,Blocks.mechanicalPump));
            for(int a=inlet+step;a>=0 && a<length;a+=step){
                int x=tx(a,c),y=ty(a,c),dir=step==1?d:(d+2)%4;
                Block b=a%size==(step==1?size-1:0)?Blocks.liquidRouter:Blocks.conduit;
                if(!coolantCell(x,y,b,dir,l)) break;
                l.add(new BuildPlan(x,y,dir,b));
            }
            if(l.size==length+1) return l;
        }
        return null;
    }

    /** Tile a screen with 2x2 walls first. Try all four alignments even for a lone
     * end or corner. Keep a 1x1 only for an early shortage or a physically tight gap. */
    static void thicken(Seq<BuildPlan> plans, int start, int dir, CoreBuild core){
        if(start>=plans.size || dir<0) return;
        Block k=plans.get(start).block;
        Block big=k==Blocks.thoriumWall ? Blocks.thoriumWallLarge : k==Blocks.titaniumWall ?
            Blocks.titaniumWallLarge : k==Blocks.copperWall ? Blocks.copperWallLarge : null;
        if(big==null || Plan.available(big)!=null) return;
        if(state.wave<=3 && !Plan.pays(big,4)) return;
        int dx=Geometry.d4x(dir),dy=Geometry.d4y(dir);
        for(int i=start;i<plans.size;i++){
            BuildPlan a=plans.get(i);
            if(a.block!=k) continue;
            int best=0;
            BuildPlan chosen=null;
            for(int x=a.x-1;x<=a.x;x++) for(int y=a.y-1;y<=a.y;y++){
                boolean free=true;
                for(int u=x;u<=x+1;u++) for(int v=y;v<=y+1;v++){
                    Tile t=world.tile(u,v);
                    if(!SiteClearance.space(t) || t.floor().isDeep() || t.drop()!=null && !t.drop().lowPriority ||
                        t.floor().attributes.get(mindustry.world.meta.Attribute.heat)>0) free=false;
                }
                if(!free) continue;
                Seq<BuildPlan> rest=new Seq<>();
                for(int j=0;j<plans.size;j++){
                    BuildPlan p=plans.get(j);
                    if(j<start || p.block!=k || !Plan.overlap(big,x,y,k,p.x,p.y)) rest.add(p);
                }
                int score=(plans.size-rest.size)*4+(2*(x-a.x)+1)*dx+(2*(y-a.y)+1)*dy;
                if(score<=best || Plan.survey(big,x,y,0,rest)!=null) continue;
                best=score;
                chosen=new BuildPlan(x,y,0,big);
            }
            if(chosen==null) continue;
            plans.set(i,chosen);
            for(int j=plans.size-1;j>i;j--){
                BuildPlan p=plans.get(j);
                if(p.block==k && Plan.overlap(big,chosen.x,chosen.y,k,p.x,p.y)) plans.remove(j);
            }
        }
    }

    /** Asks as whoever this ground is kept for. */
    static <T> T mine(arc.func.Prov<T> ask){
        boolean was = own;
        own = true;
        try{
            return ask.get();
        }finally{
            own = was;
        }
    }

    static Block wallOf(CoreBuild core){
        for(Block o : new Block[]{Blocks.thoriumWall, Blocks.titaniumWall}) if(Plan.available(o) == null && core.items.get(o.requirements[0].item) > 1200) return o;
        return Blocks.copperWall;
    }

    /** So many more turrets, with the piece of lane that they need when things run on it already. */
    Seq<BuildPlan> grow(ItemTurret t, int n){
        return grow(t,n,1,true);
    }

    private Seq<BuildPlan> grow(ItemTurret t,int n,int retries,boolean allowWater){
        Seq<BuildPlan> l = new Seq<>();
        Seq<int[]> at = free(t);
        CoreBuild core = player.team().core();
        boolean fixed = onsite && established(core);
        if(fixed && item==null && guns().any()) return l;
        if(onsite && item == null && !post) n = Math.min(n, Math.max(0, 2 - many()));
        at.truncate(n);
        int far = -1;
        for(int[] s : at) far = Math.max(far, s[2]);
        if(item != null) lay(far, l);
        int front=seaSide();
        int before=l.size;
        if(allowWater && !post && front!=0 && hasScreen() && core!=null && at.any() && t.coolant!=null &&
            core.items.get(Items.metaglass)>=300 && core.items.get(Items.copper)>800){
            cool(core,at,front,l);
            cool(core,at,-front,l);
        }
        boolean cooled=l.size>before;
        //two or three walls and the gun behind them, then the next such piece: each of them holds by itself
        Seq<BuildPlan> wall;
        if(!post && core!=null && hasScreen()){
            Seq<BuildPlan> reserved=new Seq<>(l);
            for(int[] s:slots()) reserved.add(new BuildPlan(s[0],s[1],0,t));
            for(int a=-2;a<length;a++) reserved.add(lane(a));
            wall=screen(core,reserved);
        }else wall=wall();
        // Build the short stretch in front of the guns we can buy right now.
        if(neck != null && (neck.kinds & 1) == 0 && at.any()) wall.sort(p -> {
            int nearest = Integer.MAX_VALUE;
            for(int[] s : at) nearest = Math.min(nearest, Math.abs(p.x-s[0]) + Math.abs(p.y-s[1]));
            return nearest;
        });
        wall.reverse();
        for(int[] s : at){
            int count = neck != null && (neck.kinds & 4)!=0 ? size+1 : 3;
            for(int k = 0; k < count && wall.any(); k++) l.add(wall.pop());
            l.add(new BuildPlan(s[0], s[1], 0, t));
        }
        if(cooled && item!=null && !state.rules.infiniteResources && !core.team.rules().infiniteResources){
            for(ItemStack price:Plan.cost(l).toSeq()) if(core.items.get(price.item)<price.amount) return grow(t,n,retries,false);
        }
        // An item remembered by the row is not proof its inlet survived.
        if(fixed && item!=null && at.any() && !serves(core,l,at)){
            if(at.size>1) return grow(t,1,retries,allowWater);
            if(state.tick-refusedAt>=600){
                Auto.log("solo","battery at "+x+","+y,"hold extension, check "+item.name+" feed and build cost");
                refusedAt=state.tick;
            }
            return new Seq<>();
        }
        //Try to buy the inlet and the first guns together, before further construction can cut the route.
        if(onsite && (!post || fixed) && core != null && item == null && far >= 0 && guns().isEmpty()){
            double previous = since;
            // A drill must see the planned walls and guns as occupied too. Try a dedicated
            // deposit before falling back to the small hand-fed emergency pair.
            for(int attempt = 0; attempt < (fixed ? 3 : neck!=null ? 2 : 1); attempt++){
                try{
                    Seq<BuildPlan> supplied = attempt == 0 ? store(core,new Seq<>(),null,l,far)
                        : attempt==1 ? dug(new Seq<>(),null,Math.min(120,each * at.size),l,far)
                        : way(core,l,far);
                    if(supplied != null && (attempt == 0 || supplied.size <= l.size+40) && serves(core,supplied,at)){
                        proposed=new Supply(supplied.first(),null,previous,source);
                        rememberSource(supplied,true);
                        return supplied;
                    }
                }catch(CmdError unavailable){
                    // Keep the other supply options available for this row.
                }
                item = null;
                since = previous;
            }
            // Cooling is optional. Retry the same guns dry before changing
            // the firing position or accepting a hand-fed battery.
            if(cooled) return grow(t,n,retries,false);
            // Try a different inlet before accepting a permanently manual
            // supply job. Exchange reservations only while trying the site.
            if(retries>0 && alternate!=null && neck!=null && all.contains(this,true)){
                GunRow other=alternate;
                alternate=null;
                other.alternate=null;
                other.neck=neck;
                all.remove(this,true);
                boolean keep=false;
                try{
                    if(other.buildable(t)){
                        all.add(other);
                        Seq<BuildPlan> attempt=other.grow(t,n,retries-1,true);
                        if(other.item!=null && attempt.any()){
                            keep=true;
                            return attempt;
                        }
                    }
                }finally{
                    if(!keep){
                        all.remove(other,true);
                        all.add(this);
                    }
                }
            }
            // A single emergency pair is affordable to hand-feed. Never
            // repeat it along the same approach after a supply search failed.
            if(fixed || unfed(neck,this)){
                if(fixed && state.tick-refusedAt>=600){
                    Auto.log("solo","battery at "+x+","+y,"defer "+t.name+", no funded clean ammunition route from core, mine or belt");
                    refusedAt=state.tick;
                }
                all.remove(this,true);
                return new Seq<>();
            }
        }
        return l;
    }

    static boolean unfed(@Nullable Neck n,@Nullable GunRow ignore){
        return n!=null && all.contains(r->r!=ignore && !r.post && r.item==null && r.neck!=null &&
            (r.neck==n || (n.kinds&r.neck.kinds)!=0 && Mathf.dst(n.x,n.y,r.neck.x,r.neck.y)<10) &&
            r.guns().size>=2);
    }

    private boolean serves(CoreBuild core, Seq<BuildPlan> plans, Seq<int[]> at){
        if(item == null) return false;
        if(!state.rules.infiniteResources && !core.team.rules().infiniteResources)
            for(ItemStack price : Plan.cost(plans).toSeq()) if(core.items.get(price.item) < price.amount) return false;
        if(Gives.meets(plans,true) != null) return false;
        Flow flow = new Flow(plans,null);
        for(int[] s : at){
            Flow.Node gun = flow.at(s[0],s[1]);
            if(gun == null || (Flow.gets(gun) & Flow.bit(item)) == 0) return false;
        }
        return true;
    }

    private void lay(int far, Seq<BuildPlan> l){
        for(int a = 0; a <= far; a++){
            BuildPlan p = lane(a);
            Building b = SiteClearance.standing(world.build(p.x, p.y));
            if(b == null || b.block != p.block && !(b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild)) l.add(p);
        }
    }

    /** One without a belt that has turrets, null when all are served. */
    static @Nullable GunRow hungry(){
        look();
        GunRow weak=null;
        for(GunRow b : all){
            //its line was shot to pieces or never came to be
            if(b.item != null && state.tick - b.since > 60 * 150 && b.guns().any() && !b.runs()){
                //An empty core produces no flow. Keep the tap while the lane drains so it can switch safely.
                Building tap = b.source == -1 ? null : world.build(b.source);
                if(tap == null || tap.config() != b.item || world.build(b.x, b.y) == null || player.team().core().items.has(b.item)) b.item = null;
            }
            if(state.tick < b.later) continue;
            // A shifted front must not orphan a surviving inland battery.
            if(b.item==null && b.guns().any() && (b.held() || !Neck.outside(b.x,b.y))) return b;
            if(weak==null && b.thirsty() && b.held()) weak=b;
        }
        return weak;
    }

    /** what a gun shoots away in a minute of an ordinary fight, spread over the time between two waves */
    static final float each = 8f;
    static final boolean fed = !Boolean.getBoolean("claudectl.nofed");
    private float supply;
    private double measured = -1e9;

    /** What its belt brings in a minute, as far as the drills behind it go. */
    float supply(){
        if(item == null) return 0;
        if(AmmoEndurance.enabled) return AmmoEndurance.reliable(this);
        if(state.tick < measured || state.tick - measured > 60 * 10){
            measured = state.tick;
            Building b = world.build(x, y);
            supply = b == null ? 0 : rate(b, item, null);
            if(supply==0 && b!=null) supply=rate(new Grid().flow(),b,item,null);
        }
        return supply;
    }

    int many(){
        return guns().size;
    }

    /** It has a belt, but one that brings a few shells for a crowd of guns: a second one is worth more than another gun. */
    boolean thirsty(){
        return fed && item != null && state.tick - since > 60 * 60 && failed < 4 && guns().size >= 4 &&
            (!AmmoEndurance.enabled || AmmoEndurance.needsFeed(this)) && supply() < Math.min(200, each * guns().size) * 0.6f;
    }

    /** Which row that gun belongs to. */
    static @Nullable GunRow of(Building t){
        for(GunRow b : all){
            int ox = t.tile.x - b.x, oy = t.tile.y - b.y, a = ox * Geometry.d4x(b.d) + oy * Geometry.d4y(b.d), c = ox * Geometry.d4x((b.d + 1) % 4) + oy * Geometry.d4y((b.d + 1) % 4);
            if(a >= 0 && a < b.length && Math.abs(c) <= b.size) return b;
        }
        return null;
    }

    /** Items a minute that come down to this belt: what the drills and presses above it make, as far as one belt takes it. @param through collects what lies above it */
    static float rate(Building at, Item i, @Nullable ObjectSet<Building> through){
        ObjectSet<Building> seen = through == null ? new ObjectSet<>() : through;
        Seq<Building> go = Seq.with(at);
        seen.add(at);
        float sum = 0;
        while(go.any()){
            Building b = go.pop();
            if(b instanceof ItemBridge.ItemBridgeBuild k) for(int n = 0; n < k.incoming.size; n++){
                Building o = world.build(k.incoming.items[n]);
                if(o != null && seen.add(o)) go.add(o);
            }
            for(Building p : b.proximity){
                if(p.team != b.team || seen.contains(p)) continue;
                if(p instanceof Drill.DrillBuild d){
                    //it hands over to all belts beside it in turn
                    if(d.dominantItem != i) continue;
                    seen.add(p);
                    sum += DrillFlow.capacity(d) / Math.max(1, d.proximity.count(o -> o instanceof Conveyor.ConveyorBuild));
                }else if(p instanceof mindustry.world.blocks.storage.Unloader.UnloaderBuild u){
                    if(u.sortItem != i || b instanceof Conveyor.ConveyorBuild c && c.next == p) continue;
                    seen.add(p);
                    sum += AmmoEndurance.enabled ? AmmoEndurance.unloader(u,i) : 60f * 11f;
                }else if(p.block instanceof GenericCrafter c && c.outputItem != null && c.outputItem.item == i){
                    seen.add(p);
                    sum += 3600f / c.craftTime * c.outputItem.amount * p.efficiency;
                }else if(p instanceof Conveyor.ConveyorBuild c){
                    if(c.next != b) continue;
                    seen.add(p);
                    go.add(p);
                }else if(p instanceof Junction.JunctionBuild && b instanceof Conveyor.ConveyorBuild c){
                    //straight across: only what comes from behind
                    if(p != c.back()) continue;
                    Building o = p.nearby(p.relativeTo(b) + 2 & 3);
                    if(o instanceof Conveyor.ConveyorBuild q && q.next == p && seen.add(o)) go.add(o);
                }else if(p instanceof ItemBridge.ItemBridgeBuild k){
                    //only its far end lets go
                    if(k.link != -1 && world.build(k.link) instanceof ItemBridge.ItemBridgeBuild || !(b instanceof Conveyor.ConveyorBuild c) || c.next == p) continue;
                    seen.add(p);
                    go.add(p);
                }else if(p.block instanceof Router || p.block instanceof OverflowGate || p.block instanceof Sorter){
                    if(b instanceof Conveyor.ConveyorBuild c && c.next == p) continue;
                    seen.add(p);
                    go.add(p);
                }
            }
        }
        return at.block instanceof Conveyor c ? Math.min(sum, c.displayedSpeed * 60f) : sum;
    }

    // A bridge can feed a router, not just a conveyor. Trace directed edges
    // when the local estimate misses such a chain. Items left on a broken
    // belt do not constitute a source. This is a budget, not measured output.
    static float rate(Flow flow,Building at,Item i,@Nullable ObjectSet<Building> through){
        float local=rate(at,i,through);
        if(local>0) return local;
        Flow.Node start=flow.at(at.tile.x,at.tile.y);
        long bit=Flow.bit(i);
        if(start==null || start.items!=bit) return 0;
        Seq<Flow.Node> open=Seq.with(start);
        ObjectSet<Flow.Node> seen=new ObjectSet<>();
        float estimate=0;
        while(open.any()){
            Flow.Node n=open.pop();
            if(!seen.add(n) || n.build==null || n.build.team!=at.team || !n.build.enabled) continue;
            if(through!=null) through.add(n.build);
            if(n.block==Blocks.unloader && n.config==i && n.set==0 && !n.shut &&
                n.build.proximity.contains(b->b.team==at.team && b.block instanceof mindustry.world.blocks.storage.StorageBlock &&
                    b.items!=null && b.items.has(i))) estimate=AmmoEndurance.enabled ?
                Math.min(120,AmmoEndurance.unloader((mindustry.world.blocks.storage.Unloader.UnloaderBuild)n.build,i)) : 120;
            else if(n.build instanceof Drill.DrillBuild drill && drill.dominantItem==i)
                estimate+=DrillFlow.capacity(drill)/Math.max(1,drill.proximity.count(b->Flow.carrier(b.block)));
            else if(n.block instanceof GenericCrafter c && c.outputItem!=null && c.outputItem.item==i)
                estimate+=3600f/c.craftTime*c.outputItem.amount*n.build.efficiency;
            else if(Flow.carrier(n.block)) for(int k=0;k<n.from.size;k++)
                if((n.fromItems.get(k)&bit)!=0) open.add(n.from.get(k));
        }
        return Math.min(120,estimate);
    }

    private boolean runs(){
        Flow.Node n = new Grid().flow().at(x, y);
        return n != null && item != null && (n.items & Flow.bit(item)) != 0;
    }

    /** no belt was found: the others get their turn before it is tried again, and it waits longer each time */
    private double later;
    private int failed;

    /** copper that comes in within a minute, as whoever plays reckons it */
    static float comes = 1e9f;

    private static class Dear extends CmdError{
        Dear(String s){
            super(s);
        }
    }

    Seq<BuildPlan> feed(CoreBuild core){
        try{
            Item had = before = item;
            double was = since;
            Seq<BuildPlan> l = way(core,new Seq<>(),0);
            if(onsite){
                float cost = 0;
                for(BuildPlan p : l) for(ItemStack k : p.block.requirements) if(k.item == Items.copper) cost += k.amount * state.rules.buildCostMultiplier;
                //a queue that waits for copper holds up everything else; two hands feed a few guns meanwhile
                if(!state.rules.infiniteResources && cost > core.items.get(Items.copper) + 40 + comes){
                    item = had;
                    since = was;
                    refused.clear();
                    digAgain = 0;
                    later = state.tick + 60 * 20;
                    throw new Dear("the belt costs " + Math.round(cost) + " copper, that is too much yet");
                }
            }
            if(l.any()) proposed=new Supply(l.first(),had,was,source);
            rememberSource(l, had == null);
            failed = 0;
            return l;
        }catch(Dear e){
            throw e;
        }catch(CmdError e){
            later = state.tick + 60 * 30 * Math.min(10, ++failed);
            throw e;
        }
    }

    private @Nullable Item before;

    /** What would mix is refused as a whole when it is ordered: said here the next way gets its turn at once. */
    private Seq<BuildPlan> pure(Seq<BuildPlan> l){
        String met = onsite && Plan.pure ? Gives.meets(l, true) : null;
        if(met == null) return l;
        item = before;
        throw new CmdError(met);
    }

    private double digAgain;
    /** belts that a branch was planned from already, and until when they aren't asked again: when it stands nobody asks any more */
    private final IntIntMap refused = new IntIntMap();

    /** The lane as far as turrets stand, and the way to it from the closest belt that carries nothing but what they shoot. */
    private Seq<BuildPlan> way(CoreBuild core,Seq<BuildPlan> pending,int extent){
        if(gates() && !Plan.pays(Blocks.underflowGate, 4)) throw new CmdError("the core can't pay the gates of such a row yet");
        Seq<Turret.TurretBuild> guns = guns();
        Flow flow = new Grid().flow();
        ObjectMap<Building, Item> belts = new ObjectMap<>();
        for(Building b : player.team().data().buildings){
            if(!(b instanceof Conveyor.ConveyorBuild) || !b.within(x * tilesize, y * tilesize, (fed ? 85 : 60) * tilesize)) continue;
            Flow.Node n = flow.at(b.tile.x, b.tile.y);
            if(n == null || Long.bitCount(n.items) != 1) continue;
            Item i = content.items().find(o -> n.items == Flow.bit(o));
            if(i != null && !guns.contains(t -> !(t.block instanceof ItemTurret k) || !k.ammoTypes.containsKey(i)) &&
                !pending.contains(p -> p.block instanceof ItemTurret k && !k.ammoTypes.containsKey(i))) belts.put(b, i);
        }
        Seq<Building> near = belts.keys().toSeq().sort(b -> b.dst2(x * tilesize, y * tilesize));
        Building lane = item == null ? null : world.build(x - Geometry.d4x(d), y - Geometry.d4y(d));
        boolean second = fed && lane != null && lane.team == player.team();
        CmdError none = null;
        if(onsite && pending.isEmpty()){
            float want = Math.min(200, each * Math.max(6, guns.size));
            //from the middle of a match on the store is full: that shoots further than any mine
            if(second || rich(core, guns)) try{
                Seq<BuildPlan> l = store(core, guns, second ? lane : null);
                if(l != null) return pure(l);
            }catch(CmdError e){
                none = e;
                Auto.log("solo", "from the core", "no belt for the " + this + ": " + e.getMessage());
            }
            //until then a few drills right beside the guns: a short line that hangs on nothing else. Only a good belt that passes close by is better
            Building by = near.isEmpty() ? null : near.first();
            if(state.tick >= digAgain && (second || by == null || !by.within(x * tilesize, y * tilesize, 8 * tilesize) || rate(flow,by, belts.get(by), null) < want)) try{
                Seq<BuildPlan> l = pure(dug(guns, second ? lane : null, want));
                //when the order is refused after all the other ways get their turn
                digAgain = state.tick + 60 * 180;
                return l;
            }catch(CmdError e){
                none = e;
                digAgain = state.tick + 60 * 60;
                Auto.log("solo", "on the spot", "no mine for the " + this + ": " + e.getMessage());
            }
            near.removeAll(b -> state.tick < refused.get(b.pos(), 0));
        }
        if(fed){
            float want = Math.min(200, each * Math.max(6, guns.size));
            ObjectSet<Building> own = new ObjectSet<>();
            float now = second ? rate(flow,lane, item, own) : 0;
            if(second) near.removeAll(b -> belts.get(b) != item || own.contains(b));
            //one place every few tiles is enough to ask
            Seq<Building> some = new Seq<>();
            for(Building b : near) if(some.size < 60 && !some.contains(o -> o.within(b, 4 * tilesize))) some.add(b);
            ObjectFloatMap<Building> cost = new ObjectFloatMap<>();
            for(Building b : some){
                float r = rate(flow,b, belts.get(b), null);
                //the way counts, and what it brings counts as far as it is needed
                cost.put(b, r < Math.max(10, now * 1.3f) ? 1e9f : (b.dst(x * tilesize, y * tilesize) / tilesize + 15) / Math.min(r, want));
            }
            some.removeAll(b -> cost.get(b, 1e9f) >= 1e9f);
            some.sort(b -> cost.get(b, 1e9f));
            //a full store shoots further than any mine: straight out of the core, unless a good belt runs right there
            if(!onsite) if(some.isEmpty() || cost.get(some.first(), 1e9f) > 0.6f || some.first().dst(x * tilesize, y * tilesize) > core.dst(x * tilesize, y * tilesize)) try{
                Seq<BuildPlan> l = store(core, guns, second ? lane : null);
                if(l != null) return l;
            }catch(CmdError e){
                //then one of the belts
                Auto.log("solo", "from the core", "no belt for the " + this + ": " + e.getMessage());
            }
            if(second && some.isEmpty()) throw new CmdError("no belt brings more " + item.name + " than the one that is there");
            if(some.any() || pending.any() || established(core)) near = some;
        }
        CmdError no = none;
        //a few drills of its own are cheaper than a belt from the other end of the base
        if(!onsite && !second && neck != null && (near.isEmpty() || !near.first().within(x * tilesize, y * tilesize, 18 * tilesize))) try{
            return dug(guns, null, 0);
        }catch(CmdError e){
            no = e;
        }
        int tries = 0;
        Building last = null;
        for(Building b : near){
            if(last != null && last.within(b, 3 * tilesize)) continue;
            last = b;
            Item i = belts.get(b);
            Port from;
            try{
                from = Ends.source(Grid.survey(), i, new int[]{b.tile.x, b.tile.y}, false);
            }catch(CmdError e){
                no = e;
                continue;
            }
            if(++tries > 8) break;
            own = true;
            try{
                Seq<BuildPlan> l = new Seq<>(pending);
                int far = extent;
                for(int[] s : slots()) if(world.build(s[0], s[1]) instanceof Turret.TurretBuild gun && gun.team==player.team()) far = Math.max(far, s[2]);
                lay(far, l);
                Grid g = Grid.survey();
                g.add(l);
                Port to;
                if(second){
                    //into the belt that is there, somewhere on its last stretch
                    CmdError why = null;
                    to = null;
                    Building at = lane;
                    for(int n = 0; n < 14 && to == null && at != null; n++){
                        try{
                            to = Ends.sink(g, i, new int[]{at.tile.x, at.tile.y}, false);
                        }catch(CmdError e){
                            why = e;
                        }
                        at = at instanceof Conveyor.ConveyorBuild c ? c.back() : null;
                    }
                    if(to == null) throw why != null ? why : new CmdError("no place to join the belt of these turrets");
                }else{
                    to = new Port("the turrets").item(i, 1f);
                    to.end(x - Geometry.d4x(d), y - Geometry.d4y(d), d);
                }
                Track.Line line = Track.find(g, from, to, Blocks.conveyor);
                if(pending.any() && line.plans.contains(p->Plan.survey(p.block,p.x,p.y,p.rotation,l)!=null)) continue;
                l.addAll(line.plans);
                pure(l);
                item = i;
                since = state.tick;
                refused.put(b.pos(), (int)state.tick + 60 * 240);
                return l;
            }catch(CmdError e){
                no = e;
            }finally{
                own = false;
            }
        }
        throw no != null ? no : new CmdError("no belt that carries only ammunition is close enough to the turrets at " + x + "," + y);
    }

    static final boolean stored = !Boolean.getBoolean("claudectl.nostore");

    static boolean glass(CoreBuild core, ItemTurret type){
        return type == Blocks.scatter && core.items.get(Items.metaglass) >= 120 && type.ammoTypes.containsKey(Items.metaglass);
    }

    /** Keep a reserve for construction. A high damage round is valuable even without armor piercing. */
    static boolean thorium(CoreBuild core, ItemTurret type){
        return type.ammoTypes.containsKey(Items.thorium) && core.items.get(Items.thorium) >= (type == Blocks.spectre ? 80 : 400)
            && (type == Blocks.spectre || indexer.hasOre(Items.thorium) && Plan.available(Blocks.laserDrill) == null);
    }

    private int source = -1;

    /** A successful search tentatively sets the ammunition type. If that
     * route has to wait, its first tile cannot stand for a real supply. */
    private record Supply(BuildPlan first, Item prior, double since, int source){}
    private Supply proposed;

    static boolean defer(Seq<BuildPlan> plans){
        boolean wait=mine(()->Auto.board.clearance.defer(plans));
        for(GunRow r:all){
            Supply s=r.proposed;
            // grow can exchange the row for its alternate. Match the actual
            // returned plans by identity, never by coordinate or ammo type.
            if(s==null || !plans.contains(s.first,true)) continue;
            r.proposed=null;
            if(wait){
                r.item=s.prior;
                r.since=s.since;
                r.source=s.source;
                r.refused.clear();
                r.digAgain=0;
            }
        }
        return wait;
    }

    void rememberSource(Seq<BuildPlan> plans, boolean first){
        BuildPlan tap = plans.find(p -> p.block == Blocks.unloader);
        //Any second feed makes the row ineligible, including a branch from a passing belt.
        source = first && tap != null ? Point2.pack(tap.x, tap.y) : -1;
    }

    /** Switch a depleted dedicated core line, or return an isolated Scatter feed to glass once restocked. */
    boolean reserveAmmo(CoreBuild core){
        if(source == -1 || item == null || !held()) return false;
        boolean glass = item == Items.lead && core.items.get(Items.metaglass) >= 400;
        if(!glass && core.items.get(item) >= 120) return false;
        Item next = glass ? Items.metaglass : item == Items.metaglass ? Items.lead : Items.copper;
        if(next == item || !glass && core.items.get(next) < 800) return false;
        Building tap = world.build(source);
        if(tap == null || tap.block != Blocks.unloader || tap.config() != item || !Deed.holds(tap)) return false;
        Seq<Turret.TurretBuild> line = guns();
        if(line.isEmpty() || line.contains(b -> !(b.block instanceof ItemTurret t) || !t.ammoTypes.containsKey(next))) return false;
        if(glass && line.contains(b -> b.block != Blocks.scatter)) return false;
        if(!glass && core.items.get(item) > 0 && !line.contains(b -> !b.hasAmmo())) return false;
        if(!dedicated(tap, next, line) || !Gate.pass(true)) return false;
        Item old = item;
        Call.tileConfig(player, tap, next);
        if(tap.config() != next) return false;
        Deed.take(tap, "solo");
        item = next;
        since = state.tick;
        measured = -1e9;
        Gives.forget();
        Auto.log("solo", "ammunition", old.name + " to " + next.name + " for the " + this);
        return true;
    }

    private boolean dedicated(Building tap, Item next, Seq<Turret.TurretBuild> line){
        int ux = tap.tile.x, uy = tap.tile.y;
        Flow flow = new Flow(Seq.with(new BuildPlan(ux, uy, tap.rotation, tap.block, next)), null);
        Flow.Node root = flow.at(ux, uy);
        long bit = Flow.bit(next);
        if(root == null || root.items != bit || root.set != 0 || root.shut) return false;
        ObjectMap<Flow.Node, Seq<Flow.Node>> edges = new ObjectMap<>();
        for(Flow.Node n : flow.nodes) for(int i = 0; i < n.from.size; i++)
            if((n.fromItems.get(i) & bit) != 0) edges.get(n.from.get(i), Seq::new).add(n);
        Seq<Flow.Node> open = Seq.with(root);
        ObjectSet<Flow.Node> seen = new ObjectSet<>();
        int reached = 0;
        while(open.any()){
            Flow.Node n = open.pop();
            if(!seen.add(n)) continue;
            if(n != root && !Flow.carrier(n.block)){
                if(!(n.build instanceof Turret.TurretBuild t) || !line.contains(t)) return false;
                reached++;
                continue;
            }
            if(n != root && (n.build == null || n.items != bit || (Flow.present(n.build) & ~bit) != 0)) return false;
            Seq<Flow.Node> downstream = edges.get(n);
            if(downstream == null) return false;
            open.addAll(downstream);
        }
        return reached > 0 && seen.contains(flow.at(x, y));
    }

    /** A belt from an unloader at the core, when there lies more of what these guns shoot than is needed. @param into the belt that is there, null for the lane itself */
    private @Nullable Seq<BuildPlan> store(CoreBuild core, Seq<Turret.TurretBuild> guns, @Nullable Building into){
        return store(core, guns, into, new Seq<>(), 0);
    }

    private @Nullable Seq<BuildPlan> store(CoreBuild core, Seq<Turret.TurretBuild> guns, @Nullable Building into, Seq<BuildPlan> pending, int far){
        if(!stored || Plan.available(Blocks.unloader) != null || !Plan.pays(Blocks.unloader, 2) || !core.within(x * tilesize, y * tilesize, 80 * tilesize)) return null;
        Item with = null;
        //Don't run every row on the same finite stock. A busy mine can sustain a second row on copper.
        boolean reserve = core.items.get(Items.copper) >= core.storageCapacity * 0.7f &&
            all.contains(b -> b != this && b.source != -1 && (b.item == Items.silicon || b.item == Items.graphite));
        for(Item i : reserve ? new Item[]{Items.metaglass, Items.thorium, Items.copper, Items.graphite, Items.silicon}
                             : new Item[]{Items.metaglass, Items.thorium, Items.graphite, Items.silicon, Items.copper}){
            if(i == Items.thorium && (!thorium(core, (ItemTurret)Blocks.salvo)
                || all.contains(r -> r != this && r.item == Items.thorium && r.held()) && core.items.get(i) < 2000)) continue;
            if(pending.contains(p -> p.block instanceof ItemTurret t && !t.ammoTypes.containsKey(i))) continue;
            if(into != null && i != item || guns.contains(t -> !(t.block instanceof ItemTurret k) || !k.ammoTypes.containsKey(i))) continue;
            if(core.items.get(i) < Math.min(i == Items.metaglass ? 240 : i == Items.thorium ? 600 : i == Items.copper ? 2000 : 2500, core.storageCapacity * 0.5f)) continue;
            with = i;
            break;
        }
        if(with == null) return null;
        Item i = with;
        own = Depot.open = true;
        try{
            Seq<BuildPlan> l = new Seq<>(pending);
            for(int[] s : slots()) if(world.build(s[0], s[1]) instanceof Turret.TurretBuild gun && gun.team==player.team()) far = Math.max(far, s[2]);
            lay(far, l);
            Grid g = Grid.survey();
            g.add(l);
            Port from = Ends.source(g, i, null, true), to = null;
            if(into != null){
                Building at = into;
                CmdError why = null;
                for(int n = 0; n < 14 && to == null && at != null; n++){
                    try{
                        to = Ends.sink(g, i, new int[]{at.tile.x, at.tile.y}, false);
                    }catch(CmdError e){
                        why = e;
                    }
                    at = at instanceof Conveyor.ConveyorBuild c ? c.back() : null;
                }
                if(to == null) throw why != null ? why : new CmdError("no place to join the belt of these turrets");
            }else{
                to = new Port("the turrets").item(i, 1f);
                to.end(x - Geometry.d4x(d), y - Geometry.d4y(d), d);
            }
            Block belt = Plan.available(Blocks.titaniumConveyor) == null && core.items.get(Items.titanium) > 1000 && core.items.get(Items.graphite) > 300 ? Blocks.titaniumConveyor : Blocks.conveyor;
            Track.Line line = Track.find(g, from, to, belt);
            l.addAll(line.plans);
            if(!l.contains(p -> p.block == Blocks.unloader)) throw new CmdError("no unloader in that line");
            item = i;
            since = state.tick;
            return l;
        }finally{
            own = Depot.open = false;
        }
    }

    static final boolean onsite = !Boolean.getBoolean("claudectl.noonsite");

    /** So much lies in the core that a belt out of it is worth the unloader. */
    private boolean rich(CoreBuild core, Seq<Turret.TurretBuild> guns){
        if(Plan.available(Blocks.unloader) != null || !Plan.pays(Blocks.unloader, 2)) return false;
        if(core.items.get(Items.metaglass) >= 240 && !guns.contains(t -> t.block != Blocks.scatter)) return true;
        for(Item i : new Item[]{Items.graphite, Items.silicon, Items.copper}) if(core.items.get(i) >= (i == Items.copper ? core.storageCapacity * (Depot.stands() ? 0.7f : 9f) : Math.min(2500, core.storageCapacity * 0.5f)) && !guns.contains(t -> !(t.block instanceof ItemTurret k) || !k.ammoTypes.containsKey(i))) return true;
        return false;
    }

    /** The lane and a small mine for it on the ore right there. @param into the belt that is there already, null for the lane itself. @param want so many shells a minute */
    private Seq<BuildPlan> dug(Seq<Turret.TurretBuild> guns, @Nullable Building into, float want){
        return dug(guns,into,want,new Seq<>(),0);
    }

    private Seq<BuildPlan> dug(Seq<Turret.TurretBuild> guns, @Nullable Building into, float want, Seq<BuildPlan> pending, int extent){
        CmdError no = null;
        for(Item i : content.items()){
            if(pending.contains(p -> p.block instanceof ItemTurret k && !k.ammoTypes.containsKey(i))) continue;
            if(i.hardness > 3 || into != null && i != item || !indexer.hasOre(i) || guns.contains(t -> !(t.block instanceof ItemTurret k) || !k.ammoTypes.containsKey(i))) continue;
            Drill drill = null;
            for(Block b : content.blocks()) if(b instanceof Drill k && k.consPower == null && k.size == 2 && k.tier >= i.hardness && Plan.available(k) == null && Plan.pays(k, 4) && (drill == null || k.tier > drill.tier)) drill = k;
            if(drill == null) continue;
            Seq<BuildPlan> l = pending.copy();
            int far = extent;
            for(int[] s : slots()) if(world.build(s[0], s[1]) instanceof Turret.TurretBuild gun && gun.team==player.team()) far = Math.max(far, s[2]);
            lay(far, l);
            float one = 3600f / drill.getDrillTime(i);
            int many = want <= 0 ? 4 : Mathf.clamp(Mathf.ceil(want / (one * 3.5f)), 2, 8);
            Building to = into;
            for(int tries = 0; tries < (into == null ? 1 : 10); tries++){
                comesIn = this;
                try{
                    Plan.Mine m = Plan.mine(i, drill, Blocks.conveyor, many, x, y, onsite ? 28 : 22, to == null ? x - Geometry.d4x(d) : to.tile.x, to == null ? y - Geometry.d4y(d) : to.tile.y, l);
                    if(want > 0 && m.ore * one < Math.min(want, 60) * 0.4f) throw new CmdError("only " + Math.round(m.ore * one) + " " + i.name + " a minute to be dug there");
                    if(to == null) for(BuildPlan p : m.route.plans) if(p.x == x - Geometry.d4x(d) && p.y == y - Geometry.d4y(d) && p.block == Blocks.conveyor) p.rotation = d;
                    l.addAll(m.route.plans);
                    l.addAll(m.belt);
                    l.addAll(m.drills);
                    item = i;
                    since = state.tick;
                    return l;
                }catch(CmdError e){
                    no = e;
                }finally{
                    comesIn = null;
                }
                if(to == null || !(to instanceof Conveyor.ConveyorBuild c) || (to = c.back()) == null || to.team != player.team()) break;
            }
        }
        throw no != null ? no : new CmdError("nothing to dig that these turrets shoot");
    }

    @Override
    public String toString(){
        return "row at " + x + "," + y + Plan.arrows[d] + ", " + length + " long, " + guns().size + " turrets" + (item == null ? ", no belt" : ", " + item.name);
    }
}
