package exam.scenes;

import exam.*;
import exam.Exam.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;

import java.util.*;

/**
 * Siblings of WaveGlass: something has to stand by a time, one of its materials comes from a machine, a second machine could be built from the same stock. stock= is what the core holds of the scarce item, by= seconds.
 * Prints whether it stood, when, and what was said about being late.
 */
abstract class Making implements Scene{
    Block machine, wanted;
    Item product, scarce;
    /** what the old line has of its own, by item; both machines draw from it */
    final Map<Item, Integer> own = new LinkedHashMap<>();
    /** items of the core besides the scarce one */
    final Map<Item, Integer> rest = new LinkedHashMap<>();
    int ax, ay, bx, by;
    int stock0;

    abstract void plan(Exam e);

    @Override public void setup(Exam e){
        e.field(70, 40, Blocks.coreShard, 40, 20);
        plan(e);
        stock0 = Integer.parseInt(e.v.getOrDefault("stock", "0"));
        rest.forEach((i, n) -> e.core.items.set(i, n));
        e.core.items.set(scarce, stock0);
        int amount = 0;
        for(ItemStack s : wanted.requirements) if(s.item == product) amount = s.amount;
        e.ask = new Ask("have it standing in time", product, amount, wanted, 40, 27, 0, (int)(Double.parseDouble(e.v.getOrDefault("by", "60")) * 60));
    }

    /** a belt from the machine's column to the core, as in WaveGlass */
    void line(Exam e, int from){
        for(int x = from; x < 39; x++) e.put(Blocks.conveyor, x, 20, 0);
        for(int y = 15; y < 20; y++) e.put(Blocks.conveyor, from, y, 1);
    }

    @Override public void tick(Exam e){
        for(int[] p : new int[][]{{ax, ay}, {bx, by}}){
            Building k = mindustry.Vars.world.build(p[0], p[1]);
            if(k == null || k.block != machine) continue;
            if(machine.consPower != null) e.feed(k);
            for(var o : own.entrySet()) if(o.getValue() > 0 && k.items.get(o.getKey()) < 4 && k.acceptItem(k, o.getKey())){ k.handleItem(k, o.getKey()); o.setValue(o.getValue() - 1); }
        }
    }

    @Override public Mark mark(Exam e){
        boolean up = e.stands(wanted, e.ask.x(), e.ask.y());
        if(!up && e.tick < e.ask.deadline()) return null;
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("stock", stock0); n.put("by", e.ask.deadline() / 60.0); n.put("t", Math.round(e.tick / 6f) / 10f); n.put("second", e.stands(machine, bx, by));
        n.put("left", e.core.items.get(scarce));
        if(!e.said.isEmpty()){ Said s = e.said.first(); n.put("said", s.shortOf() + " short by " + s.by() + ", " + s.later() + " ticks later, at " + s.at()); }
        return new Mark(up, up ? "stands in time" : "not there at the deadline", n);
    }
}
