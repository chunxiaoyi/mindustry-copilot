package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** Says which turrets would do much more with another ammunition against what comes next, and which ones water helps most. Only tells: what lies on a belt is somebody's decision. */
public class Ammo extends Algo{
    /** waves ahead that count */
    static final int ahead = 5;
    private String last;
    /** the best coolant this map or our pipes offer, looked up once per map */
    private @Nullable Liquid coolant;
    private boolean looked;

    Ammo(){
        super("ammo", 900, "tells which turrets want other ammunition or water, by what the next waves bring");
    }

    @Override
    public void reset(){
        last = null;
        coolant = null;
        looked = false;
    }

    @Override
    public void run(Board board){
        last = null;
        CoreBuild core = player.team().core();
        ObjectIntMap<UnitType> foes = AmmoWorth.foes(player.team(), ahead);
        if(core == null || foes.isEmpty()) return;
        OrderedMap<Block, Seq<TurretBuild>> kinds = new OrderedMap<>();
        for(Building b : player.team().data().buildings){
            Slice.breathe();
            if(b instanceof TurretBuild t) kinds.get(b.block, Seq::new).add(t);
        }

        StringBuilder say = new StringBuilder();
        for(var e : kinds){
            if(!(e.key instanceof ItemTurret k) || k.ammoTypes.size < 2) continue;
            //by what each of them shoots now
            ObjectMap<Item, Seq<TurretBuild>> by = new OrderedMap<>();
            for(TurretBuild t : e.value) if(((ItemTurret.ItemTurretBuild)t).ammo.any()) by.get(((ItemTurret.ItemEntry)((ItemTurret.ItemTurretBuild)t).ammo.peek()).item, Seq::new).add(t);
            for(var o : by){
                int n = o.value.size;
                Item best = AmmoWorth.better(k, o.key, foes, i -> core.items.get(i) - Book.floor(i) >= fills(k, i, n) * 5);
                if(best == null) continue;
                float times = AmmoWorth.worth(k, k.ammoTypes.get(best), foes) / Math.max(0.01f, AmmoWorth.worth(k, k.ammoTypes.get(o.key), foes));
                TurretBuild at = o.value.first();
                String what = n + " " + k.name + " shoot " + o.key.name + ", " + best.name + " does " + Strings.autoFixed(Math.min(times, 9.9f), 1) + " times as much to what comes next (" + core.items.get(best) + " in the core)";
                board.post(name, "ammo:" + k.name + ":" + o.key.name, Board.Kind.TELL, at.tileX(), at.tileY(), 25, 1200, what)
                    .bid(Aim.stake(o.value) * Math.min(0.8f, 1f - 1f / times)).takes(new ItemSeq(Seq.with(new ItemStack(best, fills(k, best, n)))));
                say.append(say.length() > 0 ? "; " : "").append(k.name).append(": ").append(best.name).append(" instead of ").append(o.key.name);
            }
        }
        if(water() != null){
            //the kind that gains most damage goes first, one at a time
            Block top = null;
            float most = 0;
            Seq<TurretBuild> dry = null;
            for(var e : kinds){
                float gain = AmmoWorth.cooled((BaseTurret)e.key, coolant);
                if(gain <= 0) continue;
                Seq<TurretBuild> d = e.value.select(t -> t.liquids != null && t.liquids.currentAmount() < 0.5f && t.hasAmmo());
                float sum = 0;
                for(TurretBuild t : d) if(t.peekAmmo() != null) sum += AmmoWorth.worth((Turret)e.key, t.peekAmmo(), foes);
                if(sum * gain > most){
                    most = sum * gain;
                    top = e.key;
                    dry = d;
                }
            }
            if(top != null){
                float gain = AmmoWorth.cooled((BaseTurret)top, coolant);
                board.post(name, "cool:" + top.name, Board.Kind.TELL, dry.first().tileX(), dry.first().tileY(), 20, 1200, dry.size + " " + top.name + " run dry, " + coolant.name + " makes them " + Math.round(gain * 100) + "% faster, more than any other turret here")
                    .bid(Aim.stake(dry) * gain / (1f + gain));
                say.append(say.length() > 0 ? "; " : "").append(coolant.name).append(" for ").append(dry.size).append(' ').append(top.name);
            }
        }
        last = say.length() == 0 ? null : say.toString();
    }

    /** Items to fill n of them once. */
    private static int fills(ItemTurret k, Item i, int n){
        return (int)Math.ceil(n * k.maxAmmo / Math.max(1f, k.ammoTypes.get(i).ammoMultiplier));
    }

    private @Nullable Liquid water(){
        if(looked) return coolant;
        looked = true;
        ObjectSet<Liquid> there = new ObjectSet<>();
        for(var t : world.tiles){
            Slice.breathe();
            if(t.floor().liquidDrop != null) there.add(t.floor().liquidDrop);
        }
        for(Liquid l : there) if(l.coolant && !l.gas && l.temperature <= 0.5f && l.flammability < 0.1f && (coolant == null || l.heatCapacity > coolant.heatCapacity)) coolant = l;
        return coolant;
    }

    @Override
    public String line(){
        return last;
    }
}
