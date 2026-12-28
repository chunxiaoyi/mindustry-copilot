package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.content.Fx;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;
import static mindustry.content.UnitTypes.mega;

/** A pilot is in at most one role. Building owns a pilot until its current
 * segment is paid. Stock requests for payloads rank after all committed work. */
final class CrewDuties {
    private final Team team;
    private final SurveyTurns turns;
    private final Access access;
    private final Consumer<String> log;
    private final OreCrew miners;
    private final Map<Player,Trip> trips=new IdentityHashMap<>();
    private final Map<Player,Tile> mining=new IdentityHashMap<>();
    private final Map<Item,Integer> inbound=new HashMap<>();
    private final Map<Player,Long> rest=new IdentityHashMap<>();
    private final Map<Player,Long> lastWork=new IdentityHashMap<>();
    private final Set<Hangars.Line> claimed=new HashSet<>();
    private final List<Unit> idle=new ArrayList<>();
    private final Set<Unit> lending=new LinkedHashSet<>();

    private static final class Trip {
        final Hangars.Job job;
        final long started;
        long retry;
        long settle;
        int extracted;
        boolean picked,delivered;
        Trip(Hangars.Job job,long now) { this.job=job; started=now; }
    }

    CrewDuties(Team team,Access access,SurveyTurns turns,Consumer<String> log) {
        this.team=team;
        this.access=access;
        this.turns=turns;
        this.log=log;
        miners=new OreCrew(team,access,log);
        turns.hangars.enable();
    }

    private void clearMine(Player p) {
        var tile=mining.remove(p);
        if(tile!=null && !p.dead() && p.unit().controller()==p && p.unit().mineTile==tile)
            p.unit().mineTile=null;
    }
    boolean busy(Player p) { return trips.containsKey(p); }
    void roster(List<Player> next) {
        // The departing caller is still authorised between resize and disconnect.
        if(next.isEmpty()) miners.pause();
        else miners.commander(next.get(0));
    }
    void retire(Player p) {
        clearMine(p);
        trips.remove(p);
        rest.remove(p);
        lastWork.remove(p);
    }

    private static boolean near(Player p,Building b) {
        return Flight.approach(p.unit(),b,itemTransferRange*.77f) && p.within(b,itemTransferRange);
    }
    private static boolean emptyHands(Player p) { return p.unit().stack.amount==0; }

    // A remote mine delivers into the backpack after Fx.itemTransfer.lifetime.
    // Keep the pilot with this batch until the last in-flight piece can arrive.
    private boolean collecting(Player p,Tile tile,Trip trip,boolean allowNew,Map<Item,Integer> budget) {
        Unit u=p.unit();
        var core=u.closestCore();
        if(core==null || !allowNew || u.mineTile!=tile || !access.at(tile).allowed() ||
                !u.validMine(tile,true) || u.within(core,mineTransferRange)) return false;
        var item=u.getMineResult(tile);
        if(item==null || !emptyHands(p) && u.stack.item!=item) return false;
        int stock=core.items.get(item), carried=u.stack.amount;
        double period=Materials.miningTicks(u,item,1);
        if(!Double.isFinite(period) || period<=0) return false;
        int target=Math.min(u.type.itemCapacity,core.storageCapacity-stock);
        int shortage=budget.getOrDefault(item,0)-stock;
        if(shortage>0) target=Math.min(target,shortage);
        if(Math.max(carried,trip.extracted)>=target ||
                turns.clock()-trip.started>period*target+Fx.itemTransfer.lifetime) return false;
        return Flight.approach(u,tile,u.type.mineRange*.8f);
    }

    // Between frames, after all reservations have been updated. Calls are native,
    // including their range/acceptance checks. A player may change the floor in flight.
    private boolean service(Player p,Trip trip,Map<Item,Integer> budget) {
        var u=p.unit();
        long now=turns.clock();
        var job=trip.job;
        if(job!=null && !trip.picked && emptyHands(p)) {
            var line=job.line();
            if(now-trip.started>900 || !line.ready(access) || !access.at(line.home.tile).allowed() ||
                    line.home.items!=team.core().items) return false;
            var item=job.item();
            int free=line.home.items.get(item)-budget.getOrDefault(item,0);
            if(free<job.missing()) return false;
            int n=Math.min(Math.min(free,u.maxAccepted(item)),job.missing());
            if(n<=0) return false;
            if(!near(p,line.home) || now<trip.retry) return true;
            int before=line.home.items.get(item);
            trip.retry=now+Math.max(1,(long)Math.ceil(60*state.rules.itemDepositCooldown));
            try { Call.requestItem(p,line.home,item,n); }
            catch(mindustry.net.ValidateException denied) { return false; }
            if(emptyHands(p)) return true;
            trip.picked=true;
            log.accept("freight pickup="+item+" actual="+(before-line.home.items.get(item))+
                    " floor="+budget.getOrDefault(item,0)+" left="+line.home.items.get(item)+
                    " for="+line.design.unit().name+" pilot="+p.name);
            return true;
        }
        if(emptyHands(p)) return now<trip.settle;
        var item=u.stack.item;
        Building target=null;
        if(job!=null && job.item()==item && job.line().ready(access) && job.missing()>0 &&
                job.target().acceptStack(item,u.stack.amount,u)>0) target=job.target();
        if(target==null) {
            var core=u.closestCore();
            if(core==null || !access.at(core.tile).allowed()) {
                core=null;
                for(var c:team.cores()) if(access.at(c.tile).allowed() &&
                        (core==null || u.dst2(c)<u.dst2(core))) core=c;
            }
            if(core==null || core.items!=team.core().items) return true;
            target=core;
            // Return even while full. Be in range when construction frees space.
            // A non-incinerating core accepts a partial stack and leaves the rest.
            int space=core.storageCapacity-core.items.get(item);
            if(space<=0 || state.rules.coreIncinerates && space<u.stack.amount || now<trip.settle) {
                near(p,core);
                return true;
            }
        }
        if(!near(p,target) || now<trip.retry) return true;
        trip.retry=now+Math.max(1,(long)Math.ceil(60*state.rules.itemDepositCooldown));
        int before=target.items.get(item);
        try { Call.transferInventory(p,target); }
        catch(mindustry.net.ValidateException denied) { return true; }
        int delta=target.items.get(item)-before;
        trip.delivered=delta>0 && job!=null && target==job.target();
        if(delta>0) log.accept("freight deposit="+item+" actual="+delta+" to="+target.block.name+
                " target="+target.pos()+" pilot="+p.name);
        return !emptyHands(p);
    }

    void prepare(List<Takeover> crew,Map<Item,Integer> budget,boolean allowNew) {
        claimed.clear();
        for(var w:crew) {
            var p=w.pilot();
            var tile=mining.get(p);
            var trip=trips.get(p);
            if(tile!=null) {
                Unit u=p.unit();
                var core=u.closestCore();
                boolean pending=u.mineTile==tile && u.mineTimer==0 && core!=null && !u.within(core,mineTransferRange);
                if(trip==null && (!emptyHands(p) || pending)) {
                    trip=new Trip(null,turns.clock());
                    trips.put(p,trip);
                }
                if(trip!=null && trip.job==null) {
                    if(pending) {
                        // Native mining resets the timer once per extraction. A delayed
                        // pickup is part of the batch, but not yet an inventory credit.
                        trip.extracted++;
                        trip.settle=turns.clock()+1+(long)Math.ceil(Fx.itemTransfer.lifetime);
                    }
                    if(collecting(p,tile,trip,allowNew,budget)) continue;
                }
                clearMine(p);
            }
            if(trip==null) continue;
            if(!service(p,trip,budget)) {
                trips.remove(p);
                // A lone pilot may spend minutes at the next construction site.
                // Finish the recipe already started, without prepaying another.
                if(trip.delivered && allowNew && crew.size()==1 && w.idle()) {
                    var next=trip.job.remaining(access,budget);
                    if(next!=null) {
                        trips.put(p,new Trip(next,turns.clock()));
                        claimed.add(next.line());
                        continue;
                    }
                }
                if(trip.job!=null) rest.put(p,turns.clock()+1);
            } else if(trip.job!=null) claimed.add(trip.job.line());
        }
        if(!allowNew || turns.clock()%5!=0) return;
        for(var w:crew) {
            var p=w.pilot();
            if(!w.idle() || busy(p) || rest.getOrDefault(p,0L)>turns.clock()) continue;
            var job=turns.hangars.request(access,budget,claimed);
            if(job==null) break;
            trips.put(p,new Trip(job,turns.clock()));
            claimed.add(job.line());
        }
    }

    // Construction gets first refusal on every empty pilot, even mid-flight.
    void mine(List<Takeover> crew,Map<Item,Integer> budget) {
        idle.clear();
        if(crew.isEmpty()) return;
        miners.commander(crew.get(0).pilot());
        inbound.clear();
        for(var w:crew) {
            Player p=w.pilot();
            Unit u=p.unit();
            if(w.idle() && !busy(p)) idle.add(u);
            var tile=mining.get(p);
            var ore=tile==null?null:u.getMineResult(tile);
            if(ore!=null) inbound.merge(ore,u.type.itemCapacity,Integer::sum);
            else if(!emptyHands(p)) inbound.merge(u.stack.item,u.stack.amount,Integer::sum);
        }
        miners.tick(budget,idle);
        for(var u:idle) {
            var pick=miners.pick(u);
            if(pick==null || !(u.controller() instanceof Player p) ||
                    pick.core().items!=team.core().items || !pick.core().isValid() ||
                    pick.core().storageCapacity<=pick.core().items.get(pick.item()) ||
                    !access.at(pick.ore()).allowed() || !u.validMine(pick.ore(),false) ||
                    u.getMineResult(pick.ore())!=pick.item()) continue;
            if(Flight.approach(u,pick.ore(),u.type.mineRange*.8f)) {
                // Do not send several pilots after the same last few free slots.
                int space=pick.core().storageCapacity-pick.core().items.get(pick.item());
                int batch=u.within(pick.core(),mineTransferRange)?1:u.type.itemCapacity;
                if(space-inbound.getOrDefault(pick.item(),0)<batch) continue;
                inbound.merge(pick.item(),batch,Integer::sum);
                u.mineTile=pick.ore();
                mining.put(p,pick.ore());
            }
        }
    }

    // Never transfer a native BuildPlan during a debit. Keep the existing
    // Construction and its paid work, park the queue, then bind the new body.
    void mounts(List<Takeover> crew) {
        long now=turns.clock();
        if(now%15!=0 || crew.isEmpty()) return;
        for(var w:crew) {
            Player p=w.pilot();
            if(w.committed()) lastWork.put(p,now);
            if(OfflineCrew.mounted(p) && !busy(p) && w.idle() &&
                    (!state.rules.possessionAllowed || now-lastWork.getOrDefault(p,now)>600)) {
                if(OfflineCrew.returnToCore(p)) {
                    w.resume(p);
                    log.accept("mount return="+p.name+" body="+p.unit().id);
                }
            }
        }
        if(!state.rules.possessionAllowed || team.data().countType(mega)==0) return;
        var tasks=new ArrayList<Takeover>();
        for(var w:crew) if(w.mountWork()>0 && OfflineCrew.owns(w.pilot()) &&
                !OfflineCrew.mounted(w.pilot()) && emptyHands(w.pilot())) tasks.add(w);
        if(tasks.isEmpty()) return;
        tasks.sort(Comparator.comparingDouble(Takeover::mountWork).reversed());
        lending.clear();
        // A substitute has to be working this ore. A copper-only miner
        // cannot cover a titanium delivery, even with empty build queues.
        var coverage=new HashMap<Item,Integer>();
        for(Unit u:team.data().units) {
            Item item=miners.independentItem(u);
            if(item!=null) coverage.merge(item,1,Integer::sum);
            if(u.type==mega && u.healthf()>=.5f && miners.available(u)) lending.add(u);
        }
        for(var w:tasks) {
            if(lending.isEmpty()) break;
            Player p=w.pilot();
            var target=w.mountTarget();
            double remaining=w.mountWork();
            Unit best=null;
            double gain=0;
            for(var candidate:lending) {
                Item item=miners.independentItem(candidate);
                if(item!=null && coverage.getOrDefault(item,0)<=1) continue;
                var old=p.unit();
                double saving=remaining*(1d/old.type.buildSpeed-1d/candidate.type.buildSpeed)+
                        Math.max(0,old.dst(target)-old.type.buildRange)/old.speed()-
                        Math.max(0,candidate.dst(target)-candidate.type.buildRange)/candidate.speed();
                if(saving>gain) { gain=saving; best=candidate; }
            }
            if(best==null) continue;
            lending.remove(best);
            Item item=miners.independentItem(best);
            if(item!=null) coverage.merge(item,-1,Integer::sum);
            if(!miners.release(best) || !OfflineCrew.canMount(p,best) || !w.park()) continue;
            boolean ok=OfflineCrew.mount(p,best);
            if(!OfflineCrew.owns(p)) return;
            w.resume(p);
            if(ok) log.accept("mount pilot="+p.name+" mega="+best.id+" site="+target.pos()+
                    " remainingTicks="+Math.round(remaining)+" projectedSaved="+Math.round(gain));
        }
    }

    void stop() {
        miners.stop();
        for(var p:new ArrayList<>(mining.keySet())) clearMine(p);
        trips.clear();
        lastWork.clear();
    }
}
