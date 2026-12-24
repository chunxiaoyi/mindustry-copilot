package rig;

import arc.math.geom.*;
import arc.struct.*;
import claudectl.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;

import java.util.*;

import static mindustry.Vars.*;
import static rig.Yard.*;

/** One check per rule. Arguments: names of the checks to run, none for all; v prints the diary of each. */
public class ShedTest{
    static int bad;
    static boolean v;
    static final Seq<String> only = new Seq<>();

    static void say(String what, boolean ok, String how){
        if(!ok) bad++;
        System.out.println((ok ? "ok    " : "FAIL  ") + what + (how.isEmpty() ? "" : "   [" + how + "]"));
    }

    interface Check{ void run(); }

    static void check(String name, Check c){
        if(only.any() && !only.contains(name)) return;
        try{
            c.run();
        }catch(Throwable t){
            t.printStackTrace(System.out);
            say(name + " threw " + t, false, "");
        }
        if(Peek.errors() % 100 > 0) say(name + ": errors in the switchboard", false, Peek.diary(5));
        if(v) System.out.println(Peek.diary(25) + "    " + shed.line());
    }

    /** A small base: panels, batteries, things that must run and factories. */
    static class Base{
        Seq<Building> suns = new Seq<>(), cells = new Seq<>(), keep = new Seq<>(), work = new Seq<>(), nodes = new Seq<>();
        Building hub, side;
        Building at(Building b, Building node){ link(node, b); return b; }
    }

    /** supply in units a second (large panels give 96), n factories of 180 a second */
    static Base base(String mode, int panels, int n, float charge, int batteries){
        fresh(110, 90, 7, mode);
        Base s = new Base();
        s.hub = node(40, 40);
        s.side = node(52, 40);
        s.nodes.add(s.hub, s.side);
        link(s.hub, s.side);
        Building before = null;
        for(int i = 0; i < panels; i++){
            Building p = Rig.put(Blocks.largeSolarPanel, 28 + i % 8 * 3, 70 + i / 8 * 3, 0);
            s.suns.add(p);
        }
        Building top = node(34, 54);
        s.nodes.add(top);
        link(s.hub, top);
        //panels touch each other, but only what makes power conducts: they are one lump
        link(top, Rig.put(Blocks.powerNodeLarge, 28, 67, 0));
        for(int i = 0; i < batteries; i++){
            Building b = Rig.put(Blocks.battery, 30 + i, 44, 0);
            charge(b, charge);
            s.cells.add(b);
        }
        link(s.hub, s.cells.first());
        Building m = Rig.put(Blocks.mendProjector, 30, 34, 0), l = Rig.put(Blocks.lancer, 33, 34, 0), pump = Rig.put(Blocks.rotaryPump, 36, 34, 0), rep = Rig.put(Blocks.repairPoint, 39, 34, 0);
        for(Building b : new Building[]{m, l, pump, rep}){ link(s.hub, b); s.keep.add(b); }
        for(int i = 0; i < n; i++){
            Building w = work(Blocks.plastaniumCompressor, 46 + i % 3 * 5, i < 6 ? 28 + i / 3 * 5 : 44 + (i - 6) / 3 * 5, true);
            s.work.add(w);
            link(s.side, w);
        }
        return s;
    }

    static float need(Building b){ return b.power.graph.getLastScaledPowerOut() * 60f; }

    public static void main(String[] a) throws Exception{
        for(String s : a) if(s.equals("v")) v = true; else only.add(s);
        boot();
        check("surplus", () -> {
            Base s = base("act", 24, 5, 1f, 4);
            run(300);
            say("steady surplus: silent for 5 minutes", told() == null && calls == 0, "needs " + (int)need(s.hub) + "/s, settings " + calls);
        });
        check("dip", () -> {
            for(String mode : new String[]{"tell", "act"}){
                Base s = base(mode, 24, 5, 1f, 16);
                run(20);
                boolean told = false;
                float least = 1f;
                //five seconds with twice of what is there, five times
                Building big = null;
                for(int k = 0; k < 5; k++){
                    for(int i = 0; i < 300; i++){
                        s.cells.each(c -> c.power.status = Math.max(0, c.power.status - 0.0016f));
                        tick();
                        told |= told() != null;
                        least = Math.min(least, s.cells.first().power.status);
                    }
                    for(int i = 0; i < 900; i++){ tick(); told |= told() != null; }
                    s.cells.each(c -> c.power.status = 1f);
                }
                say("dips of 5 s (" + mode + "): silent", !told && calls == 0, "batteries down to " + (int)(least * 100) + "%, settings " + calls);
            }
        });
        check("volley", () -> {
            //a real one: lancers that charge, on a grid whose batteries bridge it
            Base s = base("act", 24, 5, 1f, 10);
            Seq<Building> guns = new Seq<>();
            for(int i = 0; i < 8; i++){ Building g = Rig.put(Blocks.lancer, 32 + i % 4 * 2, 30 - i / 4 * 2, 0); link(s.hub, g); guns.add(g); }
            run(20);
            boolean told = false;
            float least = 1f;
            for(int k = 0; k < 4; k++){
                Unit u = UnitTypes.dagger.create(Team.crux);
                u.set(35 * 8, 18 * 8); u.add();
                u.health = 1e5f;
                for(int i = 0; i < 60 * 5; i++){ tick(); told |= told() != null; least = Math.min(least, s.cells.first().power.status); }
                u.remove();
                for(int i = 0; i < 60 * 10; i++){ tick(); told |= told() != null; }
            }
            say("volleys of 8 lancers: silent", !told && calls == 0, "batteries down to " + (int)(least * 100) + "%");
        });
        check("drain", () -> {
            for(int cells : new int[]{8, 16, 40}){
                Base s = base("tell", 8, 7, 1f, cells);
                float when = -1, empty = -1;
                int needs = 0; String text = "";
                double last = 0;
                for(int i = 0; i < 60 * 600 && empty < 0; i++){
                    tick();
                    if(told() != null){ if(when < 0){ when = i / 60f; } text = told().what; needs = Math.max(needs, Auto.board.all(Board.Kind.TELL).size); }
                    if(s.cells.first().power.status < 0.001f && i > 60) empty = i / 60f;
                }
                say("slow drain, " + cells + " batteries: told at least 20 s before empty, one need", when >= 0 && empty - when >= 20 && needs == 1, "told " + (int)(empty - when) + " s before, at " + (int)when + " s; " + text);
                run(20);
                say("still told while it is empty, no setting sent", told() != null && calls == 0, told() == null ? "" : told().what);
                for(int i = 0; i < 4; i++) off(s.work.get(i));
                run(12);
                say("lapses when it is over", told() == null, shed.line());
            }
        });
        check("act", () -> {
            Base s = base("act", 8, 7, 1f, 16);
            TreeSet<String> before = wiring();
            boolean served = true; int most = 0;
            for(int i = 0; i < 60 * 240; i++){
                tick();
                for(Building b : s.keep) if(i > 120 && !served(b)) served = false;
                most = Math.max(most, s.work.count(w -> w.power.graph != s.hub.power.graph));
            }
            say("act: factories go, pump, turret, mender, repair point stay", served && most > 0 && s.keep.count(b -> b.power.graph == s.hub.power.graph) == 4, most + " of 7 factories off, " + calls + " settings, charge " + (int)(s.cells.first().power.status * 100) + "%");
            say("no more than needed", most == 5 || most == 4, "needs " + (int)need(s.hub) + "/s of " + (int)(s.hub.power.graph.getLastScaledPowerIn() * 60));
            for(int i = 0; i < 24; i++) Rig.put(Blocks.largeSolarPanel, 28 + i % 8 * 3, 73 + i / 8 * 3, 0);
            float back = -1;
            for(int i = 0; i < 60 * 240 && back < 0; i++){ tick(); if(wiring().equals(before)) back = i / 60f; }
            say("after more generators the wiring is exactly as before", wiring().equals(before), "after " + (int)back + " s, " + calls + " settings, at most " + peak(360) + " in 6 s");
            run(60);
            say("and it stays that way", wiring().equals(before) && told() == null, shed.line());
        });
        check("two", () -> {
            Base s = base("act", 4, 4, 1f, 8);
            for(Building w : s.work){ link(s.side, w); if(w.dst(s.hub) < 15 * 8) link(s.hub, w); }
            Building m = Rig.put(Blocks.mendProjector, 60, 40, 0);
            link(s.side, m);
            s.keep.add(m);
            TreeSet<String> before = wiring();
            run(90);
            int off = s.work.count(w -> w.power.graph != s.hub.power.graph);
            boolean clean = true;
            for(Building w : s.work) if(w.power.graph != s.hub.power.graph && w.power.links.size > 0) clean = false;
            say("machines on two nodes: both links go", off > 0 && clean && s.keep.count(Yard::served) == 5, off + " off, " + calls + " settings");
            shed.set("tell");
            run(10);
            say("set tell: all links back", wiring().equals(before), "");
            shed.set("act");
        });
        check("chain", () -> {
            Base s = base("act", 4, 2, 1f, 16);
            //nodes behind each other, a factory at each, the last one with a mender
            Building n1 = node(66, 40), n2 = node(66, 52), n3 = node(66, 64), n4 = node(80, 40);
            link(s.side, n1); link(n1, n2); link(n2, n3); link(n1, n4);
            Building w1 = work(Blocks.plastaniumCompressor, 70, 45, true), w2 = work(Blocks.plastaniumCompressor, 70, 55, true), w3 = work(Blocks.plastaniumCompressor, 70, 62, true), w4 = work(Blocks.plastaniumCompressor, 84, 36, true), w5 = work(Blocks.plastaniumCompressor, 84, 44, true);
            link(n1, w1); link(n2, w2); link(n3, w3); link(n4, w4); link(n4, w5);
            Building m = Rig.put(Blocks.mendProjector, 60, 66, 0);
            link(n3, m);
            s.keep.add(m);
            TreeSet<String> before = wiring();
            boolean served = true;
            for(int i = 0; i < 60 * 120; i++){ tick(); if(i > 120) for(Building b : s.keep) served &= served(b); }
            say("nodes in a chain with a mender at its end: the mender keeps its power", served && calls > 0, calls + " settings, off " + s.work.count(w -> w.power.graph != s.hub.power.graph) + "+" + Seq.with(w1, w2, w3, w4, w5).count(w -> w.power.graph != s.hub.power.graph));
            Peek.stop(shed);
            run(8);
            say("stop() puts all links back", wiring().equals(before), "at most " + peak(360) + " settings in 6 s");
        });
        check("touch", () -> {
            Base s = base("act", 4, 3, 1f, 8);
            //touches a battery that hangs on the grid: its link can go, but it stays on
            Building w = work(Blocks.plastaniumCompressor, 60, 45, true);
            Building b = Rig.put(Blocks.battery, w.tile.x + 2, w.tile.y, 0);
            link(s.side, w);
            link(s.side, Rig.put(Blocks.battery, w.tile.x + 3, w.tile.y, 0));
            run(90);
            say("a machine that touches a battery is left alone", w.power.graph == s.hub.power.graph && w.power.links.contains(s.side.pos()), calls + " settings");
        });
        check("diode", () -> {
            for(String mode : new String[]{"tell", "act"}){
                Base s = base(mode, 24, 5, 1f, 8);
                //a second grid behind a diode, without generators, that lives from the first one
                Building b1 = Rig.put(Blocks.battery, 20, 50, 0), d = Rig.put(Blocks.diode, 20, 51, 1), b2 = Rig.put(Blocks.battery, 20, 52, 0);
                Building n = node(26, 48), n2 = node(20, 60);
                link(s.hub, n); link(n, b1); link(n2, b2);
                charge(b1, 1f); charge(b2, 1f);
                Building w = work(Blocks.plastaniumCompressor, 24, 58, true), m = Rig.put(Blocks.mendProjector, 14, 60, 0);
                link(n2, w); link(n2, m);
                run(120);
                boolean silent = told() == null && calls == 0;
                String how = "grid behind it charged " + (int)(b2.power.status * 100) + "%";
                say("diode between two grids, enough power (" + mode + "): silent", silent, how);
                //now the second one uses more than comes through
                for(int i = 0; i < 6; i++) link(n2, work(Blocks.phaseWeaver, 9 + i % 3 * 5, 66 + i / 3 * 5, true));
                int before = s.work.count(x -> x.power.graph == s.hub.power.graph);
                boolean said = false;
                for(int i = 0; i < 60 * 90; i++){ tick(); if(told() != null) said = true; }
                say("diode, the grid behind it runs dry (" + mode + "): told" + (mode.equals("act") ? ", cut there, the mender runs" : ""), said && (mode.equals("tell") ? calls == 0 : calls > 0 && served(m)), calls + " settings, first grid keeps " + s.work.count(x -> x.power.graph == s.hub.power.graph) + "/" + before + " factories");
            }
            //a diode without any battery: the game divides zero by zero
            Base s = base("act", 24, 5, 1f, 1);
            Building p1 = Rig.put(Blocks.largeSolarPanel, 10, 50, 0), d = Rig.put(Blocks.diode, 12, 50, 0), n = Rig.put(Blocks.powerNode, 13, 50, 0);
            Building m = Rig.put(Blocks.mender, 15, 50, 0);
            link(n, m);
            run(30);
            say("diode without batteries: no nonsense", told() == null && calls == 0, "game's own balance " + p1.power.graph.getPowerBalance());
        });
        check("person", () -> {
            Base s = base("act", 8, 7, 1f, 8);
            TreeSet<String> before = wiring();
            run(60);
            Building off = s.work.find(w -> w.power.graph != s.hub.power.graph);
            String gone = null;
            for(String l : before) if(!wiring().contains(l) && l.endsWith(">" + off.tile.x + "," + off.tile.y)) gone = l;
            Building n = off == null ? null : s.nodes.find(x -> x.dst(off) < 20 * 8 && before.contains(x.tile.x + "," + x.tile.y + ">" + off.tile.x + "," + off.tile.y));
            link(n, off);
            boolean stays = true;
            for(int i = 0; i < 60 * 120; i++){ tick(); stays &= n.power.links.contains(off.pos()); }
            say("a person links a machine again: it is left alone", stays, gone + ", " + s.work.count(w -> w.power.graph != s.hub.power.graph) + " others off");
        });
        check("other", () -> {
            Base s = base("act", 8, 7, 1f, 8);
            TreeSet<String> before = wiring();
            run(60);
            Building off = s.work.find(w -> w.power.graph != s.hub.power.graph);
            //somebody gives it another line instead
            Building n = node(off.tile.x + 8, off.tile.y);
            link(n, off); link(n, s.side);
            run(20);
            TreeSet<String> now = wiring();
            boolean own = true;
            for(String l : before) if(l.endsWith(">" + off.tile.x + "," + off.tile.y)) own &= now.contains(l);
            say("a person gives it another line: ours comes back, no fight", own && off.power.graph == s.hub.power.graph, "");
        });
        check("third", () -> {
            Base s = base("act", 8, 7, 1f, 4);
            Seq<Building> extra = new Seq<>();
            ObjectIntMap<Building> times = new ObjectIntMap<>();
            ObjectSet<Building> out = new ObjectSet<>();
            for(int i = 0; i < 24; i++) extra.add(Rig.put(Blocks.solarPanel, 80, 40 + i, 0));
            //the supply comes and goes every 40 s
            Building sun = Rig.put(Blocks.powerSource, 30, 50, 0);
            for(int k = 0; k < 6; k++){
                link(sun, s.hub);
                for(int i = 0; i < 60 * 60; i++) tick();
                unlink(sun, s.hub);
                for(int i = 0; i < 60 * 40; i++){
                    tick();
                    for(Building w : s.work) if(w.power.graph != s.hub.power.graph){ if(out.add(w)) times.increment(w); }else out.remove(w);
                }
                for(Building w : s.work) if(w.power.graph == s.hub.power.graph) out.remove(w);
            }
            int most = 0;
            for(var e : times) most = Math.max(most, e.value);
            say("supply that comes and goes for 10 minutes: no machine more than twice in 5 minutes", most <= 4 && most >= 2, "at most " + most + " times each in 10 min, " + calls + " settings");
        });
        check("refused", () -> {
            Base s = base("act", 8, 7, 1f, 4);
            TreeSet<String> before = wiring();
            //the server takes back the first three settings a moment later
            Seq<int[]> undo = new Seq<>();
            int seen = 0, refused = 0;
            for(int i = 0; i < 60 * 120; i++){
                tick();
                if(calls > seen && refused < 3){
                    for(String l : before) if(!wiring().contains(l) && l.startsWith("52,40>") && refused < 3 && !undo.contains(u -> l.equals("52,40>" + u[0] + "," + u[1]))){
                        String[] q = l.substring(6).split(",");
                        undo.add(new int[]{Integer.parseInt(q[0]), Integer.parseInt(q[1]), i + 10});
                        refused++;
                    }
                }
                seen = calls;
                for(int[] u : undo) if(u[2] == i) link(s.side, world.build(u[0], u[1]));
            }
            int off = s.work.count(w -> w.power.graph != s.hub.power.graph);
            say("three settings refused by the server: tried again, no machine written off", off >= 4 && calls < 20 && s.keep.count(Yard::served) == 4, off + " off, " + calls + " settings");
        });
        check("refusedback", () -> {
            Base s = base("act", 8, 7, 1f, 4);
            TreeSet<String> before = wiring();
            run(60);
            Seq<Building> off = s.work.select(w -> w.power.graph != s.hub.power.graph);
            Peek.stop(shed);
            for(int i = 0; i < 12; i++) tick();
            boolean at = wiring().equals(before);
            //a fifth of a second later the server takes two of them back
            unlink(s.side, off.get(0)); unlink(s.side, off.get(1));
            run(12);
            say("stop() while the server refuses two of them: sent again until all are back", at && wiring().equals(before), calls + " settings, " + off.size + " were off");
        });
        check("rebuilt", () -> {
            Base s = base("act", 8, 7, 1f, 4);
            TreeSet<String> before = wiring();
            run(60);
            int off = s.work.count(w -> w.power.graph != s.hub.power.graph);
            Building gone = s.work.find(w -> w.power.graph != s.hub.power.graph);
            int x = s.side.tile.x, y = s.side.tile.y, mx = gone.tile.x, my = gone.tile.y;
            Seq<Building> on = s.work.select(w -> w.power.graph == s.hub.power.graph);
            s.side.tile.remove();
            gone.tile.remove();
            run(20);
            //rebuilt with the links it had when it was hit
            s.side = node(x, y);
            link(s.side, s.hub);
            on.each(w -> link(s.side, w));
            Building again = Rig.put(gone.block, mx, my, 0);
            for(int i = 0; i < 24; i++) Rig.put(Blocks.largeSolarPanel, 28 + i % 8 * 3, 73 + i / 8 * 3, 0);
            run(120);
            say("node and machine destroyed while links are off, then rebuilt: all links are back", off > 0 && wiring().equals(before) && again.power.graph == s.hub.power.graph, off + " were off");
        });
        check("filled", () -> {
            Base s = base("act", 8, 7, 1f, 4);
            TreeSet<String> before = wiring();
            run(60);
            int free = ((PowerNode)s.side.block).maxNodes - s.side.power.links.size;
            Seq<Building> more = new Seq<>();
            for(int i = 0; i < free; i++){ Building m = Rig.put(Blocks.battery, 64, 34 + i, 0); more.add(m); }
            for(Building m : more) if(s.side.power.links.size < 15) s.side.configureAny(m.pos());
            for(int i = 0; i < 24; i++) Rig.put(Blocks.largeSolarPanel, 28 + i % 8 * 3, 73 + i / 8 * 3, 0);
            run(150);
            int was = calls;
            run(30);
            String t = "";
            for(Board.Need q : Peek.board().all(Board.Kind.TELL)) if(q.key.contains(":link:")) t = q.what;
            say("somebody filled the node meanwhile: told, nothing sent in vain", !t.isEmpty() && calls == was, t);
            more.each(m -> unlink(s.side, m));
            run(90);
            say("a line is free again: back as before", wiring().equals(before), calls + " settings");
        });
        check("erekir", () -> {
            fresh(110, 90, 7, "act");
            for(int i = 0; i < 8; i++) Rig.put(Blocks.largeSolarPanel, 20 + i * 3, 40, 0);
            Building cell = Rig.put(Blocks.beamTower, 46, 40, 0); 
            charge(cell, 0.3f);
            Building n1 = Rig.put(Blocks.beamNode, 46, 48, 0), n2 = Rig.put(Blocks.beamNode, 46, 57, 0);
            Seq<Building> f = new Seq<>();
            f.add(work(Blocks.siliconArcFurnace, 49, 46, true));
            f.add(work(Blocks.siliconArcFurnace, 38, 46, true));
            f.add(work(Blocks.siliconArcFurnace, 49, 55, true));
            Rig.put(Blocks.regenProjector, 40, 57, 0);
            String t = "";
            for(int i = 0; i < 60 * 200; i++){ tick(); if(told() != null) t = told().what; }
            if(v) System.out.println("grid " + cell.power.graph.all + " need " + need(cell) + " made " + cell.power.graph.getLastScaledPowerIn() * 60 + " stored " + cell.power.graph.getLastPowerStored() + " eff " + f.map(x -> x.efficiency + " " + x.power.graph.all.size));
            say("beams can't be switched: told, nothing sent", !t.isEmpty() && calls == 0 && cell.power.graph == f.first().power.graph, t);
        });
        check("stop", () -> {
            Base s = base("act", 1, 12, 1f, 30);
            TreeSet<String> before = wiring();
            int off = 0;
            for(int i = 0; i < 60 * 300; i++){ tick(); off = Math.max(off, s.work.count(w -> w.power.graph != s.hub.power.graph)); }
            Peek.stop(shed);
            int i = 0;
            while(!wiring().equals(before) && i++ < 60 * 30) tick();
            say("stop() restores", off > 0 && wiring().equals(before), off + " machines were off, back after " + i / 60f + " s, at most " + peak(360) + " settings in 6 s, " + peak(60) + " in one");
        });
        check("map", () -> {
            Base s = base("act", 8, 7, 1f, 8);
            run(60);
            int had = s.work.count(w -> w.power.graph != s.hub.power.graph);
            fresh(110, 90, 7, "act");
            run(30);
            say("another map: forgets, a map without power is quiet", had > 0 && told() == null && calls == 0, shed.line());
        });
        check("source", () -> {
            Base s = base("act", 1, 7, 1f, 4);
            link(Rig.put(Blocks.powerSource, 30, 50, 0), s.hub);
            run(60);
            say("endless source: silent", told() == null && calls == 0, shed.line());
            s = base("act", 1, 7, 0f, 4);
            Team.sharded.rules().cheat = true;
            run(60);
            say("team that cheats: silent", told() == null && calls == 0, shed.line());
            Team.sharded.rules().cheat = false;
            s = base("act", 24, 3, 1f, 4);
            link(Rig.put(Blocks.powerVoid, 30, 50, 0), s.hub);
            run(60);
            say("grid with a power void: silent", told() == null && calls == 0, shed.line());
        });
        check("tiny", () -> {
            Base s = base("act", 24, 5, 1f, 4);
            for(int i = 0; i < 6; i++){
                Building p = Rig.put(Blocks.solarPanel, 10 + i * 6, 24, 0), n = Rig.put(Blocks.powerNode, 12 + i * 6, 24, 0), m = Rig.put(Blocks.mender, 12 + i * 6, 26, 0);
                link(n, p); link(n, m);
                Rig.put(Blocks.laserDrill, 12 + i * 6, 20, 0);
            }
            run(60);
            say("six tiny starved grids beside a healthy one: silent", told() == null && calls == 0, shed.line());
        });
        check("fuel", () -> {
            Base s = base("act", 0, 0, 1f, 4);
            //a pyratite mixer feeds a combustion generator over a belt; eight others feed nobody
            Building mix = work(Blocks.pyratiteMixer, 60, 50, true);
            works.clear();
            for(int i = 0; i < 6; i++) Rig.put(Blocks.conveyor, mix.tile.x + 2 + i, mix.tile.y, 0);
            Building gen = Rig.put(Blocks.combustionGenerator, mix.tile.x + 8, mix.tile.y, 0);
            Building n = node(58, 46);
            link(s.side, n); link(n, mix); link(n, gen);
            for(int i = 0; i < 8; i++){ Building w = work(Blocks.pyratiteMixer, 47 + i % 4 * 4, i < 4 ? 30 : 34, true); link(s.side, w); s.work.add(w); }
            run(200);
            int off = s.work.count(w -> w.power.graph != s.hub.power.graph);
            say("what makes the generators' fuel stays on, its twins don't", mix.power.graph == s.hub.power.graph && off == 8, off + " of 8 twins off, generator at " + ((PowerGenerator.GeneratorBuild)gen).productionEfficiency);
        });
        check("full", () -> {
            Base s = base("act", 10, 6, 1f, 16);
            state.teams.playerCores().first().items.set(Items.plastanium, 100);
            state.teams.playerCores().first().items.set(Items.phaseFabric, 100000);
            Building w = work(Blocks.phaseWeaver, 60, 46, true), o = Rig.put(Blocks.overdriveProjector, 50, 46, 0);
            link(s.side, w); link(s.side, o);
            Building f = Rig.put(Blocks.groundFactory, 62, 54, 0);
            f.configureAny(0);
            f.items.set(Items.silicon, 30); f.items.set(Items.lead, 30);
            link(s.side, f);
            run(90);
            say("overdrive and what the core is full of go first, units last", o.power.graph != s.hub.power.graph && w.power.graph != s.hub.power.graph && f.power.graph == s.hub.power.graph, s.work.count(x -> x.power.graph != s.hub.power.graph) + " others off");
        });
        check("reactor", () -> {
            Base s = base("act", 0, 0, 1f, 2);
            Building r = work(Blocks.impactReactor, 60, 60, true);
            s.nodes.add(node(58, 54));
            link(s.side, s.nodes.peek()); link(s.nodes.peek(), r);
            Building big = Rig.put(Blocks.batteryLarge, 27, 40, 0);
            link(s.hub, big);
            charge(big, 1f);
            ((ImpactReactor.ImpactReactorBuild)r).warmup = 1f;
            Building far = node(62, 40);
            link(s.side, far);
            for(int i = 0; i < 24; i++) s.work.add(work(Blocks.phaseWeaver, 70 + i % 6 * 5, i < 12 ? 12 + i / 6 * 5 : 26 + (i - 12) / 6 * 5, true));
            Building[] sub = {node(74, 23), node(88, 23), node(66, 28)};
            link(far, sub[2]); link(sub[2], sub[0]); link(sub[0], sub[1]);
            for(int i = 0; i < 24; i++) link(sub[i % 6 < 3 ? 0 : 1], s.work.get(i));
            float worst = 1f; boolean urgent = false;
            for(int i = 0; i < 60 * 240; i++){
                tick();
                if(told() != null) urgent |= told().urgency == 75;
                if(i > 60) worst = Math.min(worst, ((ImpactReactor.ImpactReactorBuild)r).warmup);
            }
            say("impact reactor on an overloaded grid: stays warm, urgency 75", worst > 0.98f && urgent && calls > 0, "lowest warm-up " + worst + ", " + s.work.count(x -> x.power.graph != s.hub.power.graph) + " of 24 off, " + calls + " settings, needs " + (int)need(s.hub));
        });
        check("timing", () -> {
            for(int round = 0; round < 2; round++){
                fresh(520, 420, 5, "act");
                Seq<Building> keep = new Seq<>(), smelters = new Seq<>();
                int w = 24, h = 16;
                Building[][] n = new Building[w][h];
                for(int i = 0; i < w; i++) for(int j = 0; j < h; j++){
                    n[i][j] = node(40 + i * 13, 40 + j * 13);
                    if(i > 0) link(n[i][j], n[i - 1][j]);
                    if(j > 0 && (i == 0 || i % 4 == 2)) link(n[i][j], n[i][j - 1]);
                    for(int k = 0; k < 11; k++){
                        int x = 40 + i * 13 - 5 + k % 4 * 3, y = 40 + j * 13 + (k < 4 ? -5 : k < 8 ? -2 : 3);
                        if(k == 5 || k == 6) continue;
                        Building m = Rig.put(k == 0 && j % 3 == 0 ? Blocks.mendProjector : Blocks.siliconSmelter, x, y, 0);
                        link(n[i][j], m);
                        (m.block == Blocks.siliconSmelter ? smelters : keep).add(m);
                    }
                }
                Building src = Rig.put(Blocks.powerSource, 33, 36, 0);
                float old = ((mindustry.world.blocks.sandbox.PowerSource)Blocks.powerSource).powerProduction;
                ((mindustry.world.blocks.sandbox.PowerSource)Blocks.powerSource).powerProduction = 1400f;
                link(src, n[0][0]);
                Building cell = Rig.put(Blocks.batteryLarge, 36, 30, 0);
                link(src, cell);
                for(int i = 0; i < 9; i++) Rig.put(Blocks.batteryLarge, 39 + i * 3, 30, 0);
                src.power.graph.batteries.each(b -> b.power.status = 1f);
                for(int i = 0; i < 1300; i++) Rig.put(Blocks.conveyor, 60 + i % 260, 5 + i / 260 * 2, 0);
                int all = Team.sharded.data().buildings.size;
                Peek.zero();
                LongSeq times = new LongSeq();
                int off = 0;
                for(int i = 0; i < 60 * 150; i++){
                    if(i % 60 == 0) for(Building s : smelters){ s.items.set(Items.coal, 10); s.items.set(Items.sand, 20); s.items.set(Items.silicon, 0); }
                    long t = Peek.sum;
                    tick();
                    //of 30 ticks only one runs it
                    if(Peek.sum - t > 20_000) times.add(Peek.sum - t);
                    if(i == 60 * 90) ((mindustry.world.blocks.sandbox.PowerSource)Blocks.powerSource).powerProduction = 3000f;
                    if(i % 60 == 0) off = Math.max(off, smelters.count(s -> s.power.graph != src.power.graph));
                }
                ((mindustry.world.blocks.sandbox.PowerSource)Blocks.powerSource).powerProduction = old;
                long sum = 0; times.sort();
                for(int i = 0; i < times.size; i++) sum += times.get(i);
                float mean = sum / 1e6f / (150 * 2), worst = times.get(times.size - 1) / 1e6f;
                say("timing, " + all + " buildings, " + src.power.graph.all.size + " in the grid, " + (round == 0 ? "first time" : "second time") + ": mean under 2 ms a run, worst under 6", mean < 2f && worst < 6f, "mean " + mean + " ms, 99% under " + times.get(times.size * 99 / 100) / 1e6f + ", worst " + worst + " ms, " + off + " of " + smelters.size + " off, " + calls + " settings, all protected " + keep.count(Yard::served) + "/" + keep.size + "; over 3 ms at " + Peek.slow);
                
            }
        });
        System.out.println(bad == 0 ? "all ok" : bad + " FAILED");
        System.exit(0);
    }
}
