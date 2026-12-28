package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.ai.ItemUnitStance;
import mindustry.ai.UnitCommand;
import mindustry.ai.UnitStance;
import mindustry.ai.types.CommandAI;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.net.ValidateException;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;
import static mindustry.ai.UnitCommand.*;

/** One allocation for the entrusted pool. Pilots receive advice only. Independent
 * units keep their vanilla controller and accept normal server commands. */
final class OreCrew {
    record Pick(Item item, Tile ore, CoreBuild core) {}
    private static final int AHEAD=3*3600, STAY=3600, SAMPLE=600, REVIEW=60;
    private final Team team;
    private final Access access;
    private final Consumer<String> log;
    private Player actor;
    private long now;
    private int population=-1;
    private boolean stopped;
    private final Map<Unit,Job> jobs=new IdentityHashMap<>();
    private final Map<Unit,Miss> misses=new IdentityHashMap<>();
    private record Miss(int id,Item item,long until) {}

    private static final class Job {
        final int id;
        final CommandAI ai;
        final Player pilot;
        final UnitCommand prior;
        Pick pick;
        final long since;
        String stamp;
        boolean resetting;
        double nearest=Double.POSITIVE_INFINITY;
        long progress,review,advised;
        Job(Unit u,Pick pick,long now,Job old) {
            this.id=u.id;
            this.ai=u.controller() instanceof CommandAI cmd ? cmd:null;
            this.pilot=u.controller() instanceof Player p ? p:null;
            this.prior=old!=null ? old.prior : ai==null ? null : ai.currentCommand();
            this.pick=pick;
            this.since=progress=advised=now;
            if (old!=null) review=now+REVIEW;
        }
    }

    OreCrew(Team team,Access access,Consumer<String> log) {
        this.team=team;
        this.access=access;
        this.log=log;
    }

    void commander(Player actor) { this.actor=actor; }

    private boolean entrusted() {
        return actor!=null && actor.team()==team && (OfflineCrew.owns(actor) || OfflineCrew.mayCommand(actor));
    }

    private boolean independent(Unit u) {
        return !net.client() && u!=null && u.team==team && u.isValid() && !u.spawnedByCore &&
                u.isAI() && u.playerControllable() && u.flag==0 && Groups.unit.getByID(u.id)==u &&
                u.controller() instanceof CommandAI ai && ai.getClass()==CommandAI.class &&
                ai.unit()==u && ai.commandQueue.isEmpty() &&
                ai.targetPos==null && ai.targetBuild==null && ai.attackTarget==null && ai.group==null &&
                u.plans.isEmpty() && !u.activelyBuilding() && !(u instanceof Payloadc p && p.hasPayload()) &&
                !Groups.player.contains(p->p.unit()==u);
    }

    private static boolean needed(UnitCommand c,Team team) {
        return c==repairCommand && !indexer.getDamaged(team).isEmpty() ||
                c==rebuildCommand && !team.data().plans.isEmpty();
    }

    // Any personal order, including a stance without a destination, overrides us.
    // The command handler writes a new lastCommanded object for each accepted order.
    private boolean owns(Unit u,Job j) {
        if (j==null || j.ai==null || u.id!=j.id || u.controller()!=j.ai || !independent(u) ||
                u.lastCommanded!=j.stamp) return false;
        if (j.resetting) return j.ai.currentCommand()==moveCommand && j.ai.stances.isEmpty();
        if (j.ai.currentCommand()!=mineCommand) return false;
        var stance=ItemUnitStance.getByItem(j.pick.item);
        return stance!=null && j.ai.hasStance(stance) && j.ai.stances.nextSetBit(0)==stance.id &&
                j.ai.stances.nextSetBit(stance.id+1)<0;
    }

    boolean held(Unit u) { return owns(u,jobs.get(u)); }
    Item independentItem(Unit u) { return held(u) ? jobs.get(u).pick.item() : null; }

    boolean available(Unit u) {
        if (stopped || !independent(u) || u.stack.amount!=0 || u.tileOn()==null || team.core()==null ||
                u.core()==null || u.core().items!=team.core().items ||
                !access.at(u.tileOn()).allowed()) return false;
        var job=jobs.get(u);
        if (job!=null) return owns(u,job) && !needed(job.prior,team);
        var ai=(CommandAI)u.controller();
        var c=ai.currentCommand();
        return u.mineTile==null && u.lastCommanded==null && ai.command==u.type.defaultCommand &&
                (c==mineCommand || c==repairCommand || c==rebuildCommand || c==moveCommand) &&
                !needed(c,team) && (ai.stances.isEmpty() || c==mineCommand && ai.hasStance(UnitStance.mineAuto)
                && ai.stances.nextSetBit(0)==UnitStance.mineAuto.id && ai.stances.nextSetBit(UnitStance.mineAuto.id+1)<0);
    }

    boolean release(Unit u) {
        var j=jobs.remove(u);
        if (j==null) return available(u);
        if (!owns(u,j) || !entrusted()) return false;
        return restore(u,j);
    }

    private boolean restore(Unit u,Job j) {
        try {
            int[] ids={u.id};
            Call.setUnitCommand(actor,ids,j.prior);
            if (j.prior==mineCommand) Call.setUnitStance(actor,ids,UnitStance.mineAuto,true);
            if (u.controller()!=j.ai || j.ai.currentCommand()!=j.prior ||
                    !actor.coloredName().equals(u.lastCommanded)) return false;
            // Only an unmarked unit was eligible. Remove our synchronous
            // release receipt so another entrusted task can borrow it.
            u.lastCommanded=null;
            return true;
        } catch (ValidateException denied) {
            log.accept("ore crew release denied unit="+u.id);
            return false;
        }
    }

    private boolean order(Unit u,Job job) {
        if (!entrusted() || !available(u)) return false;
        var stance=ItemUnitStance.getByItem(job.pick.item);
        if (stance==null || !u.type.allowCommand(u,mineCommand)) return false;
        try {
            int[] ids={u.id};
            // A stance change alone leaves MinerAI.ore cached for up to 60 ticks.
            // One update without a mining controller prevents another old load.
            boolean reset=job.ai.currentCommand()==mineCommand;
            if (reset && !u.type.allowCommand(u,moveCommand)) return false;
            var command=reset ? moveCommand:mineCommand;
            Call.setUnitCommand(actor,ids,command);
            if (job.ai.currentCommand()!=command || !actor.coloredName().equals(u.lastCommanded)) return false;
            job.resetting=reset;
            if (!reset) Call.setUnitStance(actor,ids,stance,true);
            job.stamp=u.lastCommanded;
            if (owns(u,job)) return true;
        } catch (ValidateException denied) {
            log.accept("ore crew command denied unit="+u.id);
        }
        if (independent(u) && u.controller()==job.ai && actor.coloredName().equals(u.lastCommanded))
            restore(u,job);
        return false;
    }

    Pick pick(Unit pilot) {
        var j=jobs.get(pilot);
        return j!=null && j.advised==now && j.pilot!=null && pilot.id==j.id && pilot.controller()==j.pilot ? j.pick:null;
    }

    void pause() {
        for (Unit u:new ArrayList<>(jobs.keySet())) release(u);
        misses.clear();
        balances.clear();
        now=0;
        population=-1;
        actor=null;
    }

    void stop() {
        pause();
        stopped=true;
    }

    // Observed stock change already includes both construction and crew cargo.
    // A paid commitment reduces the unpaid bill as well. Count that drop once.
    private static final class Balance {
        int stock,protectedStock;
        boolean full;
        double net,assigned,expected;
        void update(int have,int due,int capacity,long tick) {
            expected+=assigned;
            if (tick==1 || tick%SAMPLE==1) {
                if (tick>1) {
                    int paid=Math.min(Math.max(stock-have,0), Math.max(protectedStock-due,0));
                    double rate=(have-stock+paid)/(double)SAMPLE;
                    net+=.25*(rate-Math.min(expected/SAMPLE,Math.max(0,rate))-net);
                }
                expected=0;
                stock=have;
                protectedStock=due;
            }
            if (have>=capacity) full=true;
            else if (have<capacity*.92 || have<due) full=false;
            assigned=0;
        }
    }
    private final Map<Item,Balance> balances=new HashMap<>();

    // The native mine command uses the closest ore to the current core.
    // Use the actual wall lookup for wall-only core pilots on Erekir.
    private Tile nearest(Unit u,CoreBuild c,Item i) {
        Tile ore=u.type.mineFloor && indexer.hasOre(i) ? indexer.findClosestOre(c.x,c.y,i) : null;
        if (ore==null && u.type.mineWalls && indexer.hasWallOre(i)) ore=indexer.findClosestWallOre(c.x,c.y,i);
        return ore;
    }

    private boolean legal(Unit u,Pick p) {
        return p.core.isValid() && p.core.team==team && p.core.items==team.core().items &&
                access.at(p.core.tile).allowed() && access.at(p.ore).allowed() && p.core.acceptStack(p.item,1,u)>0 &&
                u.validMine(p.ore,false) && u.getMineResult(p.ore)==p.item;
    }

    private static double speed(Unit u) {
        var t=u.type;
        return Math.max(.01,t.flying ? t.speed : t.speed*t.boostMultiplier);
    }

    private static boolean direct(Unit u,Pick p) {
        return p.core.dst(p.ore)-u.type.mineRange*.5<=mineTransferRange;
    }

    private double rate(Unit u,Pick p) {
        int load=u.type.itemCapacity;
        double ticks=Materials.miningTicks(u,p.item,load);
        if (!direct(u,p))
            ticks+=60+Math.max(0,2*p.core.dst(p.ore)-1.5*u.type.mineRange-2*u.type.range)/speed(u);
        return load/ticks;
    }

    private double value(Unit u,Pick p,Map<Item,Integer> due) {
        var b=balances.get(p.item);
        if (b.full || !legal(u,p)) return 0;
        var miss=misses.get(u);
        if (miss!=null && miss.item==p.item && miss.until>now) return 0;
        int have=p.core.items.get(p.item), bill=due.getOrDefault(p.item,0);
        double capacity=p.core.storageCapacity, k=capacity*.05;
        double travel=u.dst(p.ore)/speed(u), output=rate(u,p);
        double free=have-bill+AHEAD*(b.net+b.assigned);
        // A deficit still open at the next direct review or first delivery
        // deserves priority even if three minutes of projected ore would cover it.
        if (have<bill) {
            double window=travel+(direct(u,p) ? REVIEW:u.type.itemCapacity/output);
            double next=have-bill+Math.min(window,AHEAD)*(b.net+b.assigned);
            if (next<0) free=next;
        }
        double extra=output*Math.max(0,AHEAD-travel);
        double room=Math.min(1,4*(1-have/capacity));
        double stock=Math.max(0,free);
        return room*(free<0 ? 3:1)*k*extra/((stock+k)*(stock+extra+k));
    }

    private Pick choose(Unit u,Job old,Map<Item,Integer> due,boolean pilot) {
        Pick best=old==null ? null:old.pick;
        double high=best==null ? 0 : value(u,best,due)*1.25;
        if (high==0) best=null;
        var home=u.closestCore();
        if (home==null) return null;
        for (Item item:indexer.getAllPresentOres()) {
            if (!u.canMine(item) || !u.type.mineItems.contains(item) && !(u.type.mineWalls && indexer.hasWallOre(item))) continue;
            for (var core:team.cores()) {
                if (!pilot && core!=home || core.items!=home.items || core.items.get(item)>=core.storageCapacity) continue;
                Tile ore=nearest(u,core,item);
                if (ore==null) continue;
                var p=new Pick(item,ore,core);
                double score=value(u,p,due);
                if (score>high) {high=score; best=p;}
            }
        }
        return best;
    }

    private boolean stalled(Unit u,Job j) {
        if (u.mineTile==j.pick.ore || u.stack.amount>0) {
            j.nearest=Double.POSITIVE_INFINITY;
            j.progress=now;
        } else if (u.dst(j.pick.ore)+tilesize<j.nearest) {
            j.nearest=u.dst(j.pick.ore);
            j.progress=now;
        } else if (now-j.progress>600) {
            misses.put(u,new Miss(u.id,j.pick.item,now+STAY));
            return true;
        }
        return false;
    }

    void tick(Map<Item,Integer> protectedStock,Collection<Unit> idlePilots) {
        if (stopped || net.client()) return;
        if (team.core()==null) {stop();return;}
        now++;
        var home=team.core();
        for (var item:content.items()) balances.computeIfAbsent(item,k->new Balance()).update(
                home.items.get(item),protectedStock.getOrDefault(item,0),home.storageCapacity,now);
        misses.entrySet().removeIf(e->e.getValue().until<=now || e.getKey().id!=e.getValue().id || !e.getKey().isValid());
        var crew=new ArrayList<Unit>();
        for (Unit u:idlePilots) if (u.team==team && u.controller() instanceof Player p && p.unit()==u &&
                u.isValid() && u.canMine() && u.stack.amount==0 && u.type.itemCapacity>0)
            crew.add(u);
        boolean command=entrusted();
        // Scan before returns. A released unit needs an engine update on its
        // original command before it can safely receive a different mine order.
        // A newly unloaded builder can start assisting before the next poll.
        // The live group includes releases not yet in the team statistics.
        boolean changed=population!=Groups.unit.size();
        population=Groups.unit.size();
        if (command && (changed || now%30==1)) for (Unit u:Groups.unit)
            if (u.team==team && !jobs.containsKey(u) && u.canMine() && u.type.itemCapacity>0 &&
                    u.type.commands.contains(mineCommand) && available(u)) crew.add(u);
        for (var u:new ArrayList<>(jobs.keySet())) {
            Job j=jobs.get(u);
            if (j.ai==null) {
                // A pilot can be busy for a few frames picking up supplies.
                // Remember the preference, but neither advise nor count it while absent.
                if (j.id!=u.id || u.controller()!=j.pilot || !u.isValid() || now-j.advised>REVIEW) jobs.remove(u);
                else if (crew.contains(u)) j.advised=now;
            } else if (!owns(u,j)) jobs.remove(u);
            else {
                // MinerAI follows the closest core. A change of home between
                // adjacent cores need not cancel a valid command or unload it.
                var c=u.closestCore();
                Tile ore=c==null ? null:nearest(u,c,j.pick.item);
                if (ore!=null && (c!=j.pick.core || ore!=j.pick.ore)) j.pick=new Pick(j.pick.item,ore,c);
                if (!command || needed(j.prior,team) || !u.canMine() || ore==null || !legal(u,j.pick) ||
                        u.mineTile!=null && (!access.at(u.mineTile).allowed() || u.getMineResult(u.mineTile)!=j.pick.item) ||
                        u.tileOn()==null || !access.at(u.tileOn()).allowed() || stalled(u,j)) release(u);
                else if (j.resetting && !order(u,j)) release(u);
                else crew.add(u);
            }
        }

        // Fewer ore choices first. A faster miner sees the already assigned
        // future receipts of every other miner, including idle players.
        crew.sort(Comparator.comparingInt((Unit u)->u.type.mineTier).thenComparingInt(u->u.id));
        boolean shortage=protectedStock.entrySet().stream().anyMatch(e->home.items.get(e.getKey())<e.getValue());
        for (Unit u:crew) {
            var old=jobs.get(u);
            if (old!=null) balances.get(old.pick.item).assigned+=rate(u,old.pick);
        }
        for (Unit u:crew) {
            var old=jobs.get(u);
            boolean pilot=u.controller() instanceof Player;
            if (old!=null) {
                var p=old.pick;
                boolean valid=(!pilot || legal(u,p)) && !balances.get(p.item).full;
                // An actual new shortfall can justify an earlier review.
                // A loaded unit still finishes its delivery before switching.
                if (valid && (u.stack.amount>0 || now<old.review || !shortage && now-old.since<(pilot ? SAMPLE:STAY))) continue;
                old.review=now+REVIEW;
                balances.get(p.item).assigned-=rate(u,p);
                if (!valid) {
                    release(u);
                    if (!pilot) continue;
                    old=null;
                }
            }
            if (u.stack.amount>0) continue;
            Pick selected=choose(u,old,protectedStock,pilot);
            if (selected==null) {if (old!=null) release(u); continue;}
            if (old==null || !selected.equals(old.pick)) {
                var next=new Job(u,selected,now,old);
                if (!pilot && !order(u,next)) continue;
                jobs.put(u,next);
                log.accept("ore crew unit="+u.id+" type="+u.type.name+" item="+selected.item.name+
                        " pilot="+pilot+" ore="+selected.ore.x+","+selected.ore.y);
            }
            balances.get(selected.item).assigned+=rate(u,selected);
        }
    }
}
