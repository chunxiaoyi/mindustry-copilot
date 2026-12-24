package exam.own;
import exam.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** Ours. A sorter decides which of two goods gets through to the core. */
public class Sorted extends Paper{
    public void setup(Exam e){
        startMap(e, 700);
        belt(e, x - 14, x - 8, y); belt(e, x - 6, x - 2, y);
        e.put(Blocks.sorter, x - 7, y, 0); watch(x - 7, y);
        for(int i = 0; i < 3; i++){ world.build(x - 14 + 2 * i, y).handleStack(Items.lead, 1, null); world.build(x - 13 + 2 * i, y).handleStack(Items.titanium, 1, null); }
        e.put(Blocks.incinerator, x - 7, y + 1, 0); e.feed(world.build(x - 7, y + 1)); watch(x - 7, y + 1);
        add("configure", "sorter", x - 7, y, 0, "pass titanium ahead, the rest goes to the side");
        add("configure", "sorter", x - 7, y, 0, "pass lead ahead, the rest goes to the side");
        order = variant == 0 ? "3 titanium must reach the core in time." : "3 lead must reach the core in time.";
        question(e, variant == 0 ? Items.titanium : Items.lead, 3);
    }
    public void tick(Exam e){}
    protected boolean act(Exam e, int i){ world.build(x - 7, y).configureAny(i == 0 ? Items.titanium : Items.lead); return true; }
    public Exam.Mark mark(Exam e){ if(e.tick < until) return null; int n = e.core.items.get(variant == 0 ? Items.titanium : Items.lead); return grade(n >= 3, n >= 3 ? "sorted" : "wrong goods", "n", n); }
}
