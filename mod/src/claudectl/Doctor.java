package claudectl;

import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.game.Teams.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.campaign.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.distribution.Conveyor.*;
import mindustry.world.blocks.heat.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.payloads.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.sandbox.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;
import mindustry.world.consumers.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Finds out why there is too little of something before anything new is built. Every producer that stands (or stood) is
 * asked how much of its full speed it runs at and what holds it back, and each reason is followed along the belts,
 * pipes and wires to where it starts. Destroyed pieces count as part of the net, so a cut shows up as the piece that is
 * gone, with the plan that puts it back.
 */
public class Doctor{
    /** a loss below this share of full speed is a pause between two batches */
    static final float pause = 0.12f;

    enum Verdict{ REPAIR, UPSTREAM, BUILD, NOTHING }

    /** A traced end of a cut route, not a guessed link to the nearest building. */
    record Delivery(UnlockableContent cargo, Building sink, int breach, int feeder){}

    /** One reason why less comes out than could, with how much it costs. */
    static class Trouble{
        enum Why{ NO_INPUT, NO_LIQUID, NO_POWER, CLOGGED, FULL, OFF, BROKEN, UNFINISHED, NO_ORE }

        final Why why;
        /** the building this is about, null when the piece itself is gone; x, y and block always say what and where */
        @Nullable Building at;
        final Block block;
        final int x, y;
        /** everything that suffers from the same cause in the same way */
        Seq<Building> all = new Seq<>();
        @Nullable Item item;
        @Nullable Liquid liquid;
        /** units of the asked thing per minute (liquid, power: per second) lost to this */
        float costs;
        /** what lies behind it, down to the root */
        @Nullable Trouble cause;
        /** pieces that would repair it, when that is known */
        Seq<BuildPlan> fix = new Seq<>();
        /** false when the signs allow another reading too, note says which */
        boolean sure = true;
        /** Sources are known and running, but cannot meet the draw. */
        boolean limited;
        boolean mixed;
        final Seq<Delivery> deliveries = new Seq<>(0);
        String note = "";

        /** share of the machine's full speed; whether other reasons would stop it just the same; what a repair can bring at most */
        private float share = 1f, brings = Float.MAX_VALUE;
        private boolean joint;
        /** which heap of ruins it is */
        private int patch;

        Trouble(Why why, Block block, int x, int y, @Nullable Building at){
            this.why = why;
            this.block = block;
            this.x = x;
            this.y = y;
            if((this.at = at) != null) all.add(at);
        }

        Trouble(Why why, Building at){
            this(why, at instanceof ConstructBuild c ? c.current : at.block, at.tile.x, at.tile.y, at);
        }

        /** A piece that is gone. */
        static Trouble lost(Node n){
            Trouble t = new Trouble(Why.BROKEN, n.block, n.x, n.y, null);
            t.patch = n.patch;
            t.fix.add(n.plan());
            return t;
        }

        Trouble copy(){
            Trouble t = new Trouble(why, block, x, y, at);
            t.item = item;
            t.liquid = liquid;
            t.cause = cause == null ? null : cause.copy();
            t.fix = fix.copy();
            t.sure = sure;
            t.limited = limited;
            t.mixed = mixed;
            t.deliveries.addAll(deliveries);
            t.note = note;
            t.patch = patch;
            return t;
        }

        Trouble of(@Nullable UnlockableContent c){
            item = c instanceof Item i ? i : null;
            liquid = c instanceof Liquid l ? l : null;
            return this;
        }

        Trouble says(String note){
            this.note = note;
            return this;
        }

        Trouble from(@Nullable Trouble cause){
            this.cause = cause;
            if(cause != null){
                fix = cause.fix.copy();
                patch = cause.patch;
                deliveries.addAll(cause.deliveries);
                sure &= cause.sure;
            }
            return this;
        }

        Trouble root(){
            Trouble t = this;
            while(t.cause != null) t = t.cause;
            return t;
        }

        /** Whether it takes only repairs: nothing at the root says that there simply isn't more. */
        boolean repairable(){
            Why w = root().why;
            return w != Why.NO_INPUT && w != Why.NO_LIQUID && w != Why.NO_POWER && w != Why.NO_ORE;
        }

        private String what(){
            return item != null ? item.name : liquid != null ? liquid.name : "";
        }

        private String self(){
            String n = (all.size > 1 ? all.size + "×" : "") + block.name + "@" + x + "," + y, c = what();
            return switch(why){
                case BROKEN -> n + " was destroyed" + (fix.size > 1 ? " (" + fix.size + " pieces to put back)" : "");
                case UNFINISHED -> n + " isn't finished";
                case OFF -> n + " is switched off";
                case CLOGGED -> c + " sits in the way on " + n;
                case FULL -> n + (c.isEmpty() ? " is full" : " can't get rid of its " + c);
                case NO_ORE -> n + " stands on no ore";
                case NO_POWER -> n + " lacks power";
                case NO_LIQUID, NO_INPUT -> n + " lacks" + (c.isEmpty() ? "" : " " + c);
            } + (note.isEmpty() ? "" : c.isEmpty() && why == Why.NO_INPUT ? " " + note : " (" + note + ")");
        }

        /** The root first. */
        private String chain(){
            return (cause == null ? "" : cause.chain() + " → ") + self();
        }

        /** One line for the player. */
        String text(){
            return chain() + ": −" + Budget.amount(costs) + (sure ? "" : ", not sure");
        }

        /** Same root, same key: what was destroyed together, what is switched off by the same hand, what lacks the same. */
        private String key(){
            Trouble r = root();
            return r.why + r.what() + switch(r.why){
                case BROKEN -> patch;
                // Identical symptoms on two disconnected grids are different faults.
                case NO_POWER -> r.at != null && r.at.power != null && r.at.power.graph != null ? r.at.power.graph.getID() : r.x + "," + r.y;
                case NO_INPUT, NO_LIQUID -> r.x + "," + r.y;
                case UNFINISHED, OFF -> r == this ? r.block.name + r.note : r.x + "," + r.y;
                default -> r == this && why == Why.FULL ? r.block.name + r.note : r.x + "," + r.y;
            };
        }
    }

    static class Case{
        @Nullable Item item;
        @Nullable Liquid liquid;
        boolean power;
        /** items per minute, liquid and power per second: all that stands at full speed; what it makes; what gets there; what wants it */
        float can, makes, arrives, uses;
        /** the part of can that rests only because everybody has enough, and the part that never was meant for the core */
        float spare, aside;
        int stock, cap;
        /** most expensive first */
        final Seq<Trouble> troubles = new Seq<>();
        /** cheap ways to get more out of what stands, no faults */
        final Seq<String> hints = new Seq<>();
        /** made but it doesn't get there */
        boolean lostOnTheWay;
        /** what repairs alone would bring, and what stands idle for want of something that isn't there */
        float repair, upstream;

        /** @param wanted how much more per minute (liquid, power: per second) */
        Verdict verdict(float wanted){
            if(cap > 0 && stock >= cap * 0.95f && !power || spare > 0 && spare >= wanted) return Verdict.NOTHING;
            if(wanted <= 0) return repair > 0 ? Verdict.REPAIR : Verdict.NOTHING;
            return repair >= wanted ? Verdict.REPAIR : repair + upstream >= wanted ? Verdict.UPSTREAM : Verdict.BUILD;
        }

        String text(){
            StringBuilder s = new StringBuilder(item != null ? item.name : liquid != null ? liquid.name : "power");
            String per = item != null ? "/min" : "/s";
            s.append(": can ").append(Budget.amount(can)).append(per).append(", makes ").append(Budget.amount(makes)).append(", arrives ").append(Budget.amount(arrives)).append(", wanted ").append(Budget.amount(uses));
            if(cap > 0) s.append(", stock ").append(stock).append('/').append(cap);
            if(lostOnTheWay) s.append(", part of it gets lost on the way");
            for(Trouble t : troubles) s.append("\n  ").append(t.text()).append(per);
            for(String h : hints) s.append("\n  hint: ").append(h);
            return s.toString();
        }
    }

    // ---- the net ----

    /** A neighbour and the direction one goes to get there. */
    record Link(Node to, int d){}

    /** A building, or the place of one that is gone or not done yet. */
    static class Node{
        final Block block;
        final int x, y, rot, id;
        final @Nullable Object config;
        final @Nullable Building build;
        final boolean gone, raw;
        @Nullable Node link;
        Seq<Node> into;
        Seq<Link> near;
        private Item digs;
        private boolean dug;
        int patch;

        Node(int id, Block block, int x, int y, int rot, Object config, @Nullable Building build, boolean raw){
            this.id = id;
            this.block = block;
            this.x = x;
            this.y = y;
            this.rot = rot;
            this.config = config;
            this.build = build;
            this.raw = raw;
            this.gone = build == null;
        }

        boolean stands(){
            return !gone && !raw;
        }

        /** What a drill gets out of the ground here. */
        @Nullable Item digs(){
            if(stands()) return build instanceof Drill.DrillBuild d ? d.dominantItem : build instanceof BeamDrill.BeamDrillBuild d ? d.lastItem : null;
            if(!dug){
                dug = true;
                digs = block instanceof Drill d ? Flow.digs(d, x, y) : block instanceof BeamDrill d ? walls(d).keys().toSeq().firstOpt() : null;
            }
            return digs;
        }

        /** What a bore would find in front of it. */
        ObjectIntMap<Item> walls(BeamDrill d){
            ObjectIntMap<Item> m = new ObjectIntMap<>();
            Point2 p = new Point2();
            for(int i = 0; i < d.size; i++){
                d.nearbySide(x, y, rot, i, p);
                for(int k = 0; k < d.range; k++){
                    Tile t = world.tile(p.x + Geometry.d4x(rot) * k, p.y + Geometry.d4y(rot) * k);
                    if(t == null || !t.solid()) continue;
                    if(t.wallDrop() != null && t.wallDrop().hardness <= d.tier) m.increment(t.wallDrop());
                    break;
                }
            }
            return m;
        }

        BuildPlan plan(){
            return new BuildPlan(x, y, rot, block, config);
        }
    }

    /** A node as one kind of thing passes through it; in is the direction it came in, where that decides where it goes. */
    static class Spot{
        final Node n;
        final int in;
        Seq<Spot> from, to;
        int mark;
        /** the one it was reached from in the last walk, and whether nothing is broken on the way there */
        Spot next;
        boolean whole;

        Spot(Node n, int in){
            this.n = n;
            this.in = in;
        }
    }

    /** Who can hand what to whom, by the rules of the blocks, with destroyed and unfinished pieces taken for whole. */
    static class Net{
        final Team team;
        final long sign;
        final Tiles map = world.tiles;
        final IntMap<Node> live = new IntMap<>(), lost = new IntMap<>();
        final Seq<Node> ghosts = new Seq<>();
        final ObjectMap<UnlockableContent, IntMap<Spot>> webs = new ObjectMap<>();
        final Seq<Building> stores = new Seq<>();
        /** some processor might have units carry things or switch them */
        boolean minds;
        /** where cargo units may bring things */
        final Seq<Node> points = new Seq<>();
        final ObjectMap<Object, Seq<Object>> wires = new ObjectMap<>();
        boolean wired;
        @Nullable Node hub;
        int ids, stamp;

        Net(Team team, long sign){
            this.team = team;
            this.sign = sign;
            for(CoreBuild c : team.cores()){
                stores.add(c);
                for(Building o : c.proximity) if(o instanceof StorageBlock.StorageBuild s && s.linkedCore != null && !stores.contains(o, true)) stores.add(o);
            }
            CoreBuild core = team.core();
            if(core != null) hub = new Node(ids++, core.block, core.tile.x, core.tile.y, 0, null, core, false);
            for(BlockPlan p : team.data().plans){
                if(p.removed || p.block == null) continue;
                boolean free = true;
                int x0 = Plan.lo(p.block, p.x), x1 = Plan.hi(p.block, p.x), y0 = Plan.lo(p.block, p.y), y1 = Plan.hi(p.block, p.y);
                for(int x = x0; x <= x1 && free; x++) for(int y = y0; y <= y1 && free; y++){
                    Tile t = world.tile(x, y);
                    free = t != null && t.build == null && !lost.containsKey(t.array());
                }
                if(!free) continue;
                Node n = new Node(ids++, p.block, p.x, p.y, p.rotation, p.config, null, false);
                ghosts.add(n);
                for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++) lost.put(world.tile(x, y).array(), n);
            }
            //what fell close together fell together
            for(Node n : ghosts){
                if(n.patch != 0) continue;
                Seq<Node> open = Seq.with(n);
                n.patch = n.id + 1;
                for(int i = 0; i < open.size; i++){
                    Node o = open.get(i);
                    for(int x = Plan.lo(o.block, o.x) - 2; x <= Plan.hi(o.block, o.x) + 2; x++) for(int y = Plan.lo(o.block, o.y) - 2; y <= Plan.hi(o.block, o.y) + 2; y++){
                        Tile t = world.tile(x, y);
                        Node q = t == null ? null : lost.get(t.array());
                        if(q == null || q.patch != 0) continue;
                        q.patch = n.patch;
                        open.add(q);
                    }
                }
            }
            Seq<Node> all = ghosts.copy();
            for(Building b : team.data().buildings){
                Block k = kind(b);
                minds |= b instanceof LogicBlock.LogicBuild;
                if(k instanceof ItemBridge || k instanceof MassDriver || k instanceof DirectionBridge || k instanceof UnitCargoLoader || k instanceof UnitCargoUnloadPoint) all.add(node(b));
            }
            points.addAll(all.select(n -> n != null && n.block instanceof UnitCargoUnloadPoint));
            for(Node n : all) if(n != null) aim(n);
        }

        /** Points a bridge or driver at its other end. */
        private void aim(Node n){
            if(n.block instanceof UnitCargoLoader){
                for(Node o : points) into(o, n);
            }else if(n.block instanceof DirectionBridge b){
                for(int i = 1; i <= b.range && n.link == null; i++){
                    Node o = at(n.x + Geometry.d4x(n.rot) * i, n.y + Geometry.d4y(n.rot) * i);
                    if(o != null && o.block == b) into(n.link = o, n);
                }
            }else if(n.block instanceof ItemBridge || n.block instanceof MassDriver){
                int to = n.build instanceof ItemBridge.ItemBridgeBuild b ? b.link : n.build instanceof MassDriver.MassDriverBuild m ? m.link
                    : n.config instanceof Point2 p ? Point2.pack(n.x + p.x, n.y + p.y) : n.config instanceof Integer i ? i : -1;
                Node t = to == -1 ? null : at(Point2.x(to), Point2.y(to));
                if(t == null || t == n || t.block != n.block) return;
                if(n.block instanceof ItemBridge b ? b.positionsValid(n.x, n.y, t.x, t.y) : Mathf.dst(n.x, n.y, t.x, t.y) * 8 <= ((MassDriver)n.block).range) into(n.link = t, n);
            }
        }

        private static void into(Node to, Node from){
            if(to.into == null) to.into = new Seq<>(2);
            to.into.add(from);
        }

        static Block kind(Building b){
            return b instanceof ConstructBuild c ? c.current : b.block;
        }

        @Nullable Node node(Building b){
            if(b instanceof CoreBuild || b instanceof StorageBlock.StorageBuild s && s.linkedCore != null) return hub;
            Node n = live.get(b.id);
            if(n == null){
                if(b instanceof ConstructBuild c) n = c.activeDeconstruct || c.current == null ? null : new Node(ids++, c.current, b.tile.x, b.tile.y, b.rotation, c.lastConfig, b, true);
                else n = new Node(ids++, b.block, b.tile.x, b.tile.y, b.rotation, b.config(), b, false);
                live.put(b.id, n);
            }
            return n;
        }

        @Nullable Node at(int x, int y){
            Tile t = world.tile(x, y);
            if(t == null) return null;
            return t.build != null ? t.build.team == team ? node(t.build) : null : lost.get(t.array());
        }

        @Nullable Node next(Node n, int d){
            return at(n.x + Geometry.d4x(d), n.y + Geometry.d4y(d));
        }

        Seq<Link> near(Node n){
            if(n.near != null) return n.near;
            n.near = new Seq<>(4);
            if(n == hub) for(Building b : stores) around(n, b.block, b.tile.x, b.tile.y);
            else around(n, n.block, n.x, n.y);
            return n.near;
        }

        private void around(Node n, Block k, int cx, int cy){
            int x0 = Plan.lo(k, cx), x1 = Plan.hi(k, cx), y0 = Plan.lo(k, cy), y1 = Plan.hi(k, cy);
            for(int y = y0; y <= y1; y++){
                touch(n, at(x1 + 1, y), 0);
                touch(n, at(x0 - 1, y), 2);
            }
            for(int x = x0; x <= x1; x++){
                touch(n, at(x, y1 + 1), 1);
                touch(n, at(x, y0 - 1), 3);
            }
        }

        private static void touch(Node n, @Nullable Node o, int d){
            if(o == null || o == n) return;
            for(Link l : n.near) if(l.to() == o && l.d() == d) return;
            n.near.add(new Link(o, d));
        }

        /** Blocks that send things on by where they came from. */
        static boolean turns(Block k){
            return k instanceof Junction || k instanceof DuctJunction || k instanceof Sorter || k instanceof OverflowGate || k instanceof LiquidJunction;
        }

        static int opp(int d){
            return (d + 2) % 4;
        }

        private static boolean set(Node n, UnlockableContent c){
            return n.config == null || n.config == c;
        }

        /** Whether a hands c on to b, which lies in direction d of it (-1: tied to it from afar), when c came in going in. */
        boolean gives(Node a, int in, Node b, int d, UnlockableContent c){
            Block k = a.block;
            if(k instanceof ItemBridge || k instanceof MassDriver){
                if(d < 0) return a.link == b;
                if(a.link != null && !(k instanceof MassDriver && a.into != null)) return false;
                if(k instanceof ItemBridge && a.into != null) for(Node i : a.into) if((i.x == a.x ? i.y > a.y ? 1 : 3 : i.x > a.x ? 0 : 2) == d) return false;
                return true;
            }
            if(k instanceof DirectionBridge) return d < 0 ? a.link == b : a.link == null && d == a.rot;
            if(k instanceof UnitCargoLoader) return d < 0;
            if(d < 0) return false;
            if(c instanceof Liquid){
                if(k instanceof Conduit) return d == a.rot;
                if(k instanceof LiquidJunction) return d == in;
                if(k instanceof LiquidRouter) return true;
                if(!makes(a, c)) return false;
                if(k instanceof GenericCrafter g) for(int i = 0; i < g.outputLiquids.length; i++) if(g.outputLiquids[i].liquid == c && g.liquidOutputDirections.length > i && g.liquidOutputDirections[i] >= 0) return (g.liquidOutputDirections[i] + a.rot) % 4 == d;
                return true;
            }
            if(k instanceof Conveyor || k instanceof Duct) return d == a.rot;
            if(k instanceof StackConveyor s){
                if(b.block instanceof StackConveyor) return d == a.rot;
                Node f = next(a, a.rot);
                return !(f != null && f.block instanceof StackConveyor) && (s.outputRouter || d == a.rot);
            }
            if(k instanceof DuctRouter) return d != opp(a.rot) && (a.config == null || (a.config == c) == (d == a.rot));
            if(k instanceof OverflowDuct) return d != opp(a.rot);
            if(k instanceof Router) return true;
            if(k instanceof Junction || k instanceof DuctJunction) return d == in;
            if(k instanceof Sorter || k instanceof OverflowGate) return SupplyNetwork.turn(k,a.config,in,d,b.block.instantTransfer,(Item)c);
            if(b.block instanceof Unloader u) return set(b, c) && lends(a, (Item)c, u.allowCoreUnload);
            if(b.block instanceof DirectionalUnloader u) return d == b.rot && set(b, c) && lends(a, (Item)c, u.allowCoreUnload);
            if(k instanceof Unloader) return !(b.block instanceof StorageBlock) && set(a, c);
            if(k instanceof DirectionalUnloader) return d == a.rot && set(a, c);
            if(k instanceof UnitCargoUnloadPoint) return true;
            return !(k instanceof StorageBlock) && makes(a, c);
        }

        /** Whether an unloader gets this out of there. */
        private boolean lends(Node a, Item i, boolean core){
            return a == hub ? core : a.block.unloadable && (a.block instanceof StorageBlock || makes(a, i) || a.block.consumesItem(i));
        }

        /** Whether b would ever take c from a, never mind how full it is now. */
        boolean takes(Node a, Node b, int d, UnlockableContent c){
            Block k = b.block;
            if(k instanceof ItemBridge || k instanceof MassDriver || k instanceof DirectionBridge){
                if(c instanceof Item ? !k.hasItems : !k.hasLiquids) return false;
                if(d < 0) return true;
                if(b.link == null) return false;
                if(k instanceof MassDriver) return true;
                if(k instanceof ItemBridge) return opp(d) != (b.link.x == b.x ? b.link.y > b.y ? 1 : 3 : b.link.x > b.x ? 0 : 2);
                return opp(d) != b.rot && (b.into == null || !b.into.contains(o -> o.rot == d));
            }
            if(k instanceof UnitCargoUnloadPoint) return d < 0 && set(b, c);
            if(d < 0) return false;
            if(c instanceof Liquid l){
                if(k instanceof Conduit) return d != opp(b.rot) && (!(k instanceof ArmoredConduit) || a.block instanceof Conduit || a.block instanceof DirectionLiquidBridge || a.block instanceof LiquidJunction || d == b.rot);
                if(k instanceof LiquidJunction) return next(b, d) != null;
                if(k instanceof LiquidTurret t) return t.ammoTypes.containsKey(l);
                return k instanceof LiquidRouter || k instanceof LiquidVoid || k.hasLiquids && k.consumesLiquid(l);
            }
            if(SupplyNetwork.directional(k)) return SupplyNetwork.admits(a.block,k,d,b.rot);
            if(k instanceof StackConveyor){
                if(a.block instanceof StackConveyor) return true;
                Node f = next(b, b.rot);
                if(d == opp(b.rot) || f == null || !(f.block instanceof StackConveyor)) return false;
                for(Link l : near(b)) if(l.to().block instanceof StackConveyor && l.to().rot == opp(l.d())) return false;
                return true;
            }
            if(k instanceof Junction || k instanceof DuctJunction) return next(b, d) != null;
            if(k instanceof Router || k instanceof Sorter || k instanceof OverflowGate || k instanceof StorageBlock) return true;
            if(k instanceof Unloader || k instanceof DirectionalUnloader) return !carries(a.block);
            if(sink(k) || k instanceof LaunchPad || k instanceof UnitCargoLoader || k instanceof PayloadLoader) return true;
            Item i = (Item)c;
            if(k instanceof ItemTurret t) return t.ammoTypes.containsKey(i);
            if(k instanceof UnitFactory f){
                int p = b.build instanceof UnitFactory.UnitFactoryBuild u ? u.currentPlan : b.config instanceof Integer n ? n : b.config instanceof UnitType u ? f.plans.indexOf(o -> o.unit == u) : -1;
                return p >= 0 && p < f.plans.size && Structs.contains(f.plans.get(p).requirements, s -> s.item == i);
            }
            if(k instanceof BlockProducer) return b.build instanceof BlockProducer.BlockProducerBuild p && p.recipe() != null && Structs.contains(p.recipe().requirements, s -> s.item == i);
            return k.hasItems && k.consumesItem(i);
        }

        static boolean sink(Block k){
            return k instanceof ItemVoid || k instanceof Incinerator || k instanceof ItemIncinerator || k instanceof LiquidVoid;
        }

        /** What only hands this on. */
        static boolean carries(Block k, UnlockableContent c){
            return c instanceof Item ? k.hasItems && k instanceof ItemBridge || !(k instanceof ItemBridge) && carries(k) && !(k instanceof LiquidBlock) : k instanceof LiquidBlock && !(k instanceof Pump) || k.hasLiquids && (k instanceof ItemBridge || k instanceof DirectionBridge);
        }

        static boolean carries(Block k){
            return Flow.carrier(k) || turns(k) || k instanceof DuctRouter || k instanceof OverflowDuct || k instanceof DirectionBridge || k instanceof Unloader || k instanceof DirectionalUnloader
                || k instanceof LiquidBlock && !(k instanceof Pump) || k instanceof ItemBridge || k instanceof UnitCargoLoader || k instanceof UnitCargoUnloadPoint;
        }

        Spot spot(UnlockableContent c, Node n, int in){
            IntMap<Spot> web = webs.get(c, IntMap::new);
            int key = n.id * 9 + in + 1;
            Spot s = web.get(key);
            if(s == null) web.put(key, s = new Spot(n, in));
            return s;
        }

        Seq<Spot> to(Spot s, UnlockableContent c){
            if(s.to != null) return s.to;
            s.to = new Seq<>(2);
            for(Link l : near(s.n)) if(gives(s.n, s.in, l.to(), l.d(), c) && takes(s.n, l.to(), l.d(), c)) s.to.add(spot(c, l.to(), side(s.n, l.to(), l.d())));
            if(s.n.link != null && gives(s.n, s.in, s.n.link, -1, c)) s.to.add(spot(c, s.n.link, -1));
            if(s.n.block instanceof UnitCargoLoader) for(Node o : points) if(takes(s.n, o, -1, c)) s.to.add(spot(c, o, -1));
            return s.to;
        }

        private static int side(Node a, Node b, int d){
            return !turns(b.block) ? -1 : b.block.instantTransfer && a.block.instantTransfer ? d + 4 : d;
        }

        Seq<Spot> from(Spot s, UnlockableContent c){
            if(s.from != null) return s.from;
            s.from = new Seq<>(2);
            for(Link l : near(s.n)){
                Node a = l.to();
                int d = opp(l.d());
                if(s.in >= 0 && s.in != side(a, s.n, d) || !takes(a, s.n, d, c)) continue;
                if(!turns(a.block)){
                    if(gives(a, -1, s.n, d, c)) s.from.add(spot(c, a, -1));
                }else for(int in = 0; in < 4; in++){
                    Node p = next(a, opp(in));
                    if(p == null || p == a) continue;
                    int k = side(p, a, in);
                    if(gives(a, k, s.n, d, c)) s.from.add(spot(c, a, k));
                }
            }
            if(s.n.into != null) for(Node a : s.n.into) if((a.link == s.n || a.block instanceof UnitCargoLoader) && takes(a, s.n, -1, c)) s.from.add(spot(c, a, -1));
            return s.from;
        }

        /**
         * Walks the net from here, against the stream or with it. Whole ways come before ways over missing pieces, short ones first.
         * Afterwards each spot knows the one it was reached from, until the next walk for the same thing.
         * @param stop where not to go on
         */
        Seq<Spot> walk(UnlockableContent c, Spot start, boolean up, Boolf<Spot> stop){
            Seq<Spot> seen = new Seq<>();
            ArrayDeque<Spot> now = new ArrayDeque<>(), later = new ArrayDeque<>();
            int mark = ++stamp;
            start.mark = mark;
            start.next = null;
            start.whole = true;
            now.add(start);
            while(true){
                Spot s = now.poll();
                if(s == null){
                    if(later.isEmpty()) return seen;
                    var swap = now;
                    now = later;
                    later = swap;
                    continue;
                }
                seen.add(s);
                if(s != start && stop.get(s)) continue;
                for(Spot o : up ? from(s, c) : to(s, c)){
                    if(o.mark == mark) continue;
                    o.mark = mark;
                    o.next = s;
                    boolean dead = dead(o.n);
                    o.whole = s.whole && !dead;
                    (dead ? later : now).add(o);
                }
            }
        }

        /** Pieces that let nothing pass: gone, not finished, switched off or without power. */
        static boolean dead(Node n){
            if(!n.stands()) return true;
            Building b = n.build;
            if(!carries(n.block)) return false;
            return !b.enabled && !(n.block instanceof Sorter || n.block instanceof OverflowGate || n.block instanceof LiquidJunction) || dark(n);
        }

        static boolean dark(Node n){
            return (n.block instanceof ItemBridge && n.link != null || n.block instanceof MassDriver && (n.link != null || n.into != null)) && n.block.consPower != null && !n.block.consPower.buffered && n.build.power.status < 0.01f;
        }

        // ---- wires ----

        /** Which grids and missing pieces a missing piece of the power net would tie together. */
        private void tie(Object a, Object b){
            if(a == b) return;
            wires.get(a, () -> new Seq<>(2)).addUnique(b);
            wires.get(b, () -> new Seq<>(2)).addUnique(a);
        }

        void wire(){
            if(wired) return;
            wired = true;
            for(Node n : ghosts){
                if(!n.block.hasPower) continue;
                Tile tile = world.tile(n.x, n.y);
                if(n.config instanceof Point2[] ps && n.block instanceof PowerNode) for(Point2 p : ps) tie(n, at(n.x + p.x, n.y + p.y));
                for(Link l : near(n)){
                    Block o = l.to().block;
                    if(o.hasPower && !o.insulated && !n.block.insulated && (n.block.outputsPower || o.outputsPower || n.block.conductivePower || o.conductivePower || !n.block.consumesPower || !o.consumesPower)) tie(n, l.to());
                }
                //the game ties a rebuilt machine to a laser node in reach by itself
                if((n.block.consumesPower || n.block.outputsPower) && n.block.connectedPower && !(n.block instanceof PowerNode)) PowerNode.getNodeLinks(tile, n.block, team, o -> tie(n, node(o)));
                for(int d = 0; d < 4; d++) for(int i = 1; i < 30; i++){
                    int reach = i + n.block.size / 2;
                    Node o = at(n.x + Geometry.d4x(d) * reach, n.y + Geometry.d4y(d) * reach);
                    if(o == null || o == n || !o.block.hasPower || !o.block.connectedPower || o.block instanceof PowerNode) continue;
                    if(n.block instanceof BeamNode b && i <= b.range || o.block instanceof BeamNode q && i <= q.range + 1) tie(n, o);
                    break;
                }
            }
        }

        private void tie(Node n, @Nullable Node o){
            if(o == null || o == n) return;
            if(o.gone) tie((Object)n, o);
            else if(o.build.power != null && o.build.power.graph != null) tie(n, (Object)o.build.power.graph);
        }
    }

    /** kept until something is built, lost, turned or set differently */
    static @Nullable Net net;
    private static double signedAt = -1;
    private static int changes, plans;

    static Net net(Team team){
        if(net != null && net.team == team && net.map == world.tiles && signedAt == state.tick &&
            changes == world.tileChanges && plans == team.data().plans.size) return net;
        signedAt = state.tick;
        changes = world.tileChanges;
        plans = team.data().plans.size;
        long h = team.id * 31L + team.data().plans.size;
        for(BlockPlan p : team.data().plans){
            h = h * 1000003L + Point2.pack(p.x, p.y) * 31L + p.rotation + (p.block == null ? 0 : p.block.id * 11L)
                + (p.removed ? 5 : 0) + (p.config == null ? 0 : p.config.hashCode() * 13L);
        }
        for(Building b : team.data().buildings){
            Object c = b.block.configurable && !(b instanceof LogicBlock.LogicBuild) && !(b instanceof PowerNode.PowerNodeBuild) ? b.config() : null;
            h = h * 1000003L + b.id * 5L + b.rotation + (c == null ? 0 : c.hashCode() * 31L) + (b instanceof ConstructBuild k && k.activeDeconstruct ? 7 : 0);
        }
        if(net == null || net.sign != h || net.team != team || net.map != world.tiles) net = new Net(team, h);
        return net;
    }

    // ---- what a machine can do ----

    static boolean makes(Node n, UnlockableContent c){
        Block k = n.block;
        if(c instanceof Item i){
            if(k instanceof GenericCrafter g) return g.outputItems != null && Structs.contains(g.outputItems, s -> s.item == i);
            if(k instanceof Separator s) return Structs.contains(s.results, r -> r.item == i);
            if(n.stands() && n.build instanceof BeamDrill.BeamDrillBuild b) return Structs.contains(b.facing, t -> t != null && t.wallDrop() == i);
            if(k instanceof Drill || k instanceof BeamDrill) return n.digs() == i;
            if(k instanceof WallCrafter w) return w.output == i;
            return k instanceof ItemSource && n.config == i;
        }
        Liquid l = (Liquid)c;
        if(k instanceof GenericCrafter g) return g.outputLiquids != null && Structs.contains(g.outputLiquids, s -> s.liquid == l);
        if(k instanceof SolidPump s) return s.result == l;
        if(k instanceof Pump) return n.stands() ? ((Pump.PumpBuild)n.build).liquidDrop == l : world.tile(n.x, n.y).floor().liquidDrop == l;
        if(k instanceof ConsumeGenerator g) return g.outputLiquid != null && g.outputLiquid.liquid == l;
        if(k instanceof ThermalGenerator g) return g.outputLiquid != null && g.outputLiquid.liquid == l;
        return k instanceof LiquidSource && n.config == l;
    }

    /** Full speed of a producer: items per minute, liquid per second. */
    static float full(Node n, UnlockableContent c){
        Block k = n.block;
        Building b = n.stands() ? n.build : null;
        float v = 0, scale = b == null ? 1f : b.timeScale();
        if(k instanceof GenericCrafter g){
            if(c instanceof Item && g.outputItems != null) for(ItemStack s : g.outputItems) if(s.item == c) v += (b instanceof GenericCrafter.GenericCrafterBuild q ? q.scaleOutput(s.amount) : s.amount) * 3600f / g.craftTime;
            if(c instanceof Liquid && g.outputLiquids != null) for(LiquidStack s : g.outputLiquids) if(s.liquid == c) v += s.amount * 60f;
            if(b instanceof AttributeCrafter.AttributeCrafterBuild a) v *= a.efficiencyMultiplier();
            if(b instanceof HeatCrafter.HeatCrafterBuild h) v *= Math.max(1f, h.efficiencyScale());
        }else if(k instanceof Separator s){
            int sum = 0;
            for(ItemStack r : s.results) sum += r.amount;
            for(ItemStack r : s.results) if(r.item == c) v += r.amount * 3600f / s.craftTime / sum;
        }else if(k instanceof Drill d && c instanceof Item i){
            float boost = b == null ? 1f : Mathf.lerp(1f, d.liquidBoostIntensity, b.optionalEfficiency);
            v = 3600f / d.getDrillTime(i) * (b instanceof Drill.DrillBuild q ? q.dominantItems : Flow.ores(d, n.x, n.y).get(i)) * boost * (d instanceof BurstDrill ? 1f : boost);
        }else if(b instanceof BeamDrill.BeamDrillBuild d && c instanceof Item i){
            for(Tile t : d.facing) if(t != null && t.wallDrop() == i) v += 3600f / ((BeamDrill)k).getDrillTime(d.lastItem) * Mathf.lerp(1f, ((BeamDrill)k).optionalBoostIntensity, b.optionalEfficiency);
        }else if(k instanceof BeamDrill d && c instanceof Item i) v = 3600f / d.getDrillTime(i) * n.walls(d).get(i);
        else if(k instanceof WallCrafter w){
            v = 3600f / w.drillTime * (b instanceof WallCrafter.WallCrafterBuild q && q.efficiency > 0 ? q.lastEfficiency / q.efficiency / scale : w.size);
        }else if(k instanceof SolidPump s) v = 60f * s.pumpAmount * (b instanceof SolidPump.SolidPumpBuild q ? Math.max(0, q.validTiles + q.boost + (s.attribute == null ? 0 : s.attribute.env())) : 1f);
        else if(k instanceof Pump p) v = 60f * p.pumpAmount * (b instanceof Pump.PumpBuild q ? q.amount : p.size * p.size);
        else if(k instanceof ConsumeGenerator g && g.outputLiquid != null) v = g.outputLiquid.amount * 60f;
        else if(k instanceof ThermalGenerator g && g.outputLiquid != null) v = g.outputLiquid.amount * 60f * (b == null ? 1f : ((PowerGenerator.GeneratorBuild)b).productionEfficiency);
        else if(k instanceof ItemSource s) v = s.itemsPerSecond * 60f;
        else if(k instanceof LiquidSource) v = k.liquidCapacity * 60f;
        return v * scale;
    }

    /** Power per second at full speed. What sun and vents give is what there is; a reactor counts by the fuel in it. */
    static float power(Node n){
        PowerGenerator g = (PowerGenerator)n.block;
        if(n.stands()){
            var b = (PowerGenerator.GeneratorBuild)n.build;
            boolean whole = b instanceof ImpactReactor.ImpactReactorBuild || b instanceof VariableReactor.VariableReactorBuild || b instanceof NuclearReactor.NuclearReactorBuild && b.productionEfficiency <= 0;
            return g.powerProduction * 60f * b.timeScale() * (b instanceof ConsumeGenerator.ConsumeGeneratorBuild c ? c.efficiencyMultiplier : whole ? 1f : b.productionEfficiency);
        }
        return g.powerProduction * 60f * (g instanceof ThermalGenerator t ? t.sumAttribute(t.attribute, n.x, n.y) : g instanceof SolarGenerator ? state.rules.solarMultiplier : 1f);
    }

    /** How much of its full speed a machine runs at now, by the last half minute where somebody watched. */
    static float works(Building b){
        if(b instanceof ConstructBuild || !b.enabled) return 0f;
        float rest = Watch.share(b), e = b.efficiency;
        if(b instanceof PowerGenerator.GeneratorBuild g) return b.block.consumers.length == 0 ? 1f : b instanceof ConsumeGenerator.ConsumeGeneratorBuild ? (rest < 0 ? e : 1f - rest) : Mathf.clamp(g.productionEfficiency);
        if(b instanceof HeatCrafter.HeatCrafterBuild h && h.efficiencyScale() > 1f) e /= h.efficiencyScale();
        if(rest < 0) return Mathf.clamp(e);
        return (1f - rest) * (e > 0.01f ? Mathf.clamp(e) : dim(b));
    }

    /** Not watched for a whole window yet: it may still wait for its first load. */
    private static boolean young(Building b){
        Watch.Idle seen = Watch.idle.get(b.id);
        return Watch.works(b) && (seen == null || seen.n < Watch.window);
    }

    /** Speed by power alone. */
    private static float dim(Building b){
        return b.power == null || b.block.consPower == null || b.block.consPower.buffered ? 1f : b.power.status;
    }

    // ---- the search ----

    private final Net web;
    private final ObjectMap<Building, Seq<Trouble>> known = new ObjectMap<>();
    private final ObjectMap<PowerGraph, Seq<Trouble>> grids = new ObjectMap<>();
    private final ObjectMap<Spot, Boolean> stuck = new ObjectMap<>();
    /** machines whose product waits for a belt that moves but has no more room, by that belt */
    private final ObjectMap<Node, Float> crowded = new ObjectMap<>();
    private static final Seq<Trouble> ring = new Seq<>();

    private Doctor(Net web){
        this.web = web;
    }

    private boolean coreFull(UnlockableContent c){
        return c instanceof Item i && web.hub != null && !state.rules.coreIncinerates && web.hub.build.items.get(i) >= ((CoreBuild)web.hub.build).storageCapacity;
    }

    /** What holds this machine back, each with its share of full speed; empty when it runs, or rests because everybody has enough. */
    Seq<Trouble> parts(Building b){
        Seq<Trouble> l = known.get(b);
        if(l != null) return l;
        known.put(b, ring);
        l = search(b);
        known.put(b, l);
        return l;
    }

    private Seq<Trouble> search(Building b){
        Seq<Trouble> l = new Seq<>(2);
        if(b instanceof ConstructBuild){
            Trouble t = new Trouble(Trouble.Why.UNFINISHED, b);
            t.fix.add(web.node(b).plan());
            return l.add(t);
        }
        float rest = Watch.share(b);
        boolean still = !b.enabled || !b.shouldConsume() || b.efficiency <= 0.01f, young = young(b);
        if(b instanceof PowerGenerator.GeneratorBuild && !(b instanceof ConsumeGenerator.ConsumeGeneratorBuild)) rest = 1f - works(b);
        if(rest < 0) rest = still ? 1f : 0f;
        //the watch looks back with a soft edge: what stands still for a minute shows as 0.87
        float idle = still && rest > 0.75f ? 1f : rest;
        if(!b.enabled){
            Trouble t = new Trouble(Trouble.Why.OFF, b);
            if(!b.allowUpdate()) t.says("nothing works at this place of the map");
            else if(b.lastDisabler != null && b.lastDisabler.isValid()) t.says("by the processor at " + b.lastDisabler.tile.x + "," + b.lastDisabler.tile.y);
            t.share = Math.max(idle, 0.5f);
            //a processor may switch it on and off all the time
            t.sure = b.lastDisabler == null || rest > 0.9f && Watch.works(b);
            return l.add(t);
        }
        //a reactor gives power by the fuel in it, whatever else it may lack
        if(b instanceof PowerGenerator.GeneratorBuild && (b.block.consumers.length == 0 || b instanceof NuclearReactor.NuclearReactorBuild && rest < 1f)) return l;

        UnlockableContent full = fullOf(b, idle >= pause);
        if(full != null){
            Seq<Trouble> way = outlet(web.node(b), full, true);
            //its product isn't wanted now: no fault, whatever else it lacks
            if(way.isEmpty()) return l;
            for(Trouble t : way){
                //a cut way stays cut, however short it has been standing
                float lost = still && t.sure && t.root().why != Trouble.Why.CLOGGED ? 1f : idle;
                l.add(scale(t.at == b ? t : new Trouble(Trouble.Why.FULL, b).of(full).from(t), lost * t.share));
            }
        }
        float dim = dim(b);
        if(idle >= pause || dim < 0.95f || b.efficiency < 0.95f){
            for(Need n : needs(b, idle >= pause)){
                //a pipe that brings too little is empty after every tick, how fast it runs tells how much came
                if(!n.solid && b.efficiency > 0.01f) n.has = Mathf.clamp(b.efficiency / Math.max(0.01f, Math.min(1f, b.efficiencyScale()) * dim));
                float lost = n.has <= 0.05f || n.solid ? idle : (1f - idle) * (1f - n.has);
                if(lost < pause) continue;
                for(Trouble t : lack(b, n, lost)) l.add(t);
            }
            if(dim < 0.95f){
                float lost = dim < 0.02f ? Math.max(idle, 1f - dim) : (1f - idle) * (1f - dim);
                if(lost >= pause) for(Trouble t : dark(b)) l.add(scale(t, lost * t.share));
            }
            if(b instanceof HeatConsumer h && h.heatRequirement() > 0){
                float has = 0;
                for(float s : h.sideHeat()) has += s;
                float lost = Math.max(idle * Mathf.num(has <= 0), 1f - has / h.heatRequirement());
                if(lost >= pause) for(Trouble t : cold(b)) l.add(scale(t, lost * t.share));
            }
        }
        //what has only just been built waits for its first load, and a sure reason explains the vague ones
        boolean clear = l.contains(t -> t.sure && t.repairable());
        l.removeAll(t -> young && !t.repairable() || clear && !t.sure);
        //reasons of different kinds stop it all by themselves
        for(Trouble t : l) t.joint = l.contains(o -> o.why != t.why || o.item != t.item || o.liquid != t.liquid);
        return l;
    }

    private static Trouble scale(Trouble t, float share){
        t.share = share;
        return t;
    }

    /** What its output is stuck with, null when there is room. */
    private static @Nullable UnlockableContent fullOf(Building b, boolean near){
        if(b.block instanceof GenericCrafter g){
            float margin = near ? 1f : 0f;
            if(g.outputItems != null) for(ItemStack s : g.outputItems) if(b.items.get(s.item) + s.amount * (1f + margin) > g.itemCapacity) return s.item;
            if(g.outputLiquids != null && !b.shouldConsume()) for(LiquidStack s : g.outputLiquids) if(b.liquids.get(s.liquid) >= g.liquidCapacity - 0.01f) return s.liquid;
        }else if(b.block instanceof Separator s){
            Item most = null;
            int sum = 0;
            for(ItemStack r : s.results){
                int n = b.items.get(r.item);
                sum += n;
                if(most == null || n > b.items.get(most)) most = r.item;
            }
            return sum >= s.itemCapacity - (near ? 1 : 0) ? most : null;
        }else if((b.block instanceof Drill || b.block instanceof BeamDrill || b.block instanceof WallCrafter) && near){
            if(b.items.total() >= b.block.itemCapacity - (b instanceof BurstDrill.BurstDrillBuild d ? d.dominantItems : 1)) return most(b);
        }
        return null;
    }

    // ---- where the product goes ----

    /**
     * What keeps c from getting from this machine to where it is meant for. Empty when the way is free, or when it only
     * waits for its takers.
     * @param waits whether it has more than it can get rid of; then a lost way to the core counts beside takers that are left
     */
    private Seq<Trouble> outlet(Node n, UnlockableContent c, boolean waits){
        Seq<Trouble> l = new Seq<>(1);
        Spot hub = null, user = null, lost = null, far = null;
        Seq<Spot> seen = web.walk(c, web.spot(c, n, -1), false, s -> s.n == web.hub || Net.sink(s.n.block));
        for(Spot s : seen){
            if(s.next == null) continue;
            if(s.n == web.hub){
                if(hub == null) hub = s;
            }else if(!Net.carries(s.n.block, c)){
                if(s.whole && user == null) user = s;
                if(lost == null) lost = s;
            }else if(s.whole) far = s;
        }
        Spot goal = hub != null && (hub.whole || waits || user == null) ? hub : user != null ? user : lost;
        if(goal == null){
            //nobody at all would get it
            Node e = far == null ? n : far.n;
            if(e.build == null) return l;
            Trouble t = new Trouble(Trouble.Why.FULL, e.build).of(c).says(e == n ? "nothing beside it takes that" : "it ends here, nothing behind it");
            if(e != n) gap(e, c, t.fix);
            return l.add(t);
        }
        Seq<Spot> path = path(goal);
        path.reverse();
        blame(path, l, c);
        if(l.any()) return l;
        Trouble clog = goal == hub && coreFull(c) ? null : clog(path, c);
        if(clog == null && waits && goal == hub && !coreFull(c)) clog = second(seen, c, false, s -> s.n == web.hub);
        if(clog != null) l.add(clog);
        return l;
    }

    /** From here back to where the walk began. */
    private static Seq<Spot> path(Spot s){
        Seq<Spot> l = new Seq<>();
        for(; s != null; s = s.next) l.add(s);
        return l;
    }

    /** Names the pieces on a way (stream downwards) that let nothing pass. */
    private void blame(Seq<Spot> path, Seq<Trouble> out, UnlockableContent cargo){
        Trouble gone = null, raw = null, off = null, dark = null;
        for(int i = path.size - 1; i >= 0; i--){
            Node n = path.get(i).n;
            if(!Net.dead(n)) continue;
            if(!n.stands()){
                Trouble t = n.gone ? gone : raw;
                if(t == null){
                    if(n.gone) gone = t = Trouble.lost(n);
                    else raw = t = new Trouble(Trouble.Why.UNFINISHED, n.block, n.x, n.y, n.build);
                }
                if(!t.fix.contains(p -> p.x == n.x && p.y == n.y)) t.fix.add(n.plan());
            }else if(!n.build.enabled){
                if(off == null) off = parts(n.build).first();
            }else if(dark == null) dark = dark(n.build).firstOpt();
        }
        if(gone != null && path.size >= 2 && path.peek().n.stands()){
            var feeder = path.get(path.size - 2).n;
            gone.deliveries.add(new Delivery(cargo, path.peek().n.build, Point2.pack(gone.x,gone.y), Point2.pack(feeder.x,feeder.y)));
        }
        for(Trouble t : new Trouble[]{gone, raw, off, dark}) if(t != null) out.add(t);
    }

    /** Lost pieces of a second way beside the one that is left: then what is left is too narrow. */
    private @Nullable Trouble second(Seq<Spot> seen, UnlockableContent c, boolean up, Boolf<Spot> goal){
        if(!seen.contains(s -> s.n.gone)) return null;
        ObjectSet<Spot> leads = new ObjectSet<>();
        for(int before = -1; before != leads.size; ){
            before = leads.size;
            for(int i = seen.size - 1; i >= 0; i--){
                Spot s = seen.get(i);
                if(i > 0 && !leads.contains(s) && (goal.get(s) || (up ? web.from(s, c) : web.to(s, c)).contains(o -> leads.contains(o)))) leads.add(s);
            }
        }
        Trouble t = null;
        for(Spot s : seen) if(s.n.gone && leads.contains(s)){
            if(t == null) t = Trouble.lost(s.n);
            else if(!t.fix.contains(p -> p.x == s.n.x && p.y == s.n.y)) t.fix.add(s.n.plan());
        }
        return t;
    }

    /** The item at the front of a carrier, the one the others wait for. */
    private static @Nullable Item head(Building b, int in){
        if(b instanceof ConveyorBuild c) return c.len > 0 && c.ys[c.len - 1] > 0.9f ? c.ids[c.len - 1] : null;
        if(b instanceof Duct.DuctBuild d) return d.current;
        if(b instanceof DuctRouter.DuctRouterBuild d) return d.current;
        if(b instanceof OverflowDuct.OverflowDuctBuild d) return d.current;
        if(b instanceof Router.RouterBuild r) return r.lastItem;
        if(b instanceof StackConveyor.StackConveyorBuild s) return s.lastItem;
        if(b instanceof Junction.JunctionBuild j) return in >= 0 && in < 4 && j.buffer.indexes[in] > 0 ? content.item(BufferItem.item(j.buffer.buffers[in][0])) : null;
        return b.items == null || b.items.total() < b.block.itemCapacity ? null : most(b);
    }

    private static @Nullable Item most(Building b){
        Item most = null;
        for(Item i : content.items()) if(b.items.get(i) > 0 && (most == null || b.items.get(i) > b.items.get(most))) most = i;
        return most;
    }

    /** The last place on a way (stream downwards) where something foreign stands that can't go anywhere. */
    private @Nullable Trouble clog(Seq<Spot> path, UnlockableContent c){
        for(int i = path.size - 2; i >= 0; i--){
            Spot s = path.get(i);
            if(!s.n.stands() || !Net.carries(s.n.block, c)) continue;
            Building b = s.n.build;
            if(c instanceof Liquid){
                if(b.liquids == null || b.liquids.current() == c || b.liquids.currentAmount() < 0.2f || !lost(b.liquids.current(), s)) continue;
                Trouble t = new Trouble(Trouble.Why.CLOGGED, b).of(b.liquids.current()).from(way(b.liquids.current(), s));
                t.mixed = true;
                return t;
            }
            Item h = head(b, s.in);
            if(h == null || h == c || !lost(h, s)) continue;
            Node to = path.get(i + 1).n;
            Trouble t = new Trouble(Trouble.Why.CLOGGED, b).of(h).says(to == web.hub ? "the core is full of it" : to.block.name + "@" + to.x + "," + to.y + " doesn't take it").from(way(h, s));
            t.mixed = to != web.hub && !coreFull(h) && !to.block.consumesItem(h);
            return t;
        }
        return null;
    }

    /** What broke the way by which this used to leave from here, when it had one. */
    private @Nullable Trouble way(UnlockableContent c, Spot at){
        Spot s = web.spot(c, at.n, at.in), goal = web.walk(c, s, false, o -> o.n == web.hub).find(o -> o != s && !Net.carries(o.n.block, c) && !(o.n == web.hub && coreFull(c)));
        if(goal == null) return null;
        Seq<Spot> path = path(goal);
        path.reverse();
        Seq<Trouble> l = new Seq<>(1);
        blame(path, l, c);
        return l.firstOpt();
    }

    /** Whether nothing that takes this can be reached from here any more. */
    private boolean lost(UnlockableContent c, Spot at){
        Spot s = web.spot(c, at.n, at.in);
        Boolean known = stuck.get(s);
        if(known != null) return known;
        boolean full = coreFull(c), lost = true;
        for(Spot o : web.walk(c, s, false, o -> Net.dead(o.n))) if(o != s && !Net.dead(o.n) && (!Net.carries(o.n.block, c)) && !(o.n == web.hub && full)) lost = false;
        stuck.put(s, lost);
        return lost;
    }

    /** A belt that stops short of its goal: the missing tiles between, when something that takes it goes on straight ahead. */
    private void gap(Node e, UnlockableContent c, Seq<BuildPlan> fix){
        if(!(e.block instanceof Conveyor || e.block instanceof Duct || e.block instanceof Conduit)) return;
        int dx = Geometry.d4x(e.rot), dy = Geometry.d4y(e.rot);
        Seq<BuildPlan> l = new Seq<>();
        for(int i = 1; i <= 4; i++){
            Node n = web.at(e.x + dx * i, e.y + dy * i);
            if(n != null){
                if(l.any() && web.takes(e, n, e.rot, c)) fix.addAll(l);
                return;
            }
            if(!Build.validPlace(e.block, web.team, e.x + dx * i, e.y + dy * i, e.rot)) return;
            l.add(new BuildPlan(e.x + dx * i, e.y + dy * i, e.rot, e.block));
        }
    }

    // ---- where the input comes from ----

    /** One thing a machine runs on: any of these; amount per minute (liquid: per second) at full speed; how many loads it holds. */
    static class Need{
        final Seq<UnlockableContent> any = new Seq<>(1);
        final boolean solid;
        final float amount;
        float has;

        Need(Seq<? extends UnlockableContent> any, float amount, float has){
            for(UnlockableContent c : any) this.any.add(c);
            solid = this.any.any() && this.any.first() instanceof Item;
            this.amount = amount;
            this.has = has;
        }
    }

    /** Everything it can't run without, power and heat aside. */
    private static Seq<Need> eats(Building b){
        Seq<Need> l = new Seq<>(2);
        float t = b instanceof UnitFactory.UnitFactoryBuild f && f.currentPlan >= 0 ? ((UnitFactory)f.block).plans.get(f.currentPlan).time : Budget.period(b.block);
        float speed = b.timeScale(), rate = t <= 0 ? 0 : 3600f / t * speed;
        for(Consume c : b.block.nonOptionalConsumers){
            float m = c.multiplier.get(b);
            ItemStack[] items = c instanceof ConsumeItems i ? i.items : c instanceof ConsumeItemDynamic d ? d.items.get(b) : null;
            if(items != null) for(ItemStack s : items) l.add(new Need(Seq.with(s.item), s.amount * m * rate, b.items.get(s.item) / Math.max(1f, s.amount * m)));
            if(c instanceof ConsumeItemFilter f && !(c instanceof ConsumeItemExplode)) l.add(new Need(content.items().select(f.filter), rate, f.getConsumed(b) != null ? 2f : b.consumeTriggerValid() ? 0.5f : 0f));
            LiquidStack[] pour = c instanceof ConsumeLiquid q ? new LiquidStack[]{new LiquidStack(q.liquid, q.amount)} : c instanceof ConsumeLiquids q ? q.liquids : null;
            if(pour != null) for(LiquidStack s : pour) l.add(new Need(Seq.with(s.liquid), s.amount * m * 60f * speed, b.liquids.get(s.liquid) / (s.amount * m * speed)));
            if(c instanceof ConsumeLiquidFilter f) l.add(new Need(content.liquids().select(f.filter), f.amount * m * 60f * speed, f.getConsumed(b) == null ? 0f : b.liquids.get(f.getConsumed(b)) / (f.amount * m * speed)));
        }
        return l;
    }

    /** What it needs and hasn't got (enough of). */
    private static Seq<Need> needs(Building b, boolean near){
        Seq<Need> all = eats(b), l = all.select(n -> n.any.any() && (n.solid ? n.has < 1f && (near || !b.consumeTriggerValid()) : n.has < 0.95f));
        if(l.any() || !near || dim(b) <= 0.02f) return l;
        //it rests a part of the time and has just got a load: the one it holds least of is what it waits for
        Need least = all.select(n -> n.solid && n.has < 2f).min(n -> n.has);
        return least == null ? l : l.add(least);
    }

    private Seq<Trouble> lack(Building b, Need need, float lost){
        Trouble.Why why = need.solid ? Trouble.Why.NO_INPUT : Trouble.Why.NO_LIQUID;
        Seq<Trouble> out = new Seq<>(1);
        float wants = Math.max(0.01f, need.amount * lost), weight = 0, comes = 0;
        int sources = 0;
        float idle = 0;
        boolean circle = false;
        UnlockableContent got = need.any.first();
        ObjectMap<String, Trouble> causes = new OrderedMap<>();
        Spot end = null;
        Node box = null;
        Seq<Spot> seen = null;
        for(UnlockableContent c : need.any){
            Seq<Seq<Spot>> ways = new Seq<>();
            Spot goal = web.spot(c, web.node(b), -1);
            Seq<Spot> all = web.walk(c, goal, true, s -> source(s.n, c));
            for(Spot s : all){
                if(s == goal) continue;
                if(source(s.n, c)) ways.add(path(s));
                else if(s.n.block instanceof StorageBlock && s.n != web.hub && box == null) box = s.n;
                else if(s.n.block.rotate && Net.carries(s.n.block, c) && web.from(s, c).isEmpty() && end == null) end = s;
            }
            if(ways.isEmpty()) continue;
            if(sources == 0){
                got = c;
                seen = all;
            }
            sources += ways.size;
            for(Seq<Spot> way : ways){
                Node s = way.first().n;
                boolean store = !makes(s, c);
                float f = store ? Math.max(660f, need.amount) : full(s, c);
                Seq<Trouble> found = new Seq<>(1);
                blame(way, found, c);
                if(found.isEmpty() && !store){
                    Seq<Trouble> own = parts(s.build);
                    if(own == ring) circle = true;
                    else for(Trouble t : own) if(t.why != Trouble.Why.FULL) found.add(t);
                    float now = f * works(s.build);
                    comes += now;
                    if(found.isEmpty() && own != ring && works(s.build) < 0.9f || own.contains(t -> t.why == Trouble.Why.FULL)) store = true;
                }
                if(found.isEmpty()){
                    //it is there but doesn't come: something else is in front of it
                    Trouble t = clog(way, c);
                    if(t == null && c instanceof Item && store) t = queue(way, c, b);
                    if(t != null) found.add(t);
                    else if(store) idle += makes(s, c) ? f * (1f - works(s.build)) : f;
                }
                for(Trouble t : found){
                    float w = f * t.share;
                    weight += w;
                    Trouble same = causes.get(t.key());
                    if(same == null) causes.put(t.key(), same = new Trouble(why, b).of(c).from(t));
                    else if(t.fix != same.fix) for(BuildPlan p : t.fix) if(!same.fix.contains(q -> q.x == p.x && q.y == p.y)) same.fix.add(p);
                    for(Delivery d : t.deliveries) same.deliveries.addUnique(d);
                    same.brings = (same.brings == Float.MAX_VALUE ? 0 : same.brings) + w;
                }
            }
        }
        float part = weight <= 0 ? 0 : Math.min(1f, weight / (wants * 0.8f));
        for(Trouble t : causes.values()){
            t.share = lost * part * t.brings / weight;
            //per share of this machine's speed
            t.brings = t.brings / Math.max(0.01f, need.amount);
            if(t.share >= 0.02f) out.add(t);
        }
        if(part < 0.85f){
            Trouble t = new Trouble(why, b).of(got);
            t.share = lost * (1f - part);
            if(sources == 0){
                t.says(need.any.size > 1 ? "nothing brings fuel" : "nothing brings it");
                Trouble cut = end == null ? null : cut(end, got);
                if(cut == null && end != null) t.says(t.note + ", the line starts at " + end.n.x + "," + end.n.y);
                if(cut == null) for(Spot q : web.walk(got, web.spot(got, web.node(b), -1), true, q -> false)) if(cut == null) for(Link k : web.near(q.n)) if((k.to().block instanceof Drill || k.to().block instanceof BeamDrill) && k.to().stands() && k.to().digs() == null) cut = new Trouble(Trouble.Why.NO_ORE, k.to().build);
                if(cut != null) t.from(cut);
                else if(box != null){
                    //units may fill it on a processor's word
                    t.says("no belt brings it to " + box.block.name + "@" + box.x + "," + box.y + ", which has none left");
                    t.sure = !web.minds;
                }
            }else if(circle) t.says("what brings it needs this machine first, start it by hand");
            else if(idle > (idle + comes) * 0.3f){
                UnlockableContent c = got;
                Trouble second = second(seen, c, true, s -> source(s.n, c));
                if(second != null) t.from(second);
                else{
                    //a piece that fell close by may have carried a part of it in a way the net doesn't show
                    Node near = web.ghosts.select(n -> n.block.hasItems == c instanceof Item || Net.carries(n.block, c)).min(n -> Mathf.dst(n.x, n.y, b.tile.x, b.tile.y));
                    if(near != null && Mathf.dst(near.x, near.y, b.tile.x, b.tile.y) < 12f) t.from(Trouble.lost(near));
                    t.sure = false;
                    t.says("there is enough of it, it doesn't get here fast enough");
                }
            }else{
                t.limited = comes > 0 && comes < need.amount * (1f - pause);
                t.says(sources == 1 ? "its one source gives only " + rate(comes, got) : "its " + sources + " sources give only " + rate(comes, got));
            }
            out.add(t);
        }
        return out;
    }

    private static String rate(float v, UnlockableContent c){
        return Budget.amount(v) + (c instanceof Item ? "/min" : "/s");
    }

    /** Where following a thing back ends: who makes it, or a store that has some. */
    private boolean source(Node n, UnlockableContent c){
        if(makes(n, c)) return true;
        //a store that is emptied as fast as it is filled has nothing to give
        return c instanceof Item i && n.block instanceof StorageBlock && n.stands() && n.build.items.get(i) > Math.max(4, (n == web.hub ? ((CoreBuild)n.build).storageCapacity : n.block.itemCapacity) / 50);
    }

    /** A machine that waits for c while another of its own goods fills the belt before it. */
    private @Nullable Trouble queue(Seq<Spot> way, UnlockableContent c, Building b){
        for(int i = way.size - 2; i >= 0; i--){
            Spot s = way.get(i);
            if(!s.n.stands() || !Net.carries(s.n.block, c) || s.n.block instanceof Unloader || s.n.block instanceof Sorter || s.n.block instanceof OverflowGate) continue;
            Item h = head(s.n.build, s.in);
            if(h == null || h == c) return null;
            if(!b.block.consumesItem(h) || b.acceptItem(s.n.build, h)) return null;
            return new Trouble(Trouble.Why.CLOGGED, s.n.build).of(h).says("too much of it for what comes of " + c.name);
        }
        return null;
    }

    /** The line that starts here once went on: looks for the belt end that points at it over a gap. */
    private @Nullable Trouble cut(Spot start, UnlockableContent c){
        Node n = start.n;
        for(int d = 0; d < 4; d++){
            if(d == Net.opp(n.rot) || !(n.block instanceof Conveyor || n.block instanceof Duct || n.block instanceof Conduit)) continue;
            for(int i = 2; i <= 4; i++){
                Node e = web.at(n.x - Geometry.d4x(d) * i, n.y - Geometry.d4y(d) * i);
                if(e == null) continue;
                if(e.stands() && e.rot == d && (e.block instanceof Conveyor || e.block instanceof Duct || e.block instanceof Conduit) && web.next(e, d) == null){
                    Trouble t = new Trouble(Trouble.Why.FULL, e.build).of(c).says("it ends " + (i - 1) + " short of " + n.x + "," + n.y);
                    gap(e, c, t.fix);
                    if(t.fix.any()) return t;
                }
                break;
            }
        }
        return null;
    }

    // ---- power and heat ----

    /** Why a machine gets too little power, shares of its loss. */
    private Seq<Trouble> dark(Building b){
        PowerGraph g = b.power.graph;
        Seq<Trouble> why = grids.get(g);
        if(why == ring) return Seq.with(new Trouble(Trouble.Why.NO_POWER, b).says("its generators need it to run first, start one by hand"));
        if(why == null){
            grids.put(g, ring);
            grids.put(g, why = grid(g));
        }
        Seq<Trouble> l = new Seq<>(1);
        float sum = 0;
        for(Trouble t : why){
            Trouble n = scale(new Trouble(Trouble.Why.NO_POWER, b).from(t), t.share);
            l.add(n);
            sum += t.share;
        }
        if(sum < 0.95f){
            float need = g.getPowerNeeded() * 60f, make = g.getPowerProduced() * 60f;
            Trouble t = scale(new Trouble(Trouble.Why.NO_POWER, b), 1f - sum);
            t.says(g.producers.isEmpty() ? "it hangs on no generator" : "the grid makes " + (int)make + "/s of " + (int)need + "/s");
            l.add(t);
        }
        return l;
    }

    /** Generators of a grid that stand still, and lost pieces that would bring more to it; shares of what is missing. */
    private Seq<Trouble> grid(PowerGraph g){
        ObjectMap<String, Trouble> l = new OrderedMap<>();
        float missing = Math.max(1f, (g.getPowerNeeded() - g.getPowerProduced()) * 60f), sum = 0;
        for(Building p : g.producers){
            if(!(p instanceof PowerGenerator.GeneratorBuild)) continue;
            Seq<Trouble> own = parts(p);
            if(own != ring) for(Trouble t : own) sum += add(l, t, power(web.node(p)) * t.share);
        }
        //over the lost pieces to other grids that have some left, and to lost generators
        web.wire();
        ObjectMap<Object, Object> back = new ObjectMap<>();
        Seq<Object> open = Seq.with((Object)g);
        back.put(g, g);
        for(int i = 0; i < open.size; i++){
            Object o = open.get(i);
            float more = o == g ? 0 : o instanceof PowerGraph p ? spare(p) : ((Node)o).block instanceof PowerGenerator ? power((Node)o) : 0;
            if(more > 0){
                Trouble t = null;
                for(Object w = o; w != g; w = back.get(w)) if(w instanceof Node n){
                    Trouble was = t;
                    t = Trouble.lost(n);
                    if(was != null) t.fix.addAll(was.fix);
                }
                if(t != null) sum += add(l, t, more);
            }
            Seq<Object> ties = o instanceof PowerGraph && o != g ? null : web.wires.get(o);
            if(ties != null) for(Object n : ties) if(!back.containsKey(n)){
                back.put(n, o);
                open.add(n);
            }
        }
        Seq<Trouble> out = l.values().toSeq();
        for(Trouble t : out) t.share = t.brings / sum * Math.min(1f, sum / missing / 0.8f);
        out.sort(t -> -t.share);
        return out;
    }

    /** What a grid could give to another one, if all its generators ran. */
    private float spare(PowerGraph g){
        float v = -g.getPowerNeeded() * 60f;
        for(Building p : g.producers) v += p instanceof PowerGenerator.GeneratorBuild ? power(web.node(p)) : p.getPowerProduction() * 60f;
        return g.producers.isEmpty() ? 0f : Math.max(1f, v);
    }

    private static float add(ObjectMap<String, Trouble> l, Trouble t, float weight){
        Trouble old = l.get(t.key());
        if(old == null){
            l.put(t.key(), old = t.copy());
            old.brings = 0;
        }else for(BuildPlan p : t.fix) if(!old.fix.contains(q -> q.x == p.x && q.y == p.y)) old.fix.add(p);
        if(t.at != null) old.all.addUnique(t.at);
        for(Delivery d : t.deliveries) old.deliveries.addUnique(d);
        old.brings += weight;
        return weight;
    }

    /** Why a machine that runs on heat gets too little. */
    private Seq<Trouble> cold(Building b){
        ObjectMap<String, Trouble> l = new OrderedMap<>();
        Seq<Node> open = Seq.with(web.node(b));
        float sum = 0, all = 0;
        for(int i = 0; i < open.size && i < 60; i++) for(Link k : web.near(open.get(i))){
            Node n = k.to();
            Block s = n.block;
            boolean passes = s instanceof HeatConductor;
            if(open.contains(n, true) || !passes && !(s instanceof HeatProducer) && !(s instanceof HeaterGenerator) || s.rotate && !(passes && ((HeatConductor)s).splitHeat) && n.rot != Net.opp(k.d())) continue;
            open.add(n);
            float heat = s instanceof HeatProducer p ? p.heatOutput : s instanceof HeaterGenerator p ? p.heatOutput : 1f;
            if(!passes) all += heat;
            if(n.gone){
                sum += add(l, Trouble.lost(n), heat);
            }else if(!passes){
                Seq<Trouble> own = parts(n.build);
                if(own != ring) for(Trouble t : own) sum += add(l, t, heat * t.share);
            }
        }
        Seq<Trouble> out = new Seq<>();
        for(Trouble t : l.values()) out.add(scale(new Trouble(Trouble.Why.NO_INPUT, b).says("heat").from(t), t.brings / sum));
        if(out.isEmpty()) out.add(new Trouble(Trouble.Why.NO_INPUT, b).says(all <= 0 ? "heat, nothing brings any" : "heat, all heaters run"));
        return out;
    }

    // ---- the answer ----

    static Case look(Item item){
        return ask(item, false);
    }

    static Case look(Liquid liquid){
        return ask(liquid, false);
    }

    static Case lookPower(){
        return ask(null, true);
    }

    private static Case ask(@Nullable UnlockableContent c, boolean power){
        //rates must not depend on the length of the last frame, or on a paused game
        float frame = Time.delta;
        Time.delta = 1f;
        try{
            Doctor d = new Doctor(net(player.team()));
            return power ? d.power() : d.look(c);
        }finally{
            Time.delta = frame;
        }
    }

    private Case look(UnlockableContent c){
        Case r = new Case();
        r.item = c instanceof Item i ? i : null;
        r.liquid = c instanceof Liquid l ? l : null;
        CoreBuild core = web.team.core();
        if(core != null && r.item != null){
            r.stock = core.items.get(r.item);
            r.cap = core.storageCapacity;
        }
        ObjectMap<String, Seq<Building>> boost = new OrderedMap<>();
        float toCore = 0, given = 0, lost = 0;
        Seq<Building> makers = new Seq<>();
        for(Building b : web.team.data().buildings.copy()){
            Block k = Net.kind(b);
            if(b instanceof CoreBuild || k == null || !(k.hasItems || k.hasLiquids)) continue;
            Node n = web.node(b);
            if(n == null || n == web.hub || k instanceof ItemSource || k instanceof LiquidSource) continue;
            r.uses += uses(n, c, false);
            if(!makes(n, c)) continue;
            float full = full(n, c), now = n.raw ? 0 : full * works(b);
            if(!n.raw){
                r.can += full;
                makers.add(b);
            }
            r.makes += now;
            Seq<Trouble> own = parts(b), way = n.raw ? new Seq<>() : outlet(n, c, works(b) <= 1f - pause && fullOf(b, true) != null);
            if(works(b) > 1f - pause) way.removeAll(t -> !t.sure);
            if(way.any() && !own.contains(t -> t.why == Trouble.Why.FULL)){
                //it still runs, but only until the way is full
                own = own.copy();
                for(Trouble t : own) t.joint = true;
                for(Trouble t : way){
                    Trouble f = scale(t.at == b ? t : new Trouble(Trouble.Why.FULL, b).of(c).from(t), t.share);
                    f.joint = own.any();
                    own.add(f);
                }
            }
            if(way.any()) lost += full;
            else given += now;
            Node door = last(n, c);
            if(door != null) toCore += now;
            else r.aside += full;
            blame(r, own, full, b);
            if(own.isEmpty() && !n.raw){
                float rest = full - now;
                if(rest > full * pause && young(b)) r.spare += rest;
                else if(rest > full * pause && fullOf(b, true) != null){
                    if(door != null && !coreFull(c)) crowded.put(door, crowded.get(door, 0f) + rest);
                    else if(door != null) r.spare += rest;
                }
                for(Consume o : b.block.optionalConsumers) if(o.booster && o instanceof ConsumeLiquidBase && b.optionalEfficiency <= 0.01f) boost.get(b.block.name, Seq::new).add(b);
            }
        }
        for(Node n : web.ghosts) if(makes(n, c)){
            Trouble t = Trouble.lost(n);
            for(Trouble o : outlet(n, c, true)) if(o.why == Trouble.Why.BROKEN) for(BuildPlan p : o.fix) t.fix.add(p);
            blame(r, Seq.with(t), full(n, c), null);
        }
        if(core != null && r.item != null){
            r.arrives = Ctl.digest.perMinute(r.item);
            if(Ctl.digest.drains(r.item)) r.uses = Math.max(r.uses, Ctl.digest.spentPerMinute(r.item));
        }
        r.lostOnTheWay = lost > r.can * 0.03f;
        if(r.arrives <= 0 && toCore <= 0){
            for(Building b : web.team.data().buildings) if(b.block.hasItems || b.block.hasLiquids) r.arrives += uses(web.node(b), c, true);
            //launch pads, turrets and the like take what they get
            if(r.arrives <= 0) r.arrives = given;
        }
        finish(r);
        speedUps(r, makers);
        for(var e : boost) r.hints.add(e.value.size + "×" + e.key + " @ " + View.coords(e.value, 3) + " would run faster with " + Seq.with(e.value.first().block.optionalConsumers).select(o -> o instanceof ConsumeLiquidBase).toString("/", o -> o instanceof ConsumeLiquid l ? l.liquid.name : "coolant"));
        for(var e : crowded) if(e.value > r.can * 0.05f) r.hints.add(e.key.block.name + "@" + e.key.x + "," + e.key.y + " carries all it can, " + Budget.amount(e.value) + "/min more wait before it");
        return r;
    }

    /** Overdrivers in reach that stand still or are gone. */
    private void speedUps(Case r, Seq<Building> makers){
        makers = makers.select(b -> b.block.canOverdrive && b.timeScale() <= 1f);
        if(makers.isEmpty()) return;
        Seq<Node> all = web.ghosts.select(n -> n.block instanceof OverdriveProjector);
        for(Building b : web.team.data().buildings) if(b instanceof OverdriveProjector.OverdriveBuild && b.efficiency <= 0.01f) all.add(web.node(b));
        for(Node n : all){
            OverdriveProjector o = (OverdriveProjector)n.block;
            float x = n.x * 8 + o.offset, y = n.y * 8 + o.offset;
            int near = makers.count(b -> b.within(x, y, o.range + b.hitSize() / 2f));
            Trouble t = n.gone ? Trouble.lost(n) : parts(n.build).firstOpt();
            if(near > 0) r.hints.add("a working " + o.name + "@" + n.x + "," + n.y + " would make " + near + " of them " + Strings.autoFixed(o.speedBoost, 2) + " times as fast" + (t == null ? "" : ": " + t.chain()));
        }
    }

    /** The last piece its product passes on the way into the core, null when it doesn't go there. */
    private @Nullable Node last(Node n, UnlockableContent c){
        Spot s = web.walk(c, web.spot(c, n, -1), false, o -> o.n == web.hub).find(o -> o.n == web.hub);
        return s == null ? null : s.next.n;
    }

    /** What a machine uses of it: what it would if it had enough, or what it does. */
    private float uses(@Nullable Node n, UnlockableContent c, boolean now){
        if(n == null || !n.stands() || n == web.hub || Net.carries(n.block, c) || !(c instanceof Item i ? n.block.consumesItem(i) : n.block.consumesLiquid((Liquid)c))) return 0;
        Building b = n.build;
        float v = 0;
        for(Need e : eats(b)) if(e.any.contains(c) && (e.any.size == 1 || (c instanceof Item i ? b.items.has(i) : b.liquids.get((Liquid)c) > 0))) v += e.amount;
        //a machine that stands for another reason doesn't want any now
        return now ? v * works(b) : b.enabled && b.shouldConsume() ? v : 0;
    }

    /** All that comes down to one root: the costliest symptom stands for the rest. */
    static class Group{
        Trouble top;
        float best, costs, brings;
        boolean sure;
        final Seq<Building> all = new Seq<>();
        final Seq<BuildPlan> fix = new Seq<>();
        final Seq<Delivery> deliveries = new Seq<>();
    }

    private final ObjectMap<String, Group> groups = new OrderedMap<>();

    /** Books the reasons of one producer. */
    private void blame(Case r, Seq<Trouble> own, float full, @Nullable Building b){
        ObjectFloatMap<String> mine = new ObjectFloatMap<>();
        boolean joint = own.contains(t -> t.joint), all = !own.contains(t -> !t.repairable() || !t.sure);
        float mend = 0, more = 0;
        for(Trouble t : own){
            String key = t.key();
            //two goods that miss for the same reason are one loss
            float had = mine.get(key, 0f), cost = Math.max(0f, full * t.share - had);
            mine.put(key, had + cost);
            Group g = groups.get(key, Group::new);
            g.sure |= t.sure;
            g.costs += cost;
            if(g.top == null || cost > g.best){
                g.top = t;
                g.best = cost;
            }
            g.brings = Math.max(g.brings, t.brings == Float.MAX_VALUE ? t.brings : t.brings * full);
            if(b != null) g.all.addUnique(b);
            for(Building o : t.all) if(b == null) g.all.addUnique(o);
            for(BuildPlan p : t.fix) if(!g.fix.contains(q -> q.x == p.x && q.y == p.y)) g.fix.add(p);
            for(Delivery d : t.deliveries) if(t.sure) g.deliveries.addUnique(d);
            if(t.repairable() && t.sure) mend += cost;
            else more += cost;
        }
        r.repair += joint ? all ? Math.min(mend, full) : 0 : mend;
        r.upstream += joint ? all ? 0 : full : more;
    }

    /** Makes the list: takes back what a root can't be blamed for, drops trifles, sorts. */
    private void finish(Case r){
        for(Group g : groups.values()){
            Trouble t = g.top.copy();
            t.sure = g.sure;
            t.costs = g.costs;
            t.fix = t.root().fix = g.fix;
            t.deliveries.clear();
            t.deliveries.addAll(g.deliveries);
            if(g.all.any()) t.all = g.all;
            float over = g.costs - g.brings;
            if(over > g.costs * 0.25f){
                Trouble n = new Trouble(t.why, t.block, t.x, t.y, t.at).of(t.item != null ? t.item : t.liquid).says("even with that repaired there is too little");
                n.limited = true;
                n.all = t.all;
                n.costs = over;
                t.costs = g.brings;
                r.repair -= over;
                r.upstream += over;
                r.troubles.add(n);
            }
            r.troubles.add(t);
        }
        float least = Math.max(0.5f, Math.min(r.can * 0.02f, r.liquid != null ? 2f : 20f));
        //a slightly uneven supply is how works are built, no fault
        r.troubles.removeAll(t -> t.costs < (t.sure ? t.repairable() ? least : Math.max(least, r.can * 0.1f) : Math.max(least, r.can * (t.fix.any() ? 0.05f : 0.15f))));
        //who has the core full of it isn't short of it, whatever stands still because of that
        if(r.item != null && coreFull(r.item)){
            r.troubles.clear();
            r.lostOnTheWay = false;
        }
        r.troubles.sort(t -> -t.costs * (!t.sure ? 0.4f : t.repairable() ? 1.01f : 1f));
    }

    private Case power(){
        Case r = new Case();
        r.power = true;
        ObjectSet<PowerGraph> seen = new ObjectSet<>();
        for(Building b : web.team.data().buildings.copy()){
            if(b instanceof PowerGenerator.GeneratorBuild g){
                float full = power(web.node(b));
                r.can += full;
                r.makes += g.getPowerProduction() * 60f * g.timeScale();
                Seq<Trouble> own = parts(b);
                blame(r, own, full, b);
            }
            if(b.power == null || b.power.graph == null || !seen.add(b.power.graph)) continue;
            PowerGraph g = b.power.graph;
            float need = g.getPowerNeeded() * 60f, make = g.getPowerProduced() * 60f, stored = g.getBatteryStored();
            r.uses += need;
            r.arrives += Math.min(need, stored > need ? need : make);
            r.stock += (int)stored;
            r.cap += (int)g.getTotalBatteryCapacity();
            r.spare += Math.max(0, make - need);
            //a part of the net that hangs on nothing
            Building user = g.consumers.find(o -> o.block.consPower != null && !o.block.consPower.buffered);
            if(user == null || need < 1f || make > 0 || stored > need) continue;
            Seq<Trouble> own = dark(user);
            for(Trouble t : own) t.all = g.consumers.select(o -> o.block.consPower != null && !o.block.consPower.buffered);
            r.lostOnTheWay |= own.contains(Trouble::repairable);
            blame(r, own, need, user);
        }
        for(Node n : web.ghosts) if(n.block instanceof PowerGenerator){
            blame(r, Seq.with(Trouble.lost(n)), power(n), null);
        }
        finish(r);
        return r;
    }
}
