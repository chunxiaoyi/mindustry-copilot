//选址走线
package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;

import static mindustry.Vars.*;

/** Orders for what stands already: water for these drills, shells for those turrets. */
public class Serve{
    static final String wetUsage = "water <pos [pos] | block name> [from=x,y] [liquid=oil]", ammoUsage = "ammo <pos [pos] | block name> [item=graphite] [from=x,y] [edge=ok]";

    /** Buildings of ours and queued ones: at a place, in an area, or all of a kind. */
    static Seq<BuildPlan> targets(Cmd.Args a, String usage, arc.func.Boolf<Block> which){
        if(!a.has()) throw new CmdError("use: " + usage);
        String w = a.next("");
        Block only = content.block(w);
        int[] p = only == null ? Cmd.pos(w) : null, q = p == null ? null : a.has() ? Cmd.pos(a.next("")) : p;
        Seq<BuildPlan> l = new Seq<>();
        arc.func.Cons<BuildPlan> take = b -> {
            if(b.breaking || b.block == null || !which.get(b.block)) return;
            if(only != null ? b.block != only : Plan.hi(b.block, b.x) < Math.min(p[0], q[0]) || Plan.lo(b.block, b.x) > Math.max(p[0], q[0]) || Plan.hi(b.block, b.y) < Math.min(p[1], q[1]) || Plan.lo(b.block, b.y) > Math.max(p[1], q[1])) return;
            if(!l.contains(o -> o.x == b.x && o.y == b.y)) l.add(b);
        };
        for(Building b : player.team().data().buildings) take.get(new BuildPlan(b.tile.x, b.tile.y, b.rotation, b.block));
        for(BuildPlan b : Pilot.waiting) take.get(b);
        for(BuildPlan b : Pilot.held) take.get(b);
        if(!player.dead()) for(BuildPlan b : player.unit().plans) take.get(b);
        return l;
    }

    static void water(Ctl.Batch b, Cmd.Args a, boolean dry){
        Cmd.needGame();
        Liquid l = a.opts.containsKey("liquid") ? content.liquid(a.opts.get("liquid")) : Liquids.water;
        if(l == null) throw new CmdError("no liquid called " + a.opts.get("liquid"));
        Seq<BuildPlan> t = targets(a, wetUsage, k -> Print.drinks(k, l) != 0);
        if(t.isEmpty()) throw new CmdError("nothing of yours there uses " + l.name);
        int[] from = a.opts.containsKey("from") ? Cmd.pos(a.opts.get("from")) : null;
        Seq<BuildPlan> all = new Seq<>();
        StringBuilder s = new StringBuilder();
        Slow.run(b, "water", () -> again(all, s, () -> water(t, l, from, all, s)), () -> send(b, dry, l.name + " for " + t.size + " × " + t.first().block.name, all, t, s.toString()));
    }

    private static void water(Seq<BuildPlan> t, Liquid l, @Nullable int[] from, Seq<BuildPlan> all, StringBuilder s){
        Grid g = Grid.survey();
        Pipes.Result r;
        if(l == Liquids.water) r = Pipes.water(g, t, from);
        else{
            Seq<Port> w = new Seq<>();
            for(BuildPlan p : t){
                Drip.Pipe on = g.drip().at(p.x, p.y);
                if(on != null && (on.liquids & Grid.bit(l)) != 0) continue;
                Port q = new Port(p.block.name + "@" + p.x + "," + p.y).liquid(l, Math.abs(Print.drinks(p.block, l)));
                q.machines = 1;
                q.optional = Print.drinks(p.block, l) < 0;
                w.add(q.around(g, Plan.lo(p.block, p.x), Plan.lo(p.block, p.y), Plan.hi(p.block, p.x), Plan.hi(p.block, p.y), true, true));
            }
            r = Pipes.feed(g, l, w, from);
        }
        all.addAll(r.plans);
        s.append(l.name).append(": ").append(r);
        if(r.power > 0){
            Volt.Result v = Volt.connect(g, r.plans, r.power);
            all.addAll(v.plans);
            s.append('\n').append(v);
        }
    }

    static void ammo(Ctl.Batch b, Cmd.Args a, boolean dry){
        Cmd.needGame();
        Item only = a.opts.containsKey("item") ? content.item(a.opts.get("item")) : null;
        if(a.opts.containsKey("item") && only == null) throw new CmdError("no item called " + a.opts.get("item"));
        Seq<BuildPlan> t = targets(a, ammoUsage, k -> k instanceof Turret);
        if(t.isEmpty()) throw new CmdError("no turret of yours there");
        int[] from = a.opts.containsKey("from") ? Cmd.pos(a.opts.get("from")) : null;
        boolean edge = "ok".equals(a.opts.get("edge"));
        Seq<BuildPlan> plans = new Seq<>();
        StringBuilder s = new StringBuilder();
        Slow.run(b, "ammo", () -> again(plans, s, () -> ammo(t, only, from, edge, plans, s)), () -> {
            Seq<BuildPlan> served = t.select(p -> p.block instanceof ItemTurret);
            send(b, dry, "shells for " + served.size + " turrets", plans, served, s.toString().trim());
        });
    }

    private static void ammo(Seq<BuildPlan> t, @Nullable Item only, @Nullable int[] from, boolean edge, Seq<BuildPlan> plans, StringBuilder s){
        Grid g = Grid.survey();
        //those with a belt of their own are fine
        Flow f = g.flow();
        int all = t.size;
        t.removeAll(p -> {
            Flow.Node n = f.at(p.x, p.y);
            return p.block instanceof ItemTurret && n != null && Flow.gets(n) != 0;
        });
        if(t.isEmpty()) throw new CmdError("a belt leads to all " + all + " of them already");
        if(all > t.size) s.append(all - t.size).append(" have a belt already\n");
        for(Shells.Result r : Shells.turrets(g, t, only, from, edge)){
            plans.addAll(r.plans);
            s.append(r).append(r.notes.any() ? "; " + r.notes.toString("; ") : "").append(r.problems.any() ? "; ⚠ " + r.problems.toString("; ⚠ ") : "").append('\n');
        }
    }

    /** Thinks once more when somebody has built or queued something in the way meanwhile. */
    private static void again(Seq<BuildPlan> all, StringBuilder s, Runnable think){
        for(int k = 0; k < 3; k++){
            all.clear();
            s.setLength(0);
            think.run();
            if(Plant.fits(all,true)) return;
        }
        throw new CmdError("others are building there all the time, order it again");
    }

    private static void send(Ctl.Batch b, boolean dry, String name, Seq<BuildPlan> plans, Seq<BuildPlan> beside, String text){
        if(plans.isEmpty()){
            if(dry) b.print(text);
            else throw new CmdError("nothing was ordered: " + text);
            return;
        }
        Seq<BuildPlan> l = Plant.order(plans);
        String lack = Budget.shortage(Plan.cost(l));
        text += "\ncosts " + Plan.costText(l) + (lack.isEmpty() ? "" : "\n" + lack.trim());
        if(dry){
            b.print(text);
            return;
        }
        if(Auto.board.clearance.defer(l)){
            b.waitForSite();
            return;
        }
        Plant.Job j = new Plant.Job(name + " @ " + beside.first().x + "," + beside.first().y, l, beside).start();
        Keep.note(j, true);
        b.print("+ " + name + ", " + l.size + " pieces\n" + text + "\nit reports by itself when it runs, or: plant status");
    }
}
