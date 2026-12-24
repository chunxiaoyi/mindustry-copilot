package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import static mindustry.Vars.*;

/** AmmoTest [seed0] [cases] [show]: groups of turrets near the core of real maps, one or more lines each, two minutes of running. */
public class AmmoTest{
    static final String[] maps = {"serpulo/littoralShipyard", "default/fork", "default/glacier", "serpulo/frozenForest", "serpulo/nuclearComplex", "default/veins"};
    static Block[][] mixes(){ return new Block[][]{
        {Blocks.duo}, {Blocks.hail}, {Blocks.salvo}, {Blocks.ripple}, {Blocks.cyclone}, {Blocks.fuse}, {Blocks.spectre}, {Blocks.scatter},
        {Blocks.duo, Blocks.hail}, {Blocks.ripple, Blocks.salvo}, {Blocks.spectre, Blocks.ripple, Blocks.salvo}, {Blocks.cyclone, Blocks.ripple},
        {Blocks.lancer, Blocks.hail, Blocks.salvo}, {Blocks.scatter, Blocks.duo, Blocks.fuse}, {Blocks.cyclone, Blocks.spectre, Blocks.scatter, Blocks.lancer}, {Blocks.duo, Blocks.ripple, Blocks.wave}
    };}

    static void vault(){
        var c = player.team().core();
        int o = c.block.size / 2 + 2, n = 0;
        for(int[] p : new int[][]{{o, 0}, {0, -o}, {-o, 0}, {0, o}}) if(n < 2 && Build.validPlace(Blocks.vault, player.team(), c.tile.x + p[0], c.tile.y + p[1], 0)){
            Lab.build(Seq.with(new BuildPlan(c.tile.x + p[0], c.tile.y + p[1], 0, Blocks.vault)));
            n++;
        }
        Lab.fill();
    }

    public static void main(String[] a){
        int s0 = a.length > 0 ? Integer.parseInt(a[0]) : 0, cases = a.length > 1 ? Integer.parseInt(a[1]) : 24;
        boolean show = a.length > 2;
        int ok = 0, run = 0, guns = 0, full = 0;
        String on = "";
        for(int c = s0; c < s0 + cases; c++){
            Rand r = new Rand(c * 7919L + 13);
            String map = maps[c % maps.length];
            Lab.load(map);
            for(var d : state.teams.active) if(d.team != player.team()) for(Building b : d.buildings.copy()) b.tile.setNet(Blocks.air);
            vault();
            Block[][] mixes = mixes(); Block[] mix = mixes[(c * 5 + c / maps.length) % mixes.length];
            String[] shapes = {"row", "tight row", "double row", "arc", "scattered", "cluster"};
            String shape = shapes[(c + c / 6) % shapes.length];
            int n = 4 + r.random(8);
            Grid g = new Grid();
            var core = player.team().core();
            Seq<BuildPlan> l = new Seq<>();
            for(int t = 0; t < 400 && l.size < n; t++){
                if(t % 40 == 0) l.clear();
                if(t % 40 == 0){
                    float an = r.random(360f), ds = r.random(14f, 45f);
                    cx = core.tile.x + (int)Angles.trnsx(an, ds);
                    cy = core.tile.y + (int)Angles.trnsy(an, ds);
                    turn = r.random(1);
                }
                int i = l.size;
                Block b = mix[i % mix.length];
                int sz = 0;
                for(Block m : mix) sz = Math.max(sz, m.size);
                int x, y;
                switch(shape){
                    case "row" -> { x = cx + i * (sz + 2); y = cy; }
                    case "tight row" -> { x = cx + i * sz; y = cy; }
                    case "double row" -> { x = cx + i / 2 * (sz + 1); y = cy + i % 2 * (sz + 1); }
                    case "arc" -> { x = core.tile.x + (int)Angles.trnsx(turn * 90 + i * (sz + 3) * 57f / 25f, 25f); y = core.tile.y + (int)Angles.trnsy(turn * 90 + i * (sz + 3) * 57f / 25f, 25f); }
                    case "scattered" -> { x = cx + r.random(-14, 14); y = cy + r.random(-10, 10); }
                    default -> { x = cx + r.random(-5, 5) ; y = cy + r.random(-5, 5); }
                }
                if(turn == 1 && !shape.equals("arc") && shape.contains("row")){ int q = x - cx; x = cx + (y - cy); y = cy + q; }
                BuildPlan p = new BuildPlan(x, y, 0, b);
                if(g.fits(b, x, y) && !l.contains(o -> Plan.overlap(b, p.x, p.y, o.block, o.x, o.y))) l.add(p);
                else if(shape.contains("row") || shape.equals("arc")) t += 39 - t % 40;
            }
            String head = "#" + c + " " + map + " " + shape + " " + l.toString(" ", p -> p.block.name);
            if(l.size < 3){
                System.out.println(head + ": no room, skipped");
                continue;
            }
            run++;
            //other people's belts in the way, full of sand
            Seq<BuildPlan> sand = new Seq<>();
            if(c >= 100) for(int k = 0; k < 4; k++) try{
                Grid q = new Grid(g);
                q.add(l);
                int tx = l.get(r2.nextInt(l.size)).x + r2.nextInt(25) - 12, ty = l.get(r2.nextInt(l.size)).y + r2.nextInt(25) - 12;
                Port to = new Port("x").item(Items.sand, 1);
                for(int d = 0; d < 4; d++) to.end(tx, ty, d);
                var w = Track.find(q, Ends.source(q, Items.sand, null, false), to, Blocks.titaniumConveyor);
                Lab.build(w.plans);
                sand.addAll(w.plans);
                g = new Grid();
            }catch(CmdError e){}
            if(sand.any()) Lab.run(20);
            long t0 = System.nanoTime();
            Seq<Shells.Result> res;
            try{
                res = Shells.turrets(g, l, null, null, false);
            }catch(Throwable e){
                System.out.println("FAIL " + head + ": " + e);
                e.printStackTrace(System.out);
                continue;
            }
            long ms = (System.nanoTime() - t0) / 1000000;
            Seq<String> bad = new Seq<>();
            bad.addAll(Lab.build(l));
            for(var q : res) bad.addAll(Lab.build(q.plans));
            Lab.run(60);
            boolean slow = false;
            if(l.contains(p -> world.build(p.x, p.y) instanceof ItemTurret.ItemTurretBuild t && t.totalAmmo <= ((ItemTurret)t.block).maxAmmo * 0.5f)){ slow = true; Lab.run(60); }
            for(BuildPlan p : l) if(world.build(p.x, p.y) instanceof ItemTurret.ItemTurretBuild t){
                guns++;
                Item want = null;
                for(var q : res) for(String note : q.notes) if(q.item != null && note.startsWith(q.item.name + " for") && note.contains(p.block.name + "×")) want = q.item;
                Item w = want;
                if(t.totalAmmo <= ((ItemTurret)t.block).maxAmmo * 0.5f) bad.add(p.block.name + "@" + p.x + "," + p.y + " has " + t.totalAmmo);
                else if(t.ammo.contains(e -> ((ItemTurret.ItemEntry)e).item != w)) bad.add(p.block.name + "@" + p.x + "," + p.y + " has foreign shells");
                else full++;
            }
            for(var q : res) for(BuildPlan p : q.plans){
                Building b = world.build(p.x, p.y);
                if(b == null) bad.add("gone " + p);
                else for(var e : Flow.lying(b)) if(e.key != q.item) bad.add(e.key.name + " on " + p.block.name + "@" + p.x + "," + p.y);
            }
            for(BuildPlan p : sand) if(world.build(p.x, p.y) != null) for(var e : Flow.lying(world.build(p.x, p.y))) if(e.key != Items.sand) bad.add(e.key.name + " on the sand belt @" + p.x + "," + p.y);
            for(var q : res) bad.addAll(q.problems);
            boolean fine = bad.isEmpty();
            if(fine) ok++;
            System.out.println((fine ? "ok   " : "FAIL ") + head + " · " + res.toString(" | ", q -> q + "") + " · " + ms + " ms" + (slow ? " · needed the second minute" : ""));
            for(int i = 0; i < Math.min(6, bad.size); i++) System.out.println("       " + bad.get(i));
            if(!fine && show || a.length > 3){
                int x0 = 9999, y0 = 9999, x1 = 0, y1 = 0;
                Seq<BuildPlan> all = new Seq<>(l);
                for(var q : res) all.addAll(q.plans);
                all.addAll(sand);
                for(BuildPlan p : all){ x0 = Math.min(x0, p.x - 4); y0 = Math.min(y0, p.y - 4); x1 = Math.max(x1, p.x + 4); y1 = Math.max(y1, p.y + 4); }
                System.out.println(Lab.draw(x0, y0, x1, y1, null));
                for(var q : res){ System.out.println(q.notes + " " + q.lines); if(a.length > 3) for(BuildPlan p : q.plans) System.out.println("   " + p.block.name + "@" + p.x + "," + p.y + " r" + p.rotation + " " + p.config); }
            }
        }
        System.out.println("cases " + ok + "/" + run + ", turrets " + full + "/" + guns);
        System.exit(0);
    }
    static int cx, cy, turn;
    static final java.util.Random r2 = new java.util.Random(5);
}
