package claudectl;

import arc.math.*;
import arc.struct.*;
import mindustry.game.*;

import static mindustry.Vars.*;

/**
 * Plans on real maps, builds what is offered as whole and lets it run for two minutes, with real pipes and nodes.
 * Grow <list.tsv or map file> [plants per map] [seed] [from] [to] [step]   the core gets one big power node with a source, as a base would have
 */
public class Grow{
    static void show(Plant.Offer o, Plant q){
        System.out.println(q.preview());
        int x0 = 10000, y0 = 10000, x1 = 0, y1 = 0;
        for(var b : o.spot.print.at(o.spot.x, o.spot.y, true)){
            x0 = Math.min(x0, b.x);
            y0 = Math.min(y0, b.y);
            x1 = Math.max(x1, b.x);
            y1 = Math.max(y1, b.y);
        }
        System.out.println("x from " + (x0 - 5) + "\n" + Lab.draw(x0 - 5, y0 - 5, x1 + 5, y1 + 5, null));
        int cx = player.team().core().tile.x, cy = player.team().core().tile.y;
        System.out.println("core, x from " + (cx - 12) + "\n" + Lab.draw(cx - 12, cy - 10, cx + 12, cy + 10, null));
        StringBuilder t = new StringBuilder();
        for(var b : o.plans){
            var g = world.build(b.x, b.y);
            if(g != null && (Flow.carrier(g.block) || g.block instanceof mindustry.world.blocks.storage.Unloader)) t.append("  ").append(g.block.name).append('@').append(b.x).append(',').append(b.y).append(' ').append(Flow.lying(g)).append(g.config() == null ? "" : " cfg " + g.config()).append('\n');
        }
        System.out.println(t);
        //twenty seconds, machine by machine
        ObjectMap<String, int[]> m = new OrderedMap<>();
        for(int k = 0; k < 200; k++){
            if(k % 50 == 0) Lab.fill();
            Lab.run(0.1f);
            for(var b : o.plans){
                var c = world.build(b.x, b.y);
                if(c == null || !Watch.works(c)) continue;
                int[] f = m.get(c.block.name + "@" + b.x + "," + b.y, () -> new int[4]);
                f[0] += c.shouldConsume() ? 1 : 0;
                f[1] += c.efficiency > 0.01f ? 1 : 0;
                f[2] += c.shouldConsume() && c.efficiency > 0.01f ? 1 : 0;
                f[3] += c.items == null ? 0 : c.items.total();
            }
        }
        if(System.getProperty("trace") != null){
            String[] at = System.getProperty("trace").split(";");
            for(String v : at) System.out.println("beside " + v + ": " + world.build(Integer.parseInt(v.split(",")[0]), Integer.parseInt(v.split(",")[1])).proximity.toString(", ", z -> z.block.name + "@" + z.tile.x + "," + z.tile.y + " r" + z.rotation));
            for(int k = 0; k < 600; k++){
                if(k % 300 == 0) for(var i : content.items()) player.team().core().items.set(i, player.team().core().storageCapacity / 2);
                Lab.run(1f / 60f);
                if(k % Integer.getInteger("every", 20) == 0){
                    StringBuilder l = new StringBuilder(k + ": ");
                    for(String v : at){
                        var c = world.build(Integer.parseInt(v.split(",")[0]), Integer.parseInt(v.split(",")[1]));
                        l.append(v).append(' ').append(c.block.name.substring(0, 6)).append(c.items).append(c instanceof mindustry.world.blocks.distribution.BufferedItemBridge.BufferedItemBridgeBuild b ? " links " + b.link + " in " + b.incoming.size + " acc " + b.warmup : "").append(" | ");
                    }
                    System.out.println(l);
                }
            }
        }
        for(var e : m) System.out.println("work " + e.key + " wants " + e.value[0] / 2 + " % can " + e.value[1] / 2 + " % both " + e.value[2] / 2 + " % items " + e.value[3] / 200f);
        for(var b : o.plans) if(world.build(b.x, b.y) instanceof mindustry.world.blocks.distribution.MassDriver.MassDriverBuild d){
            int[] got = {0};
            int n = 0;
            for(int k = 0; k < 40; k++){
                if(k % 10 == 0) for(var i : content.items()) player.team().core().items.set(i, player.team().core().storageCapacity / 2);
                int before = d.items.total();
                Lab.run(0.5f);
                n += Math.max(0, d.items.total() - before);
            }
            System.out.println("driver " + b.x + "," + b.y + " eff " + d.efficiency + " power " + d.power.status + " state " + d.state + " items " + d.items + " got " + n / 20f + "/s waiting " + d.waitingShooters.size);
        }
        for(var b : o.plans){
            var c = world.build(b.x, b.y);
            if(c != null && (Watch.works(c) || c.block instanceof mindustry.world.blocks.production.SolidPump || c.block.outputsLiquid)) System.out.println("  " + c.block.name + "@" + b.x + "," + b.y + " eff " + c.efficiency + " " + View.why(c) + " " + c.items + (c.liquids == null ? "" : " " + c.liquids.current() + " " + c.liquids.currentAmount()) + " boost " + c.optionalEfficiency);
        }
    }

    public static void main(String[] a) throws Exception{
        Seq<Pool.Row> maps = Pool.rows(a[0]);
        int n = a.length > 1 ? Integer.parseInt(a[1]) : 1;
        long seed = a.length > 2 ? Long.parseLong(a[2]) : 1;
        int from = a.length > 3 ? Integer.parseInt(a[3]) : 0, to = Math.min(maps.size, a.length > 4 ? Integer.parseInt(a[4]) : 9999), step = a.length > 5 ? Integer.parseInt(a[5]) : 1;
        Lab.boot();
        Kit.lab = false;
        Seq<Schematic> prints = Pool.prints(new String[]{"/root/w/deliver/D/prints", "/root/w/real"}, 0);
        if(System.getProperty("print") != null) prints.retainAll(x -> x.name().contains(System.getProperty("print")));
        int good = 0, bad = 0, none = 0;
        int[] lost = {0};
        if(Boolean.getBoolean("show")) arc.Events.on(EventType.BlockDestroyEvent.class, e -> {
            if(lost[0]++ > 2) return;
            System.out.println("LOST " + e.tile.block().name + "@" + e.tile.x + "," + e.tile.y + " at tick " + state.tick);
            int depth = 0;
            for(var x : new Throwable().getStackTrace()) if(depth++ < 14) System.out.println("    " + x);
        });
        for(int m = from; m < to; m += step){
            Pool.Row r = maps.get(m);
            Batch.rand = new Rand(seed * 7919 + r.name.hashCode());
            for(int k = 0; k < 5; k++) Batch.rand.nextInt();
            if(!Lab.open(r.file, r.save) || Plan.available(mindustry.content.Blocks.titaniumConveyor) != null) continue;
            //this is about whether it runs, not about who shoots at it
            for(Team t : Team.all) if(t != player.team()) t.rules().unitDamageMultiplier = t.rules().blockDamageMultiplier = 0f;
            state.rules.fire = Boolean.getBoolean("fires");
            //their units set fire to things even so
            state.rules.unitCapVariable = false;
            state.rules.unitCap = 0;
            Seq<mindustry.gen.Unit> foes = new Seq<>();
            mindustry.gen.Groups.unit.each(u -> u.team != player.team(), foes::add);
            foes.each(u -> u.remove());
            String size = r.name + " " + world.width() + "x" + world.height() + " ours " + player.team().data().buildings.size;
            int built = 0;
            StringBuilder no = new StringBuilder();
            for(int k = 0; k < 14 * n && built < n; k++){
                Schematic p = prints.get(Batch.rand.nextInt(prints.size));
                String o = "edge=ok" + (Batch.rand.chance(0.15) ? " by=driver" : "") + System.getProperty("opts", "");
                long t0 = System.nanoTime();
                try{
                    if(k == 0 || built > 0) Batch.supplies(p);
                    Plant q = Plant.plan(p, Plant.parse(o));
                    if(q.offers.isEmpty() || !q.offers.first().whole){
                        String w = q.problems.any() ? q.problems.first() : q.offers.any() && q.offers.first().problems.any() ? q.offers.first().problems.first() : "?";
                        no.append("      no ").append(p.name()).append(": ").append(w.length() > 170 ? w.substring(0, 170) : w).append('\n');
                        continue;
                    }
                    built++;
                    Seq<String> l = Batch.check(q.offers.first(), o);
                    if(Boolean.getBoolean("show")) show(q.offers.first(), q);
                    if(l.isEmpty()) good++;
                    else bad++;
                    System.out.println((l.isEmpty() ? "ok   " : "BAD  ") + "promised " + Math.round(100 * q.offers.first().share) + " % " + q.offers.first().limit + ", ran " + Batch.ran + " " + m + " " + size + " | " + p.name() + " " + o + " at " + Plant.place(q.offers.first()) + ", plan " + q.took + " ms, all " + (System.nanoTime() - t0) / 1000000 + " ms" + (l.isEmpty() ? "" : "\n     " + l.toString("\n     ")));
                }catch(CmdError e){
                    no.append("      no ").append(p.name()).append(": ").append(e.getMessage()).append('\n');
                }catch(Throwable t){
                    bad++;
                    System.out.println("ERROR " + m + " " + size + " | " + p.name() + " " + o + " → " + Pool.trace(t));
                }
            }
            if(built == 0){
                none++;
                System.out.println("none " + m + " " + size + "\n" + no);
            }
        }
        System.out.println("good " + good + ", bad " + bad + ", maps without any " + none);
        System.exit(0);
    }
}
