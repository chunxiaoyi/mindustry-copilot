package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.Time;
import mindustry.gen.*;
import mindustry.entities.units.BuildPlan;
import mindustry.type.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.distribution.Conveyor.ConveyorBuild;
import mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.production.GenericCrafter.GenericCrafterBuild;
import mindustry.world.blocks.storage.Unloader;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.storage.StorageBlock.*;
import static mindustry.Vars.*;

/** Per-project evidence, not the aggregate line proof in Econ. An unknown
 * share of a common trunk never counts as this project's own output. */
final class DeliveryAudit{
    record End(Building target,int port,int direction,boolean joined,BridgeIntake.Lane bridge){
        End(Building target,int port,int direction,boolean joined){this(target,port,direction,joined,null);}
    }

    /** Pin the actual receiving object at order time. Core and warehouses
     * have the same inventory, but are not interchangeable routing targets. */
    static End select(EconStep s,CoreBuild core){
        if(s instanceof EconStep.Attach){
            // An attached print can push through a stateless gate. Its
            // unloaders extract inputs and are not evidence of a delivery.
            End only=null;
            for(var p:s.plans) if(p.block instanceof Sorter || p.block instanceof OverflowGate){
                for(int d=0;d<4;d++){
                    Building target=CoreHub.receiver(core,p.x,p.y,d);
                    if(target==null) continue;
                    if(only!=null) return null;
                    only=new End(target,Point2.pack(p.x,p.y),d,false);
                }
            }
            if(only!=null) return only;
        }
        if(s instanceof EconStep.Make m && m.terminal!=null){
            var lane=m.terminal;
            return new End(lane.sink(),Point2.pack(lane.x(),lane.y()),-1,true,lane);
        }
        var line=s instanceof EconStep.Make m?m.joinedLine():s instanceof EconStep.Mine m?m.line:null;
        if(line!=null){
            if(line.into.size==1){
                var n=line.into.first();
                return new End(CoreHub.receiver(core,n.x,n.y,n.rot),Point2.pack(n.x,n.y),n.rot,true);
            }
            if(line.into.isEmpty() && line.eaters.size==1) return new End(line.eaters.first().b,-1,-1,true);
            return null;
        }
        return direct(s.plans,s.mouths,core);
    }

    static End direct(Seq<BuildPlan> plans,Seq<Point2> mouths,CoreBuild core){
        End end=null;
        for(var p:plans){
            if(p.breaking || !(p.block instanceof Conveyor) ||
                mouths!=null && mouths.any() && !mouths.contains(q->q.x==p.x && q.y==p.y)) continue;
            var target=CoreHub.receiver(core,p.x,p.y,p.rotation);
            if(target==null) continue;
            if(end!=null) return null;
            end=new End(target,Point2.pack(p.x,p.y),p.rotation,false);
        }
        return end;
    }

    final Item item;
    final long ticket;
    final End end;
    final SupplyPlan.Stock stock;
    final float expected;
    final double ordered,until,start,window;
    private final ObjectSet<Building> sources=new ObjectSet<>();
    private final CoreBuild home;
    private final IntSet project=new IntSet();
    private final Seq<Building> path=new Seq<>();
    private final IntSeq inputs=new IntSeq();
    private double inspect,observed,periodStart=-1,quiet;
    private int stats,count,previous,events,delivered,windows;
    private float front=-1;
    private ConveyorBuild terminal;
    private Building gate;
    private final ObjectFloatMap<Building> progress=new ObjectFloatMap<>();
    private int uncredited, quantity;
    private boolean exclusive,uncertain,connected;
    String status="built";
    double first=-1;
    float rate;
    int longest;
    boolean sustained;

    static double window(float rate){
        return Math.max(600,Math.ceil(7200/Math.max(1,rate)));
    }

    DeliveryAudit(EconStep s,CoreBuild core,End end,SupplyPlan.Project p,double since,long ticket,SupplyPlan.Stock stock){
        this.end=end;
        this.stock=stock;
        this.ticket=ticket;
        item=s.item;
        home=core;
        var promise=Auto.board.works.ledger.byId(ticket);
        expected=promise!=null && promise.promised>0?promise.promised:p.gain();
        ordered=since;
        observed=state.tick;
        start=observed+60*(p.transit()+p.startup());
        window=window(expected);
        until=Math.max(start+window*3,observed+60*Math.max(120,p.first()*2));
        var net=Doctor.net(core.team);
        for(var tile:s.plans){
            var b=world.build(tile.x,tile.y);
            if(tile.breaking || b==null || b.team!=core.team || b.block!=tile.block) continue;
            project.add(b.pos());
            var node=net.node(b);
            if(node!=null && Doctor.makes(node,item)) sources.add(b);
        }
        count=core.items.get(item);
        stats=state.stats.coreItemCount.get(item,0);
        if(end!=null && end.target!=null){
            if(end.port==-1) SupplyMeter.query(end.target,item);
            else if(world.build(end.port) instanceof ConveyorBuild b) baseline(b);
            else if(s instanceof EconStep.Attach){
                gate=world.build(end.port);
                for(var source:sources) if(source instanceof GenericCrafterBuild maker) progress.put(source,maker.progress);
            }
        }
    }

    private void baseline(ConveyorBuild belt){
        terminal=belt;
        previous=belt.items.get(item);
        front=belt.len>0 && belt.ids[belt.len-1]==item?belt.ys[belt.len-1]:-1;
    }

    /** Reverse only the selected leg, not all the other intakes of this
     * core. Doctor also knows destroyed plans, which are not evidence here. */
    private void owners(Building root){
        inspect=state.tick+180;
        path.clear();
        inputs.clear();
        var net=Doctor.net(home.team);
        var node=net.node(root);
        exclusive=uncertain=connected=false;
        if(node==null || !node.stands()) return;
        var seen=new ObjectSet<Doctor.Spot>();
        var queue=Seq.with(net.spot(item,node,-1));
        seen.add(queue.first());
        for(int k=0;k<queue.size;k++){
            if(k>=512){ uncertain=true; return; }
            var part=queue.get(k).n.build;
            path.add(part);
            inputs.add(stamp(part));
            for(var p:net.from(queue.get(k),item)){
                if(!seen.add(p) || Doctor.Net.dead(p.n)) continue;
                Building b=p.n.build;
                if(sources.contains(b)){connected=true; continue;}
                if(!Doctor.Net.carries(p.n.block,item) || b instanceof StorageBuild || Doctor.makes(p.n,item)){
                    uncertain=true;
                    continue;
                }
                if(!project.contains(b.pos()) && b.items!=null && b.items.has(item) && !end.joined)
                    uncertain=true;
                queue.add(p);
            }
        }
        // Pre-existing cargo and any old producer on a joined trunk cannot
        // be separated from this job by observing the trunk's total.
        exclusive=connected && !uncertain && (!end.joined || end.bridge!=null);
    }

    private int stamp(Building b){
        // Routers reuse rotation as a round-robin cursor on every item.
        // Only a directional block's rotation changes its connectivity.
        int config=b instanceof ItemBridgeBuild link?link.link:b.block.rotate?b.rotation:0;
        if(b.block instanceof Sorter && b.config() instanceof Item i) config+=32*(i.id+1);
        return 31*config+b.proximity.size;
    }

    private boolean intact(){
        for(int i=0;i<path.size;i++){
            Building b=path.get(i);
            if(!b.isValid() || b.team!=home.team || stamp(b)!=inputs.get(i)) return false;
        }
        return true;
    }

    private boolean credited(){
        int now=home.items.get(item);
        int offers=state.stats.coreItemCount.get(item,0);
        int added=home.team==state.rules.defaultTeam?offers-stats:0;
        boolean capacity=count<home.storageCapacity && now<=home.storageCapacity &&
            !(home.block instanceof mindustry.world.blocks.storage.CoreBlock core && core.incinerateNonBuildable && !item.buildable);
        boolean credited=now>count || added>0 && count+added<=home.storageCapacity;
        quantity=Math.max(now-count,added);
        stats=offers;
        count=now;
        return capacity && credited && !net.client();
    }

    // Stateless gates cannot be sampled like belts. Credit only deliveries
    // backed by completed batches and no competing input to the same stock.
    private int gated(boolean continuous){
        boolean receipt=credited();
        int produced=0;
        for(var source:sources) if(source instanceof GenericCrafterBuild maker && maker.isValid()){
            if(maker.progress<progress.get(source,0) && maker.efficiency>0 &&
                maker.block instanceof GenericCrafter g && g.outputItems!=null)
                for(var stack:g.outputItems) if(stack.item==item) produced+=stack.amount;
            progress.put(source,maker.progress);
        }
        if(!continuous || !exclusive || count>=home.storageCapacity){
            uncredited=0;
            return 0;
        }
        uncredited=Math.min(uncredited+produced,Math.max(1,sources.size)*20);
        if(!receipt || uncredited==0) return 0;
        for(var store:CoreHub.stores(home)) for(var other:store.proximity){
            if(other==gate || other instanceof StorageBuild || !other.block.outputsItems()) continue;
            if(other.block instanceof Unloader && other.config() instanceof Item i && i!=item) continue;
            if(other instanceof ConveyorBuild belt && belt.front()!=store) continue;
            uncredited=0;
            exclusive=false;
            return 0;
        }
        int accepted=Math.min(quantity,uncredited);
        uncredited-=accepted;
        return accepted;
    }

    /** At most one hand-off per normal conveyor step. A moving full belt
     * may refill immediately, so compare its foremost slot as well as count. */
    private boolean receipt(ConveyorBuild belt,boolean continuous){
        int len=belt.len;
        boolean left=terminal==belt && belt.enabled && front>=0 &&
            front+((Conveyor)belt.block).speed*belt.delta()>=.9999f &&
            (previous>belt.items.get(item) || len>0 && belt.ys[len-1]<front);
        baseline(belt);
        return credited() && left && continuous;
    }

    private ItemBridgeBuild sender;
    private int pending;

    /** Lower bound at a shared bridge. Even if every remaining item on
     * the dock came from this sender, the surplus must have left it. Credit
     * at most one, only with a simultaneous receipt and a unique exit. */
    private boolean bridge(ItemBridgeBuild from,boolean continuous){
        var dock=end.bridge.dock();
        boolean possible=continuous && exclusive && from==sender && from.enabled && dock.enabled &&
            from.team==home.team && dock.team==home.team && from.link==dock.pos() &&
            from.power.status>0 && from.warmup>.9f &&
            ((ItemBridge)from.block).linkValid(from.tile,dock.tile) &&
            dock.canDump(end.target,item) && from.items.total()==from.items.get(item) &&
            dock.items.total()==dock.items.get(item);
        for(Building b:dock.proximity) if(b!=end.target && (b.block.hasItems || b.block.acceptsItems)) possible=false;
        int current=from.items.get(item);
        boolean arrival=credited();
        if(!possible) pending=0;
        else if(previous>current) pending++;
        sender=from;
        previous=current;
        int cargo=dock.items.get(item);
        boolean gone=pending>cargo;
        pending=Math.min(pending,cargo);
        return gone && arrival;
    }

    /** Classify only the project's own machines. Recovery's global item
     * diagnosis can prioritize a survey but cannot prove this lane failed. */
    private String fault(){
        if(!connected && first>=0) return "blocked";
        boolean made=false,low=false,dark=false;
        for(Building b:sources){
            if(!b.isValid() || b.team!=home.team || !b.enabled) continue;
            if(b.items!=null && b.items.has(item)) made=true;
            if(b.power!=null && b.block.consPower!=null && b.power.status<.01f) dark=true;
            else if(b.efficiency<.01f && b.shouldConsume() && b.block.nonOptionalConsumers.length>0) low=true;
        }
        if(made || terminal!=null && terminal.items.has(item)) return "blocked";
        if(dark) return "power";
        if(low) return "underfed";
        return sources.isEmpty()?"unconfirmed":"no-output";
    }

    boolean needsSurvey(CoreBuild c){
        return c==home && switch(status){
            case "blocked","underfed","power","no-output","shortfall" -> true;
            default -> false;
        };
    }

    private void tell(String next){
        if(!status.equals(next)){
            Auto.log("supply",item.name+" ticket="+ticket+" "+next,
                "elapsed="+(long)(state.tick-ordered)+"t rate="+Math.round(rate)+"/"+Math.round(expected)+
                "/min gap="+longest+"t"+(end!=null && end.joined?" shared":""));
            status=next;
        }
        if(ticket>0) Auto.board.works.delivery(ticket,next,rate,longest);
        if(next.equals("wrong-destination") || next.equals("shortfall")){
            // Yield to the next comparison. No duplicate build or direct
            // write to the repair queue from the observation hook.
            stock.commissioning=Math.min(stock.commissioning,state.tick);
        }
    }

    private double span;
    private int amount;
    private void received(){
        if(first<0){
            first=state.tick;
            tell("first");
        }
        if(++events>=3 && state.tick-first>=600 && stock.verified<0) stock.verified=state.tick;
        if(periodStart<0) periodStart=state.tick;
        else delivered++;
    }

    private void assess(){
        double elapsed=state.tick-periodStart;
        if(periodStart<0 || elapsed<window) return;
        if(delivered==0){
            rate=0;
            clearPeriod();
            return;
        }
        double minutes=(span+elapsed)/3600d;
        rate=(float)((amount+delivered)/minutes);
        if(windows>0){
            if(rate+.0001f>=expected){
                if(!sustained || !status.equals("sustained")) tell("sustained");
                sustained=true;
            }else tell("shortfall");
        }
        amount=delivered;
        span=elapsed;
        delivered=0;
        periodStart=state.tick;
        windows=1;
    }

    private void clearPeriod(){
        periodStart=-1;
        delivered=amount=windows=0;
        span=0;
    }

    private double diagnose;
    boolean update(CoreBuild c){
        double now=state.tick;
        if(now<=observed) return now<observed;
        double dt=now-observed;
        observed=now;
        if(c!=home || end==null){
            if(c!=home || now>=until){ tell("unconfirmed"); return true; }
            return false;
        }
        Building target=end.target;
        if(target==null || !target.isValid() || target.team!=c.team ||
           end.port!=-1 && !CoreHub.store(c,target)){
            tell("wrong-destination");
            return true;
        }
        boolean continuous=dt<=Math.max(1.01f,Time.delta*1.1f);
        boolean received=false,full=false;
        int units=1;
        if(end.port==-1){
            float got=SupplyMeter.arrival(target,item);
            if(now>=inspect) owners(target);
            continuous&=got>=0;
            received=got>0;
        }else{
            Building b=world.build(end.port);
            full=c.items.get(item)>=c.storageCapacity;
            if(gate!=null){
                if(b!=gate || !gate.isValid() || !gate.proximity.contains(target,true)){
                    tell("wrong-destination");
                    return true;
                }
                if(now>=inspect) owners(gate);
                units=gated(continuous);
                received=units>0;
            }else if(end.bridge!=null){
                var dock=end.bridge.dock();
                if(!dock.isValid() || dock.link!=-1 || !dock.proximity.contains(target,true) ||
                    b instanceof ItemBridgeBuild from && from.link!=-1 && from.link!=dock.pos()){
                    tell("wrong-destination");
                    return true;
                }
                if(b instanceof ItemBridgeBuild from && from.link==dock.pos()){
                    if(from!=sender || now>=inspect) owners(from);
                    received=bridge(from,continuous);
                }else{
                    sender=null;
                    pending=0;
                    exclusive=connected=false;
                }
            }else if(b instanceof ConveyorBuild belt){
                if(belt.rotation!=end.direction || belt.front()!=target || belt.next!=target || belt.team!=c.team){
                    tell("wrong-destination");
                    return true;
                }
                if(belt!=terminal || now>=inspect) owners(belt);
                received=receipt(belt,continuous);
            }else{
                terminal=null;
                exclusive=connected=false;
            }
        }
        if(received && exclusive && !intact()){
            exclusive=false;
            inspect=0;
        }
        if(!continuous || full){
            quiet=0;
            clearPeriod();
        }else if(received && exclusive){
            quiet=0;
            for(int i=0;i<units;i++) received();
        }else if(now>=start && !(connected && !exclusive)){
            quiet+=dt;
            if(quiet>=window){
                longest=Math.max(longest,(int)quiet);
                if(now>=diagnose){
                    diagnose=now+600;
                    rate=0;
                    clearPeriod();
                    tell(fault());
                }
            }
        }
        if(!exclusive) clearPeriod();
        else assess();
        if(now<until) return false;
        if(status.equals("built") || status.equals("first") || connected && !exclusive) tell("unconfirmed");
        else if(ticket>0) Auto.board.works.delivery(ticket,status,rate,longest);
        return true;
    }
}
