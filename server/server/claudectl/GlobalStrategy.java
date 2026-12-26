package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.type.Item;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import static mindustry.Vars.*;

/** Cross-system investment decisions for the local autonomous arena.
 * The emergency queue runs before this. All orders go to existing owners. */
final class GlobalStrategy{
    private Item goal;
    private BuildPlan commissioned;
    private double deadline,next,review,stable=-1;
    private int stock;
    private boolean running;
    private final ObjectFloatMap<Item> confidence=new ObjectFloatMap<>();
    private int glassBaseline=-1,glassTarget;
    private double sampled;
    private float glassLoss;

    /** A glass battery is also a long lead-time production commitment.
     * Observe net depletion, including construction, before guns run dry.
     * Do not treat a single withdrawal as a permanent production target. */
    int glassDemand(CoreBuild core){
        int stock=core.items.get(Items.metaglass);
        if(glassBaseline<0 || state.tick-sampled>=1800){
            if(glassBaseline>=0){
                float perMinute=(glassBaseline-stock)*3600f/(float)(state.tick-sampled);
                glassLoss=.65f*glassLoss+.35f*Math.max(0,Math.min(400,perMinute));
            }
            glassBaseline=stock;
            sampled=state.tick;
        }
        boolean supplied=GunRow.all.contains(r->r.item==Items.metaglass && r.many()>0);
        int trigger=900+(supplied?Math.round(glassLoss*4):0);
        if(stock>=glassTarget || !supplied) glassTarget=0;
        if(stock<trigger && glassTarget==0){
            glassTarget=Math.min(core.storageCapacity,trigger+600);
            if(supplied) Auto.log("strategy","ammo","glass "+stock+", net loss "+Math.round(glassLoss)+
                "/min, target "+glassTarget);
        }
        return glassTarget;
    }

    boolean pending(Item item){
        return item==goal && state.tick<deadline;
    }

    private void release(){
        goal=null;
        commissioned=null;
        stable=-1;
        running=false;
    }

    void observe(CoreBuild core){
        if(goal==null) return;
        if(commissioned!=null){
            var b=world.build(commissioned.x,commissioned.y);
            if(b instanceof Drill.DrillBuild d && d.team==core.team && d.block==commissioned.block &&
                d.dominantItem==goal && d.power.status>.95f && d.lastDrillSpeed>0){
                if(!running){
                    running=true;
                    stock=core.items.get(goal);
                    Auto.log("strategy","running",goal.name+" drill on grid");
                }else if(core.items.get(goal)>stock){
                    // Other sources and spending share this stock. This is not
                    // proof that this specific conveyor delivered the increase.
                    Auto.log("strategy","stock",goal.name+" net +"+(core.items.get(goal)-stock));
                    confidence.put(goal,1);
                    release();
                    return;
                }
            }
        }
        if(state.tick>=deadline){
            Auto.log("strategy","replan",goal.name+" "+(running?"no net gain":"no commissioned drill"));
            confidence.put(goal,.65f);
            release();
        }
    }

    private Item shortage(Solo solo,CoreBuild core,Drill drill){
        Item chosen=null;
        float best=0;
        for(Item item:new Item[]{Items.titanium,Items.lead,Items.copper,Items.thorium}){
            if(!indexer.hasOre(item) || drill.tier<item.hardness) continue;
            float reserve=Book.free(item);
            float supply=solo.income(item);
            float target=core.storageCapacity*.45f;
            if(Auto.board.shortOf==item) target=Math.max(target,Auto.board.target);
            if(solo.units.shortage()==item || solo.industry.builders.missing()==item) target+=300;
            float gap=target-reserve-supply*MainLine.soon;
            float weight=gap*Book.price(item)*confidence.get(item,1f);
            if(weight>best){
                chosen=item;
                best=weight;
            }
        }
        return chosen;
    }

    private MineInvestment compare(Solo solo,CoreBuild core,Seq<BuildPlan> station){
        if(!(Blocks.blastDrill instanceof Drill drill) || Plan.available(drill)!=null || !Plan.pays(drill,1)) return null;
        Item ore=goal==null?shortage(solo,core,drill):goal;
        if(ore==null) return null;
        var field=MineInvestment.field(core,ore,drill);
        if(field==null) return null;
        var advanced=MineInvestment.quote(core,ore,field,drill,station);
        if(advanced==null) return null;
        Drill cheap=solo.digger(ore,core);
        var basic=cheap==null?null:MineInvestment.quote(core,ore,field,cheap,null);
        float other=basic==null?0:Math.max(0,basic.value());
        Auto.log("strategy","compare",ore.name+" blast "+Math.round(advanced.rate())+"/min, "+
            Math.round(advanced.seconds())+"s, value "+Math.round(advanced.value())+
            " vs "+Math.round(other)+" forecast="+advanced.forecast());
        return advanced.value()>other?advanced:null;
    }

    boolean invest(Solo solo,CoreBuild core){
        var board=Auto.board;
        if(!board.managed) return false;
        if(!board.canExpand() || !Role.handed || !Pilot.queueEmpty() || board.clearance.pending() ||
            Seat.player.dead() || !Seat.player.unit().canBuild()) return false;
        solo.considerTerritory(core);
        if(state.tick<next || commissioned!=null) return false;
        next=state.tick+60;
        var dev=Development.inspect(core);
        if(!dev.defended()) return false;
        // Lack of a carrier is not a permanent veto over power or the
        // aircraft factory that could resolve it. Keep the battle reserve.
        if(solo.units.needsAmmo() && state.enemies>0) return false;
        var production=solo.industry;
        var station=production.proposal(core,dev);
        if(goal!=null && dev.spare()<Blocks.blastDrill.consPower.usage*1.15f) stable=-1;
        if((dev.reserves() || goal!=null) && (goal!=null || state.tick>=review) &&
            (station!=null || dev.spare()>=Blocks.blastDrill.consPower.usage*1.15f)){
            // Demand, reservations and routes may all change during startup.
            // A positive estimate alone cannot release the mine order.
            if(goal!=null && station==null && stable<0){
                stable=state.tick;
                return false;
            }
            if(goal!=null && station==null && state.tick-stable<120) return false;
            review=state.tick+1200;
            var preferred=compare(solo,core,station);
            // A sliced survey can span the lifetime of an outlook. Recalculate
            // safety with current guns and waves rather than extend the lease.
            if(!board.canExpand() && board.managed && Role.handed && Role.now==Role.ALONE)
                production.outlook(board,core,solo);
            if(!board.managed || !board.canExpand() || !Role.handed || Seat.player.dead() ||
                !Pilot.queueEmpty() || board.clearance.pending() || !Development.inspect(core).defended()){
                Auto.log("strategy","defer","safety or queue changed during survey");
                return false;
            }
            if(preferred!=null){
                if(preferred.forecast()){
                    if(!MineInvestment.funded(preferred.line()) || !production.start(core,station)) return board.clearance.pending();
                    goal=preferred.ore();
                    deadline=state.tick+60*100;
                    Auto.log("strategy","funded",goal.name+" via cold start");
                }else{
                    if(!preferred.ready(core) || !production.extract(core,preferred.line())) return board.clearance.pending();
                    goal=preferred.ore();
                    commissioned=preferred.drill();
                    deadline=state.tick+60*(90+preferred.seconds());
                    Auto.log("strategy","mine",goal.name+" blast at "+commissioned.x+","+commissioned.y);
                }
                return true;
            }
            release();
        }
        if(goal!=null) return false;
        if(station!=null && production.start(core,station)) return true;
        return production.miners(core);
    }

    /** Leave salvage and repair windows in Solo. Do not buy another power
     * station for a different project during a paid cold start. */
    boolean expand(Solo solo,CoreBuild core){
        if(!Auto.board.canExpand() || goal!=null && commissioned==null ||
            solo.units.needsAmmo() && state.enemies>0) return false;
        return solo.industry.expand(core);
    }
}
