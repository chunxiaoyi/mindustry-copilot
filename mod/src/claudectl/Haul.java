package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.bullet.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import java.lang.reflect.*;

import static mindustry.Vars.*;

/**
 * Idle small units carry what is missing from the core to where it is missing. This class only thinks: who wants what
 * ({@link Look}), and which program a processor needs to deliver it ({@link #code}). The program measures the shortage by
 * itself and runs on the server, so it goes on without us. Everything comes from the content of the game, no names.
 */
public class Haul{
    /** first line of every program of ours; the only thing that tells our processors from those of others */
    public static final String sign = "# claude-haul";
    /** core stock that stays untouched, as a share of what the core can hold: for shells, for things that help many machines, for the rest */
    public static float keepAmmo = 0.01f, keepBoost = 0.02f, keepRest = 0.1f;

    /** One building that wants one item. */
    public static class Want{
        public final Building b;
        public final Item item;
        /** 0 goes first; within a tier the emptier one does */
        public float tier;
        public final boolean ammo;
        /** what one item adds to the number the processor reads */
        public int each = 1;
        /** the number that counts as full, and the one below which a trip is worth it */
        public int full, limit;
        /** items for one trip */
        public int load;
        public float keep;
        /** items it eats in a second while it runs, 0 when unknown */
        public float rate;
        public String why;

        Want(Building b, Item item, boolean ammo){
            this.b = b;
            this.item = item;
            this.ammo = ammo;
        }

        public String key(){
            return b.tile.x + "," + b.tile.y + ":" + item.name;
        }

        @Override
        public String toString(){
            return item.name + " → " + b.block.name + "@" + b.tile.x + "," + b.tile.y;
        }
    }

    /** switches for trying things out */
    public static int x1 = 1, x2 = 1, x3 = 1, x4 = 6;

    // ---- which units ----

    /** Small units that carry things and are good for nothing else that is worth more: straight out of a factory, no mining, building or healing, and they fly. */
    public static boolean carrier(UnitType t){
        return t.logicControllable && t.playerControllable && t.itemCapacity > 0 && t.flying && t.mineTier < 0 && t.buildSpeed <= 0 && !t.canHeal && t.speed > 0 && firstTier(t) && !t.hidden;
    }

    private static ObjectSet<UnitType> first;
    private static int firstOf;

    static boolean firstTier(UnitType t){
        if(first == null || firstOf != content.blocks().size){
            first = new ObjectSet<>();
            firstOf = content.blocks().size;
            for(Block b : content.blocks()) if(b instanceof UnitFactory f) for(var p : f.plans) first.add(p.unit);
        }
        return first.contains(t);
    }

    /** All kinds that could carry on this team right now, the one with the most units first. */
    public static Seq<UnitType> carriers(Team team){
        Seq<UnitType> l = content.units().select(t -> carrier(t) && team.data().countType(t) > 0);
        l.sort(t -> -team.data().countType(t));
        return l;
    }

    /** Nobody's: no processor, no player, no order under way, no mark of a processor that will come back for it. */
    public static boolean free(Unit u){
        return u.isValid() && u.flag == 0 && u.stack.amount == 0 && u.controller() instanceof CommandAI ai && !ai.hasCommand() && ai.attackTarget == null && ai.commandQueue.isEmpty();
    }

    // ---- who wants what ----

    /** Watches the base and remembers who stood still for want of an item. Ask it once a second. */
    public static class Look{
        static class Seen{
            float share;
            int n, round;
        }

        final Team team;
        final IntMap<Seen> seen = new IntMap<>();
        final IntMap<Item> shells = new IntMap<>();
        int round;
        /** share of time without an item from which on a machine is served */
        public float hungry = 0.15f;

        public Look(Team team){
            this.team = team;
        }

        public void reset(){
            seen.clear();
            shells.clear();
            round = 0;
        }

        /** Once a second. */
        public void tick(){
            round++;
            for(Building b : team.data().buildings.copy()){
                Slice.breathe();
                if(b instanceof ItemTurret.ItemTurretBuild t){
                    if(t.ammo.size > 0) shells.put(b.id, ((ItemTurret.ItemEntry)t.ammo.peek()).item);
                    continue;
                }
                if(!eats(b)) continue;
                for(ItemStack s : needs(b)){
                    Seen e = seen.get(b.id * 128 + s.item.id, Seen::new);
                    e.round = round;
                    e.n = Math.min(e.n + 1, 30);
                    boolean out = b.items.get(s.item) < s.amount && ready(b);
                    e.share += ((out ? 1f : 0f) - e.share) / e.n;
                }
            }
            if(round % 120 == 0){
                IntSeq gone = new IntSeq();
                for(var e : seen.entries()) if(e.value.round < round - 60) gone.add(e.key);
                for(int i = 0; i < gone.size; i++) seen.remove(gone.get(i));
            }
        }

        /** how many machines stand still for want of something */
        public int shortOf(){
            int n = 0;
            for(var e : seen.entries()) if(e.value.n >= 10 && e.value.share > 0.5f && e.value.round > round - 3) n++;
            return n;
        }

        float starved(Building b, Item i){
            Seen e = seen.get(b.id * 128 + i.id);
            return e == null || e.n < 5 ? -1f : e.share;
        }

        /** Everybody a processor at this core should care for, most important first. @param served keys that are served now and stay, @param cap items one unit carries */
        public Seq<Want> wants(CoreBuild core, @Nullable ObjectSet<String> served, int cap){
            Seq<Want> l = new Seq<>();
            for(Building b : team.data().buildings.copy()){
                Slice.breathe();
                if(!b.isValid() || team.data().cores.size > 1 && hub(closest(b)) != core) continue;
                if(b instanceof ItemTurret.ItemTurretBuild t){
                    Want w = ammo(t, core, cap);
                    if(w != null) l.add(w);
                }else if(eats(b)){
                    for(ItemStack s : needs(b).copy()){
                        Want w = machine(b, s, core, cap);
                        if(w == null) continue;
                        float st = starved(b, s.item);
                        if(served != null && served.contains(w.key()) || st >= hungry){
                            w.why = "stood still " + (int)(Math.max(st, 0) * 100) + "% of the time without it";
                            l.add(w);
                        }
                    }
                }
            }
            //among machines of one tier the one goes first whose standing still costs most
            float top = 0;
            for(Want w : l) if(!w.ammo) top = Math.max(top, Worth.adds(w.b));
            for(Want w : l) w.tier += Math.min(0.4f, w.b.dst(core) / tilesize / 500f) * (top > 0 ? 0.4f : 1f) + (w.ammo || top <= 0 ? 0f : 0.5f * (1f - Worth.adds(w.b) / top));
            l.sort(w -> w.tier);
            return l;
        }

        CoreBuild closest(Building b){
            return team.data().cores.min(c -> c.dst2(b));
        }

        /** Cores that stand together work as one, they share their stock anyway: the first of them speaks for all. */
        CoreBuild hub(CoreBuild core){
            for(CoreBuild c : team.data().cores) if(c == core || c.within(core, 100 * tilesize) && hub(c) == c) return c;
            return core;
        }

        Seq<CoreBuild> around(CoreBuild hub){
            return team.data().cores.select(c -> hub(c) == hub);
        }

        @Nullable Want ammo(ItemTurret.ItemTurretBuild t, CoreBuild core, int cap){
            ItemTurret block = (ItemTurret)t.block;
            if(!t.enabled) return null;
            Item was = shells.get(t.id);
            //what it shoots already, so that two kinds never meet in one gun; the best that lies there in numbers when it has none
            Item i = was != null && core.items.get(was) > keep(core, keepAmmo) ? was : bestAmmo(block, core);
            if(i == null) return null;
            Want w = new Want(t, i, true);
            w.each = Math.max(1, (int)block.ammoTypes.get(i).ammoMultiplier);
            w.full = block.maxAmmo;
            w.load = Mathf.clamp(Mathf.floor(w.full * 0.7f / w.each), 1, cap);
            float perSecond = block.ammoPerShot * 60f / Math.max(1f, block.reload);
            w.limit = Mathf.clamp(Mathf.ceil(block.ammoPerShot + perSecond * lead(t, core)), w.full / 2, Math.max(w.full / 2, w.full - w.each * Mathf.ceil(w.load * 0.6f)));
            w.keep = keep(core, keepAmmo);
            w.tier = 0;
            w.why = "a gun";
            return w;
        }

        @Nullable Want machine(Building b, ItemStack s, CoreBuild core, int cap){
            Want w = new Want(b, s.item, false);
            w.full = b.getMaximumAccepted(s.item);
            if(w.full <= 0) return null;
            float t = period(b);
            w.rate = t <= 0 ? 0 : s.amount * 60f / t * Math.max(1f, b.timeScale());
            w.load = Mathf.clamp(w.full - s.amount, 1, cap);
            //early enough for the trip, but only with room for a good part of the load when it gets there
            float eaten = w.rate * lead(b, core);
            w.limit = Mathf.clamp(Mathf.ceil(s.amount + eaten), Math.min(s.amount + 1, w.full), Math.max(Math.min(s.amount + 1, w.full), w.full - Mathf.round(Math.max(0, w.load * x4 / 10f - eaten))));
            boolean boost = b.block instanceof mindustry.world.blocks.defense.OverdriveProjector;
            w.keep = keep(core, boost ? keepBoost : keepRest);
            if(core.items.get(s.item) <= w.keep) return null;
            //one trip keeps a slow eater running for minutes and a fast one for a second: the slow ones first
            float all = 0;
            if(t > 0) for(ItemStack o : needs(b)) all += o.amount * 60f / t;
            float lasts = all <= 0 ? 10 : cap / all;
            w.tier = boost ? 1 : lasts >= 20 ? 2 : lasts >= 8 ? 3 : lasts >= 3 ? 4 : 5;
            if(b.block instanceof UnitFactory || b.block instanceof Reconstructor) w.tier = 5;
            return w;
        }
    }

    /** Seconds between ordering a load and its arrival, for a unit of the usual speed. */
    static float lead(Building b, CoreBuild core){
        return 3.5f + 2f * b.dst(core) / tilesize / carrierSpeed;
    }

    /** tiles in a second, set to that of the units in use */
    public static float carrierSpeed = 20f;

    /** Something others asked for by hand, on the board. Null when it doesn't take the item. */
    public static @Nullable Want supply(Building b, Item i, float urgency){
        if(b instanceof LogicBuild || b.block.group == mindustry.world.meta.BlockGroup.transportation) return null;
        Want w;
        if(b instanceof ItemTurret.ItemTurretBuild t){
            BulletType k = ((ItemTurret)b.block).ammoTypes.get(i);
            if(k == null) return null;
            w = new Want(b, i, true);
            w.each = Math.max(1, (int)k.ammoMultiplier);
            w.full = ((ItemTurret)b.block).maxAmmo;
        }else{
            if(b.items == null || !b.block.consumesItem(i) && !(b.block instanceof StorageBlock)) return null;
            w = new Want(b, i, false);
            w.full = b.getMaximumAccepted(i);
            if(w.full <= 0) return null;
        }
        w.load = Mathf.clamp(Mathf.ceil(w.full * 0.5f / w.each), 1, 10);
        w.limit = Math.max(1, w.full - w.load * w.each / 2);
        w.keep = urgency >= 50 ? 10 : 100;
        w.tier = urgency >= 80 ? 0 : urgency >= 50 ? 1 : 3;
        w.why = "asked for on the board";
        return w;
    }

    /** The switch beside it is off. */
    public static boolean off(@Nullable LogicBuild p){
        if(p != null) for(Building b : p.proximity) if(b.block instanceof SwitchBlock && !b.enabled) return true;
        return false;
    }

    static float keep(CoreBuild core, float share){
        return Math.max(10, core.storageCapacity * share);
    }

    static @Nullable Item bestAmmo(ItemTurret block, CoreBuild core){
        Item best = null;
        float score = 0;
        for(var e : block.ammoTypes){
            int have = core.items.get(e.key);
            if(have <= keep(core, keepAmmo)) continue;
            //plenty of it counts as much as its punch: a scarce kind is gone in the middle of the fight
            //and with few hands to carry, what lasts longer in the gun is worth more
            float s = dps(e.value) * Mathf.sqrt(e.value.ammoMultiplier / Math.max(0.1f, e.value.reloadMultiplier)) * Mathf.clamp(have / (core.storageCapacity * (e.key.cost >= 1f ? 0.3f : 0.15f)), 0.05f, 1f);
            if(best == null || s > score){
                score = s;
                best = e.key;
            }
        }
        return best;
    }

    public static float dps(BulletType b){
        float d = b.damage * Math.max(1, b.pierce ? 2 : 1) + b.splashDamage * Math.max(1f, b.splashDamageRadius / 16f);
        if(b.fragBullet != null) d += b.fragBullets * (b.fragBullet.damage + b.fragBullet.splashDamage) * 0.5f;
        return Math.max(d, 1f) * b.reloadMultiplier;
    }

    /** Takes items to work, and gets better by getting more of them. Never: stores, launch pads, things that blow up from being full. */
    public static boolean eats(Building b){
        Block k = b.block;
        if(b.items == null || !k.hasItems || k instanceof StorageBlock || k instanceof ItemTurret || k instanceof LogicBlock || k instanceof PowerGenerator || k instanceof mindustry.world.blocks.campaign.LaunchPad) return false;
        if(k.nonOptionalConsumers.length == 0) return false;
        for(Consume c : k.nonOptionalConsumers) if(c instanceof ConsumeItems || c instanceof ConsumeItemDynamic) return true;
        return false;
    }

    static final Seq<ItemStack> tmp = new Seq<>();

    public static Seq<ItemStack> needs(Building b){
        tmp.clear();
        for(Consume c : b.block.nonOptionalConsumers){
            ItemStack[] l = c instanceof ConsumeItems i ? i.items : c instanceof ConsumeItemDynamic d ? d.items.get(b) : null;
            if(l == null) continue;
            float m = c.multiplier.get(b);
            for(ItemStack s : l) if(b.acceptItem(b, s.item) || b.items.get(s.item) > 0) tmp.add(m == 1f ? s : new ItemStack(s.item, Math.round(s.amount * m)));
        }
        return tmp;
    }

    /** It would run if only the items were there: switched on, room for what it makes, power and water present. */
    public static boolean ready(Building b){
        if(!b.enabled || !b.shouldConsume()) return false;
        for(Consume c : b.block.nonOptionalConsumers){
            if(c instanceof ConsumeItems || c instanceof ConsumeItemDynamic) continue;
            if(c.efficiency(b) <= 0.05f) return false;
        }
        return true;
    }

    private static final ObjectMap<Class<?>, Field> clocks = new ObjectMap<>();

    /** Ticks one round of work takes, 0 when the block doesn't say. */
    static float period(Building b){
        if(b instanceof UnitFactory.UnitFactoryBuild f) return f.currentPlan < 0 ? 0 : ((UnitFactory)b.block).plans.get(f.currentPlan).time;
        Field f = clocks.get(b.block.getClass(), () -> {
            for(String n : new String[]{"craftTime", "useTime", "constructTime", "itemDuration", "itemUseTime"}){
                for(Class<?> c = b.block.getClass(); c != null; c = c.getSuperclass()){
                    try{
                        Field x = c.getDeclaredField(n);
                        if(x.getType() != float.class) continue;
                        x.setAccessible(true);
                        return x;
                    }catch(ReflectiveOperationException | RuntimeException ignored){
                    }
                }
            }
            return null;
        });
        try{
            return f == null ? 0 : f.getFloat(b.block);
        }catch(IllegalAccessException e){
            return 0;
        }
    }

    // ---- the program ----

    /** Everything one program is made from. */
    public static class Job{
        public LogicBuild at;
        public CoreBuild core;
        /** all cores to load at, {@link #core} among them */
        public Seq<CoreBuild> cores = new Seq<>();
        public UnitType type;
        public int slots = 6;
        public Seq<Want> wants = new Seq<>();
        /** a switch beside the processor; off lets all units go */
        public @Nullable Building off;
        /** x, y, radius in tiles: idle units in these circles may be taken, and no others. The first ones are the cores. */
        public Seq<float[]> pens = new Seq<>();
        /** the same, for places where people parked their units */
        public Seq<float[]> keepOut = new Seq<>();
        /** seconds without work after which a unit is given back */
        public float rest = 1.5f;
    }

    static class Asm{
        final Seq<String> lines = new Seq<>();
        final ObjectIntMap<String> at = new ObjectIntMap<>();

        void a(String l){
            lines.add(l);
        }

        void l(String name){
            at.put(name, lines.size);
        }

        /** Runs what stands at a label and comes back to the next line. */
        void call(String label){
            a("op add ret @counter 1");
            a("set @counter " + label);
        }

        String text(){
            StringBuilder s = new StringBuilder();
            for(String l : lines){
                String[] p = l.split(" ");
                for(int i = 0; i < p.length; i++) if(p[i].startsWith("{")) p[i] = "" + at.get(p[i].substring(1, p[i].length() - 1), -1);
                s.append(String.join(" ", p)).append('\n');
            }
            return s.toString();
        }
    }

    /** What the last {@link #code} call made: links to go with it and how many wants found room. */
    public static class Made{
        public String code;
        public Seq<LogicLink> links = new Seq<>();
        public Seq<Want> wants = new Seq<>();
        public int lines;

        public byte[] config(){
            return LogicBlock.compress(code, links);
        }
    }

    static String num(double v){
        return v == Math.rint(v) && Math.abs(v) < 1e9 ? "" + (long)v : Strings.autoFixed((float)v, 4);
    }

    static float cx(Building b){
        return b.x / tilesize;
    }

    static float cy(Building b){
        return b.y / tilesize;
    }

    /** Lines a want takes, and the rest of the program. */
    private static final int near = 21, far = 28, slot = 48, common = 161;

    /** Writes the program. Takes as many wants as fit, the first ones first. */
    public static Made code(Job j){
        //the estimate is on the safe side: whatever room it leaves is for more places
        Made best = null;
        for(int more = 0; more <= 100; more += 20){
            Made m = code(j, more);
            if(m.lines > mindustry.logic.LExecutor.maxInstructions || m.config().length > 15000) break;
            best = m;
            if(m.wants.size == j.wants.size) break;
        }
        if(best == null) throw new IllegalStateException("program too long");
        return best;
    }

    private static Made code(Job j, int spare){
        Made m = new Made();
        LogicBuild p = j.at;
        int left = mindustry.logic.LExecutor.maxInstructions + spare - common - slot * j.slots - (j.keepOut.size + j.pens.size) * 4;
        ObjectMap<Building, String> names = new ObjectMap<>();
        link(m, p, j.core, names);
        if(j.off != null) link(m, p, j.off, names);
        ObjectSet<String> groups = new ObjectSet<>();
        for(Want w : j.wants){
            Slice.breathe();
            boolean linked = p.validLink(w.b);
            int cost = (linked ? near : far) + (brim(j.core, w.item) ? 1 : 0) + (groups.contains(group(w)) ? 0 : 4);
            if(cost > left) continue;
            left -= cost;
            groups.add(group(w));
            m.wants.add(w);
            if(linked) link(m, p, w.b, names);
        }

        Asm c = new Asm();
        String core = names.get(j.core), bind = "@" + j.type.name;
        boolean many = j.cores.size > 1;
        int small = many ? j.cores.min(o -> o.block.size).block.size : j.core.block.size;
        float reach = logicItemTransferRange;
        String rc = num((reach + small * tilesize / 2f - 3f) / tilesize), rw = num((reach + tilesize / 2f - 3f) / tilesize);
        float tilesPerSecond = j.type.speed * 60f / tilesize;
        String msPerTile = num(1000f / tilesPerSecond * 1.3f);

        //units that an earlier program of this processor was busy with go on, with what they have in the hold
        for(int i=0;i<m.wants.size;i++) c.a("set delivered"+i+" 0");
        c.a("ubind " + bind);
        c.a("set f @unit");
        c.a("set cnt 0");
        c.a("set m 0");
        c.l("mine");
        c.a("sensor c @unit @controller");
        c.a("jump {mine2} notEqual c @this");
        c.a("op mul c m 2");
        c.a("op add m m 1");
        c.a("jump {spare} greaterThan m " + j.slots);
        c.a("op add @counter @counter c");
        for(int k = 0; k < j.slots; k++){
            c.a("set u" + k + " @unit");
            c.a("jump {mine2} always 0 0");
        }
        c.l("spare");
        c.a("ucontrol unbind 0 0 0 0 0");
        c.l("mine2");
        c.a("ubind " + bind);
        c.a("op add cnt cnt 1");
        c.a("jump {top} greaterThan cnt 200");
        c.a("jump {mine} notEqual @unit f");
        c.l("top");
        if(j.off != null){
            c.a("sensor c " + names.get(j.off) + " @enabled");
            c.a("jump {stop} equal c 0");
        }

        for(int k = 0; k < j.slots; k++){
            c.a("jump {v" + k + "} strictEqual u" + k + " null");
            c.a("ubind u" + k);
            c.a("sensor c u" + k + " @controller");
            c.a("jump {e" + k + "} notEqual c @this");
            c.a("jump {t" + k + "} equal P" + k + " 1");
            c.a("jump {d" + k + "} equal P" + k + " 2");
            c.a("jump {e" + k + "} lessThan rest @time");
            c.a("jump {n" + k + "} always 0 0");
            c.l("v" + k);
            c.a("jump {n" + k + "} greaterThan rest @time");
            c.a("jump {e" + k + "} always 0 0");
            c.l("t" + k);
            c.a("ucontrol itemTake " + (many ? "k" + k : core) + " i" + k + " q" + k + " 0 0");
            c.a("sensor n u" + k + " @totalItems");
            c.a("jump {e" + k + "} greaterThan n 0");
            c.a("jump {n" + k + "} greaterThan D" + k + " @time");
            c.a("jump {e" + k + "} always 0 0");
            c.l("d" + k);
            c.a("jump {e" + k + "} strictEqual b" + k + " null");
            c.a("sensor had @unit @totalItems");
            c.a("ucontrol itemDrop b" + k + " q" + k + " 0 0 0");
            c.a("sensor n u" + k + " @totalItems");
            // Count actual accepted items at a job. A return to the core
            // has J=0. A dead or reclaimed unit is not a delivery.
            c.a("jump {ack" + k + "} equal J" + k + " 0");
            c.a("jump {ack" + k + "} greaterThanEq n had");
            c.a("sensor ctl @unit @controller");
            c.a("jump {ack" + k + "} notEqual ctl @this");
            c.a("op sub delta had n");
            c.a("op add receipts receipts delta");
            c.a("set recipient J"+k);
            c.a("op add ret @counter 1");
            c.a("set @counter {delivery}");
            c.l("ack" + k);
            c.a("jump {e" + k + "} lessThan n q" + k);
            c.a("jump {n" + k + "} greaterThan D" + k + " @time");
            c.l("e" + k);
            for(String r : new String[]{"U u", "J J", "P P", "D D", "b b", "q q"}) c.a("set " + r.charAt(0) + " " + r.charAt(2) + k);
            c.a("op add back @counter 1");
            c.a("set @counter {think}");
            for(String r : new String[]{"u U", "J J", "P P", "D D", "b b", "q q", "i it"}) c.a("set " + r.charAt(0) + k + " " + r.substring(2));
            if(many) c.a("set k" + k + " K");
            c.l("n" + k);
        }
        c.a("set @counter {top}");

        //---- something happened to a unit, or a place for one is empty. In: U unit, J its want (address), P 1 fetching 2 bringing 3 waiting, D deadline, b target, q load, c controller ----
        c.l("think");
        c.a("jump {alive} strictEqual c @this");
        c.a("set U null");
        c.a("set n 0");
        c.a("jump {next} equal J 0");
        c.a("set sg -1");
        c.call("J");
        c.a("set J 0");
        c.a("jump {next} always 0 0");
        c.l("alive");
        c.a("sensor n U @totalItems");
        c.a("jump {bringing} equal P 2");
        c.a("jump {next} notEqual P 1");
        c.a("jump {giveup} equal n 0");
        c.a("set sg 0");
        c.call("J");
        c.a("jump {go} always 0 0");
        c.l("bringing");
        c.a("jump {giveup} lessThan n q");
        c.a("jump {late} lessThan D @time");
        //the building wasn't in sight yet: look again
        c.a("set sg 0");
        c.a("set q2 q");
        c.call("J");
        c.a("set q q2");
        c.a("set @counter back");
        c.l("late");
        c.a("set sg -1");
        c.a("jump {late2} strictEqual b null");
        c.a("jump {drop} notEqual J 0");
        c.a("jump {next} always 0 0");
        c.l("late2");
        c.a("set sg 1000000");
        c.a("jump {drop} always 0 0");
        c.l("giveup");
        c.a("set sg -1");
        c.a("jump {next} equal J 0");
        c.l("drop");
        c.call("J");
        c.a("set J 0");

        c.l("next");
        c.a("set only null");
        c.a("set eager 1");
        if(x2 == 1){
            //home is where an empty one goes in any case, it needn't wait for the search
            c.a("jump {some} notEqual n 0");
            c.a("jump {scan} strictEqual U null");
            home(c, j, many, rc);
            c.a("jump {scan} always 0 0");
            c.l("some");
        }else c.a("jump {scan} equal n 0");
        c.a("sensor only U @firstItem");
        c.a("set eager 0.5");
        c.l("scan");
        c.a("set pick 0");
        c.a("set best 1000");
        scan(c, m, names, core, j.core);
        c.l("scanned");
        //the search takes a while: somebody may have taken it over meanwhile
        c.a("jump {still} strictEqual U null");
        c.a("sensor c U @controller");
        c.a("jump {still} strictEqual c @this");
        c.a("sensor c U @controlled");
        c.a("jump {still} equal c 0");
        c.a("set U null");
        c.a("set n 0");
        c.a("set only null");
        c.l("still");
        c.a("jump {got} notEqual pick 0");
        c.a("jump {idle} notEqual only null");
        c.a("op add rest @time 300");
        c.l("idle");
        c.a("set P 0");
        c.a("jump {out} strictEqual U null");
        c.a("jump {park} equal n 0");
        home(c, j, many, rc);
        //only what it took from there itself; a core that is full and won't have it back leaves it in the hold, nothing is ever thrown away
        c.a("set b " + (many ? "K" : core));
        c.a("set q n");
        c.a("set P 2");
        c.a("op add D @time 5000");
        c.a("set @counter back");
        c.l("park");
        //no work: home, and there it is anybody's again
        c.a("set P 3");
        if(!many){
            c.a("set kx " + num(cx(j.core)));
            c.a("set ky " + num(cy(j.core)));
        }else c.a("ulocate building core 0 0 kx ky c K");
        c.a("ucontrol approach kx ky " + num(j.core.block.size / 2f + 5) + " 0 0");
        c.a("ucontrol within kx ky " + num(j.core.block.size / 2f + 9) + " w 0");
        c.a("jump {out} equal w 0");
        c.a("ucontrol unbind 0 0 0 0 0");
        c.a("set U null");
        c.l("out");
        c.a("set @counter back");

        c.l("got");
        c.a("jump {have} notEqual U null");
        c.a("set cnt 0");
        c.l("bind");
        c.a("ubind " + bind);
        c.a("jump {none} strictEqual @unit null");
        //somebody's: hands off. One that follows an order keeps its place for a while after it got there
        c.a("sensor c @unit @controlled");
        c.a("jump {idler} equal c 0");
        c.a("jump {bind2} notEqual c @ctrlCommand");
        c.a("set sent @unit");
        c.a("op add until @time 30000");
        c.a("jump {bind2} always 0 0");
        c.l("idler");
        c.a("sensor c @unit @flag");
        c.a("jump {bind2} notEqual c 0");
        //what it has in its hold is somebody's
        c.a("sensor c @unit @totalItems");
        c.a("jump {bind2} greaterThan c 0");
        c.a("jump {idler2} notEqual @unit sent");
        c.a("jump {bind2} greaterThan until @time");
        c.l("idler2");
        c.a("sensor ux @unit @x");
        c.a("sensor uy @unit @y");
        for(float[] z : j.pens){
            c.a("op sub dx ux " + num(z[0]));
            c.a("op sub dy uy " + num(z[1]));
            c.a("op len c dx dy");
            c.a("jump {pen} lessThan c " + num(z[2]));
        }
        c.a("jump {bind2} always 0 0");
        c.l("pen");
        for(float[] z : j.keepOut){
            c.a("op sub dx ux " + num(z[0]));
            c.a("op sub dy uy " + num(z[1]));
            c.a("op len c dx dy");
            c.a("jump {bind2} lessThan c " + num(z[2]));
        }
        c.a("set U @unit");
        c.a("set n 0");
        c.a("jump {have} always 0 0");
        c.l("bind2");
        c.a("op add cnt cnt 1");
        c.a("jump {bind} lessThan cnt 30");
        c.l("none");
        c.a("op add rest @time 1000");
        c.a("set @counter back");

        c.l("have");
        c.a("set J pick");
        c.a("set sg 1");
        c.call("J");
        c.a("jump {go} greaterThan n 0");
        home(c, j, many, rc);
        c.a("set P 1");
        c.a("op add D @time 20000");
        c.a("set @counter back");
        c.l("go");
        c.a("set q n");
        c.a("set P 2");
        c.a("ucontrol approach x y " + rw + " 0 0");
        c.a("sensor ux U @x");
        c.a("sensor uy U @y");
        c.a("op sub ux ux x");
        c.a("op sub uy uy y");
        c.a("op len D ux uy");
        c.a("op mul D D " + msPerTile);
        c.a("op add D D 2200");
        c.a("op add D D @time");
        c.a("set @counter back");

        if(j.off != null){
            c.l("stop");
            c.a("ubind " + bind);
            c.a("sensor c @unit @controller");
            c.a("jump {top} notEqual c @this");
            unload(c, many ? null : core, j.core, rc);
            c.a("ucontrol unbind 0 0 0 0 0");
            c.a("set @counter {top}");
        }

        //---- one entry for each want: books the trip (sg 1), takes it back (-1) or only tells where it goes (0) ----
        for(int i = 0; i < m.wants.size; i++){
            Slice.breathe();
            Want w = m.wants.get(i);
            String n = names.get(w.b);
            c.l("w" + i);
            //others want the same: fill the hold and go round
            //but not of something the core is full of and won't take back: whatever is left over then blocks the hold
            boolean more = !brim(j.core, w.item) && (x1 == 1 || x1 == 2 && w.ammo) && m.wants.contains(o -> o != w && o.item == w.item);
            c.a("op mul c sg " + w.load * w.each);
            c.a("op add p" + i + " p" + i + " c");
            c.a("set it @" + w.item.name);
            c.a("set q " + (more ? j.type.itemCapacity : w.load));
            c.a("set x " + num(cx(w.b)));
            c.a("set y " + num(cy(w.b)));
            if(n != null){
                c.a("set b " + n);
                c.a("set @counter ret");
            }else{
                c.a("set b null");
                c.a("ucontrol getBlock " + num(cx(w.b)) + " " + num(cy(w.b)) + " c z 0");
                c.a("jump {r" + i + "} equal c @" + w.b.block.name);
                c.a("set @counter ret");
                c.l("r" + i);
                c.a("set b" + "w" + i + " z");
                c.a("set b z");
                c.a("set @counter ret");
            }
        }

        // J is the exact item/destination program address, including remote
        // buildings. Keep counters inside this verified processor only.
        c.l("delivery");
        for(int i=0;i<m.wants.size;i++){
            c.a("jump {receipt"+i+"} notEqual recipient {w"+i+"}");
            c.a("op add delivered"+i+" delivered"+i+" delta");
            c.l("receipt"+i);
        }
        c.a("set @counter ret");
        m.lines = c.lines.size;
        m.code = sign + " " + j.type.name + "\n" + c.text();
        return m;
    }

    /** What is still in the hold of @unit goes back first, if there is room for it. Falls through when it is empty or can't be. */
    private static void unload(Asm c, @Nullable String core, CoreBuild at, String rc){
        c.a("sensor n @unit @totalItems");
        c.a("jump {empty} equal n 0");
        c.a("sensor it @unit @firstItem");
        if(core == null) c.a("ulocate building core 0 0 kx ky c K");
        else{
            c.a("set kx " + num(cx(at)));
            c.a("set ky " + num(cy(at)));
            c.a("set K " + core);
        }
        c.a("sensor s K it");
        c.a("sensor w K @itemCapacity");
        c.a("op sub w w s");
        c.a("jump {empty} lessThan w n");
        c.a("ucontrol approach kx ky " + rc + " 0 0");
        c.a("ucontrol itemDrop K n 0 0 0");
        c.a("set @counter {top}");
        c.l("empty");
    }

    /** Off to the core; to the nearest one when there are several. */
    private static void home(Asm c, Job j, boolean many, String rc){
        if(many) c.a("ulocate building core 0 0 kx ky c K");
        c.a("ucontrol approach " + (many ? "kx ky " : num(cx(j.core)) + " " + num(cy(j.core)) + " ") + rc + " 0 0");
    }

    private static String group(Want w){
        return (x3 == 1 ? (int)w.tier : 0) + " " + w.item.name + " " + num(w.keep);
    }

    private static void link(Made m, LogicBuild p, Building b, ObjectMap<Building, String> names){
        if(names.containsKey(b)) return;
        String n = LogicBlock.getLinkName(b.block) + (m.links.size + 1);
        names.put(b, n);
        m.links.add(new LogicLink(b.tile.x - p.tile.x, b.tile.y - p.tile.y, n, true));
    }

    /** Finds the want with the lowest level, weighed by its tier. */
    /** The core has all it can take of this and wouldn't take a rest back. */
    static boolean brim(CoreBuild core, Item i){
        return !state.rules.coreIncinerates && core.items.get(i) > core.storageCapacity * 0.9f;
    }

    private static void scan(Asm c, Made m, ObjectMap<Building, String> names, String core, CoreBuild at){
        OrderedMap<String, IntSeq> by = new OrderedMap<>();
        for(int i = 0; i < m.wants.size; i++) by.get(group(m.wants.get(i)), IntSeq::new).add(i);
        int g = 0, tier = -1;
        for(IntSeq l : by.values()){
            g++;
            Want f = m.wants.get(l.first());
            //whatever comes from here on can't beat a find in the tiers before
            if(x3 == 1 && tier >= 0 && (int)f.tier != tier) c.a("jump {scanned} notEqual pick 0");
            tier = (int)f.tier;
            c.a("jump {g" + g + "go} strictEqual only @" + f.item.name);
            c.a("jump {g" + g + "end} notEqual only null");
            c.a("sensor s " + core + " @" + f.item.name);
            c.a("jump {g" + g + "end} lessThan s " + num(f.keep));
            c.l("g" + g + "go");
            for(int k = 0; k < l.size; k++){
                Slice.breathe();
                int i = l.get(k);
                Want w = m.wants.get(i);
                String n = names.get(w.b), end = "{s" + i + "}";
                c.a("sensor a " + (n == null ? "bw" + i : n) + " @" + (w.ammo ? "ammo" : w.item.name));
                c.a("op add a a p" + i);
                //a rest that nobody takes back goes to whoever has any room for it
                if(brim(at, w.item)) c.a("op mul a a eager");
                c.a("jump " + end + " greaterThanEq a " + w.limit);
                if(n != null) c.a("jump " + end + " strictEqual " + n + " null");
                c.a("op mul a a " + num(1f / w.full));
                c.a("op add a a " + num(w.tier));
                c.a("jump " + end + " greaterThanEq a best");
                c.a("set best a");
                c.a("set pick {w" + i + "}");
                c.l("s" + i);
            }
            c.l("g" + g + "end");
        }
    }

    /** Runs the whole thing: keeps processors where they are needed, and their programs up to date. Works on a server, a client or alone. */
    public static class Manager{
        /** What it can't do itself. */
        public interface Out{
            void write(LogicBuild p, byte[] config);

            /** Asks for buildings; called again every few seconds as long as they are missing. */
            void ask(String key, Seq<BuildPlan> plans, float urgency, String why);

            void done(String key);

            /** a person parked it or gave it an order a while ago */
            boolean personal(Unit u);

            /** A different controller is funding the exact recipe. */
            default boolean reserved(Building b){ return false; }
            default void received(Want w,long amount){}

            /** what we wrote stands in it now: the moment to write down that it is ours */
            default void arrived(LogicBuild p){}

            void log(String saw, String did);

            /** whether this new, empty building can be the one we asked for: not when a friend's name is on it */
            default boolean mine(Building b){
                return b.lastAccessed == null || player == null || b.lastAccessed.equals(player.coloredName());
            }
        }

        public static class Post{
            public CoreBuild core;
            public LogicBlock block;
            public int x, y;
            public @Nullable LogicBuild at;
            public @Nullable UnitType type;
            public Made made;
            public int slots;
            public final ObjectSet<String> served = new ObjectSet<>();
            final Seq<float[]> pens = new Seq<>(), keepOut = new Seq<>();
            int written = -999, missing;
            boolean asked;
            /** switched off by {@link Manager#stop}: it stands there with the program that only brings cargo home, until we go on */
            boolean resting;
            String key;
            /** the last program that {@link Out#arrived} heard of */
            String told = "";
            long lastReceipt;
            long[] byTarget={};
            /** what we know to stand in it, and what we sent and haven't seen there yet. Anything else is somebody's work. */
            String known = "", sent;
            Seq<LogicLink> links = new Seq<>(), sentLinks = new Seq<>();
            Made next;
            final ObjectSet<String> nextServed = new ObjectSet<>();

            /** Whether it is still what we built and wrote. */
            boolean holds(){
                //the same building in the same world: after another map or a new connection the old one still says it is valid
                if(at == null || !at.isValid() || world.build(x, y) != at) return false;
                if(sent != null && at.code.equals(sent) && links(at, sentLinks)){
                    known = sent;
                    links = sentLinks;
                    sent = null;
                    made = next;
                    byTarget=new long[made==null?0:made.wants.size];
                    served.clear();
                    served.addAll(nextServed);
                    return true;
                }
                return at.code.equals(known) && (links(at, links) || sent != null && links(at, sentLinks));
            }

            /** no link that isn't on the list; those to things that are gone may be missing */
            private static boolean links(LogicBuild b, Seq<LogicLink> of){
                for(LogicLink l : b.links) if(!of.contains(o -> o.x == l.x && o.y == l.y)) return false;
                for(LogicLink o:of) if(world.build(o.x,o.y)!=null &&
                    !b.links.contains(l->l.x==o.x && l.y==o.y)) return false;
                return true;
            }
        }

        public final Team team;
        public final Look look;
        public final Seq<Post> posts = new Seq<>();
        /** asked for by others, on top of what the look at the base finds */
        public final Seq<Want> extra = new Seq<>();
        /** Confirmed fixed feeds. Explicit supply requests may still override. */
        final ObjectSet<String> fixed=new ObjectSet<>();
        public int maxPosts = 3, second;
        /** somebody took a processor of ours down: not here again */
        public boolean refused;
        final Out out;
        public String state;
        /** how many places are left alone because of the fire on the way */
        public int risky, fallen;
        HaulDemand demand=HaulDemand.none(0);
        long delivered;

        boolean assigned(Unit u){
            return u.isValid() && u.team==team && u.controller() instanceof LogicAI ai &&
                posts.contains(p->p.at==ai.controller && p.at!=null && !p.resting && p.holds() && !Haul.off(p.at));
        }

        private void receipts(){
            for(Post p:posts) if(p.holds()){
                var v=p.at.executor.optionalVar("receipts");
                long n=v==null?0:(long)v.num();
                if(n>p.lastReceipt) delivered+=n-p.lastReceipt;
                p.lastReceipt=n;
                for(int i=0;i<p.byTarget.length;i++){
                    var receipt=p.at.executor.optionalVar("delivered"+i);
                    long amount=receipt==null?0:(long)receipt.num();
                    if(amount>p.byTarget[i]) out.received(p.made.wants.get(i),amount-p.byTarget[i]);
                    p.byTarget[i]=amount;
                }
            }
        }
        /** those: somebody with armour has to bring it, or a belt */
        public final Seq<Want> unsafe = new Seq<>();
        private Blast.Fire fire;
        private int fireAt = -999;
        /** a factory makes new ones */
        private boolean refilled;
        /** where carriers of ours went missing: x, y, until when (second), how often */
        private final Seq<int[]> graves = new Seq<>();
        private final IntMap<float[]> flying = new IntMap<>();

        /** Carriers have no armour and nobody heals them: a way that somebody shoots at is no way. */
        boolean risky(Want w, UnitType t){
            CoreBuild c = look.closest(w.b);
            if(fire != null){
                //there and back, and a moment to unload
                float hurt = 2f * fire.line(c.x, c.y, w.b.x, w.b.y, t.speed) + fire.at(w.b.x, w.b.y) * 0.5f;
                if(hurt > 0){
                    //in trips: what this one is worth, and what is lost with a carrier that would have made many more
                    boolean dry = w.b instanceof ItemTurret.ItemTurretBuild g && g.totalAmmo * 4 < ((ItemTurret)g.block).maxAmmo;
                    float worth = dry ? 8f : w.tier < 2 ? 2f : 1f, dies = 1f - Mathf.pow(2.718f, -hurt / t.health);
                    if(dies * (refilled ? 10f : 40f) > worth) return true;
                }
            }
            for(int[] g : graves) if(g[2] > second && Intersector.distanceSegmentPoint(c.x, c.y, w.b.x, w.b.y, g[0], g[1]) < 6 * tilesize) return true;
            return false;
        }

        /** Notices carriers that were shot down on the way, whoever did it. */
        private void losses(){
            for(Unit u : team.data().units.copy()) if(assigned(u)){
                Slice.breathe();
                float[] p = flying.get(u.id, () -> new float[2]);
                p[0] = u.x;
                p[1] = u.y;
            }
            for(var e : flying){
                Unit u = Groups.unit.getByID(e.key);
                if(u != null && u.isValid()){
                    if(!assigned(u)) dropped.add(e.key);
                    continue;
                }
                dropped.add(e.key);
                fallen++;
                int[] g = graves.find(q -> Mathf.dst(q[0], q[1], e.value[0], e.value[1]) < 10 * tilesize);
                if(g == null) graves.add(g = new int[4]);
                g[0] = (int)e.value[0];
                g[1] = (int)e.value[1];
                g[2] = second + 60 * Math.min(10, 1 << g[3]++);
            }
            for(int k = 0; k < dropped.size; k++) flying.remove(dropped.get(k));
            dropped.clear();
            graves.removeAll(g -> second > g[2] + 600);
        }

        private final IntSeq dropped = new IntSeq();
        private final IntIntMap orders = new IntIntMap();

        public Manager(Team team, Out out){
            this.team = team;
            this.look = new Look(team);
            this.out = out;
        }

        /** Units of this kind that are ours or anybody's. */
        int usable(UnitType t){
            int n = 0;
            for(Unit u : team.data().getUnits(t) == null ? new Seq<Unit>() : team.data().getUnits(t)) if(u.controller() instanceof LogicAI ? assigned(u) : free(u) && !out.personal(u)) n++;
            return Math.max(0, n - waiting(t));
        }

        /** Processors of other people that look for a unit of this kind and have none: those come first. */
        int waiting(UnitType t){
            int n = 0;
            for(Building b : team.data().buildings.copy()){
                Slice.breathe();
                if(!(b instanceof LogicBuild l) || ours(b) || l.code == null || !l.enabled || !l.code.contains("ubind @" + t.name)) continue;
                if(!Groups.unit.contains(u -> u.type == t && u.controller() instanceof LogicAI ai && ai.controller == b)) n++;
            }
            //one with a mark on it and nobody at the wheel belongs to such a processor, which has nothing to do right now
            for(Unit u : team.data().units) if(u.type == t && u.flag != 0 && !(u.controller() instanceof LogicAI) && n > 0) n--;
            return n;
        }

        /** set by {@link #stop}: a tick that is still under way then doesn't start anything any more */
        private boolean off;

        /** Once a second. */
        public void tick(){
            off = false;
            second++;
            receipts();
            look.tick();
            losses();
            //somebody sends one of these units somewhere: tell the processor before it gets there
            boolean sent = false;
            for(Unit u : team.data().units) if(carrier(u.type) && u.controller() instanceof CommandAI ai && ai.targetPos != null && orders.get(u.id) != Float.hashCode(ai.targetPos.x + ai.targetPos.y * 3)){
                Slice.breathe();
                orders.put(u.id, Float.hashCode(ai.targetPos.x + ai.targetPos.y * 3));
                sent = true;
            }
            if(second % 5 != 0 && !sent || second < 6) return;
            posts.removeAll(p -> !p.core.isValid());
            strays.clear();
            for(Building b : team.data().buildings) if(ours(b) && !posts.contains(p -> p.at == b)) strays.add((LogicBuild)b);
            if(strays.any() || refused || maxPosts<=0 || posts.contains(p->p.at!=null &&
                (!p.at.enabled || Haul.off(p.at)) && p.holds())){
                demand=HaulDemand.none(delivered);
                unsafe.clear();
                state="transport paused or ownership unknown";
                return;
            }
            UnitType type = null;
            int have = 0;
            for(UnitType t : content.units()){
                Slice.breathe();
                if(!carrier(t)) continue;
                int n = usable(t);
                if(n * t.itemCapacity * t.speed > have * (type == null ? 0 : type.itemCapacity * type.speed)){
                    have = n;
                    type = t;
                }
            }
            // A lack of carriers is an input to production, not a reason to
            // skip the shortage survey. Never place a post for a forecast.
            if(type==null) type=UnitTypes.flare;
            carrierSpeed = type.speed * 60f / tilesize;
            state = null;
            risky = 0;
            unsafe.clear();
            if(second - fireAt >= 15){
                UnitType now = type;
                refilled = team.data().buildings.contains(b -> b instanceof UnitFactory.UnitFactoryBuild f && f.unit() == now && f.enabled);
                fire = new Blast.Fire(team, type);
                fireAt = second;
            }
            int left = have;
            //few units: they go where most is missing
            Seq<CoreBuild> cores = team.data().cores.select(c -> look.hub(c) == c);
            demand=HaulDemand.survey(this,cores);
            if(have==0){
                state="no idle small carriers";
                return;
            }
            if(cores.size > 1){
                ObjectFloatMap<CoreBuild> need = new ObjectFloatMap<>();
                for(CoreBuild c : cores){
                    Slice.breathe();
                    float sum = 0;
                    for(Want w : look.wants(c, null, type.itemCapacity)) sum += 1f / (1f + w.tier) * (w.ammo ? 0.3f : 1f);
                    if(posts.contains(p -> p.core == c)) sum *= 1.5f;
                    need.put(c, sum);
                }
                cores.sort(c -> -need.get(c, 0));
            }
            for(CoreBuild core : cores) if(!off) left -= core(core, type, left);
        }

        private int core(CoreBuild core, UnitType type, int have){
            Seq<Post> here = posts.select(p -> p.core == core);
            if(have <= 0 && here.isEmpty()) return 0;
            ObjectSet<String> served = new ObjectSet<>();
            for(Post p : here) served.addAll(p.served);
            Seq<Want> all = look.wants(core, served, type.itemCapacity);
            all.removeAll(w->out.reserved(w.b) || fixed.contains(w.key()));
            for(Want w : extra) if(w.b.isValid() && look.hub(look.closest(w.b)) == core && !all.contains(o -> o.key().equals(w.key()))) all.add(w);
            int before = all.size;
            all.removeAll(w -> {
                if(!risky(w, type)) return false;
                unsafe.add(w);
                return true;
            });
            risky += before - all.size;
            if(before > 0 && all.isEmpty()) state = before + " places want something, but enemy guns reach the way there";
            if(all.isEmpty() && here.isEmpty()) return 0;
            all.sort(w -> w.tier - (served.contains(w.key()) ? 0.3f : 0));

            LogicBlock block = here.isEmpty() ? processor(core) : here.first().block;
            if(block == null){
                state = lacking(core);
                return 0;
            }
            int per = slotsOf(block), want = Mathf.clamp(Mathf.ceil(have / (float)per), 1, Math.min(maxPosts, 1 + all.size / 12));
            if(here.size < want && !refused){
                Post p = new Post();
                p.core = core;
                p.block = block;
                if(site(p, all, posts)){
                    p.key = "haulpost:" + p.x + "," + p.y;
                    posts.add(p);
                    here.add(p);
                }else if(here.isEmpty()) state = "no room for a processor near the core";
            }
            int used = 0;
            for(int i = 0; i < here.size; i++){
                Slice.breathe();
                if(off) return used;
                Post p = here.get(i);
                Building b = world.build(p.x, p.y);
                if(p.at != null && (b != p.at || !p.holds())){
                    //destroyed, or somebody put another one there or wrote something else into it: theirs from now on
                    boolean gone = b == null || b.team != team;
                    if(!gone){
                        out.log("the processor at " + p.x + "," + p.y + " is not what I left there any more", "hands off, it is somebody else's now");
                        out.done(p.key);
                        posts.remove(p);
                        continue;
                    }
                    p.at = null;
                    p.known = "";
                    p.sent = null;
                    p.links = new Seq<>();
                    p.missing = 0;
                    p.asked = false;
                }
                if(p.at == null && b instanceof LogicBuild l && b.block == p.block && b.team == team){
                    //new, empty, asked for, and with nobody else's name on it
                    if(p.asked && l.code.isEmpty() && l.links.isEmpty() && out.mine(b)) p.at = l;
                    else{
                        out.log("somebody has a processor at " + p.x + "," + p.y, "look for another place");
                        out.done(p.key);
                        posts.remove(p);
                        continue;
                    }
                }
                if(p.at == null){
                    if(refused){
                        posts.remove(p);
                        continue;
                    }
                    p.written = -999;
                    if(p.missing++ > 60 || !Build.validPlace(p.block, team, p.x, p.y, 0) && !(b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild)){
                        out.done(p.key);
                        posts.remove(p);
                        continue;
                    }
                    p.asked = true;
                    out.ask(p.key, plans(p), Math.max(30, all.isEmpty() ? 0 : 55 - all.first().tier * 5), "a processor so that idle " + type.name + "s carry for " + all.size + " places");
                    used += Math.min(per, have - used);
                    continue;
                }
                if(p.missing > 0){
                    p.missing = 0;
                    out.done(p.key);
                }
                if(p.sent == null && !p.known.equals(p.told)){
                    p.told = p.known;
                    out.arrived(p.at);
                }
                int slots = Mathf.clamp(have - used, 1, per);
                used += slots;
                //the others get what they serve already, and every n-th of the rest
                Seq<Want> mine = new Seq<>();
                int n = 0;
                for(Want w : all){
                    Slice.breathe();
                    Post by = here.find(o -> o.served.contains(w.key()));
                    if(by == p || by == null && n++ % here.size == i) mine.add(w);
                }
                program(p, type, slots, mine);
            }
            return used;
        }

        private void program(Post p, UnitType type, int slots, Seq<Want> wants){
            if(p.resting && wants.isEmpty()) return;
            Job j = new Job();
            j.at = p.at;
            j.core = p.core;
            j.cores = look.around(p.core);
            j.type = type;
            j.slots = p.made != null && p.type == type && Math.abs(p.slots - slots) < 2 && p.slots >= slots ? p.slots : slots;
            j.wants = wants;
            for(Building b : p.at.proximity) if(b.block instanceof SwitchBlock) j.off = b;
            zones(j);
            Made m = code(j);
            //on its way, or lost on the way when it doesn't show up for a while
            if(p.sent != null && second - p.written < 6) return;
            boolean same = p.made != null && p.known.equals(m.code) && p.made.wants.size == m.wants.size;
            if(same) for(int i=0;i<m.wants.size;i++){
                Want old=p.made.wants.get(i),now=m.wants.get(i);
                // A replacement at the same coordinate has its own receipt ledger.
                if(old.b!=now.b || old.item!=now.item) p.made.wants.set(i,now);
            }
            if(same) return;
            ObjectSet<String> now = new ObjectSet<>();
            for(Want w : m.wants) now.add(w.key());
            //guns and whatever others wait for at once, the rest when it is worth starting over
            boolean parked = j.keepOut.contains(z -> !covered(z, p.keepOut)), pen = j.pens.contains(z -> !covered(z, p.pens));
            boolean urgent = p.made == null || p.type != type || parked || m.wants.contains(w -> w.tier < 2 && !p.served.contains(w.key()));
            boolean change = pen || !now.equals(p.served) || p.slots != j.slots;
            if(!urgent && (!change || second - p.written < 20) || second - p.written < (parked ? 2 : 5)) return;
            if(off) return;
            p.resting = false;
            sends(p, m.code, m.links, m, now);
            out.write(p.at, m.config());
            Seq<Want> fresh = m.wants.select(w -> !p.served.contains(w.key()));
            out.log((fresh.isEmpty() ? parked ? "somebody parked units near ours" : pen ? "idle units stand elsewhere" : "the list changed" : fresh.size + " new places want something: " + fresh.first() + ", " + fresh.first().why) + (wants.size > m.wants.size ? ", " + (wants.size - m.wants.size) + " more don't fit" : ""),
                j.slots + " " + type.name + "s carry for " + m.wants.size + " places from " + p.at.tile.x + "," + p.at.tile.y);
            p.pens.set(j.pens);
            p.keepOut.set(j.keepOut);
            p.type = type;
            p.slots = j.slots;
            p.holds();
        }

        private static boolean covered(float[] z, Seq<float[]> by){
            return by.contains(o -> Mathf.dst(z[0], z[1], o[0], o[1]) + z[2] <= o[2] + 3f);
        }

        /** Where units may be taken from: beside the cores, and where some stand about that nobody has ever sent anywhere. Not where people parked theirs, or send them to. */
        private void zones(Job j){
            Seq<CoreBuild> cores = j.cores.copy();
            cores.sort(c -> c == j.core ? -1 : c.dst(j.core));
            for(CoreBuild c : cores) if(j.pens.size < 8) j.pens.add(new float[]{c.x / tilesize, c.y / tilesize, c.block.size / 2f + 14});
            int near = j.pens.size;
            for(Unit u : team.data().units.copy()){
                Slice.breathe();
                if(u.type != j.type || !(u.controller() instanceof CommandAI ai)) continue;
                if(out.personal(u) || ai.targetPos != null){
                    circle(j.keepOut, (ai.targetPos == null ? u.x : ai.targetPos.x) / tilesize, (ai.targetPos == null ? u.y : ai.targetPos.y) / tilesize, 40, false);
                }else if(free(u) && u.lastCommanded == null && !j.pens.contains(z -> u.within(z[0] * tilesize, z[1] * tilesize, z[2] * tilesize)) && team.data().cores.contains(c -> c.within(u, 60 * tilesize))){
                    circle(j.pens, u.x / tilesize, u.y / tilesize, near + 4, true);
                }
            }
            //the rest is out of its reach in any case
            j.keepOut.removeAll(z -> !j.pens.contains(o -> Mathf.dst(z[0], z[1], o[0], o[1]) < z[2] + o[2]));
            j.keepOut.truncate(8);
        }

        /** Adds a point to the circle it is close to, or a new one. */
        private static void circle(Seq<float[]> l, float x, float y, int most, boolean grow){
            for(float[] z : l){
                float d = Mathf.dst(x, y, z[0], z[1]);
                if(d <= z[2] - 3) return;
                if(grow && d < 12 && z[2] < 18){
                    z[2] = Mathf.ceil((d + 5) / 2) * 2;
                    return;
                }
            }
            if(l.size < most) l.add(new float[]{Mathf.round(x / 2) * 2, Mathf.round(y / 2) * 2, grow ? 6 : 4});
        }

        /** Processors with a program of mine that I can't vouch for: from before a restart, copied with a blueprint, put up again by somebody. They run, I leave them alone. */
        public final Seq<LogicBuild> strays = new Seq<>();

        /** On a person's word only: takes the strays over, as they stand. @return how many */
        public int adopt(){
            int n = 0;
            for(LogicBuild l : strays){
                if(!l.isValid() || !ours(l) || posts.contains(p -> p.x == l.tile.x && p.y == l.tile.y)) continue;
                Building c = null;
                for(var k : l.links) if(k.valid && world.build(k.x, k.y) instanceof CoreBuild q) c = q;
                if(c == null) c = look.closest(l);
                Post p = new Post();
                p.core = look.hub((CoreBuild)c);
                p.block = (LogicBlock)l.block;
                p.x = l.tile.x;
                p.y = l.tile.y;
                p.key = "haulpost:" + p.x + "," + p.y;
                p.at = l;
                p.known = l.code;
                p.links = l.links.copy();
                posts.add(p);
                n++;
            }
            strays.clear();
            return n;
        }

        /**
         * Nothing more is carried from now on: every processor that still is what we left gets the program that brings what is on
         * board back to the core and lets the units go. A core that won't have it back leaves it in the hold. The processors stay
         * known, so that {@link #tick} can go on with them. May be called at any time, in the middle of a tick too, and more than once.
         */
        public void stop(){
            off = true;
            receipts();
            demand=HaulDemand.none(delivered);
            posts.removeAll(p -> !p.holds());
            for(Post p : posts){
                Slice.breathe();
                if(p.resting) continue;
                String core = LogicBlock.getLinkName(p.core.block) + 1;
                Seq<LogicLink> links = Seq.with(new LogicLink(p.core.tile.x - p.at.tile.x, p.core.tile.y - p.at.tile.y, core, true));
                String code = farewell(p.type == null ? UnitTypes.flare : p.type, p.core, core);
                p.resting = true;
                sends(p, code, links, null, new ObjectSet<>());
                out.write(p.at, LogicBlock.compress(code, links));
            }
        }

        /** Remembers what is on its way to a processor, to know it when it is there. */
        private void sends(Post p, String code, Seq<LogicLink> links, @Nullable Made m, ObjectSet<String> served){
            p.sent = code;
            p.sentLinks = links.map(l -> new LogicLink(l.x + p.at.tile.x, l.y + p.at.tile.y, l.name, true));
            p.next = m;
            p.nextServed.clear();
            p.nextServed.addAll(served);
            p.written = second;
        }
    }

    static int slotsOf(LogicBlock b){
        return b.instructionsPerTick <= 3 ? 3 : b.instructionsPerTick <= 10 ? 8 : 12;
    }

    /** The quickest one that is cheap for this core and needs nothing but itself. */
    static @Nullable LogicBlock processor(CoreBuild core){
        LogicBlock best = null;
        for(Block b : content.blocks()){
            if(!(b instanceof LogicBlock l) || l.privileged || !l.environmentBuildable() || !l.unlockedNow() || state.rules.isBanned(l) || l.nonOptionalConsumers.length > 0 || !l.placeablePlayer) continue;
            if(!state.rules.infiniteResources && Structs.contains(l.requirements, s -> core.items.get(s.item) < s.amount * state.rules.buildCostMultiplier * (l.instructionsPerTick > 2 ? 3 : 1))) continue;
            if(best == null || l.instructionsPerTick > best.instructionsPerTick) best = l;
        }
        return best;
    }

    /** Why there is none: not allowed here, or only too dear for now. It is asked again every few seconds, so nobody has to do anything. */
    static String lacking(CoreBuild core){
        LogicBlock best = null;
        for(Block b : content.blocks()) if(b instanceof LogicBlock l && !l.privileged && l.environmentBuildable() && l.unlockedNow() && !state.rules.isBanned(l) && l.nonOptionalConsumers.length == 0 && l.placeablePlayer && (best == null || l.buildTime < best.buildTime)) best = l;
        if(best == null) return "processors are not allowed on this map";
        StringBuilder s = new StringBuilder("waiting until the core has enough for a " + best.name + ":");
        for(ItemStack q : best.requirements){
            int n = Mathf.ceil(q.amount * state.rules.buildCostMultiplier);
            if(core.items.get(q.item) < n) s.append(' ').append(q.item.name).append(' ').append(core.items.get(q.item)).append('/').append(n);
        }
        return s.toString();
    }

    /** A free place that reaches the core and as many of the important ones as can be, off the ore and away from the core's edge. */
    public static boolean site(Manager.Post p, Seq<Want> wants, Seq<Manager.Post> others){
        CoreBuild core = p.core;
        LogicBlock k = p.block;
        int r = (int)(k.range / tilesize) + core.block.size / 2;
        float best = Float.MAX_VALUE;
        boolean found = false;
        for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
            int x = core.tile.x + dx, y = core.tile.y + dy;
            float wx = x * tilesize + k.offset, wy = y * tilesize + k.offset;
            float edge = Math.max(Math.abs(wx - core.x), Math.abs(wy - core.y)) / tilesize - core.block.size / 2f - k.size / 2f;
            //the edge of the core is for unloaders and factories
            if(edge < 4 || !Mathf.within(wx, wy, core.x, core.y, k.range + core.block.size * tilesize / 2f - 4f)) continue;
            Tile t = world.tile(x, y);
            if(t == null || t.build != null) continue;
            if(others.contains(o -> o != p && Mathf.dst(o.x, o.y, x, y) < 5)) continue;
            float score = 0;
            int w = 0;
            for(Want q : wants){
                Slice.breathe();
                if(w++ > 40) break;
                if(!Mathf.within(wx, wy, q.b.x, q.b.y, k.range + q.b.block.size * tilesize / 2f - 2f)) score += 10f / (1f + q.tier);
            }
            score += Mathf.dst(wx, wy, core.x, core.y) / tilesize * 0.05f;
            if(score >= best || !room(k, x, y, core.team)) continue;
            best = score;
            p.x = x;
            p.y = y;
            found = true;
        }
        return found;
    }

    /** The processor and the switch beside it fit, on ground that nobody wants to dig, with nothing pouring into them. */
    static boolean room(LogicBlock k, int x, int y, Team team){
        if(!Build.validPlace(k, team, x, y, 0) || !Build.validPlace(Blocks.switchBlock, team, x + k.size / 2 + 1, y, 0)) return false;
        int off = (k.size - 1) / 2;
        for(int dx = -off - 1; dx <= k.size - off + 1; dx++) for(int dy = -off - 1; dy <= k.size - off; dy++){
            Tile t = world.tile(x + dx, y + dy);
            if(t == null) return false;
            boolean inside = dx >= -off && dx <= k.size - off && dy >= -off && dy < k.size - off;
            if(inside && t.drop() != null && !t.drop().equals(Items.sand)) return false;
            //something that looks this way would stop, or somebody was just about to go on building here
            if(t.build != null && t.build.block.rotate && t.build.front() == null) return false;
        }
        return true;
    }

    static Seq<BuildPlan> plans(Manager.Post p){
        Seq<BuildPlan> l = new Seq<>();
        l.add(new BuildPlan(p.x, p.y, 0, p.block));
        Block off = Blocks.switchBlock;
        if(off.unlockedNow() && !state.rules.isBanned(off)) l.add(new BuildPlan(p.x + p.block.size / 2 + 1, p.y, 0, off));
        return l;
    }

    /** Switches a processor of ours off for good: units with something in the hold take it back, the others are free at once. */
    public static String farewell(UnitType t, CoreBuild core, String name){
        Asm c = new Asm();
        c.l("top");
        c.a("ubind @" + t.name);
        c.a("sensor c @unit @controller");
        c.a("jump {top} notEqual c @this");
        unload(c, name, core, num((logicItemTransferRange + core.block.size * tilesize / 2f - 3f) / tilesize));
        c.a("ucontrol unbind 0 0 0 0 0");
        c.a("set @counter {top}");
        return sign + " off\n" + c.text();
    }

    public static boolean ours(Building b){
        return b instanceof LogicBuild l && l.code != null && l.code.startsWith(sign);
    }
}
