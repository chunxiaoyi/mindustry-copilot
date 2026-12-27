package claudectl;

import arc.math.geom.Point2;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.Building;
import mindustry.type.*;
import mindustry.world.Edges;
import mindustry.world.Tile;
import mindustry.world.blocks.storage.StorageBlock.StorageBuild;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.distribution.Conveyor.ConveyorBuild;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import static mindustry.Vars.*;

/** One stock ledger per autonomous team. Rates are per game minute. All ETAs are seconds.
 * Quotes expire. Only the crew can commit a project, and receipts never come from quotes. */
final class SupplyPlan{
    static final boolean feedback=!Boolean.getBoolean("claudectl.noFeedback");
    static final boolean early=Boolean.parseBoolean(System.getProperty("claudectl.firstSupply","true"));
    static final boolean trace=Boolean.getBoolean("claudectl.industryTrace");
    final IntakeReserve approach=new IntakeReserve();
    static final class Stock{
        final Item item;
        int count, previous, offers, promised, reserve, target, batch, withdrawals;
        float netLoss, draw, offered;
        boolean capped,blueprint;
        boolean outpaced;
        double retry, commissioning, verified=-1;
        int failures;
        float lead=240;
        // Evidence for sizing a first line only. A commissioning fill and a
        // later refund are both poor estimates of sustained ammunition burn.
        int firstTarget;
        float peakLoss;
        double peakUntil=-1;
        void exposure(int delta,float minutes){
            if(state.tick>peakUntil) peakLoss=0;
            if(delta>=0 || minutes<=0) return;
            float rate=-delta/minutes;
            if(rate>=peakLoss){
                peakLoss=rate;
                peakUntil=state.tick+lead*60;
            }
        }
        int firstLine(int base,int refill,int capacity,boolean service){
            if(!service || blueprint || verified>=0 || commissioning>state.tick ||
               state.tick>peakUntil || count>=capacity){
                firstTarget=0;
                return 0;
            }
            // Size one commissioning window. Leave the ordinary shortage,
            // spending floor, and the economic model's production rate alone.
            int threshold=Math.max(reserve,base)+promised+Math.round(peakLoss*lead/60f);
            if(count>=firstTarget) firstTarget=0;
            if(firstTarget==0 && count<threshold)
                firstTarget=Math.min(capacity,count+refill);
            return firstTarget;
        }
        Stock(Item item){this.item=item;}

        void observe(CoreBuild c,float minutes){
            count=c.items.get(item);
            int seen=c.team==state.rules.defaultTeam ? state.stats.coreItemCount.get(item,0) : 0;
            boolean full=count>=c.storageCapacity;
            if(minutes>0){
                int delta=count-previous;
                if(early) exposure(delta,minutes);
                // CoreBuild also counts incinerated and overflow offers. Never
                // turn those counters into an unconditional receipt.
                int gross=full || capped ? 0 : Math.max(0,seen-offers);
                offered=gross/minutes;
                draw=.65f*draw+.35f*Math.max(0,gross-delta)/minutes;
                withdrawals=delta<0 ? withdrawals+1 : 0;
                // A single bulk withdrawal is not a sustained drain.
                float rate=-delta/minutes;
                netLoss=Math.max(0,.65f*netLoss+.35f*Math.min(rate,
                    withdrawals<2 ? Math.max(400,netLoss*2) : Math.max(400,netLoss*3)));
                if(netLoss<1) netLoss=0;
                // A working line can meet its own contract while the base
                // as a whole still draws down the stock. Keep the two
                // results separate. Require two post-receipt observations.
                outpaced=feedback && verified>=0 && state.tick-verified>=minutes*7200 &&
                    !full && !capped && withdrawals>=2 && netLoss>0;
            }
            previous=count;
            capped=full;
            offers=seen;
        }

        float empty(){
            int left=count-promised;
            return left<=0 ? 0 : netLoss>0 ? 60f*left/netLoss : Float.POSITIVE_INFINITY;
        }

        int forecast(CoreBuild c,int base,int refill,boolean active){
            count=c.items.get(item);
            int floor=Math.max(base,reserve)+promised;
            int trigger=Math.max(batch,floor+(active && withdrawals>=2 ? Math.round(netLoss*lead/60) : 0));
            if(count>=target || !active && base==0 && batch==0 || netLoss==0 && count>=floor && batch<=count) target=0;
            if(count<trigger) target=Math.max(target,Math.min(c.storageCapacity,trigger+refill));
            return target;
        }
    }
    record Goal(Item item,int target,float priority,String cause){}
    record Project(Item item,float build,float startup,float transit,float gain,int tiles){
        float first(){return build+startup+transit;}
    }

    final ObjectMap<Item,Stock> stock=new ObjectMap<>();
    final Seq<Goal> goals=new Seq<>();
    final Seq<Project> parallel=new Seq<>();
    private final Seq<Commission> receipts=new Seq<>();
    private final Seq<DeliveryAudit> audits=new Seq<>();
    private EconStep quoted;
    private DeliveryAudit.End destination;

    /** Evidence for a new, independent delivery lane. Joining the middle of
     * an old trunk cannot be attributed here; Econ.prove keeps its group audit. */
    static final class Commission{
        final Item item;
        final ConveyorBuild end;
        final double ordered, deadline;
        final float estimate;
        int stock,previous,arrivals;
        boolean verified;
        double first=-1;
        Commission(Item i,ConveyorBuild belt,CoreBuild c,double since,float estimate){
            item=i;
            end=belt;
            ordered=since;
            this.estimate=estimate;
            deadline=state.tick+60*Math.max(120,estimate*2);
            stock=c.items.get(i);
            previous=end.items.get(i);
        }
        boolean update(CoreBuild core){
            if(!end.isValid() || end.team!=core.team || end.next==null || end.next.items!=core.items){
                Auto.log("supply","lost intake",item.name);
                return true;
            }
            int remaining=end.items.get(item), now=core.items.get(item);
            boolean received=previous>remaining && now>stock && stock<core.storageCapacity && end.enabled;
            if(received){
                arrivals++;
                if(first<0){
                    first=state.tick;
                    Auto.log("supply","first confirmed",item.name+" after "+Math.round((first-ordered)/60)+
                        "s predicted "+Math.round(estimate)+"s");
                }
            }
            previous=remaining;
            stock=now;
            // Require receipts in separate time windows. One packet after
            // construction must not mask a broken feed further upstream.
            if(received && arrivals>=3 && state.tick-first>=600){
                verified=true;
                Auto.log("supply","repeated receipts",item.name+" >= "+arrivals);
                return true;
            }
            if(state.tick<deadline) return false;
            Auto.log("supply","unconfirmed",item.name+" arrivals="+arrivals+(now>=core.storageCapacity?" storage full":""));
            return true;
        }
    }

    void built(EconStep s,CoreBuild c,double since,float speed){
        built(s,c,since,speed,0);
    }

    void built(EconStep s,CoreBuild c,double since,float speed,long ticket){
        if(s.item==null || s.gain()<=0) return;
        var p=quote(s,speed);
        var status=get(s.item);
        status.verified=-1;
        status.failures=0;
        if(s instanceof EconStep.Make) status.blueprint=true;
        status.commissioning=state.tick+60*(p.transit+p.startup+30);
        if(feedback){
            DeliveryAudit.End end=quoted==s ? destination : DeliveryAudit.select(s,c);
            quoted=null;
            destination=null;
            // A rebooked project keeps the demand's ID and deadline. Do
            // not let the superseded lane overwrite the new receipt state.
            if(ticket>0) audits.removeAll(a->a.ticket==ticket);
            audits.add(new DeliveryAudit(s,c,end,p,since,ticket,status));
            return;
        }
        for(var tile:s.plans){
            Building b=world.build(tile.x,tile.y);
            if(b instanceof ConveyorBuild belt && belt.next!=null && belt.next.items==c.items && belt.team==c.team &&
                !tile.breaking && b.block==tile.block && b.rotation==tile.rotation){
                receipts.add(new Commission(s.item,belt,c,since,p.first()));
                return;
            }
        }
    }

    void observe(CoreBuild c){
        for(int i=audits.size-1;i>=0;i--) if(audits.get(i).update(c)) audits.remove(i);
        for(int i=receipts.size-1;i>=0;i--){
            Commission lane=receipts.get(i);
            if(lane.update(c)){
                if(lane.verified) get(lane.item).verified=state.tick;
                receipts.remove(i);
            }
        }
    }

    void outages(CoreBuild c,Seq<Item> wanted,int limit){
        for(var a:audits){
            if(wanted.size>=limit) return;
            if(a.needsSurvey(c)) wanted.addUnique(a.item);
        }
        for(var goal:goals){
            if(wanted.size>=limit) return;
            if(get(goal.item).outpaced) wanted.addUnique(goal.item);
        }
    }
    private double last=-1, next, report;
    private Object identity;
    private int capacity;
    private final IntSet booked=new IntSet();
    /** Optional sources extracted from the arena's approved local modules. */
    arc.func.Cons<EconSite.Dig> sources;

    void reset(){
        approach.reset();
        identity=null;
        sources=null;
        stock.clear();
        receipts.clear();
        audits.clear();
        quoted=null;
        destination=null;
        goals.clear();
        parallel.clear();
        last=-1;
        next=report=0;
    }
    Stock get(Item i){return stock.get(i,()->new Stock(i));}
    Stock observed(Item i){return stock.get(i);}

    /** Soft reservation for the first finished goods lines. Only asked by a
     * mine that already delivers. A first mine or urgent drain can still enter.
     * Count unique approaches, not total perimeter or warehouse capacity. */
    boolean keepIntakes(CoreBuild c,Item ore){
        if(!Auto.board.managed || !state.rules.schematicsAllowed) return false;
        Stock s=get(ore);
        int buffer=Math.max(600,s.reserve+s.promised+Math.round(s.netLoss*2));
        if(c.items.get(ore)<buffer || c.healthf()<.9f) return false;
        if(CoreHub.on) return CoreHub.keepIntakes(c,this);
        int reserve=0;
        for(Item i:new Item[]{Items.metaglass,Items.graphite,Items.silicon}){
            var product=get(i);
            if(!product.blueprint && product.offered<1) reserve+=2;
        }
        if(reserve==0) return false;
        var open=new IntSet();
        approaches(c,open);
        if(open.size>reserve) return false;
        for(var b:c.proximity) if(b instanceof StorageBuild box && box.linkedCore==c){
            approaches(box,open);
            if(open.size>reserve) return false;
        }
        return true;
    }

    private static void approaches(Building store,IntSet open){
        for(var edge:Edges.getEdges(store.block.size)){
            int x=store.tileX()+edge.x, y=store.tileY()+edge.y;
            Tile t=world.tile(x,y);
            if(t==null || !SiteClearance.space(t) || !t.floor().placeableOn || t.floor().isDeep() ||
               Auto.board.reserved(x,y)) continue;
            for(int dir=0;dir<4;dir++){
                Tile u=t.nearby(dir);
                if(u!=null && SiteClearance.space(u) && u.floor().placeableOn && !u.floor().isDeep() &&
                   !Auto.board.reserved(u.x,u.y)){
                    open.add(t.pos());
                    break;
                }
            }
        }
    }

    void sample(CoreBuild c){
        if(identity!=c.items || state.tick<last){
            reset();
            identity=c.items;
        }
        if(last>=0 && state.tick-last<1800) return;
        float minutes=last<0 ? 0 : (float)(state.tick-last)/3600f;
        for(Item i:content.items()) get(i).observe(c,minutes);
        last=state.tick;
    }

    private void charge(BuildPlan p,CoreBuild c){
        if(p.breaking || p.block==null || !booked.add(Point2.pack(p.x,p.y))) return;
        var b=world.build(p.x,p.y);
        if(b!=null && b.team==c.team && b.block==p.block) return;
        float remain=b instanceof ConstructBuild part && part.team==c.team && part.current==p.block &&
            !part.activeDeconstruct ? 1-part.progress : 1;
        for(var k:p.block.requirements) get(k.item).promised+=Math.round(k.amount*state.rules.buildCostMultiplier*remain);
    }

    boolean begin(Board b,CoreBuild c){
        sample(c);
        if(state.tick<next) return false;
        next=state.tick+120;
        capacity=c.storageCapacity;
        goals.clear();
        booked.clear();
        for(var s:stock.values()){
            s.batch=s.promised=0;
            s.count=c.items.get(s.item);
            s.reserve=Book.floor(s.item)+Book.kept.get(s.item)+Book.commissioning.get(s.item);
        }
        for(var n:b.all(Board.Kind.BUILD)) for(var p:n.plans) charge(p,c);
        for(var p:Pilot.waiting) charge(p,c);
        for(var p:Pilot.held) charge(p,c);
        for(var p:b.works.pending()) charge(p,c);
        if(!player.dead()) for(var p:player.unit().plans) charge(p,c);
        for(var s:stock.values()) s.promised=Math.max(s.promised,Book.promised.get(s.item));
        return true;
    }

    void request(Item item,int amount,float priority,String cause){
        if(item==null) return;
        var s=get(item);
        int target=Math.min(capacity,amount);
        if(target<=s.count) return;
        var old=goals.find(g->g.item==item);
        if(old!=null){
            goals.remove(old,true);
            target=Math.max(target,old.target);
            if(priority<old.priority){priority=old.priority; cause=old.cause;}
        }
        goals.add(new Goal(item,target,priority,cause));
    }

    void evaluate(CoreBuild c,Item i,int base,int refill,boolean ammo,boolean strategic){
        Stock s=get(i);
        boolean active=ammo || strategic || s.promised+s.reserve>0 || s.withdrawals>=2;
        int target=s.forecast(c,base,refill,active);
        if(!active || target<=s.count || s.netLoss==0 && s.count>=Math.max(base,s.reserve+s.promised)) return;
        float deadline=s.count<=Math.max(base,s.reserve)+s.promised ? 0 :
            s.netLoss<=0 ? Float.POSITIVE_INFINITY : 60f*(s.count-s.promised-Math.max(base,s.reserve))/s.netLoss;
        float urgency=Float.isFinite(deadline) ? Math.max(0,1.5f-deadline/s.lead) : 0;
        float priority=20+25f*(target-s.count)/target+30*urgency+(ammo?42:0)+(strategic?18:0);
        // The first supply for an entire battery is harder to replace than
        // marginal growth of an established supplier.
        if(ammo && s.offered<1 && base>0) priority+=20;
        request(i,target,priority,ammo?"ammo":s.outpaced?"outpaced":s.promised>0?"construction":s.withdrawals>=2?"drain":"reserve");
    }

    void firstSource(CoreBuild c,Item i,int base,int refill,boolean service){
        if(!early || !Auto.board.managed || !state.rules.schematicsAllowed) return;
        Stock s=get(i);
        int target=s.firstLine(base,refill,c.storageCapacity,service);
        if(target<=s.count || goals.contains(g->g.item==i) || Auto.board.works.has(i)) return;
        // A preventive survey may yield to an actual shortage or recovery.
        request(i,target,58,"first-supply");
    }

    void finish(){
        if(IntakeReserve.enabled) approach.watch(player.team().core(),this);
        goals.sort(g->-g.priority-Auto.board.works.pressure(g)-approach.boost(g));
        Auto.board.works.demand(goals);
        if(state.tick>=report && goals.any()){
            report=state.tick+1800;
            Auto.log("supply","balance",goals.toString(" | ",g->{
                var s=get(g.item);
                return g.item.name+" "+s.count+"/"+g.target+" "+g.cause+
                    " held="+s.reserve+" due="+s.promised+" draw~"+Math.round(s.draw)+
                    "/min loss~"+Math.round(s.netLoss)+"/min empty="+
                    (Float.isFinite(s.empty())?Math.round(s.empty())+"s":"?")+" lead~"+Math.round(s.lead)+"s";
            }));
        }
    }

    boolean available(Goal g,CoreBuild c){
        var s=get(g.item);
        return state.tick>=Math.max(s.retry,s.commissioning) && c.items.get(g.item)<g.target;
    }

    void delay(Item i,int seconds,String why){
        if(i==null || !goals.contains(g->g.item==i)) return;
        var s=get(i);
        if(why.contains("no way for ") || why.contains("no way into the core") || why.contains("no free side")){
            seconds*=Math.min(3,++s.failures);
        }
        if(s.retry<=state.tick) Auto.log("supply","defer",i.name+" "+seconds+"s "+why);
        if(IntakeReserve.enabled) approach.delay(i);
        s.retry=state.tick+60*seconds;
    }

    static Project quote(EconStep step,float speed){
        float startup=0;
        for(var p:step.plans) if(p.block instanceof GenericCrafter g) startup=Math.max(startup,g.craftTime/60);
        return new Project(step.item,EconRate.effort(step.plans)/(60*Math.max(.1f,speed)),startup,
            Math.max(0,step.delay),step.gain(),step.plans.size);
    }

    /** Simultaneous *planning* only. Charge the complete material bill, grid and
     * footprint including transport. Revalidate every project before posting. */
    void compare(Econ e,Seq<EconStep> options,CoreBuild c){
        parallel.clear();
        IntSet land=new IntSet();
        ItemSeq budget=new ItemSeq();
        for(Item i:content.items()) budget.add(i,Math.max(0,Math.min(e.free(i),c.items.get(i)-get(i).reserve-get(i).promised)));
        float spare=Math.max(0,e.spare);
        for(Goal g:goals){
            if(!available(g,c) || Auto.board.recovery.waiting(g.item)) continue;
            EconStep best=null;
            Project winner=null;
            float soon=Float.POSITIVE_INFINITY;
            outer: for(EconStep s:options){
                if(s.item!=g.item || s.fail!=null || s.plans.isEmpty() || s.gain()<=0 ||
                   s.cost==null || !s.allowed() || s.needs>spare || s.loose) continue;
                for(var k:s.cost) if(budget.get(k.item)<k.amount) continue outer;
                for(var p:s.plans)
                    for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                        for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++)
                            if(land.contains(Point2.pack(x,y))) continue outer;
                var q=quote(s,e.speed());
                float time=q.first()+60*(g.target-c.items.get(g.item))/q.gain;
                if(time<soon){best=s;winner=q;soon=time;}
            }
            if(best==null) continue;
            for(var k:best.cost) budget.remove(k.item,k.amount);
            for(var p:best.plans)
                for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                    for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++) land.add(Point2.pack(x,y));
            spare-=Math.max(0,best.needs);
            parallel.add(winner);
        }
    }

    Goal fallback(Item preferred,CoreBuild c){
        if(parallel.isEmpty() || parallel.contains(p->p.item==preferred)) return null;
        var next=goals.find(g->g.item==parallel.first().item && available(g,c));
        if(next==null || !goals.contains(g->g.item==preferred)) return null;
        return next;
    }

    void ordered(EconStep s,float speed){
        if(s.item==null || s.gain()<=0) return;
        if(feedback){
            quoted=s;
            destination=DeliveryAudit.select(s,player.team().core());
        }
        var p=quote(s,speed);
        get(s.item).lead=Math.max(60,Math.min(360,p.first()+90));
        Auto.log("supply","estimate",s.item.name+" build~"+Math.round(p.build)+"s startup~"+Math.round(p.startup)+
            "s route~"+Math.round(p.transit)+"s first~"+Math.round(p.first())+"s alternatives="+parallel.size);
    }
}
