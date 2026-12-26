package claudectl;

import arc.math.*;
import arc.math.geom.Geometry;
import arc.struct.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.Conduit;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.Pump;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** A diagnosis is not a building permit. Only put back recorded cuts, in empty
 * space, in the original direction. Leave re-routing and expansion to their owners. */
final class SupplyRecovery{
    private final ObjectMap<Item,String> reasons = new ObjectMap<>();
    private final Seq<Job> ready = new Seq<>(), sent = new Seq<>();
    private final ObjectSet<Item> restored = new ObjectSet<>();
    private final IntMap<Double> offered = new IntMap<>();
    private CoreBuild home;
    private double next;

    private static final class Job{
        final Seq<BuildPlan> pieces = new Seq<>();
        final Seq<Receipt> checks = new Seq<>();
        final Seq<Item> affected = new Seq<>();
        double until, expires;
        boolean power;

        boolean overlaps(Seq<BuildPlan> plans){
            return pieces.contains(p -> plans.contains(q -> p.x == q.x && p.y == q.y));
        }

        void include(Doctor.Trouble trouble, Item item){
            if(item != null) affected.addUnique(item);
            for(BuildPlan p : trouble.fix)
                if(!pieces.contains(q -> q.x == p.x && q.y == p.y)) pieces.add(p);
            for(var d : trouble.deliveries){
                if(!checks.contains(r -> r.route.equals(d))) checks.add(new Receipt(d));
                power |= d.sink().block instanceof PowerGenerator;
            }
        }
    }

    /** Actual goods observed at the new segment, then a positive delta at the
     * original consumer on a live path. No credit for an installed belt alone. */
    private static final class Receipt{
        final Doctor.Delivery route;
        Building segment, feeder;
        float last, carried;
        boolean done;

        Receipt(Doctor.Delivery route){
            this.route = route;
        }

        void sample(){
            if(done) return;
            Building sink = route.sink(), b = world.build(route.breach()), tail = world.build(route.feeder());
            if(!sink.isValid() || b == null || b.team != sink.team || !b.enabled ||
                tail == null || tail.team != sink.team || !tail.enabled){
                segment = feeder = null;
                return;
            }
            UnlockableContent c = route.cargo();
            float now = amount(sink,c), load = amount(tail,c);
            if(segment != b){
                feeder = null;
                if(amount(b,c) > 0) segment = b;
            }else if(tail == feeder && now > last && (load < carried || c instanceof Liquid && carried > 0)){
                Doctor.Net network = Doctor.net(sink.team);
                var start = network.spot(c,network.node(b),-1);
                done = network.walk(c,start,false,s -> s.n.build == sink || Doctor.Net.dead(s.n))
                    .contains(s -> s.whole && s.n.build == sink && s.next != null && s.next.n.build == tail);
            }
            if(segment != null) feeder = tail;
            last = now;
            carried = load;
        }

        static float amount(Building b, UnlockableContent c){
            return c instanceof Item i ? b.items == null ? 0 : b.items.get(i)
                : b.liquids == null ? 0 : b.liquids.get((Liquid)c);
        }
    }

    void reset(){
        ready.clear();
        sent.clear();
        reasons.clear();
        restored.clear();
        offered.clear();
        next = 0;
        home = null;
    }

    String reason(Item item){
        return reasons.get(item);
    }

    boolean recovered(Item item){
        return restored.contains(item);
    }

    boolean waiting(Item item){
        return ready.contains(j -> j.until > state.tick && j.affected.contains(item))
            || sent.contains(j -> j.until > state.tick && j.affected.contains(item));
    }

    private static String cause(Doctor.Trouble t){
        var root = t.root();
        return switch(root.why){
            case BROKEN -> "damaged";
            case CLOGGED -> root.mixed ? "mixed" : "blocked";
            case FULL -> "blocked";
            case NO_POWER -> "power";
            case NO_INPUT, NO_LIQUID, NO_ORE -> root.limited ? "capacity" : "material";
            case OFF -> "disabled";
            case UNFINISHED -> "unfinished";
        };
    }

    void survey(CoreBuild core, Item... wanted){
        if(home != core){
            reset();
            home = core;
        }
        if(core == null || core.team != player.team()) return;
        observe(core);
        if(state.tick < next) return;
        next = state.tick + 300;
        reasons.clear();
        ready.clear();
        for(var e = offered.iterator(); e.hasNext(); ) if(e.next().value <= state.tick) e.remove();
        Seq<Job> proposed = new Seq<>();
        if(core.team.data().plans.size > 0) consider(Doctor.lookPower(),proposed);
        ObjectSet<Item> scanned = new ObjectSet<>();
        for(Item item : wanted){
            if(item == null || !scanned.add(item) || core.items.get(item) >= core.storageCapacity * 0.95f) continue;
            Slice.breathe();
            consider(Doctor.look(item),proposed);
        }
        proposed.sort(j -> -(j.power ? 1000 : 0) - j.affected.size);
        proposed.removeAll(j -> j.pieces.contains(p -> offered.containsKey(p.tile().pos())) || !safe(core,j));
        ready.addAll(proposed);
        // If emergencies repeatedly pre-empt dispatch, do not keep stalling
        // expansion indefinitely just because another survey sees this cut.
        for(Job j : ready) for(BuildPlan p : j.pieces) offered.put(p.tile().pos(),state.tick + 1800);
    }

    private void consider(Doctor.Case report, Seq<Job> proposed){
        Item item = report.item;
        int first = -1;
        for(var t : report.troubles){
            if(!t.sure) continue;
            // A running mine may be small AND its belt may be broken. The
            // projected shortage after repair must not hide today's outage.
            int urgency = switch(t.root().why){
                case BROKEN, CLOGGED -> 3;
                case NO_POWER, FULL, OFF, UNFINISHED -> 2;
                default -> 1;
            };
            if(item != null && urgency > first){
                reasons.put(item,cause(t));
                if(t.root().why == Doctor.Trouble.Why.BROKEN) restored.remove(item);
                first = urgency;
            }
            if(t.root().why != Doctor.Trouble.Why.BROKEN || t.deliveries.isEmpty()
                || t.fix.isEmpty() || sent.contains(j -> j.overlaps(t.fix))) continue;
            Job existing = proposed.find(j -> j.overlaps(t.fix));
            if(existing == null){
                existing = new Job();
                existing.until = next;
                proposed.add(existing);
            }
            existing.include(t,item);
            for(int i = proposed.size - 1; i >= 0; i--){
                var other = proposed.get(i);
                if(other == existing || !existing.overlaps(other.pieces)) continue;
                for(BuildPlan p : other.pieces) if(!existing.pieces.contains(q -> q.x == p.x && q.y == p.y)) existing.pieces.add(p);
                for(Receipt r : other.checks) if(!existing.checks.contains(q -> q.route.equals(r.route))) existing.checks.add(r);
                for(Item it : other.affected) existing.affected.addUnique(it);
                existing.power |= other.power;
                proposed.remove(i);
            }
        }
    }

    /** The caller owns dispatch. Expire the hold quickly even if an urgent job
     * pre-empts us. A second survey cannot re-issue the same repair meanwhile. */
    Seq<BuildPlan> repair(CoreBuild core){
        while(core != null && core == home && ready.any()){
            Job j = ready.remove(0);
            if(state.tick >= j.until || !safe(core,j)) continue;
            for(Item item : j.affected) restored.remove(item);
            j.until = state.tick + 360;
            j.expires = state.tick + 1800;
            sent.add(j);
            return j.pieces.copy();
        }
        return new Seq<>();
    }

    void observe(CoreBuild core){
        if(core == null || core != home || sent.isEmpty()) return;
        for(int i = sent.size - 1; i >= 0; i--){
            Job j = sent.get(i);
            if(state.tick >= j.expires){
                Auto.log("supply","repair unconfirmed",j.affected+" checked="+j.checks.count(r->r.done)+"/"+j.checks.size);
                sent.remove(i);
                continue;
            }
            if(!j.pieces.contains(p -> !built(core,p))){
                for(Receipt r : j.checks) r.sample();
                if(!j.checks.contains(r -> !r.done)){
                    Auto.log("supply","repair delivered",j.affected+" endpoints="+j.checks.size);
                    sent.remove(i);
                    for(Item item : j.affected){
                        if(!sent.contains(o -> o.affected.contains(item)) && !ready.contains(o -> o.affected.contains(item))){
                            restored.add(item);
                            reasons.remove(item);
                        }
                    }
                }
            }
        }
    }

    private static boolean built(CoreBuild core, BuildPlan p){
        Building b = world.build(p.x,p.y);
        return b != null && b.team == core.team && b.block == p.block && b.rotation == p.rotation && b.enabled;
    }

    private static boolean busy(BuildPlan p, BuildPlan q){
        return p.x == q.x && p.y == q.y || !q.breaking && q.block != null
            && Plan.overlap(p.block,p.x,p.y,q.block,q.x,q.y);
    }

    /** The item-flow simulator cannot rule out mixing fluids. Limit automatic
     * pipe repairs to a single cut in an isolated pump-to-consumer run. */
    private static boolean isolated(CoreBuild core, Job j, BuildPlan p){
        if(j.pieces.size != 1 || j.checks.size != 1) return false;
        var d = j.checks.first().route;
        if(!(d.cargo() instanceof Liquid l) || !d.sink().block.consumesLiquid(l)) return false;
        var net = Doctor.net(core.team);
        int dx = Geometry.d4x(p.rotation), dy = Geometry.d4y(p.rotation);
        for(int sign = -1; sign <= 1; sign += 2){
            for(int i = 0; ; i += sign){
                if(Math.abs(i) > 64) return false;
                int x = p.x + i * dx, y = p.y + i * dy;
                if(i != 0){
                    var n = net.at(x,y);
                    if(n == null || !n.stands() || !n.build.enabled || n.build.liquids == null) return false;
                    if(n.build.liquids.currentAmount() > 0 && n.build.liquids.current() != l) return false;
                    if(sign < 0 && n.block instanceof Pump && Doctor.makes(n,l)) break;
                    if(sign > 0 && n.build == d.sink()) break;
                    if(!(n.block instanceof Conduit) || n.rot != p.rotation) return false;
                }
                if(wet(net,x-dy,y+dx) || wet(net,x+dy,y-dx)) return false;
            }
        }
        return true;
    }

    private static boolean wet(Doctor.Net net, int x, int y){
        var n = net.at(x,y);
        return n != null && n.block.hasLiquids;
    }

    private static boolean safe(CoreBuild core, Job j){
        if(!Auto.board.managed || !core.isValid() || core.team != player.team() || j.pieces.size > 16) return false;
        for(var s : Plan.cost(j.pieces).toSeq()) if(core.items.get(s.item) < s.amount) return false;
        for(BuildPlan p : j.pieces){
            if(p.breaking || p.config != null) return false;
            if(p.block instanceof Conduit){
                if(!isolated(core,j,p)) return false;
            }else if(!(p.block instanceof Conveyor || p.block instanceof Duct)) return false;
            Tile tile = world.tile(p.x,p.y);
            if(tile == null || tile.block() != Blocks.air || Depot.holds(p.x,p.y) || CoreSide.holds(p.x,p.y)
                || Auto.board.reserved(p.block,p.x,p.y) || Plan.whyNot(p.block,p.x,p.y,p.rotation,null,"recovery") != null) return false;
            boolean recorded = false;
            for(var g : core.team.data().plans) if(!g.removed && g.x == p.x && g.y == p.y
                && g.block == p.block && g.rotation == p.rotation && g.config == null) recorded = true;
            if(!recorded) return false;
            if(Pilot.waiting.contains(q -> busy(p,q)) || Pilot.held.contains(q -> busy(p,q))
                || Auto.board.all(Board.Kind.BUILD).contains(n -> n.plans.contains(q -> busy(p,q)))
                || Auto.board.all(Board.Kind.HOLD).contains(n -> Mathf.dst(n.x,n.y,p.x,p.y) <= n.amount)) return false;
            for(Unit u : core.team.data().units) for(BuildPlan q : u.plans) if(busy(p,q)) return false;
        }
        if(j.pieces.first().block instanceof Conduit) return true;
        // A line may have become contaminated *upstream* during the outage.
        // The ordinary check only catches NEW meetings at the proposed join.
        Flow after = new Flow(j.pieces,null);
        for(BuildPlan p : j.pieces){
            var n = after.at(p.x,p.y);
            if(n == null || Long.bitCount(n.items) != 1 ||
                !j.checks.contains(r -> r.route.cargo() instanceof Item item && n.items == Flow.bit(item))) return false;
        }
        return Gives.meets(j.pieces,true) == null && Flow.jam(j.pieces,new Seq<>()) == null;
    }
}
