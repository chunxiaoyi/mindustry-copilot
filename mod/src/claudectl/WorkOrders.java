package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.Block;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.storage.StorageBlock.StorageBuild;
import static mindustry.Vars.*;

/** Site, intake and bill change together. A quote holds nothing. Once the
 * job posts, its bill transfers to the normal Board / Judge account. */
final class WorkOrders{
    static final boolean on=!Boolean.getBoolean("claudectl.noWorks");
    final WorkLedger ledger=new WorkLedger();
    private final Board board;
    private final ObjectMap<String,Job> active=new ObjectMap<>();
    private final IntMap<Job> land=new IntMap<>();
    private final ThreadLocal<String> focus=new ThreadLocal<>();
    private final IntMap<Double> avoid=new IntMap<>();
    private final Seq<BuildPlan> reserved=new Seq<>();
    private double next;

    enum Phase{CLEARING, REVIEW, POSTED, BUILDING, PAUSED}
    static final class Job{
        final Board.Need hold;
        final WorkLedger.Entry entry;
        final IntSet cells=new IntSet();
        final Seq<Building> receivers=new Seq<>();
        final ItemSeq cost;
        final float watts, seconds;
        final Item item;
        Item goal;
        float target;
        final double created;
        SiteClearance.Clearing clearing;
        DeliveryAudit.End end;
        Building trunk;
        EconStep selected;
        double last,until;
        int done,workers;
        String assigned;
        Phase phase=Phase.REVIEW;
        boolean posted;
        Job(Board.Need n,WorkLedger.Entry entry,Item item,float watts,float seconds){
            hold=n;
            this.entry=entry;
            this.item=item;
            this.watts=watts;
            this.seconds=seconds;
            created=last=state.tick;
            until=state.tick+Math.max(5400,180*seconds);
            cost=Judge.cost(n);
        }
        void report(String reason){
            if(entry!=null) entry.event(reason);
        }
        boolean valid(CoreBuild c){
            if(trunk!=null && (!trunk.isValid() || trunk.rotation!=end.direction() ||
                trunk.front()!=end.target() || trunk.team!=c.team)) return false;
            for(var dest:receivers) if(!dest.isValid() || dest.team!=c.team || dest.items!=c.items ||
                dest!=c && !(dest instanceof StorageBuild box && box.linkedCore==c)) return false;
            return true;
        }
    }
    WorkOrders(Board b){board=b;}
    void reset(){
        active.clear();land.clear();avoid.clear();reserved.clear();ledger.reset();
        focus.remove();next=0;
    }
    boolean enabled(){return on && board.managed;}
    void enter(String key){focus.set(key);}
    void leave(){focus.remove();}
    Job get(String key){return active.get(key);}
    boolean has(Item item){
        for(var job:active.values()) if(job.item==item) return true;
        return false;
    }
    Seq<BuildPlan> pending(){return reserved;}
    void demand(Seq<SupplyPlan.Goal> goals){
        if(board.managed && player.team().core()!=null) ledger.demand(goals,player.team().core(),this);
    }
    void delivery(long id,String result,float rate,int dry){
        var entry=ledger.byId(id);
        if(entry!=null && entry.built>=0) entry.receipt(result,rate,dry);
    }
    void delay(Item i,String why){
        var entry=ledger.find(i);
        if(entry!=null) entry.event("waiting "+why);
    }

    /** Age committed work above optional improvements, never into reflex
     * priority. The board still enforces defense, control and affordability. */
    float urgency(String key){
        var j=get(key);
        if(j==null) return 35;
        float age=(float)Math.max(0,state.tick-j.created)/120;
        boolean late=j.entry!=null && j.entry.deadline<=state.tick+j.seconds*60;
        return Math.min(69,35+age+(late ? 18 : 0));
    }
    float pressure(SupplyPlan.Goal g){
        var e=ledger.find(g.item());
        if(!enabled() || !SupplyPlan.feedback || e==null || board.recovery.waiting(g.item())) return 0;
        var supply=board.supply.get(g.item());
        if(has(g.item()) || state.tick<supply.commissioning) return 0;
        if(e.prerequisite>=0 && state.tick-e.prerequisite<3600 && e.reserved<0) return 28;
        // Supply can be real yet insufficient. Reconsider the next increment
        // only while the observed drain is persistent.
        if(e.first>=0 && supply.withdrawals>=2 && supply.netLoss>0) return 16;
        if(e.atRisk && e.reason.startsWith("delivery wrong-destination")) return 14;
        if(e.atRisk && e.reason.startsWith("delivery shortfall")) return 10;
        return e.recovering ? 6 : 0;
    }

    /** Skip only this job. Crew may validate its own exact plans on
     * another scheduling slice. A powered node in a different order cannot. */
    boolean occupied(int x,int y){
        if(!enabled()) return false;
        int pos=Point2.pack(x,y);
        var j=land.get(pos);
        if(j!=null && !j.hold.key.equals(focus.get())) return true;
        return Econ.build.equals(focus.get()) && avoid.get(pos,-1d)>state.tick;
    }
    Board.Need claim(Block b,int x,int y,String by){
        if(!enabled() || land.isEmpty() || "salvage".equals(by)) return null;
        for(int i=Plan.lo(b,x);i<=Plan.hi(b,x);i++) for(int k=Plan.lo(b,y);k<=Plan.hi(b,y);k++){
            Job j=land.get(Point2.pack(i,k));
            if(j==null || j.hold.key.equals(focus.get())) continue;
            if(j.posted && j.hold.by.equals(by) && j.hold.plans.contains(p->p.x==x && p.y==y && p.block==b)) continue;
            return j.hold;
        }
        return null;
    }
    int held(Item item,String except){
        int sum=0;
        if(enabled()) for(Job j:active.values()){
            if(j.hold.key.equals(except) || j.hold.key.equals(focus.get())) continue;
            var n=board.get(j.hold.key);
            if(!j.posted || n==null) sum+=j.cost.get(item);
            else if(!board.led() && n.taken==null) sum+=j.cost.get(item);
        }
        return sum;
    }
    void check(Seq<BuildPlan> plans,String owner){
        if(active.isEmpty()) return;
        for(var p:plans) if(!p.breaking && p.block!=null){
            var held=claim(p.block,p.x,p.y,owner);
            if(held!=null) throw new CmdError("site held by "+held.key+" at "+p.x+","+p.y);
        }
        if(state.rules.infiniteResources || player.team().core()==null) return;
        for(var k:Plan.cost(plans)){
            int held=held(k.item,"econ".equals(owner) ? Econ.build : null);
            if(held>0 && player.team().core().items.get(k.item)-held<k.amount)
                throw new CmdError("material reserved for construction: "+k.item.name);
        }
    }
    private void refresh(){
        reserved.clear();
        for(Job j:active.values()) if(!j.posted) reserved.addAll(j.hold.plans);
    }

    /** Confirm an entire footprint in one non-yielding operation, including
     * commands accepted between the survey and this time slice. */
    String reserve(String by,String key,Item item,Seq<BuildPlan> plans,CoreBuild c,float watts,float spare,
                   float seconds,float gain,double due){
        return reserve(by,key,item,plans,c,watts,spare,seconds,gain,due,null);
    }
    private String reserve(String by,String key,Item item,Seq<BuildPlan> plans,CoreBuild c,float watts,float spare,
                           float seconds,float gain,double due,DeliveryAudit.End end){
        if(!enabled()) return null;
        var entry=ledger.find(item);
        if(entry!=null && entry.feasible<0) entry.feasible=state.tick;
        var previous=get(key);
        var h=new Board.Need(board,by,key,Board.Kind.BUILD);
        h.plans.addAll(plans);
        h.what="project "+key;
        var j=new Job(h,entry,item,watts,seconds);
        if(plans.isEmpty()) return "empty work order";
        for(BuildPlan p:plans){
            if(p.block==null || p.breaking) return "invalid building";
            for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
                for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++){
                    int pos=Point2.pack(x,y);
                    var other=land.get(pos);
                    if(other!=null && other!=previous) return "reserved by "+other.hold.key+" at "+x+","+y;
                    if(!j.cells.add(pos)) return "overlapping plan at "+x+","+y;
                }
            if(p.block instanceof Conveyor){
                Building to=world.build(p.x+Geometry.d4x(p.rotation),p.y+Geometry.d4y(p.rotation));
                if(to instanceof StorageBuild && to.items==c.items) j.receivers.addUnique(to);
            }
        }
        for(var n:board.all(Board.Kind.BUILD)) if(!n.key.equals(key))
            for(var p:n.plans) if(touches(j,p)) return blocked(p,n.by);
        if(!player.dead()) for(var p:player.unit().plans) if(touches(j,p)) return blocked(p,"queued");
        for(var p:Pilot.waiting) if(touches(j,p)) return blocked(p,"waiting");
        for(var p:Pilot.held) if(touches(j,p)) return blocked(p,"held");
        for(var set:Pilot.last) for(var p:set.join) if(touches(j,p)) return blocked(p,"join");
        if(end!=null && end.port()!=-1){
            if(!CoreHub.store(c,end.target())) return "detached warehouse";
            j.receivers.addUnique(end.target());
        }
        if(!j.valid(c)) return "detached warehouse";
        float available=spare;
        for(Job o:active.values()) if(o!=previous) available-=Math.max(0,o.watts);
        if(watts>Math.max(0,available)+.01f) return "power budget";
        if(!state.rules.infiniteResources) for(var k:j.cost){
            int reserve=Book.floor(k.item);
            int rest=Book.balance(c,k.item,held(k.item,key),reserve).available();
            if(rest<k.amount) return "material budget "+k.item.name;
        }
        if(WorldTimeline.trace && entry!=null && item!=null)
            WorldForecast.order(c,j,board,held(item,key),gain,due,end);
        if(previous!=null) release(previous);
        active.put(key,j);
        for(var it=j.cells.iterator();it.hasNext;) land.put(it.next(),j);
        refresh();
        if(entry!=null) entry.commit(gain,due,j.receivers.isEmpty()?-1:j.receivers.first().pos());
        return null;
    }
    private boolean touches(Job j,BuildPlan p){
        if(p.breaking || p.block==null) return false;
        for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
            for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++) if(j.cells.contains(Point2.pack(x,y))) return true;
        return false;
    }
    private String blocked(BuildPlan p,String owner){
        for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
            for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++) avoid.put(Point2.pack(x,y),state.tick+900);
        return owner+" "+p.block.name+" at "+p.x+","+p.y;
    }
    String select(EconStep s,CoreBuild c,float speed,float spare){
        return select(s,c,speed,spare,s.item,c.storageCapacity);
    }
    String select(EconStep s,CoreBuild c,float speed,float spare,Item goal,float target){
        if(!enabled()) return null;
        Item item=s.item;
        // Independent surveys and upstream steps can precede the next
        // periodic forecast. Register the actual output before reserving.
        if(item!=null && s.gain()>0 && ledger.find(item)==null)
            ledger.need(item,goal==item ? Math.max(1,(int)Math.ceil(target)) :
                Math.min(c.storageCapacity,c.items.get(item)+Math.max(1,(int)Math.ceil(s.gain()))));
        var q=SupplyPlan.quote(s,speed);
        float lead=Math.max(1,q.first());
        float empty=item==null ? 0 : board.supply.get(item).empty();
        // Preserve stockout as the deadline. If already dry or no usable
        // forecast, promise one estimated trip plus a minute for startup.
        double due=state.tick+60*(empty>0 && Float.isFinite(empty)?empty:lead+60);
        var lane=s instanceof EconStep.Make m ? m.terminal : null;
        var end=DeliveryAudit.select(s,c);
        if(end!=null && end.joined() && end.bridge()==null && end.port()!=-1){
            var held=land.get(end.port());
            if(held!=null && held!=get(Econ.build)) return "shared intake reserved";
            if(end.target()==null || !CoreHub.store(c,end.target())) return "detached warehouse";
        }
        if(lane!=null){
            var other=land.get(lane.dock().pos());
            if(other!=null && other!=get(Econ.build)) return "bridge terminal claimed";
        }
        String bad=reserve("econ",Econ.build,item,s.plans,c,s.needs,spare,lead,s.gain(),due,end);
        if(bad==null){
            var job=get(Econ.build);
            job.selected=s;
            job.goal=goal;
            job.target=target;
            if(end!=null && end.joined() && end.bridge()==null && end.port()!=-1){
                job.end=end;
                job.trunk=world.build(end.port());
                job.receivers.addUnique(end.target());
                job.cells.add(end.port());
                land.put(end.port(),job);
                if(job.entry!=null && job.entry.receiver<0) job.entry.receiver=end.target().pos();
            }
        }
        if(bad==null && lane!=null){
            Job job=get(Econ.build);
            job.receivers.addUnique(lane.sink());
            job.cells.add(lane.dock().pos());
            land.put(lane.dock().pos(),job);
            if(job.entry!=null && job.entry.receiver<0) job.entry.receiver=lane.sink().pos();
        }
        return bad;
    }

    /** Empty payload exit, one tile, no phantom material charge. */
    boolean access(String key,BuildPlan exit){
        Job j=get(key);
        int pos=Point2.pack(exit.x,exit.y);
        if(j==null || land.containsKey(pos)) return false;
        j.cells.add(pos);
        land.put(pos,j);
        return true;
    }

    void clearing(SiteClearance.Clearing site){
        clearing(Econ.build,site);
    }
    void clearing(String key,SiteClearance.Clearing site){
        var j=get(key);
        if(j==null) return;
        j.clearing=site;
        j.phase=Phase.CLEARING;
        j.until=Math.max(j.until,site.deadline+1800);
        j.report("clearing "+site.ruins.size);
    }
    void posted(String key){
        Job j=get(key);
        if(j==null || j.posted) return;
        j.posted=true;
        j.phase=Phase.POSTED;
        j.last=state.tick;
        if(j.entry!=null && j.entry.posted<0) j.entry.posted=state.tick;
        refresh();
        j.report("posted");
    }
    void assign(String key,String who,int workers){
        var j=get(key);
        if(j==null) return;
        j.workers=workers;
        j.assigned=who;
        if(workers==0) pause(j,"handoff");
        else if(j.phase==Phase.PAUSED){
            j.phase=j.done>0?Phase.BUILDING:Phase.POSTED;
            j.report("resumed");
        }
    }
    private void pause(Job j,String why){
        if(j.phase==Phase.PAUSED) return;
        j.phase=Phase.PAUSED;
        j.report("paused "+why);
    }
    void clash(Item item,String reason){
        var e=ledger.find(item);
        if(e==null) return;
        if(reason.contains("budget") || reason.contains("missing")) e.event("waiting "+reason);
        else e.conflict(reason);
    }
    private void release(Job j){
        active.remove(j.hold.key);
        for(var it=j.cells.iterator();it.hasNext;){
            int k=it.next();
            if(land.get(k)==j) land.remove(k);
        }
        if(j.clearing!=null && board.clearance.work==j.clearing) board.clearance.work=null;
        refresh();
    }
    long built(String key){
        Job j=get(key);
        if(j==null) return 0;
        if(j.goal!=null && j.goal!=j.item){
            var target=ledger.find(j.goal);
            if(target!=null){
                target.prerequisite=state.tick;
                target.event("prerequisite built, resurvey "+(j.item==null?"power":j.item.name));
            }
        }
        if(j.entry!=null){
            j.entry.progress();
            if(j.entry.built<0) j.entry.built=state.tick;
            j.report("built");
        }
        release(j);
        return j.entry==null?0:j.entry.id;
    }
    void cancel(String key,String why,boolean external){
        Job j=get(key);
        if(j==null) return;
        if(j.entry!=null) j.entry.external|=external;
        j.report("cancelled "+why);
        release(j);
        if(j.posted) board.drop(key);
    }
    void preempt(Seq<BuildPlan> plans,String by){
        if(!enabled() || active.isEmpty()) return;
        for(Job j:active.values().toSeq()){
            if(j.hold.by.equals(by)) continue;
            if(plans.contains(p->touches(j,p))){
                clash(j.item,"emergency "+by);
                cancel(j.hold.key,"emergency site",false);
            }else if(j.posted) pause(j,"emergency "+by);
        }
    }
    void tick(CoreBuild core){
        if(!enabled() || core==null || state.tick<next) return;
        next=state.tick+30;
        if(!avoid.isEmpty()) for(var it=avoid.entries();it.hasNext;) if(it.next().value<=state.tick) it.remove();
        if(active.isEmpty()) return;
        for(Job j:active.values().toSeq()){
            if(!j.valid(core)){
                clash(j.item,"receiver lost");
                cancel(j.hold.key,"receiver lost",false);
            }else if(!Role.handed || Role.now!=Role.ALONE){
                cancel(j.hold.key,"permission",true);
            }else if(j.clearing!=null && !j.clearing.clear() &&
                     (board.clearance.work!=j.clearing || !board.clearance.pending())){
                cancel(j.hold.key,"clearance interrupted",false);
            }else if(j.phase==Phase.CLEARING && j.clearing.clear()){
                j.phase=Phase.REVIEW;
                j.last=state.tick;
                j.until=Math.max(j.until,state.tick+5400);
                j.report("cleared, checking route and budget");
            }else if(state.tick>j.until || j.posted && state.tick-j.last>5400){
                cancel(j.hold.key,"timeout",false);
            }else if(j.posted){
                var n=board.get(j.hold.key);
                if(n!=null && n.taken==null && state.tick-j.last>=600){
                    String cause=!n.go() ? "authorization "+n.because : !board.canExpand() ? "frontline" :
                        !Pilot.queueEmpty() ? "crew busy" : "assignment";
                    for(var k:Judge.cost(n)) if(core.items.get(k.item)<k.amount){
                        cause="missing "+k.item.name;
                        break;
                    }
                    j.report("waiting "+cause);
                }
                int done=0;
                for(var p:j.hold.plans){
                    if(Econ.stands(p)) done++;
                    else if(world.build(p.x,p.y) instanceof ConstructBuild part && part.team==core.team &&
                        part.current==p.block && !part.activeDeconstruct && part.progress>0) done++;
                }
                if(done>j.done){
                    if(j.entry!=null) j.entry.progress();
                    j.done=done;
                    j.last=state.tick;
                    j.until=Math.max(j.until,state.tick+5400);
                    j.phase=Phase.BUILDING;
                    j.report("building");
                }
            }
        }
    }
}
