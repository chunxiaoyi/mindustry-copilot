package claudectl;
import arc.struct.*;
import arc.util.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.game.*;
import mindustry.entities.units.*;
import mindustry.world.blocks.power.*;
import static mindustry.Vars.*;
/** The account and the crew: what must not happen, and that ordinary work still gets done. */
public class T2{
    static int bad, good;
    static void check(String what, boolean ok){ if(ok) good++; else{ bad++; System.out.println("✗ " + what); } }
    static ItemSeq bill(Item i, int n){ ItemSeq s = new ItemSeq(); s.add(i, n); return s; }
    static void put(mindustry.world.Block b, int x, int y){ world.tile(x, y).setBlock(b, player.team(), 0); }
    public static void main(String[] a) throws Exception{
        Rig.main(a, o -> {
            Rig.open(o);
            var core = player.team().core();
            int cx = core.tile.x, cy = core.tile.y;
            Runnable stock = () -> { for(Item i : content.items()) core.items.set(i, 0); core.items.set(Items.copper, 600); core.items.set(Items.lead, 300); core.items.set(Items.graphite, 100); };
            stock.run();
            Board b = Auto.board;
            //order of two bills must not matter
            for(int flip = 0; flip < 2; flip++){
                b.clear();
                var n1 = b.post("a", "a", Board.Kind.OWN, 1, 1, flip == 0 ? 60 : 40, 400, "x").takes(bill(Items.copper, 400));
                var n2 = b.post("b", "b", Board.Kind.OWN, 1, 1, flip == 0 ? 40 : 60, 400, "y").takes(bill(Items.copper, 400));
                Judge.round(b);
                check("only one of two bills " + flip, n1.go() != n2.go() && (flip == 0) == n1.go());
                check("not more than there is", Book.promised.get(Items.copper) <= 600);
            }
            //a refused one gets its turn when the first is done
            b.drop("b"); Judge.round(b); check("the other one then", b.get("a").go());
            //smaller than allowed is fine, more is not
            var n = b.post("a", "a", Board.Kind.OWN, 1, 1, 40, 400, "x").takes(bill(Items.copper, 300)); check("less is still allowed", n.go());
            n.takes(bill(Items.copper, 500)); check("more isn't", !n.go());
            //silence
            b.clear(); n = b.post("a", "a", Board.Kind.OWN, 1, 1, 40, 4000, "x").takes(bill(Items.copper, 100)); var no = b.post("b", "b", Board.Kind.OWN, 1, 1, 40, 4000, "y").takes(bill(Items.copper, 9999)); var re = b.post("c", "c", Board.Kind.OWN, 1, 1, 90, 4000, "z").reflex();
            Judge.round(b); state.tick += 200; check("silent: allowed goes on", n.go()); check("silent: refused stays refused", !no.go()); check("silent: reflex", re.go());
            b.unlead(); check("switched off: free", no.go());
            //batteries
            b.clear(); put(Blocks.battery, cx + 12, cy + 12); put(Blocks.battery, cx - 14, cy - 12); Rig.run(0.2f);
            Building b1 = world.build(cx + 12, cy + 12), b2 = world.build(cx - 14, cy - 12);
            b1.power.status = 1f; b2.power.status = 0f;
            var p1 = b.post("p", "p1", Board.Kind.OWN, cx + 12, cy + 12, 50, 400, "on").draws(10); var p2 = b.post("p", "p2", Board.Kind.OWN, cx - 14, cy - 12, 50, 400, "on").draws(10); var p3 = b.post("p", "p3", Board.Kind.OWN, cx + 12, cy + 12, 40, 400, "on").draws(60);
            Judge.round(b); check("full battery", p1.go()); check("empty battery on another grid", !p2.go()); check("the same battery isn't given out twice", !p3.go() || Book.grid(null, cx + 12, cy + 12).emptied <= b1.block.consPower.capacity);
            //goals: what is set aside stays there, the goal itself may use it
            b.clear(); stock.run();
            Goal g = new Goal("g"); g.reserve.add(Items.lead, 250); g.deadline = state.tick + 60 * 30; Goal.open.put("g", g);
            var other = b.post("a", "a", Board.Kind.OWN, 1, 1, 60, 400, "x").takes(bill(Items.lead, 100)); var own = b.post("a", "step", Board.Kind.OWN, 1, 1, 60, 400, "x").takes(bill(Items.lead, 250)).step("g");
            Judge.round(b); check("others keep off", !other.go()); check("the goal gets it", own.go());
            g.paused = true; Judge.round(b); check("paused goal", !own.go() && other.go()); Goal.open.clear();
            //crew: puts up, takes down its own, leaves others alone
            b.clear(); stock.run();
            Auto.add(new Crew()); Auto.add(new Algo("steward", 30, "x"){ public void run(Board q){ Judge.round(q); } });
            int[] fx = {-1, 0}; for(int k = 5; k < 25 && fx[0] < 0; k++) if(Plan.whyNot(Blocks.duo, cx + k, cy + 3, 0, null) == null && Plan.whyNot(Blocks.copperWall, cx + k + 1, cy + 3, 0, null) == null && Plan.whyNot(Blocks.duo, cx + k + 2, cy + 3, 0, null) == null){ fx[0] = cx + k; fx[1] = cy + 3; }
            var up = b.post("t", "up", Board.Kind.BUILD, fx[0], fx[1], 50, 6000, "a duo"); up.plans.add(new BuildPlan(fx[0], fx[1], 0, Blocks.duo));
            put(Blocks.copperWall, fx[0] + 1, fx[1]);
            Rig.run(6); check("built", world.build(fx[0], fx[1]) != null && world.build(fx[0], fx[1]).block == Blocks.duo); check("dropped when done", b.get("up") == null);
            check("deed", Deed.holds(world.build(fx[0], fx[1])));
            var sup = b.post("t", "sup", Board.Kind.SUPPLY, fx[0], fx[1], 70, 6000, "ammo"); sup.item = Items.copper;
            Rig.run(12); check("supplied", ((mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild)world.build(fx[0], fx[1])).totalAmmo > 5); check("no standing order", Pilot.supplies.size == 0);
            var down = b.post("t", "down", Board.Kind.REMOVE, fx[0], fx[1], 50, 6000, "both"); down.plans.add(new BuildPlan(fx[0], fx[1])); down.plans.add(new BuildPlan(fx[0] + 1, fx[1]));
            Rig.run(10); check("own one is gone " + Auto.diary(6), world.build(fx[0], fx[1]) == null); check("the other one stands", world.build(fx[0] + 1, fx[1]) != null && world.build(fx[0] + 1, fx[1]).block == Blocks.copperWall);
            //called back half way
            var big = b.post("t", "big", Board.Kind.BUILD, fx[0], fx[1], 50, 6000, "things"); big.plans.add(new BuildPlan(fx[0], fx[1], 0, Blocks.duo)); big.plans.add(new BuildPlan(fx[0] + 2, fx[1], 0, Blocks.duo));
            BuildPlan hand = new BuildPlan(cx, cy + 8, 0, Blocks.router); player.unit().addBuild(hand);
            boolean seen = false; for(int k = 0; k < 90 && !seen; k++){ Rig.step(); for(BuildPlan q : player.unit().plans) seen |= q.block == Blocks.duo; } check("started", seen); b.drop("big"); Rig.run(0.5f);
            boolean still = false; for(BuildPlan q : player.unit().plans) if(!q.breaking && q.block == Blocks.duo) still = true; check("called back", !still);
            Rig.run(4); check("the plan of a person went through", world.build(cx, cy + 8) != null && world.build(cx, cy + 8).block == Blocks.router || Plan.whyNot(Blocks.router, cx, cy + 8, 0, null) != null);
            check("nothing half built", !(world.build(fx[0], fx[1]) instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild) && !(world.build(fx[0] + 2, fx[1]) instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild));
            System.out.println(good + " ok, " + bad + " wrong");
        });
    }
}
