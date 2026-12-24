package rig;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.power.*;

import static mindustry.Vars.*;

/** Experiments A..H. Every cell = one JVM, key=value arguments, one summary. */
public class Lab{
    static ObjectMap<String, String> arg = new ObjectMap<>();
    static int n(String k, int d){ return arg.containsKey(k) ? Integer.parseInt(arg.get(k)) : d; }
    static float fl(String k, float d){ return arg.containsKey(k) ? Float.parseFloat(arg.get(k)) : d; }
    static String s(String k, String d){ return arg.get(k, d); }

    static boolean counting; static int lost; static IntSet lostPos = new IntSet();
    static ObjectIntMap<String> lostKind = new ObjectIntMap<>();
    static OrderedMap<String, FloatSeq> stat = new OrderedMap<>();
    static void rec(String k, float v){ stat.get(k, FloatSeq::new).add(v); }
    static String show(String k){
        FloatSeq l = new FloatSeq(stat.get(k)); l.sort();
        float med = l.size % 2 == 1 ? l.get(l.size / 2) : (l.get(l.size / 2 - 1) + l.get(l.size / 2)) / 2f;
        return k + " " + f1(med) + "/" + f1(l.peek()) + " (min " + f1(l.first()) + ")";
    }
    static String f1(float v){ return Math.abs(v - Math.round(v)) < 0.05f ? "" + Math.round(v) : Strings.fixed(v, 1); }

    static Seq<Building> plant = new Seq<>(), turrets = new Seq<>(), belt = new Seq<>();
    static int ox = 60, oy = 60;
    static String check = "";

    public static void main(String[] a) throws Exception{
        for(String x : a) arg.put(x.substring(0, x.indexOf('=')), x.substring(x.indexOf('=') + 1));
        Rig.boot("/tmp/lab-" + ProcessHandle.current().pid());
        Events.on(BlockDestroyEvent.class, e -> {
            if(!counting) return;
            lost++;
            lostPos.add(e.tile.build == null ? e.tile.pos() : e.tile.build.tile.pos());
            lostKind.increment(e.tile.block().name);
        });
        int seeds = n("seeds", 8), s0 = n("seed0", 1000);
        for(int i = 0; i < seeds; i++) run(s0 + i, i == 0);
        StringBuilder b = new StringBuilder(String.join(" ", a)).append("\n   check: ").append(check).append("\n   ");
        for(String k : stat.keys()) b.append(show(k)).append(" | ");
        System.out.println(b);
        new arc.files.Fi("/tmp/lab-" + ProcessHandle.current().pid()).deleteDirectory();
        System.exit(0);
    }

    static int fires(){ int[] c = {0}; Groups.all.each(e -> { if(e instanceof Fire) c[0]++; }); return c[0]; }

    static void run(long seed, boolean first){
        boolean coal = s("scene", "spore").equals("coal");
        java.util.Random rnd = new java.util.Random(seed * 7919);
        Rig.blank(150, 150, coal ? Blocks.sand : Blocks.darksandTaintedWater, seed);
        plant.clear(); turrets.clear(); belt.clear(); lostKind.clear(); lostPos.clear(); counting = false;
        Building core = Rig.put(Blocks.coreFoundation, 110, 40, 0);
        Rig.play();
        for(var i : content.items()) core.items.set(i, 9000);
        if(coal) coalPlant(); else if(n("split", 0) > 0) splitPlant(n("split", 0), s("fill", "none")); else plant = Plant.build(ox, oy);
        if(n("iso", 0) == 1) for(int[] p : new int[][]{{0, 6}, {17, 10}, {17, 11}}){ // plant pumps that touch waves 0 and 4
            Building q = world.build(ox + p[0], oy + p[1]);
            if(q == null || q.block != Blocks.mechanicalPump) throw new RuntimeException("iso " + p[0]);
            plant.remove(q); q.tile.setAir();
        }
        int full = plant.size;
        Seq<Unit> builders = new Seq<>();
        for(int i = 0; i < n("polys", 0) + n("megas", 0); i++){
            Unit u = (i < n("polys", 0) ? UnitTypes.poly : UnitTypes.mega).create(Team.sharded);
            u.set(core.x + Mathf.range(30f), core.y + Mathf.range(30f)); u.add();
            ((CommandAI)u.controller()).command(UnitCommand.rebuildCommand);
            builders.add(u);
        }
        float at = fl("at", -1);
        if(at < 0) turrets(coal);
        for(int i = 0; i < n("warm", 2400); i++) Rig.tick();
        if(first) check(coal);
        lost = 0; counting = true;

        // ignition
        final String trig = s("trig", "none"); float hp0 = 0;
        Building victim = null; Unit flare = null;
        if(!trig.equals("none")){
            float hp = 0; for(Building b : plant) hp += b.health; hp0 = hp;
            UnitType ut = content.units().find(u -> u.name.equals(trig));
            if(ut != null){
                Building v = plant.get(rnd.nextInt(plant.size));
                flare = ut.create(Team.crux); flare.set(v.x, v.y); flare.add(); flare.kill();
            }else{
                Block want = trig.equals("battery") ? Blocks.battery : trig.equals("steam") ? Blocks.steamGenerator : Blocks.cultivator;
                Seq<Building> c = plant.select(p -> p.block == want);
                victim = c.get(rnd.nextInt(c.size));
                rec("grid status%", victim.power.status * 100); rec("items in it", victim.items == null ? 0 : victim.items.total());
                if(want == Blocks.battery) victim.power.status = 1f;
                victim.kill();
            }
        }else ignite(n("ign", 2), s("pos", "fix"), rnd, coal);

        if(n("cutnow", 0) > 0) for(int i = 0; i < n("cutnow", 0); i++) beltTile(gapStart + i).setAir(); // hole made at the moment of ignition, belt full on both sides
        float secs = fl("secs", 120);
        int end = (int)(secs * 60), out = -1, peak = 0, firstLoss = -1, whole = -1; boolean held = false; int quiet = 0;
        float cutat = fl("cutat", -1), drain = fl("drain", -1), holdq = fl("hold", -1);
        IntIntMap shot = new IntIntMap(), lastShot = new IntIntMap(), dry = new IntIntMap();
        float[] beltAt = new float[belt.size]; java.util.Arrays.fill(beltAt, -1);
        if(n("linecut", 0) == 1){ counting = false; for(Building b : cutTiles) if(b.isValid()) b.kill(); counting = true; }
        StringBuilder line = new StringBuilder();
        for(int t = 0; t < end; t++){
            if(at >= 0 && t == (int)(at * 60)) turrets(coal);
            if(cutat >= 0 && t == (int)(cutat * 60)) world.tile(belt.first().tile.x, belt.first().tile.y).setAir();
            if(cutat >= 0 && n("feed2", 0) == 1 && t == (int)(cutat * 60)) world.tile(ox + strip(), oy).setAir();
            if(drain >= 0 && t == (int)(drain * 60)) drain(s("drainwhat", "near"));
            if(n("endless", 0) == 1) for(Building w : turrets){ Tile e = endless(w); Fires.create(e); }
            Rig.tick();
            if(t == 300 && !trig.equals("none")){ float hp = 0; for(Building b : plant) hp += Math.max(0, b.health); rec("hp gone at 5s", hp0 - hp); }
            for(int i = 0; i < turrets.size; i++) if(turrets.get(i) instanceof Turret.TurretBuild tb && tb.isValid()){
                if(tb.wasShooting && tb.hasAmmo()){ shot.increment(i, 1); lastShot.put(i, t); }
                else if(tb.target instanceof Fire && !tb.hasAmmo()) dry.increment(i, 1);
            }
            if(firstLoss < 0 && lost > 0) firstLoss = t;
            if(t % 6 == 0) for(int i = 0; i < belt.size; i++) if(beltAt[i] < 0){ Tile q = beltTile(i); if(Fires.has(q.x, q.y)) beltAt[i] = t / 60f; }
            if(t % 30 == 0){
                int f = fires(); peak = Math.max(peak, f);
                if(holdq >= 0){
                    quiet = f > 0 ? 0 : quiet + 1;
                    boolean want = f > 0 || quiet < holdq * 2;
                    if(want != held){
                        held = want;
                        for(Unit u : builders) if(u.isValid()) ((CommandAI)u.controller()).command(held ? UnitCommand.assistCommand : UnitCommand.rebuildCommand);
                    }
                }
                if(f > 0) out = -1; else if(out < 0) out = t;
                if(builders.size > 0){ int al = alive(); if(al >= full - 1){ if(whole < 0) whole = t; }else whole = -1; }
                if(n("v", 0) == 1 && t % (n("vstep", 10) * 60) == 0) line.append(" ").append(t / 60).append("s:").append(f).append("/").append(lost);
            }
        }
        rec("lost", lost); rec("out", out < 0 ? 9999 : out / 60f); rec("firstloss", firstLoss < 0 ? 9999 : firstLoss / 60f); rec("peakfires", peak);
        if(builders.size > 0){ rec("standing%", alive() * 100f / full); rec("whole", whole < 0 ? 9999 : whole / 60f); rec("reburn%", lost > 230 ? 100 : 0); meanReburn += lost > 230 ? 1 : 0; }
        bigs += lost > 5 ? 1 : 0; anyFire += peak > 0 ? 1 : 0; never += out < 0 ? 1 : 0;
        if(coal){
            rec("gens", lostKind.get("combustion-generator", 0));
            int far = 0, near = -1; float tf = 0, t0 = -1; int hit = 0;
            for(int i = 0; i < belt.size; i++) if(beltAt[i] >= 0){ hit++; if(i + 1 > far){ far = i + 1; tf = beltAt[i]; } if(t0 < 0){ t0 = beltAt[i]; near = i + 1; } }
            rec("beltlost", lostKind.get("titanium-conveyor", 0) + lostKind.get("plastanium-conveyor", 0) + lostKind.get("bridge-conveyor", 0));
            rec("beltreach", far);
            if(far == belt.size) reachedSource++;
            if(n("noplant", 0) == 1){ if(far > 3 && tf > 0) rec("s/tile", tf / (far - 3)); }
            else if(far > near && tf > t0) rec("s/tile", (tf - t0) / (far - near));
            if(gapEnd > 0){ boolean past = false; for(int i = gapEnd; i < belt.size; i++) past |= beltAt[i] >= 0; crossed += past ? 1 : 0; int before = 0; for(int i = 0; i < gapStart; i++) before += beltAt[i] >= 0 ? 1 : 0; reachedGap += before > 0 && beltAt[Math.max(0, gapStart - 1)] >= 0 ? 1 : 0; }
            if(n("v", 0) == 1) line.append(" belt ").append(java.util.Arrays.toString(beltAt));
        }
        if(turrets.any()) for(int i = 0; i < turrets.size; i++) if(turrets.get(i) instanceof Turret.TurretBuild){ rec("shootsecs", shot.get(i, 0) / 60f); rec("lastshot", lastShot.get(i, 0) / 60f); rec("drysecs", dry.get(i, 0) / 60f); }
        if(n("split", 0) > 0){
            int lo = 0, up = 0; for(Building b : plant) if(lostPos.contains(b.tile.pos())){ if(b.tile.y < oy + 8) lo++; else up++; }
            rec("lostlower", lo); rec("lostupper", up); upperSafe += up <= 5 ? 1 : 0;
        }
        runs++;
        if(n("v", 0) == 1) System.out.println("  seed " + seed + " out " + (out < 0 ? "never" : f1(out / 60f)) + " lost " + lost + line + " " + lostKind);
        if(runs == n("seeds", 8)) check += (builders.size > 0 ? " | REBURNED " + meanReburn + "/" + runs : "") + "\n   >5 lost in " + bigs + "/" + runs + ", any fire in " + anyFire + ", never out in " + never + (n("split", 0) > 0 ? ", upper half lost <=5 in " + upperSafe : "") + (builders.size > 0 ? ", never whole again in " + countNever() : "")
            + (coal ? " | fire reached the belt's source end in " + reachedSource + "/" + runs + (gapEnd > 0 ? ", got to the gap in " + reachedGap + ", past it in " + crossed + " of " + runs : "") : "");
    }
    static int countNever(){ int c = 0; FloatSeq l = stat.get("whole"); for(int i = 0; i < l.size; i++) if(l.get(i) > 9000) c++; return c; }
    static int runs, upperSafe, meanReburn, never, bigs, anyFire, reachedSource, crossed, reachedGap;

    static int alive(){ int c = 0; for(Building b : plant){ Building m = world.build(b.tile.x, b.tile.y); if(m != null && m.block == b.block) c++; } return c; }

    static void check(boolean coal){
        int gens = 0, run = 0, cult = 0, crun = 0; float items = 0, gi = 0, fsum = 0; int tiles = 0, over1 = 0;
        for(Building b : plant){
            if(b instanceof ConsumeGenerator.ConsumeGeneratorBuild g){ gens++; if(g.productionEfficiency > 0.01f) run++; gi += g.items.total(); }
            if(b.block == Blocks.cultivator){ cult++; if(b.efficiency > 0.01f) crun++; items += b.items.total(); }
            if(b.block != Blocks.powerNodeLarge){ tiles += b.block.size * b.block.size; float f = b.tile.getFlammability(); fsum += f * b.block.size * b.block.size; if(f > 1f) over1 += b.block.size * b.block.size; }
        }
        check = "generators running " + run + "/" + gens + " holding " + f1(gi / Math.max(gens, 1)) + " each" + (cult > 0 ? ", cultivators " + crun + "/" + cult + " holding " + f1(items / cult) : "")
            + ", mean flammability " + f1(fsum / Math.max(tiles, 1)) + ", tiles that spread (>1) " + (over1 * 100 / Math.max(tiles, 1)) + "%";
        if(belt.any()){ float bi = 0; for(Building b : belt) if(b != null && b.items != null) bi += b.items.total(); check += ", belt holds " + f1(bi / belt.size) + " per tile"; }
        if(turrets.any()){ check += ", turrets " + turrets.size + " water"; for(Building t : turrets) check += " " + f1(t.liquids.currentAmount()) + "/" + f1(t.block.liquidCapacity); check += ", coverage " + f1(coverage(turrets) * 100) + "% twice " + f1(cover2(turrets) * 100) + "%"; }
        if(buffers.any()){ check += ", buffers"; for(Building t : buffers) check += " " + f1(t.liquids.currentAmount()); }
    }

    // ---------------------------------------------------------------- ignition
    static void ignite(int k, String pos, java.util.Random rnd, boolean coal){
        if(k <= 0) return;
        if(coal && n("noplant", 0) == 1){ for(int i = 0; i < 3; i++) Fires.create(beltTile(i)); return; }
        if(coal){
            Seq<Building> g = plant.select(b -> b.block == Blocks.combustionGenerator);
            int gi = n("gen", -1);
            Building b = g.get(gi >= 0 ? gi : rnd.nextInt(g.size));
            Fires.create(b.tile); return;
        }
        if(pos.equals("fix") && k == 2){ // same as Main
            for(int i = 0; i < k; i++) Fires.create(world.tile(ox + 7 + Mathf.random(i / 2), oy + 6 + Mathf.random(1 + i / 2)));
            return;
        }
        Seq<Tile> all = tiles();
        Tile c = pos.equals("fix") ? world.tile(ox + 7, oy + 6) : all.get(rnd.nextInt(all.size));
        all.sort(t -> Mathf.dst2(t.x, t.y, c.x + 0.1f, c.y + 0.2f));
        for(int i = 0; i < k; i++) Fires.create(all.get(i));
    }
    static Seq<Tile> tiles(){
        Seq<Tile> all = new Seq<>();
        for(Building b : plant) if(b.isValid() && b.block != Blocks.powerNodeLarge) b.tile.getLinkedTiles(t -> all.add(t));
        return all;
    }

    static void drain(String what){
        ObjectSet<Building> hit = new ObjectSet<>();
        for(Building b : plant) if(b.isValid() && b.items != null){
            boolean[] f = {what.equals("all")};
            b.tile.getLinkedTiles(t -> { if(Fires.has(t.x, t.y)) f[0] = true; });
            if(f[0]){ hit.add(b); for(Building p : b.proximity) if(p.items != null) hit.add(p); }
        }
        for(Building b : hit) b.items.clear();
        rec("drained", hit.size);
    }

    // ---------------------------------------------------------------- turrets
    static Seq<Building> buffers = new Seq<>(), cutTiles = new Seq<>();

    static int[] set(){
        String w = s("set", "none");
        if(w.equals("none")) return new int[0];
        if(w.equals("six")) return new int[]{0, 1, 2, 3, 4, 5};
        String[] p = w.split(","); int[] r = new int[p.length]; for(int i = 0; i < r.length; i++) r[i] = Integer.parseInt(p[i]); return r;
    }

    static void turrets(boolean coal){
        turrets.clear(); buffers.clear(); cutTiles.clear();
        if(coal){
            int k = n("waves", 0), L = strip();
            int[][] p = {{ox + L / 2 - 1, oy + 4}, {ox + L / 2 - 1, oy - 5}};
            for(int i = 0; i < k; i++){
                int x = p[i][0], y = p[i][1], py = i == 0 ? y + 2 : y - 1;
                for(int q = 0; q < 2; q++){ world.tile(x + q, py).setFloor(Blocks.darksandTaintedWater.asFloor()); }
                turrets.add(Rig.put(Blocks.wave, x, y, 0));
                for(int q = 0; q < 2; q++) Rig.put(Blocks.mechanicalPump, x + q, py, 0);
            }
            return;
        }
        for(int i : set()){
            int[] w = Plant.waves[i];
            int x = w[0] - 404 + ox, y = w[1] - 350 + oy;
            Building b = Rig.put(Blocks.wave, x, y, 0); turrets.add(b);
            if(n("line", 0) == 1){ line(b, i); continue; }
            int px = w[0] == 422 ? x + 2 : w[0] == 402 ? x - 1 : x;
            int left = n("pumps", 2);
            int[][] std = w[1] == 347 ? new int[][]{{x, y - 1}, {x + 1, y - 1}} : new int[][]{{px, y}, {px, y + 1}};
            for(int[] q : std) if(left > 0){ Rig.put(Blocks.mechanicalPump, q[0], q[1], 0); left--; }
            pumpsAround(b, left);
        }
        int ts = n("tsu", 0);
        int[][] tp = {{ox - 5, oy + 7}, {ox + 22, oy + 11}}; // left, right of the plant
        for(int i = 0; i < ts; i++){
            Building b = Rig.put(Blocks.tsunami, tp[i][0], tp[i][1], 0); turrets.add(b);
            pumpsAround(b, n("tpumps", 12));
        }
    }
    static void pumpsAround(Building b, int k){
        for(Point2 e : b.block.getEdges()){
            if(k <= 0) return;
            Tile t = world.tile(b.tile.x + e.x, b.tile.y + e.y);
            if(t.block() == Blocks.air){ Rig.put(Blocks.mechanicalPump, t.x, t.y, 0); k--; }
        }
        if(k > 0) System.out.println("NO ROOM for " + k + " pumps at " + b.tile.x + "," + b.tile.y);
    }

    static final int[][] outward = {{-1, 0}, {-1, 0}, {0, -1}, {0, -1}, {1, 0}, {1, 0}};
    static Tile endless(Building w){
        int i = turrets.indexOf(w); int[] d = outward[set()[i]];
        // 6 tiles outwards, two tiles beside the line
        int side = i % 2 == 0 ? -3 : 3;
        return world.tile(w.tile.x + d[0] * 6 + (d[0] == 0 ? side : 0), w.tile.y + d[1] * 6 + (d[1] == 0 ? side : 0));
    }

    /** own conduit line, 15 tiles, two mechanical pumps at the far end; buffer=none|cont|tank between line and wave */
    static void line(Building w, int idx){
        int[] d = outward[idx]; String buf = s("buffer", "none");
        int x = w.tile.x, y = w.tile.y, sx, sy;
        boolean hor = d[0] != 0;
        // first tile outside the wave
        sx = hor ? (d[0] > 0 ? x + 2 : x - 1) : x; sy = hor ? y : (d[1] > 0 ? y + 2 : y - 1);
        if(!buf.equals("none")){
            Block b = buf.equals("cont") ? Blocks.liquidContainer : Blocks.liquidTank; int sz = b.size;
            boolean done = false;
            for(int off : new int[]{0, 1, -1, 2}){
                int cx, cy; // tile of the block
                if(sz == 2){ cx = hor ? (d[0] > 0 ? sx : sx - 1) : x + off; cy = hor ? y + off : (d[1] > 0 ? sy : sy - 1); if(off == 2) continue; }
                else{ cx = hor ? sx + d[0] : x + off; cy = hor ? y + off : sy + d[1]; }
                int o = (sz - 1) / 2; boolean ok = true;
                for(int i = -1; i <= sz && ok; i++) for(int j = -1; j <= sz && ok; j++){
                    boolean corner = (i == -1 || i == sz) && (j == -1 || j == sz); if(corner) continue;
                    Building q = world.build(cx - o + i, cy - o + j); boolean in = i >= 0 && j >= 0 && i < sz && j < sz;
                    if(q != null && (in || (q != w && q.block.hasLiquids))) ok = false;
                }
                if(!ok) continue;
                Building bb = Rig.put(b, cx, cy, 0); bb.liquids.add(Liquids.water, b.liquidCapacity); buffers.add(bb); done = true;
                if(hor){ sx = d[0] > 0 ? cx - o + sz : cx - o - 1; sy = cy; }else{ sx = cx; sy = d[1] > 0 ? cy - o + sz : cy - o - 1; }
                break;
            }
            if(!done){ System.out.println("NO ROOM for buffer at wave " + idx); return; }
        }
        int rot = d[0] < 0 ? 0 : d[0] > 0 ? 2 : d[1] < 0 ? 1 : 3, len = 15;
        Building last = null;
        int cutAt = s("cutpos", "near").equals("near") ? 0 : 7;
        for(int i = 0; i < len; i++){
            Building c = Rig.put(Blocks.conduit, sx + d[0] * i, sy + d[1] * i, rot); last = c;
            if(i == cutAt || i == cutAt + 1) cutTiles.add(c);
        }
        int lx = last.tile.x, ly = last.tile.y;
        Rig.put(Blocks.mechanicalPump, lx + d[0], ly + d[1], 0);
        Rig.put(Blocks.mechanicalPump, lx + (hor ? 0 : 1), ly + (hor ? 1 : 0), 0);
        if(n("pumps", 2) > 2) Rig.put(Blocks.mechanicalPump, lx - (hor ? 0 : 1), ly - (hor ? 1 : 0), 0);
    }

    static boolean covers(Building w, Tile t){
        float range = ((Turret)w.block).range; int tr = (int)(range / tilesize);
        int tx = World.toTile(w.x), ty = World.toTile(w.y);
        return Math.abs(t.x - tx) <= tr && Math.abs(t.y - ty) <= tr && Mathf.dst2(w.x, w.y, t.worldx(), t.worldy()) <= range * range;
    }
    static float coverage(Seq<Building> ts){ Seq<Tile> all = tiles(); int c = 0; for(Tile t : all) if(ts.contains(w -> covers(w, t))) c++; return (float)c / all.size; }
    static float cover2(Seq<Building> ts){ Seq<Tile> all = tiles(); int c = 0; for(Tile t : all) if(ts.count(w -> covers(w, t)) >= 2) c++; return (float)c / all.size; }

    // ---------------------------------------------------------------- coal scene
    static int strip(){ return s("layout", "dense").equals("dense") ? 12 : 24; }
    static int gapStart, gapEnd;
    /** 24 combustion generators in two rows; ox,oy = first tile of the strip between them. Belt runs from the source, 20 tiles to the left. belt.get(0) is the tile next to the plant. */
    static void coalPlant(){
        boolean dense = strip() == 12; int L = strip();
        if(n("noplant", 0) == 1){ if(n("flow", 0) == 1) Rig.put(Blocks.itemVoid, ox, oy, 0); }
        else for(int i = 0; i < L; i++){
            boolean router = dense || i % 2 == 1;
            plant.add(Rig.put(router ? Blocks.router : Blocks.titaniumConveyor, ox + i, oy, 0));
            if(router){ plant.add(Rig.put(Blocks.combustionGenerator, ox + i, oy + 1, 0)); plant.add(Rig.put(Blocks.combustionGenerator, ox + i, oy - 1, 0)); }
        }
        if(n("feed2", 0) == 1){ // second source at the far end, so that nobody starves
            for(int i = 0; i < 3; i++) Rig.put(Blocks.titaniumConveyor, ox + L + i, oy, 2);
            Rig.put(Blocks.itemSource, ox + L + 3, oy, 0).configureAny(Items.coal);
        }
        int len = 20; String gap = s("gap", "none"); int g0 = n("gapat", 4); // gap starts after this many belt tiles
        gapStart = gapEnd = 0;
        if(n("noplant", 0) == 1){ gapStart = g0; gapEnd = g0 + Math.max(1, n("cutnow", 0)); }
        int gl = gap.equals("air1") ? 1 : gap.equals("air2") ? 2 : gap.equals("air3") ? 3 : gap.equals("plast2") ? 2 : gap.equals("bridge") ? 4 : gap.equals("plast4") ? 4 : 0;
        if(gl > 0){ gapStart = g0; gapEnd = g0 + gl; }
        for(int i = len - 1; i >= 0; i--){
            int x = ox - 1 - i; boolean in = gl > 0 && i >= g0 && i < g0 + gl;
            if(!in) Rig.put(Blocks.titaniumConveyor, x, oy, 0);
            else if(gap.startsWith("plast")) Rig.put(Blocks.plastaniumConveyor, x, oy, 0);
        }
        if(gap.equals("bridge")){ // ends on the outermost gap tiles, two empty tiles between
            int far = ox - 1 - (g0 + gl - 1), near = ox - 1 - g0;
            Building a = Rig.put(Blocks.itemBridge, far, oy, 0), b = Rig.put(Blocks.itemBridge, near, oy, 0);
            a.configureAny(b.pos());
        }
        for(int i = 0; i < len; i++) belt.add(world.build(ox - 1 - i, oy));
        if(n("source", 1) == 1) Rig.put(Blocks.itemSource, ox - 1 - len, oy, 0).configureAny(Items.coal);
        // consumers
        Building v = Rig.put(Blocks.powerVoid, ox + L / 2 + 3, oy + 9, 0);
        Building n1 = Rig.put(Blocks.powerNodeLarge, ox + L / 4, oy + 7, 0), n2 = Rig.put(Blocks.powerNodeLarge, ox + 3 * L / 4, oy + 7, 0);
        n1.configureAny(n2.pos()); n2.configureAny(v.pos());
        for(Building b : plant) if(b.block == Blocks.combustionGenerator) b.placed();
    }
    static Tile beltTile(int i){ return world.tile(ox - 1 - i, oy); }

    // ---------------------------------------------------------------- firebreak
    static void splitPlant(int gap, String fill){
        Seq<Building> all = new Seq<>(); int m = Plant.rows.length; gap = gap == 9 ? 0 : gap;
        for(int r = 0; r < m; r++){
            String t = Plant.rows[m - 1 - r]; int y = oy + r * 2 + (r >= 4 ? gap : 0);
            for(int i = 0; i < t.length(); ){
                Block b = Plant.of(t.charAt(i));
                if(b.size == 2){ all.add(Rig.put(b, ox + i, y, 0)); i += 2; }
                else{ all.add(Rig.put(b, ox + i, y, 0)); all.add(Rig.put(b, ox + i, y + 1, 0)); i++; }
            }
        }
        int[][] nodes = {{-3, 3}, {-3, 9}, {-3, 14}, {19, 3}, {20, 7}, {19, 16}, {4, -3}, {13, -3}, {4, 20 + gap}, {13, 20 + gap}};
        for(int[] p : nodes) all.add(Rig.put(Blocks.powerNodeLarge, ox + p[0], oy + p[1], 0));
        for(int i = 0; i < nodes.length; i++) for(int k = 0; k < i; k++){
            Building a = world.build(ox + nodes[i][0], oy + nodes[i][1]), b = world.build(ox + nodes[k][0], oy + nodes[k][1]);
            if(a.dst(b) < 14 * tilesize && a.power.links.size < 4 && b.power.links.size < 4) a.configureAny(b.pos());
        }
        for(Building b : all) if(b.block != Blocks.powerNodeLarge) b.placed();
        if(fill.equals("mender")) for(int g = 0; g < gap; g++) for(int i = 0; i < 18; i++) Rig.put(Blocks.mender, ox + i, oy + 8 + g, 0).placed();
        if(fill.equals("wall")) for(int g = 0; g < gap; g++) for(int i = 0; i < 18; i++) Rig.put(Blocks.titaniumWall, ox + i, oy + 8 + g, 0);
        Rig.put(Blocks.powerSource, ox - 5, oy + 9, 0).placed();
        plant = all;
    }
}
