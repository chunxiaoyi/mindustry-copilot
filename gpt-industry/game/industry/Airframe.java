package industry;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import mindustry.game.Schematic;
import mindustry.game.Schematics;
import mindustry.type.ItemStack;
import mindustry.type.UnitType;
import mindustry.world.Block;
import mindustry.world.blocks.units.Reconstructor;
import mindustry.world.blocks.units.UnitFactory;
import mindustry.world.consumers.ConsumeItems;

import static mindustry.Vars.world;
import static mindustry.content.Blocks.*;
import static mindustry.content.UnitTypes.*;

/** Separate production chains cut from two local blueprints. No storage,
 * automatic item transfer or commands are copied. Stages run in payload order. */
record Airframe(int width, int height, List<Stage> stages) {
    /** Centre relative to the lower left. Inputs and duration use base rules. */
    record Stage(Block block, int x, int y, int dir, Object config,
                 ItemStack[] inputs, UnitType unit, float ticks) {}

    int tier() { return stages.size(); }
    UnitType unit() { return stages.get(tier()-1).unit(); }

    List<Site> at(int x, int y) {
        if (x<0 || y<0 || x>world.width()-width || y>world.height()-height) return List.of();
        return stages.stream().map(s -> new Site(world.tile(x+s.x,y+s.y),s.block,s.dir,s.config)).toList();
    }

    static List<Airframe> load(Consumer<String> log) {
        var out=new ArrayList<Airframe>();
        out.addAll(load("Airframe",log));
        out.addAll(load("Groundframe",log));
        return List.copyOf(out);
    }

    private static List<Airframe> load(String id, Consumer<String> log) {
        try (var file = Airframe.class.getResourceAsStream("module-"+id+".msch")) {
            if (file==null) throw new IOException("missing module-"+id+".msch");
            var plan = Schematics.read(file);
            if (id.equals("Groundframe")) {
                if (plan.width!=11 || plan.height!=10) throw new IOException("unexpected dimensions");
                // The shorter cut ends at the first reconstructor, facing east.
                return List.of(cut(plan,nova,1,6,3, 1,2,0, 4,2,0),
                               cut(plan,nova,0,11,5, 1,2,0, 4,2,0, 8,2,0));
            }
            if (plan.width!=15 || plan.height!=14) throw new IOException("unexpected dimensions");
            // The three original outlets point west, west and south. The upper
            // two chains are independent of the longer line along the base.
            return List.of(cut(plan,mono,4,3,3, 1,5,2),
                           cut(plan,mono,7,3,6, 1,11,3, 1,8,2),
                           cut(plan,mono,0,11,5, 1,1,0, 4,1,0, 8,2,3));
        } catch (IOException | RuntimeException e) {
            log.accept(id+" unavailable " + e);
            return List.of();
        }
    }

    private static Airframe cut(Schematic plan, UnitType base, int bottom, int width, int height, int... anchors)
            throws IOException {
        Block[] machinery = {base==mono ? airFactory : groundFactory, additiveReconstructor, multiplicativeReconstructor};
        UnitType[] products = base==mono ? new UnitType[]{mono,poly,mega} : new UnitType[]{nova,pulsar,quasar};
        var stages = new ArrayList<Stage>();
        for (int i=0; i<anchors.length; i+=3) {
            int x=anchors[i], y=anchors[i+1], step=i/3;
            var t=plan.tiles.find(p -> p.x==x && p.y==y);
            UnitType output=products[step];
            if (t==null || t.block!=machinery[step] || t.rotation!=anchors[i+2] ||
                    t.block.size!=(step==2 ? 5 : 3))
                throw new IOException("unexpected airframe part at "+x+","+y);
            ItemStack[] inputs;
            float ticks;
            if (t.block instanceof UnitFactory factory) {
                if (!(t.config instanceof Integer n) || n<0 || n>=factory.plans.size ||
                        factory.plans.get(n).unit!=output) throw new IOException("unexpected air plan");
                var recipe=factory.plans.get(n);
                inputs=recipe.requirements;
                ticks=recipe.time;
            } else {
                var r=(Reconstructor)t.block;
                if (t.config!=null || !r.upgrades.contains(p -> p[0]==products[step-1] && p[1]==output) ||
                        !(r.findConsumer(c -> c instanceof ConsumeItems) instanceof ConsumeItems recipe))
                    throw new IOException("unexpected reconstruction for "+output);
                inputs=recipe.items;
                ticks=r.constructTime;
            }
            stages.add(new Stage(t.block,t.x,t.y-bottom,t.rotation,t.config,ItemStack.copy(inputs),output,ticks));
        }
        return new Airframe(width,height,List.copyOf(stages));
    }
}
