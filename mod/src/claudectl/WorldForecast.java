package claudectl;

import arc.struct.Seq;
import java.util.List;
import mindustry.content.Blocks;
import mindustry.entities.units.BuildPlan;
import mindustry.type.*;
import mindustry.world.Block;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import static claudectl.WorldProjection.*;
import static mindustry.Vars.*;

/** G adapters. Called only for actual quotes. No planner, no live price cache update,
 * no world writes. Outputs to F are hypotheses, not construction permissions. */
final class WorldForecast{
    private WorldForecast(){}
    static int pool(CoreBuild c){
        // One selected pool, irrespective of how many cores share it. Physical
        // receivers keep their own identity. Do not pool unrelated inventories.
        int id=c.id;
        for(var other:c.team.cores()) if(other.items==c.items) id=Math.min(id,other.id);
        return id;
    }

    static int price(Block block,Item item){
        for(var line:block.requirements) if(line.item==item)
            return Math.round(line.amount*state.rules.buildCostMultiplier);
        return 0;
    }

    static void storage(CoreBuild c){
        for(var req:Blocks.vault.requirements){
            Item item=req.item;
            int v=price(Blocks.vault,item),d=price(Blocks.blastDrill,item);
            if(d==0) continue;
            Auto.log("forecast","storage review","pool="+pool(c)+" item="+item.name+
                " stock="+c.items.get(item)+" vault="+v+" drill="+d+
                " floor="+Book.observedFloor(item)+" wave="+state.wave);
        }
    }

    /** Prefix prices for the given material and order. Freeze geometry and wall
     * type. Only the next order's size responds. No hypothetical plan is issued. */
    record Response(int count,int cost,int remaining){}
    static Response response(int[] prefix,int initial,int delta,int unit,boolean react){
        int n=Seal.batchSize(prefix.length-1,initial+(react?delta:0),unit);
        return new Response(n,prefix[n],initial+delta-prefix[n]);
    }

    static void seal(CoreBuild c,Seq<BuildPlan> plans,ItemStack first){
        if(state.rules.infiniteResources || plans.isEmpty()) return;
        Item i=first.item;
        int drill=price(Blocks.blastDrill,i),vault=price(Blocks.vault,i);
        if(drill==0 && vault==0) return;
        // Limit extra work to one bounded affected prefix. Never truncate the
        // actual order to the shadow budget.
        int stock=c.items.get(i);
        int n=Seal.batchSize(plans.size,stock+vault,first.amount);
        if(n>512){
            Auto.log("forecast","seal","incomplete=budget count="+n);
            return;
        }
        int[] cost=new int[n+1];
        for(int k=0;k<n;k++){
            var p=plans.get(k);
            if(p.breaking || p.block==null || p.isRotation(c.team) || p.isDerelictRepair()){
                Auto.log("forecast","seal","incomplete=non-build");
                return;
            }
            cost[k+1]=cost[k]+price(p.block,i);
        }
        StringBuilder line=new StringBuilder("pool=").append(pool(c)).append(" item=").append(i.name)
            .append(" stock=").append(stock).append(" wave=").append(state.wave)
            .append(" pending=").append(plans.size).append(" unit=").append(first.amount)
            .append(" vault=").append(vault).append(" drill=").append(drill);
        // Positive delta asks about the same site with one extra vault bill
        // in hand, not a claim that any particular prior payment is refundable.
        for(int delta:new int[]{0,vault,-drill,vault-drill,-vault}){
            if(stock+delta<0) continue;
            var frozen=response(cost,stock,delta,first.amount,false);
            var revised=response(cost,stock,delta,first.amount,true);
            line.append(" case=").append(delta).append('/').append(frozen.remaining)
                .append('/').append(revised.count).append('/').append(revised.cost)
                .append('/').append(revised.remaining);
        }
        Auto.log("forecast","seal",line.toString());
    }

    static void order(CoreBuild c,WorkOrders.Job j,Board board,int held,float gain,double due,DeliveryAudit.End end){
        double deadline=(j.entry.deadline>=0?j.entry.deadline:due)-state.tick;
        project(c,j.item,board,held,gain,deadline/60,end,j.seconds,j.cost.get(j.item),
            IndustryWindow.releaseSeconds(c,j.hold.plans,Econ.build.equals(j.hold.key)),
            "order #"+j.entry.id+"/"+(j.entry.attempt+1));
    }

    // Direct construction uses a generic reservation without a product ticket.
    // The following offer can still be refused. Match to the later execution
    // event and terminal, never credit it on the strength of this log.
    static void direct(CoreBuild c,Item item,Seq<BuildPlan> plans,float gain,float seconds,int site){
        var b=Auto.board;
        var stock=b.supply.observed(item);
        double deadline=stock==null || stock.withdrawals<2 ? Double.NaN : stock.empty();
        if(!Double.isFinite(deadline)) deadline=Double.NaN;
        project(c,item,b,b.works.held(item,null),gain,deadline,DeliveryAudit.direct(plans,null,c),
            seconds,Plan.cost(plans).get(item),IndustryWindow.releaseSeconds(c,plans,false),"direct site="+site);
    }

    private static void project(CoreBuild c,Item item,Board board,int held,float gain,double deadline,
                                DeliveryAudit.End end,float lead,int bill,double release,String key){
        int floor=Book.observedFloor(item);
        var observed=board.supply.observed(item);
        var target=end==null?null:end.target();
        int receiver=target==null?-1:target.id;
        var timing=timing(board.window.returnSeconds(),release,deadline,lead);
        int id=pool(c);
        String info="pool="+id+" receiver="+receiver+" item="+item.name+" wave="+state.wave+
            " bill="+bill+" lead="+lead+" release="+release+" returnSlack="+timing.returnSlack()+
            " deliverySlack="+timing.deliverySlack()+" rate="+gain+" stock="+c.items.get(item)+
            " floor="+floor+" withdrawals="+(observed==null?-1:observed.withdrawals);
        if(floor<0 || observed==null || !Float.isFinite(observed.netLoss) ||
            c.items.get(item)>c.storageCapacity || !Float.isFinite(lead) || lead<0 || bill<0 ||
            state.rules.infiniteResources || !(gain>0) || !Float.isFinite(gain) || receiver<0 ||
            target.items!=c.items){
            Auto.log("forecast",key,info+" projected=unknown");
            return;
        }
        var balance=Book.balance(c,item,held,floor);
        boolean sampled=observed.withdrawals>=2 && !observed.capped;
        var snap=new Snapshot(state.tick,state.wave,id,item.id,c.storageCapacity,balance,sampled?-observed.netLoss:0,0);
        // Only the current deficit is varied. The rate scenario assumes the new
        // route actually delivers. Neither scenario can finance its own order.
        var events=List.of(Event.bill("start",0,bill),new Event("arrive",lead,0,1,id,receiver,gain,true));
        double horizon=lead+120;
        var old=run(snap,List.of(),horizon,false);
        var plan=run(snap,events,horizon,false);
        var late=run(snap,events,horizon,true);
        Auto.log("forecast",key,info+" draw="+(sampled?"observed":"unknown-static-scenario")+
            " netLoss="+observed.netLoss+" available="+balance.available()+
            " horizon="+horizon+" oldShort="+old.firstShortage()+" projectedShort="+plan.firstShortage()+
            " downsideShort="+late.firstShortage()+" min="+plan.minimum()+" receipt="+plan.firstReceipt());
    }
}
