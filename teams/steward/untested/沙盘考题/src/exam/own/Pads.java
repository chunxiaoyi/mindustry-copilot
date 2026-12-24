package exam.own;
import exam.*;
import mindustry.content.*;
import mindustry.gen.*;
import static mindustry.Vars.*;
/** Ours. Production in time: two pads for a press, one of the belts to the core has a hole. */
public class Pads extends Paper{
    public void setup(Exam e){
        startMap(e, 900);
        e.core.items.set(Items.copper, 90); e.core.items.set(Items.lead, 40);
        belt(e, x - 6, x - 2, y + 1); belt(e, x - 12, x - 2, y - 1);
        int hole = variant == 0 ? y - 1 : y + 1;
        world.tile(x - 4, hole).setBlock(Blocks.air);
        add("build", "graphite-press", x - 8, y + 1, 0, "pad next to the short belt, coal keeps coming");
        add("build", "graphite-press", x - 14, y - 1, 0, "pad next to the long belt, coal keeps coming");
        order = "Get 4 graphite into the core within 15 seconds.";
        question(e, Items.graphite, 4);
    }
    protected boolean act(Exam e, int i){ return build(e, i, Blocks.graphitePress); }
    public void tick(Exam e){ for(int i = 0; i < 2; i++){ Building b = world.build(choices.get(i).x(), choices.get(i).y()); if(b != null && b.block == Blocks.graphitePress && b.items.get(Items.coal) < 4) b.handleItem(b, Items.coal); } }
    public Exam.Mark mark(Exam e){ if(e.tick < until) return null; int n = e.core.items.get(Items.graphite); return grade(n >= 4, n >= 4 ? "delivered" : "too few", "graphite", n); }
}
