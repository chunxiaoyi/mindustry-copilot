package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.ctype.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.campaign.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * How much each building matters when there isn't enough for all of them. What feeds something matters as much as that,
 * followed back through belts, pipes, bridges, unloaders and the core, item by item. Works in small steps.
 */
public class Feeds{
    /** scores: below 1000 it only makes more of what is full anyway, 1000 to 1999 production, from 2000 on it is a matter of
     * survival; fuel keeps reactors running that take power themselves, plant what makes power without any, or blows up */
    static final float waste = 0, export = 500, make = 1000, guard = 2000, unknown = 2500, fuel = 2900, plant = 3000;
    /** share of the core's room above which a stock is enough to live on for a while */
    static final float ample = 0.2f;

    final ObjectFloatMap<Building> score = new ObjectFloatMap<>();
    private final ObjectSet<Building> done = new ObjectSet<>();
    private final LongMap<Boolean> seen = new LongMap<>();
    private final PriorityQueue<Object[]> queue = new PriorityQueue<>((a, b) -> Float.compare((Float)b[0], (Float)a[0]));
    private final ArrayDeque<Object[]> stack = new ArrayDeque<>();
    private final Seq<Building> all, boosters = new Seq<>();
    private final ObjectMap<Building, Seq<Building>> shots = new ObjectMap<>();
    private final CoreBuild core;
    /** measured by whoever asks, by building: power used and made per second when nothing speeds it up, and how much a booster speeds up */
    IntFloatMap uses = new IntFloatMap(), makes = new IntFloatMap(), boosts = new IntFloatMap();
    /** how many times as fast each one runs with all boosters, and with only those that stay on */
    final IntFloatMap fast = new IntFloatMap(), slow = new IntFloatMap();
    /** boosters that take more power than they bring, and what is used less around them when they are off */
    final ObjectFloatMap<Building> saves = new ObjectFloatMap<>();
    /** the turrets such a booster covers, the ones that see furthest first; empty when it only covers shields and repair */
    final ObjectMap<Building, Seq<Building>> guards = new ObjectMap<>();
    private final ObjectMap<Building, Seq<Building>> around = new ObjectMap<>();
    private float now;
    private int at, stage;

    Feeds(Seq<Building> all, CoreBuild core){
        this.all = all;
        this.core = core;
    }

    /** @return true when everything has its score */
    boolean step(int work){
        while(work > 0){
            Slice.breathe();
            if(stage == 0){
                if(at >= all.size){
                    stage = 1;
                    at = 0;
                    continue;
                }
                start(all.get(at++));
                work--;
            }else if(!stack.isEmpty()){
                Object[] s = stack.pop();
                back((Building)s[0], (UnlockableContent)s[1]);
                work--;
            }else if(!queue.isEmpty()){
                Object[] q = queue.poll();
                Building b = (Building)q[1];
                float s = (Float)q[0];
                if(s < score.get(b, -1f) || !done.add(b)) continue;
                now = s;
                demand(b);
                work -= 3;
            }else{
                //three times over the boosters: what they reach, which of them stay on, what the others save
                if(at >= boosters.size){
                    if(stage == 4) return true;
                    if(stage++ == 2){
                        ObjectFloatMap<Building> gross = new ObjectFloatMap<>();
                        for(Building o : boosters) gross.put(o, around.get(o).sumf(b -> b.power != null && b.power.graph == o.power.graph ? makes.get(b.id, 0f) * (boosts.get(o.id, 1f) - 1f) : 0f));
                        boosters.sort(o -> -gross.get(o, 0f));
                    }
                    at = 0;
                    continue;
                }
                Building o = boosters.get(at++);
                if(stage == 2) reach(o);
                else if(stage == 3) boost(o);
                else spare(o);
                work -= 40;
            }
        }
        return false;
    }

    static float use(Building b){
        return b.block.consPower == null || b.block.consPower.buffered ? 0f : b.block.consPower.usage;
    }

    private void raise(Building b, float s){
        float old = score.get(b, -1f);
        if(old == unknown && carries(b.block) && !done.contains(b)) old = -1f;
        if(s <= old) return;
        score.put(b, s);
        done.remove(b);
        queue.add(new Object[]{s, b});
    }

    /** What it is worth by itself, before anything that lives on it is counted. */
    private void start(Building b){
        Block k = b.block;
        if(b instanceof MassDriver.MassDriverBuild m && m.link != -1 && world.build(m.link) instanceof MassDriver.MassDriverBuild t) shots.get(t, Seq::new).add(b);
        if(k instanceof OverdriveProjector){
            boosters.add(b);
            return;
        }
        if(k instanceof PowerGenerator){
            //also one that is off: what feeds it stops by itself when it is full, and it has to come back later
            if(k.consumers.length > 0) raise(b, use(b) > 0 ? fuel : plant);
            return;
        }
        if(k instanceof BaseTurret || k instanceof MendProjector || k instanceof RegenProjector || k instanceof ForceProjector || k instanceof RepairTurret || k instanceof BaseShield || k instanceof ShockwaveTower || k instanceof ShieldWall || k instanceof Radar){
            raise(b, guard);
            return;
        }
        if(k instanceof LaunchPad || k instanceof Accelerator){
            raise(b, export);
            return;
        }
        float v = worth(b);
        if(v >= 0){
            float x = v / Math.max(use(b), use(b) > 0 ? 0.01f : 1f);
            raise(b, v == 0 ? waste + 1 : make + 999f * x / (x + 0.01f));
            return;
        }
        if(k instanceof Pump || k instanceof LightBlock || carries(k)){
            //only as good as what it feeds; a carrier that seems to lead nowhere may be turned by hand or by a processor, so it is left alone
            if(use(b) > 0) score.put(b, carries(k) ? unknown : waste);
            return;
        }
        if(use(b) > 0) raise(b, unknown);
    }

    static boolean carries(Block k){
        return k instanceof ItemBridge || k instanceof MassDriver || k instanceof Conveyor || k instanceof StackConveyor || k instanceof Conduit || k instanceof LiquidRouter;
    }

    /** Value it adds per tick, less for what the core is full of. -1 when it isn't a producer. */
    private float worth(Building b){
        if(b instanceof Drill.DrillBuild d){
            if(d.dominantItem == null) return 0;
            return d.dominantItem.cost * scarce(d.dominantItem) * d.dominantItems / ((Drill)b.block).getDrillTime(d.dominantItem);
        }
        if(b.block instanceof GenericCrafter g){
            float v = 0;
            if(g.outputItems != null) for(ItemStack s : g.outputItems) v += s.amount * s.item.cost * scarce(s.item);
            return v / g.craftTime;
        }
        if(b.block instanceof Separator p){
            float v = 0, n = 0;
            for(ItemStack s : p.results){
                v += s.amount * s.item.cost * scarce(s.item);
                n += s.amount;
            }
            return n == 0 ? 0 : v / n / p.craftTime;
        }
        if(b instanceof UnitFactory.UnitFactoryBuild u){
            var f = (UnitFactory)b.block;
            if(u.currentPlan < 0 || u.currentPlan >= f.plans.size) return 0;
            var p = f.plans.get(u.currentPlan);
            float v = 0;
            for(ItemStack s : p.requirements) v += s.amount * s.item.cost;
            return v / p.time;
        }
        if(b.block instanceof Reconstructor r){
            float v = 0;
            for(var c : r.consumers) if(c instanceof ConsumeItems i) for(ItemStack s : i.items) v += s.amount * s.item.cost;
            return v / r.constructTime;
        }
        return -1;
    }

    private float scarce(Item i){
        if(core == null) return 1f;
        float f = core.items.get(i) / (float)Math.max(1, core.getMaximumAccepted(i));
        return f >= 0.98f ? 0f : 1f - f * 0.9f;
    }

    private void reach(Building o){
        Seq<Building> l = new Seq<>();
        float f = boosts.get(o.id, 1f);
        //pipes and belts run as well without it
        indexer.eachBlock(o, ((OverdriveProjector)o.block).range, b -> b.block.canOverdrive && !carries(b.block), b -> {
            l.add(b);
            if(f > fast.get(b.id, 1f)) fast.put(b.id, f);
        });
        around.put(o, l);
    }

    /**
     * It makes generators give more, and everything else take more. What can be stopped by itself doesn't count against it:
     * then it still brings more than it takes when those are off.
     */
    private void boost(Building o){
        float f = boosts.get(o.id, 1f), gain = 0, cost = uses.get(o.id, use(o) * 60f), best = waste;
        boolean lit = false, needed = false;
        Seq<Building> turrets = new Seq<>();
        for(Building b : around.get(o)){
            boolean here = b.power != null && b.power.graph == o.power.graph;
            float more = Math.max(0f, f - slow.get(b.id, 1f)), s = score.get(b, -1f);
            if(b.block instanceof PowerGenerator){
                if(use(b) > 0) lit |= b.enabled;
                else if(here) gain += makes.get(b.id, 0f) * more;
                continue;
            }
            if(here && use(b) > 0 && Power.tier(b, s) < 0) cost += uses.get(b.id, 0f) * more;
            if(s >= fuel){
                //a pump that stands still half of the time keeps up without it
                if(use(b) > 0 && uses.get(b.id, use(b) * 60f) * f < use(b) * 57f) continue;
                needed = true;
            }
            if(b.block instanceof BaseTurret) turrets.add(b);
            if(s > best && s != unknown) best = s;
        }
        if(gain >= cost) best = plant;
        else if(lit) best = Math.max(best, fuel);
        else if(!needed){
            saves.put(o, 0f);
            if(best >= guard){
                turrets.sort(b -> -((BaseTurret)b.block).range);
                guards.put(o, turrets);
            }
            raise(o, best >= guard ? best : Math.max(waste + 0.5f, best - 1f));
            return;
        }
        for(Building b : around.get(o)) if(f > slow.get(b.id, 1f)) slow.put(b.id, f);
        raise(o, best);
    }

    private void spare(Building o){
        if(!saves.containsKey(o)) return;
        float sum = 0;
        for(Building b : around.get(o)){
            float more = fast.get(b.id, 1f) - slow.get(b.id, 1f);
            if(more <= 0 || use(b) <= 0 || b.power == null || b.power.graph != o.power.graph || idle(score.get(b, unknown))) continue;
            sum += uses.get(b.id, 0f) * more / Math.max(1, boosters.count(x -> saves.containsKey(x) && b.within(x, ((OverdriveProjector)x.block).range + b.hitSize() / 2f)));
        }
        saves.put(o, sum);
    }

    /** Whether it stops even before the boosters do. */
    static boolean idle(float s){
        return s <= waste + 1f;
    }

    // ---- what it lives on ----

    private void demand(Building b){
        Block k = b.block;
        if(k instanceof ItemTurret t) for(Item i : t.ammoTypes.keys()) into(b, i);
        else if(b instanceof UnitFactory.UnitFactoryBuild u){
            var f = (UnitFactory)k;
            if(u.currentPlan >= 0 && u.currentPlan < f.plans.size) for(ItemStack s : f.plans.get(u.currentPlan).requirements) into(b, s.item);
        }else if(!carries(k)) for(Item i : content.items()) if(i.id < k.itemFilter.length && k.itemFilter[i.id]) into(b, i);
        if(k instanceof LiquidTurret t) for(Liquid l : t.ammoTypes.keys()) into(b, l);
        else if(!carries(k)) for(Liquid l : content.liquids()) if(l.id < k.liquidFilter.length && k.liquidFilter[l.id]) into(b, l);
    }

    private void into(Building b, UnlockableContent c){
        for(int i = 0; i < b.proximity.size; i++) offer(b, b.proximity.get(i), c, 0);
        if(b instanceof ItemBridge.ItemBridgeBuild i) for(int n = 0; n < i.incoming.size; n++){
            Building a = world.build(i.incoming.items[n]);
            if(a != null) visit(a, c);
        }
        if(b instanceof MassDriver.MassDriverBuild){
            Seq<Building> l = shots.get(b);
            if(l != null) for(Building a : l) visit(a, c);
        }
    }

    private void visit(Building a, UnlockableContent c){
        long key = (long)a.pos() * 256 + (c instanceof Item ? c.id : 128 + c.id);
        if(seen.containsKey(key)) return;
        seen.put(key, Boolean.TRUE);
        stack.push(new Object[]{a, c});
    }

    /** One place further back. */
    private void back(Building a, UnlockableContent c){
        if(use(a) > 0) raise(a, now);
        if(a instanceof Unloader.UnloaderBuild){
            for(Building s : a.proximity) if(s.items != null && c instanceof Item && s.block.unloadable && !carries(s.block)){
                if(s.block instanceof StorageBlock) visit(s, c);
                else if(makes(s, c)) raise(s, now);
            }
            return;
        }
        CoreBuild home = a instanceof CoreBuild o ? o : a instanceof StorageBlock.StorageBuild s && s.linkedCore instanceof CoreBuild o ? o : null;
        if(home != null && c instanceof Item i){
            if(home.items.get(i) >= home.getMaximumAccepted(i) * ample) return;
            into(home, c);
            for(Building p : home.proximity) if(p instanceof StorageBlock.StorageBuild s && s.linkedCore == home) into(p, c);
            return;
        }
        into(a, c);
    }

    private static boolean makes(Building a, UnlockableContent c){
        Block k = a.block;
        if(c instanceof Item i){
            if(a instanceof Drill.DrillBuild d) return d.dominantItem == i;
            if(k instanceof GenericCrafter g){
                if(g.outputItems != null) for(ItemStack s : g.outputItems) if(s.item == i) return true;
                return false;
            }
            if(k instanceof Separator p) for(ItemStack s : p.results) if(s.item == i) return true;
            return false;
        }
        if(k instanceof SolidPump s) return s.result == c;
        if(a instanceof Pump.PumpBuild p) return p.liquidDrop == c;
        if(k instanceof GenericCrafter g && g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) if(s.liquid == c) return true;
        return k instanceof ConsumeGenerator g && g.outputLiquid != null && g.outputLiquid.liquid == c;
    }

    /** Whether a hands c to its neighbour b, looking through what has no memory of its own. */
    private void offer(Building b, Building a, UnlockableContent c, int depth){
        if(depth > 6 || a.team != b.team) return;
        Block k = a.block;
        boolean item = c instanceof Item;
        if(k instanceof Junction || k instanceof DuctJunction ? item : k instanceof LiquidJunction && !item){
            Building p = across(b, a, 2);
            if(p != null) offer(a, p, c, depth + 1);
            return;
        }
        if(a instanceof Sorter.SorterBuild s && item){
            if((s.sortItem == c) != ((Sorter)k).invert){
                Building p = across(b, a, 2);
                if(p != null) offer(a, p, c, depth + 1);
            }else for(int d = 1; d < 4; d += 2){
                Building p = across(b, a, d);
                if(p != null) offer(a, p, c, depth + 1);
            }
            return;
        }
        if(k instanceof OverflowGate && item){
            for(int d = 1; d < 4; d++){
                Building p = across(b, a, d);
                if(p != null) offer(a, p, c, depth + 1);
            }
            return;
        }
        if(makes(a, c)){
            raise(a, now);
            return;
        }
        if(k instanceof Conveyor || k instanceof Duct){
            if(item && a.front() == b) visit(a, c);
        }else if(k instanceof Conduit){
            if(!item && a.front() == b) visit(a, c);
        }else if(a instanceof StackConveyor.StackConveyorBuild s){
            if(item && (a.front() == b || s.link == -1)) visit(a, c);
        }else if(a instanceof ItemBridge.ItemBridgeBuild i){
            if(k.hasItems == item && !((ItemBridge)k).linkValid(a.tile, world.tile(i.link))) visit(a, c);
        }else if(a instanceof MassDriver.MassDriverBuild m){
            if(item && m.link == -1) visit(a, c);
        }else if(a instanceof Unloader.UnloaderBuild u){
            if(item && (u.sortItem == null || u.sortItem == c) && !(b.block instanceof StorageBlock)) visit(a, c);
        }else if(k instanceof Router || k instanceof DuctRouter){
            if(item) visit(a, c);
        }else if(k instanceof LiquidRouter){
            if(!item) visit(a, c);
        }
    }

    /** The neighbour of a on the side that lies d quarter turns from where b is. */
    private static @Nullable Building across(Building b, Building a, int d){
        for(int i = 0; i < 4; i++) if(a.nearby(i) == b) return a.nearby((i + d) % 4);
        return null;
    }
}
