package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/** What a set of buildings costs against what is there, and what it eats and makes once it runs. */
public class Budget{
    /** items per minute, liquids and power per second; negative is used up */
    final ObjectFloatMap<Item> in = new ObjectFloatMap<>(), out = new ObjectFloatMap<>();
    final ObjectFloatMap<Liquid> lin = new ObjectFloatMap<>(), lout = new ObjectFloatMap<>();
    final ObjectFloatMap<String> either = new ObjectFloatMap<>();
    float made, used;
    /** drills by what they dig: tiles and count */
    final ObjectMap<Item, Seq<BuildPlan>> digs = new OrderedMap<>();
    final Seq<BuildPlan> empty = new Seq<>(), torn = new Seq<>();

    /** @param placed whether the positions are real ones, so that ore and water under them count */
    Budget(Seq<BuildPlan> plans, boolean placed){
        for(BuildPlan p : plans) if(!p.breaking && p.block != null) add(p, placed);
    }

    private static <T> void inc(ObjectFloatMap<T> m, T k, float v){
        m.put(k, m.get(k, 0f) + v);
    }

    /** ticks between two rounds of item use, 0 when the block uses none in rounds */
    static float period(Block b){
        if(b instanceof GenericCrafter g) return g.craftTime;
        if(b instanceof Separator s) return s.craftTime;
        if(b instanceof ConsumeGenerator g) return g.itemDuration;
        if(b instanceof NuclearReactor n) return n.itemDuration;
        if(b instanceof ImpactReactor n) return n.itemDuration;
        if(b instanceof Fracker f) return f.itemUseTime;
        if(b instanceof OverdriveProjector o) return o.useTime;
        if(b instanceof MendProjector m) return m.useTime;
        if(b instanceof ForceProjector) return 0;
        if(b instanceof Reconstructor r) return r.constructTime;
        return 0;
    }

    private void add(BuildPlan p, boolean placed){
        Block k = p.block;
        float t = period(k);
        for(Consume c : k.consumers){
            if(c instanceof ConsumePower w){
                if(!w.buffered) used += w.usage * 60f;
                continue;
            }
            if(c.optional || c.booster) continue;
            if(c instanceof ConsumeItems i && t > 0) for(ItemStack s : i.items) inc(in, s.item, s.amount * 3600f / t);
            else if(c instanceof ConsumeItemFilter f && t > 0 && !(c instanceof ConsumeItemExplode)) inc(either, content.items().select(f.filter::get).toString("/", i -> i.name), 3600f / t);
            else if(c instanceof ConsumeLiquid l) inc(lin, l.liquid, l.amount * 60f);
            else if(c instanceof ConsumeLiquids l) for(LiquidStack s : l.liquids) inc(lin, s.liquid, s.amount * 60f);
        }
        if(k instanceof GenericCrafter g){
            if(g.outputItems != null) for(ItemStack s : g.outputItems) inc(out, s.item, s.amount * 3600f / t);
            if(g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) inc(lout, s.liquid, s.amount * 60f);
        }else if(k instanceof Separator s){
            int sum = 0;
            for(ItemStack r : s.results) sum += r.amount;
            for(ItemStack r : s.results) inc(out, r.item, r.amount * 3600f / t / sum);
        }else if(k instanceof PowerGenerator g){
            made += g.powerProduction * 60f;
            if(k instanceof ConsumeGenerator c && c.outputLiquid != null) inc(lout, c.outputLiquid.liquid, c.outputLiquid.amount * 60f);
        }else if(k instanceof SolidPump s) inc(lout, s.result, s.pumpAmount * 60f);
        else if(k instanceof Pump s && placed){
            for(int x = Plan.lo(k, p.x); x <= Plan.hi(k, p.x); x++) for(int y = Plan.lo(k, p.y); y <= Plan.hi(k, p.y); y++){
                Tile l = world.tile(x, y);
                if(l != null && l.floor().liquidDrop != null) inc(lout, l.floor().liquidDrop, s.pumpAmount * 60f * l.floor().liquidMultiplier);
            }
        }else if(k instanceof Drill d && placed){
            var ores = Flow.ores(d, p.x, p.y);
            Item i = Flow.digs(d, p.x, p.y);
            if(i == null) empty.add(p);
            else{
                digs.get(i, Seq::new).add(p);
                inc(out, i, 3600f / d.getDrillTime(i) * ores.get(i));
                //one kind under a drill that pushes the other one out
                if(ores.size > 1) torn.add(p);
            }
        }
    }

    static String amount(float v){
        return v >= 10 ? Math.round(v) + "" : Strings.autoFixed(v, 1);
    }

    private static <T> String list(ObjectFloatMap<T> plus, ObjectFloatMap<T> minus, arc.func.Func<T, String> name, String unit){
        Seq<T> keys = new Seq<>();
        for(var e : plus) keys.add(e.key);
        keys.sort(k -> -(plus.get(k, 0) - minus.get(k, 0)));
        Seq<String> l = new Seq<>();
        for(T k : keys){
            float net = plus.get(k, 0) - minus.get(k, 0);
            if(net > 0.05f) l.add(name.get(k) + " " + amount(net) + unit);
        }
        return l.toString(", ");
    }

    /** What has to come in from outside and what is left over, at full speed. */
    String runs(){
        StringBuilder s = new StringBuilder();
        String eat = list(in, out, i -> i.name, "");
        Seq<String> e = new Seq<>();
        if(!eat.isEmpty()) e.add(eat);
        for(var x : either) e.add(x.key + " " + amount(x.value));
        String drink = list(lin, lout, l -> l.name, "/s");
        String make = list(out, in, i -> i.name, ""), pour = list(lout, lin, l -> l.name, "/s");
        if(e.any() || !drink.isEmpty()) s.append("needs from outside per minute: ").append(e.toString(", ")).append(drink.isEmpty() ? "" : (e.any() ? " · " : "") + drink).append('\n');
        if(!make.isEmpty() || !pour.isEmpty()) s.append("gives per minute: ").append(make).append(pour.isEmpty() ? "" : (make.isEmpty() ? "" : " · ") + pour).append('\n');
        if(made > 0 || used > 0) s.append("power: ").append(used > 0 ? "uses " + amount(used) + "/s" : "").append(made > 0 ? (used > 0 ? ", " : "") + "makes " + amount(made) + "/s" : "").append('\n');
        return s.toString();
    }

    String drills(){
        if(digs.isEmpty() && empty.isEmpty()) return "";
        StringBuilder s = new StringBuilder("drills: ");
        Seq<Item> kinds = digs.keys().toSeq();
        kinds.sort(i -> -digs.get(i).size);
        Seq<String> l = new Seq<>();
        for(int i = 0; i < kinds.size; i++){
            Seq<BuildPlan> d = digs.get(kinds.get(i));
            l.add(d.size + " on " + kinds.get(i).name + (i == 0 && kinds.size > 0 && d.size > 3 ? "" : " (" + at(d) + ")"));
        }
        if(empty.any()) l.add(empty.size + " on no ore (" + at(empty) + ")");
        s.append(l.toString(", "));
        if(kinds.size > 1) s.append(". ⚠ they don't all dig the same thing");
        if(torn.any()){
            BuildPlan p = torn.first();
            var o = Flow.ores((Drill)p.block, p.x, p.y);
            s.append(". ").append(torn.size).append(" stand on two kinds, ").append(p.x).append(',').append(p.y).append(" on ").append(new Seq<>(o.keys().toSeq()).toString("+", i -> i.name + " " + o.get(i)));
        }
        return s.append('\n').toString();
    }

    private static String at(Seq<BuildPlan> l){
        Seq<String> s = new Seq<>();
        for(int i = 0; i < Math.min(6, l.size); i++) s.add(l.get(i).x + "," + l.get(i).y);
        return s.toString(" ") + (l.size > 6 ? " …" : "");
    }

    /** What the core lacks to finish these, with how fast it comes in. */
    static String shortage(ItemSeq cost){
        if(state.rules.infiniteResources) return "";
        Building core = player.team().core();
        if(core == null) return "";
        Seq<String> l = new Seq<>();
        for(ItemStack s : cost.toSeq()){
            int have = core.items.get(s.item), lack = s.amount - have;
            if(lack <= 0) continue;
            int rate = Ctl.digest.perMinute(s.item);
            l.add(s.item.name + " " + lack + " more (" + (rate > 0 ? "+" + rate + "/min, " + Strings.autoFixed(lack / (float)rate, 1) + " min" : "none coming in") + ")");
        }
        return l.isEmpty() ? "" : "⚠ not enough in the core: " + l.toString(", ") + "\n";
    }
}
