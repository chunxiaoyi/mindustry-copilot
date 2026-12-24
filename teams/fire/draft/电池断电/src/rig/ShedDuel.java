package rig;

import arc.math.*;
import arc.struct.*;
import claudectl.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;

import static mindustry.Vars.*;
import static rig.Yard.*;

/** The same overloaded base with nobody, with the teller and with the actor. key=value: base=big|small seeds= first= secs= kill=(second one reactor is lost) bats=0 (no battery anywhere) sun=(panels beside the reactors) load=(percent of supply) cells=(percent of the usual batteries) v=1 */
public class ShedDuel{
    static ObjectMap<String, String> arg = new ObjectMap<>();
    static int n(String k, int d){ return arg.containsKey(k) ? Integer.parseInt(arg.get(k)) : d; }

    static final Seq<Building> keep = new Seq<>(), reactors = new Seq<>(), extra = new Seq<>(), all = new Seq<>(), cells = new Seq<>();
    static float supply, asked;
    static Building house;

    public static void main(String[] a) throws Exception{
        for(String s : a) arg.put(s.substring(0, s.indexOf('=')), s.substring(s.indexOf('=') + 1));
        boot();
        int secs = n("secs", 240), from = n("first", 1);
        String base = arg.get("base", "big");
        System.out.println(String.join(" ", a));
        String[] modes = arg.get("modes", "none,tell,act").split(",");
        FloatSeq[][] sums = new FloatSeq[modes.length][5];
        for(int m = 0; m < modes.length; m++) for(int k = 0; k < 5; k++) sums[m][k] = new FloatSeq();
        for(int seed = from; seed < from + n("seeds", 5); seed++) for(int m = 0; m < modes.length; m++){
            String mode = modes[m];
            build(base, seed, mode.equals("none") ? null : mode);
            for(int i = 0; i < 600; i++){ tick(); for(Building r : reactors) if(r instanceof ImpactReactor.ImpactReactorBuild q) q.warmup = 1f; }
            made.clear(); calls = 0; callTicks.clear();
            int served = 0, first = -1, said = -1; float low = 1f; double share = 0;
            int most = 0;
            for(int i = 0; i < secs * 60; i++){
                if(i == 60 * 20) for(Building b : extra) on(b);
                if(n("kill", 0) > 0 && i == 60 * n("kill", 0)) state.rules.reactorExplosions = n("boom", 0) == 1;
                if(n("kill", 0) > 0 && i == 60 * n("kill", 0)) reactors.peek().kill();
                if(n("kill", 0) > 0 && i >= 60 * n("kill", 0)) keep.remove(reactors.peek());
                tick();
                boolean ok = true; float sum = 0;
                for(Building b : keep){ ok &= served(b); sum += Math.min(1f, b.power.status); }
                share += sum / keep.size;
                if(ok) served++; else if(first < 0) first = i / 60;
                if(said < 0 && mode.equals("none") == false && told() != null) said = i / 60;
                for(Building r : reactors) if(r instanceof ImpactReactor.ImpactReactorBuild q) low = Math.min(low, q.warmup);
                if(i % 60 == 0) most = Math.max(most, all.count(b -> b.power.graph != house.power.graph));
                if(n("v", 0) == 1 && i % 600 == 0) System.out.println("   " + i / 60 + "s charge " + pct(cells.first().power.status) + " need " + (int)(cells.first().power.graph.getLastScaledPowerOut() * 60) + " made " + (int)(cells.first().power.graph.getLastScaledPowerIn() * 60) + " off " + all.count(b -> b.power.graph != house.power.graph) + " items " + total());
            }
            int up = reactors.count(r -> r.isValid() && ((PowerGenerator.GeneratorBuild)r).productionEfficiency > 0.8f);
            int items = total();
            sums[m][0].add(served / 3600f); sums[m][1].add(up); sums[m][2].add(items); sums[m][4].add(calls); sums[m][3].add((float)(share / (secs * 60)) * 100);
            System.out.printf("  seed %d %-4s all protected at full power %.2f of %.2f min, mean %.1f%%; reactors %d/%d (lowest warm-up %.2f); items %d; first dip at %ss, told at %ss; most off %d of %d, settings %d (peak %d/6s)%s%n", seed, mode, served / 3600f, secs / 60f, share / (secs * 60) * 100, up, reactors.size, low, items, first < 0 ? "-" : first + "", said < 0 ? "-" : said + "", most, all.size, calls, peak(360), Peek.errors() > 0 ? " ERRORS" : "");
            if(n("v", 0) == 1 && !mode.equals("none")) System.out.println(Peek.diary(n("d", 12)));
        }
        for(int m = 0; m < modes.length; m++) System.out.printf("%-4s | full power, minutes: median %.2f worst %.2f | mean power of the protected: median %.1f%% worst %.1f%% | reactors up: %d | items: median %d worst %d, all %d | settings: median %d most %d%n", modes[m], med(sums[m][0]), min(sums[m][0]), med(sums[m][3]), min(sums[m][3]), (int)sums[m][1].sum(), (int)med(sums[m][2]), (int)min(sums[m][2]), (int)sums[m][2].sum(), (int)med(sums[m][4]), (int)-min(neg(sums[m][4])));
        System.out.println("switchboard: mean " + Peek.sum / Math.max(1, Peek.runs) + " ns a tick, worst " + Peek.worst / 1000 + " us; over 3 ms at " + Peek.slow);
        System.exit(0);
    }

    static String pct(float f){ return (int)(f * 100) + "%"; }
    static float med(FloatSeq l){ FloatSeq c = new FloatSeq(l); c.sort(); return c.get(c.size / 2); }
    static float min(FloatSeq l){ float m = Float.MAX_VALUE; for(int i = 0; i < l.size; i++) m = Math.min(m, l.get(i)); return m; }

    static FloatSeq neg(FloatSeq l){ FloatSeq c = new FloatSeq(); for(int i = 0; i < l.size; i++) c.add(-l.get(i)); return c; }
    static float use(Building b){ return b.block.consPower == null ? 0 : b.block.consPower.usage * 60f; }

    /** Nodes in a field with six places each, wired as a tree with some loops; what goes where is drawn by lot. */
    static void build(String base, int seed, String mode){
        fresh(190, 150, seed, mode);
        Rand r = new Rand(seed * 77L);
        keep.clear(); reactors.clear(); extra.clear(); all.clear(); cells.clear();
        boolean big = base.equals("big");
        int w = big ? 4 : 3, h = big ? 5 : 4, x0 = 60, y0 = 20;
        Building[][] n = new Building[w][h];
        for(int i = 0; i < w; i++) for(int j = 0; j < h; j++) n[i][j] = node(x0 + 7 + i * 15, y0 + 5 + j * 12);
        for(int i = 0; i < w; i++) for(int j = 0; j < h; j++){
            //every node hangs on the one before it in one direction, some on both
            boolean left = i > 0 && (j == 0 || r.chance(0.5f)), down = j > 0 && !left;
            if(i > 0 && j > 0 && r.chance(0.3f)) left = down = true;
            if(left) link(n[i][j], n[i - 1][j]);
            if(down) link(n[i][j], n[i][j - 1]);
        }
        //the power house on the left
        house = node(54, y0 + 5);
        link(house, n[0][0]);
        supply = 0;
        if(big){
            for(int i = 0; i < 2; i++){
                Building q = work(Blocks.impactReactor, 42, 12 + i * 10, true);
                link(house, q);
                reactors.add(q);
                keep.add(q);
                supply += 130 * 60;
                ((ImpactReactor.ImpactReactorBuild)q).warmup = 1f;
            }
            int k = 2 + r.random(2);
            for(int i = 0; i < k; i++){
                Building b = Rig.put(Blocks.batteryLarge, 52, 34 + i * 3, 0);
                cells.add(b);
            }
            link(house, cells.first());
        }else{
            for(int i = 0; i < 6; i++) Rig.put(Blocks.largeSolarPanel, 32 + i * 3, 10, 0);
            Building p = node(49, 10);
            link(p, house);
            for(int i = 0; i < 16; i++){
                //two rows with a row of coal between them, touching each other
                Building g = Rig.put(Blocks.combustionGenerator, 42 + i % 8, i < 8 ? 24 : 26, 0);
                if(i < 8) Rig.put(Blocks.itemSource, 42 + i, 25, 0).configureAny(Items.coal);
                if(i % 8 == 0) link(house, g);
            }
            supply = (6 * 1.6f + 16f) * 60f;
            int k = 4 + r.random(5);
            for(int i = 0; i < k; i++) cells.add(Rig.put(Blocks.battery, 46 + i, 32, 0));
            link(house, cells.first());
        }
        float full = r.random(0.6f, 1f) * n("cells", 100) / 100f;
        for(Building c : cells) charge(c, Math.min(full, 1f));

        for(int i = 0; i < n("sun", 0); i++) Rig.put(Blocks.largeSolarPanel, 61 + i % 14 * 3, 81 + i / 14 * 3, 0);
        if(n("sun", 0) > 0){ link(n[0][h - 1], world.build(64, 81)); supply += n("sun", 0) * 96; }
        if(n("bats", 1) == 0) unlink(house, cells.first());

        IntSeq places = new IntSeq();
        for(int i = 0; i < w * h * 6; i++) places.add(i);
        for(int i = places.size - 1; i > 0; i--) { int k = r.random(i), t = places.get(k); places.set(k, places.get(i)); places.set(i, t); }
        asked = 0;
        for(Building q : reactors) asked += use(q);
        Block[] must = big ? new Block[]{Blocks.mendProjector, Blocks.mendProjector, Blocks.mendProjector, Blocks.mendProjector, Blocks.rotaryPump, Blocks.rotaryPump, Blocks.rotaryPump, Blocks.rotaryPump, Blocks.lancer, Blocks.lancer, Blocks.forceProjector, Blocks.repairPoint}
            : new Block[]{Blocks.mender, Blocks.mender, Blocks.mender, Blocks.mender, Blocks.mendProjector, Blocks.rotaryPump, Blocks.rotaryPump, Blocks.arc, Blocks.repairPoint};
        for(Block b : must){
            int[] at = spot(places.pop(), w, x0, y0);
            Building m = Rig.put(b, at[0] + 1 + (b.size - 1) / 2, at[1] + 1 + (b.size - 1) / 2, 0);
            if(b == Blocks.rotaryPump) Rig.put(Blocks.wave, m.tile.x + 2, m.tile.y, 0);
            wire(m, n, at, r);
            keep.add(m);
            asked += b == Blocks.lancer || b == Blocks.arc || b == Blocks.repairPoint ? 0 : use(m);
        }
        Block[] some = big ? new Block[]{Blocks.plastaniumCompressor, Blocks.plastaniumCompressor, Blocks.phaseWeaver, Blocks.phaseWeaver, Blocks.surgeSmelter, Blocks.surgeSmelter, Blocks.siliconCrucible, Blocks.siliconSmelter, Blocks.laserDrill}
            : new Block[]{Blocks.siliconSmelter, Blocks.siliconSmelter, Blocks.siliconSmelter, Blocks.kiln, Blocks.kiln, Blocks.pyratiteMixer, Blocks.laserDrill, Blocks.cryofluidMixer, Blocks.pneumaticDrill};
        float goal = supply * n("load", 120) / 100f;
        while(asked < goal && places.size > 0){
            Block b = some[r.random(some.length - 1)];
            if(b == Blocks.pneumaticDrill) b = Blocks.laserDrill;
            int[] at = spot(places.pop(), w, x0, y0);
            if(b == Blocks.laserDrill) for(int x = 0; x < 5; x++) for(int y = 0; y < 5; y++) world.tile(at[0] + x, at[1] + y).setOverlay(Blocks.oreTitanium);
            boolean now = asked < supply * 0.93f || b == Blocks.laserDrill;
            Building m = work(b, at[0], at[1], now);
            if(!now) extra.add(m);
            all.add(m);
            wire(m, n, at, r);
            //somebody put a battery right beside it
            if(r.chance(0.05f) && n("bats", 1) == 1){
                Building c = Rig.put(Blocks.battery, m.tile.x + b.size / 2 + 1, m.tile.y, 0);
                charge(c, full);
            }
            asked += use(m);
        }
    }

    static int[] spot(int i, int w, int x0, int y0){
        int node = i / 6, k = i % 6;
        return new int[]{x0 + node % w * 15 + k % 3 * 5, y0 + node / w * 12 + k / 3 * 7, node % w, node / w};
    }

    static void wire(Building m, Building[][] n, int[] at, Rand r){
        link(n[at[2]][at[3]], m);
        if(!r.chance(0.2f)) return;
        //a second line to the next node, as it happens when nodes are put down later
        for(Building[] l : n) for(Building o : l) if(o != n[at[2]][at[3]] && ((PowerNode)o.block).linkValid(o, m) && o.power.links.size < 12){
            link(o, m);
            return;
        }
    }
}
