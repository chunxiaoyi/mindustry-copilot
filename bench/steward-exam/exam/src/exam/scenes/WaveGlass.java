package exam.scenes;

import exam.*;
import exam.Exam.*;
import mindustry.content.*;
import mindustry.gen.*;

import java.util.*;

/** A wave turret has to stand by a time. The old kiln has 45 lead and 45 sand of its own. lead= what the core holds, by= seconds. A second kiln at 8,17 shares that stock and the same belt. */
public class WaveGlass implements Scene{
    Building old;
    int lead, sand, lead0;

    @Override public void setup(Exam e){
        e.field(70, 40, Blocks.coreShard, 40, 20);
        lead0 = Integer.parseInt(e.v.getOrDefault("lead", "75"));
        e.core.items.set(Items.lead, lead0);
        e.core.items.set(Items.copper, 1000);
        e.core.items.set(Items.graphite, 500);
        for(int x = 10; x < 39; x++) e.put(Blocks.conveyor, x, 20, 0);
        for(int y = 15; y < 20; y++) e.put(Blocks.conveyor, 10, y, 1);
        old = e.put(Blocks.kiln, 8, 20, 0);
        lead = sand = 45;
        e.ask = new Ask("缺玻璃了，下一波前要在这儿盖好水炮", Items.metaglass, 45, Blocks.wave, 40, 27, 0, Integer.parseInt(e.v.getOrDefault("by", "60")) * 60);
    }

    @Override public void tick(Exam e){
        for(int[] p : new int[][]{{8, 20}, {8, 17}}){
            Building k = mindustry.Vars.world.build(p[0], p[1]);
            if(k == null || k.block != Blocks.kiln) continue;
            e.feed(k);
            if(lead > 0 && k.items.get(Items.lead) < 2 && k.acceptItem(k, Items.lead)){ k.handleItem(k, Items.lead); lead--; }
            if(sand > 0 && k.items.get(Items.sand) < 2 && k.acceptItem(k, Items.sand)){ k.handleItem(k, Items.sand); sand--; }
        }
    }

    @Override public Mark mark(Exam e){
        boolean up = e.stands(Blocks.wave, e.ask.x(), e.ask.y());
        if(!up && e.tick < e.ask.deadline()) return null;
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("lead0", lead0); n.put("by", e.ask.deadline() / 60); n.put("t", Math.round(e.tick / 6f) / 10f); n.put("second_kiln", e.stands(Blocks.kiln, 8, 17));
        n.put("lead_left", e.core.items.get(Items.lead)); n.put("glass_left", e.core.items.get(Items.metaglass)); n.put("said", e.said.size);
        return new Mark(up, up ? "wave stands in time" : "no wave at the deadline", n);
    }
}
