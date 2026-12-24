package claudectl;
import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** One blueprint at a place, all its lines from a vault at the core, then two minutes of running. */
public class Line1{
    public static void main(String[] a) throws Exception{
        Lab.load("serpulo/littoralShipyard");
        //a vault on the core's edge, the way the user's base has it
        Lab.build(Seq.with(new mindustry.entities.units.BuildPlan(446, 307, 0, Blocks.vault), new mindustry.entities.units.BuildPlan(442, 303, 0, Blocks.vault)));
        Lab.fill();
        Print p = Print.of(Prints.all().get(Integer.parseInt(a[0])), 0);
        System.out.println(p.text());
        int X = Integer.parseInt(a[1]), Y = Integer.parseInt(a[2]);
        long t0 = System.nanoTime();
        Grid g = new Grid();
        System.out.println("grid " + (System.nanoTime() - t0) / 1000000 + " ms");
        g.add(p.at(X, Y, true));
        for(Port q : p.in) if(q.item != null){
            t0 = System.nanoTime();
            var l = Track.find(g, Ends.source(g, q.item, null, false), p.move(q, X, Y), Track.pick(false, q.rate));
            Track.commit(g, l);
            System.out.println(l + "  cost " + l.cost + " in " + (System.nanoTime() - t0) / 1000000 + " ms");
        }
        for(Port q : p.out){
            var l = Track.find(g, p.move(q, X, Y), Ends.sink(g, q.item, null, false), Track.pick(false, q.rate));
            Track.commit(g, l);
            System.out.println(l + "  cost " + l.cost);
        }
        System.out.println(Flow.check(g.plans, false));
        System.out.println(Lab.draw(430, 290, 490, 325, g.plans));
        System.exit(0);
    }
}
