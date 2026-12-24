package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;

import static mindustry.Vars.*;

/**
 * Where Plant meets the parts that do one thing each: places (Site), liquids (Pipes), power (Volt), one belt for many
 * machines (Ammo). Tests can put endless sources in place of pipes and nodes.
 */
public class Kit{
    /** tests put endless sources where pipes and nodes would go */
    static boolean lab;

    static class Extra{
        final Seq<BuildPlan> plans = new Seq<>();
        final Seq<String> notes = new Seq<>(), problems = new Seq<>();
        /** share of the wanted amount that will be there */
        float share = 1f;
        /** power per second that what is in here uses */
        float power;
    }

    /** A planet whose belts, pipes and nodes work in another way. One sentence, or null when everything here knows how to build there. */
    static @Nullable String foreign(){
        for(Block b : content.blocks()) if(b instanceof mindustry.world.blocks.distribution.Conveyor && b.environmentBuildable()) return null;
        return "not on this planet yet: its ducts and beam nodes can only be ordered piece by piece (build, belt, schem), nothing was ordered";
    }

    static Seq<Site.Spot> sites(Grid g, Seq<Print> turns, Seq<Port> pulls, @Nullable int[] near, int radius, int max){
        Seq<Site.Pull> l = new Seq<>();
        for(Port p : pulls) for(Port.End e : p.ends) l.add(new Site.Pull(e.x, e.y, 1f, p.what()));
        if(l.isEmpty() && player.team().core() != null) l.add(new Site.Pull(player.team().core().tile.x, player.team().core().tile.y, 0.5f, ""));
        return Site.find(g, turns, l, near, radius, max);
    }

    static String whyNone(Grid g, Seq<Print> turns, @Nullable int[] near, int radius){
        return Site.whyNone(g, turns, near, radius);
    }

    // ---- liquids ----

    /** Brings every liquid the blueprint asks for. What only makes things faster comes last and may fail. Adds what it plans to the grid. */
    static Extra liquids(Grid g, Seq<Port> wants, ObjectMap<String, String> opts, boolean optional){
        Extra e = new Extra();
        ObjectMap<Liquid, Seq<Port>> by = new OrderedMap<>();
        for(Port p : wants) if(p.optional == optional) by.get(p.liquid, Seq::new).add(p);
        for(var w : by){
            Liquid l = w.key;
            String from = opts.get(l.name, "");
            if(from.equals("none")){
                if(!optional) e.notes.add(l.name + " " + Budget.amount(w.value.sumf(p -> p.rate)) + "/s has to come in at " + w.value.first().ends.first().x + "," + w.value.first().ends.first().y + (w.value.size > 1 ? " and " + (w.value.size - 1) + " more" : "") + ", that is left to you");
                continue;
            }
            if(lab){
                sources(g, l, w.value, e);
                continue;
            }
            Pipes.Result r;
            try{
                r = Pipes.feed(g, l, w.value, from.isEmpty() ? null : Cmd.pos(from));
            }catch(CmdError x){
                (optional ? e.notes : e.problems).add(l.name + ": " + x.getMessage());
                if(!optional) e.share = 0f;
                continue;
            }
            e.plans.addAll(r.plans);
            e.power += r.power;
            if(r.fed > 0) e.notes.add(l.name + " for " + r.fed + (r.fed < r.wants ? " of " + r.wants : "") + " from " + r.source + (r.supply > 0 ? ", " + Budget.amount(r.supply) + " of " + Budget.amount(r.need) + "/s" : ""));
            for(String n : r.notes) e.notes.add(l.name + ": " + n);
            boolean all = r.fed == r.wants;
            for(String n : r.problems) (all || optional ? e.notes : e.problems).add(l.name + ": " + n);
            if(!optional) e.share = Math.min(e.share, !all ? 0f : r.supply > 0 && r.need > 0 ? Math.min(1f, r.supply / r.need) : 1f);
        }
        return e;
    }

    /** For tests: an endless source right at every inlet. */
    private static void sources(Grid g, Liquid l, Seq<Port> wants, Extra e){
        for(Port p : wants){
            Port.End at = p.ends.find(x -> g.free(x.x, x.y, true));
            if(at == null){
                if(!p.optional) e.problems.add("no free tile left to bring " + l.name + " in");
                continue;
            }
            Seq<BuildPlan> s = Seq.with(new BuildPlan(at.x, at.y, 0, Blocks.liquidSource, l));
            g.poured.put(Point2.pack(at.x, at.y), Grid.bit(l));
            g.add(s);
            e.plans.addAll(s);
        }
    }

    // ---- power ----

    /** Ties everything that needs power to a grid that has some. Adds what it plans to the grid. */
    static Extra power(Grid g, Seq<BuildPlan> all, float uses, ObjectMap<String, String> opts){
        Extra e = new Extra();
        if(!all.contains(p -> p.block.consumesPower && p.block.hasPower)) return e;
        if("none".equals(opts.get("power"))){
            e.notes.add("needs " + (int)uses + " power a second, tying it to a grid is left to you");
            return e;
        }
        if(lab){
            nodes(g, all, e);
            return e;
        }
        Volt.Result r = Volt.connect(g, all, uses);
        e.plans.addAll(r.plans);
        e.notes.add(r.toString().replaceAll("; ⚠ .*", ""));
        boolean weak = r.spare < uses && !r.grid.startsWith("nothing") && !r.grid.startsWith("its own");
        for(String n : r.problems){
            boolean only = weak && n.startsWith("that grid has");
            if(only && "ok".equals(opts.get("power"))) e.notes.add("⚠ " + n);
            else e.problems.add(n + (only ? ". Build generators first, or say power=ok and everything on that grid slows down" : ""));
        }
        if(weak && uses > 0) e.share = Math.max(0f, Math.min(1f, r.spare / uses));
        return e;
    }

    /** For tests: big nodes, each with an endless source beside it. */
    private static void nodes(Grid g, Seq<BuildPlan> all, Extra e){
        PowerNode node = (PowerNode)Blocks.powerNodeLarge;
        Seq<BuildPlan> left = all.select(p -> p.block.consumesPower && p.block.hasPower);
        while(left.any()){
            BuildPlan first = left.first(), best = null;
            int most = 0;
            for(int x = first.x - 14; x <= first.x + 14; x++) for(int y = first.y - 14; y <= first.y + 14; y++){
                if(!g.fits(node, x, y) || !g.free(x + 2, y)) continue;
                int fx = x, fy = y;
                int n = left.count(p -> Mathf(fx, fy, p) <= node.laserRange - 1f);
                n = Math.min(n, node.maxNodes - 1) * 100 - Math.abs(x - first.x) - Math.abs(y - first.y);
                if(n > most && Mathf(fx, fy, first) <= node.laserRange - 1f){
                    most = n;
                    best = new BuildPlan(x, y, 0, node);
                }
            }
            if(best == null){
                e.problems.add("no room for a power node near " + first.x + "," + first.y);
                e.share = 0f;
                return;
            }
            BuildPlan b = best;
            Seq<BuildPlan> got = left.select(p -> Mathf(b.x, b.y, p) <= node.laserRange - 1f);
            got.sort(p -> Mathf(b.x, b.y, p));
            got.truncate(node.maxNodes - 1);
            Seq<Point2> links = got.map(p -> new Point2(p.x - b.x, p.y - b.y));
            b.config = links.toArray(Point2.class);
            left.removeAll(got);
            Seq<BuildPlan> l = Seq.with(b, new BuildPlan(b.x + 2, b.y, 0, Blocks.powerSource));
            g.add(l);
            e.plans.addAll(l);
        }
    }

    private static float Mathf(int x, int y, BuildPlan p){
        float dx = Math.max(0, Math.abs(p.x + p.block.offset / 8f - x - 0.5f) - p.block.size / 2f), dy = Math.max(0, Math.abs(p.y + p.block.offset / 8f - y - 0.5f) - p.block.size / 2f);
        return (float)Math.sqrt(dx * dx + dy * dy);
    }

    /** One belt with branches to machines that all take the same item. Null when that doesn't reach them all. */
    static @Nullable Wire.Line spread(Grid g, Item item, Seq<BuildPlan> machines, Port source){
        Grid trial = new Grid(g);
        if(Ammo.spread(trial, item, machines, source).unfed.any()) return null;
        Ammo.Result r = Ammo.spread(g, item, machines, source);
        if(r.unfed.any() || r.lines.isEmpty()) return null;
        Wire.Line l = new Wire.Line();
        l.item = item;
        l.plans.addAll(r.plans);
        l.from = r.lines.first().from;
        l.to = r.lines.peek().to;
        l.limit = Float.MAX_VALUE;
        for(Wire.Line o : r.lines){
            l.tiles += o.tiles;
            l.bridges += o.bridges;
            l.cost += o.cost;
            l.beside += o.beside;
            l.limit = Math.min(l.limit, o.limit);
        }
        return l;
    }

    /** Why a building of a plant doesn't run, or null when it does. */
    static @Nullable String idle(Building b){
        String w = View.why(b);
        if(w == null || !w.startsWith("needs ") || b.liquids == null) return w;
        //a machine that stands still counts every liquid as missing, even with a full tank
        Seq<String> l = new Seq<>(w.substring(6).split(", "));
        l.removeAll(n -> content.liquid(n) != null && b.liquids.get(content.liquid(n)) > 0.5f);
        return l.isEmpty() ? null : "needs " + l.toString(", ");
    }
}
