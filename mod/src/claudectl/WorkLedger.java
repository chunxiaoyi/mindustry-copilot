package claudectl;

import arc.struct.*;
import mindustry.type.Item;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;

/** One record per continuous product deficit, not per route or price quote.
 * All timestamps are game ticks. Never convert a queue entry into delivery. */
final class WorkLedger{
    static final class Entry{
        final int id;
        final Item item;
        final double found=state.tick;
        final int target;
        double feasible=-1, reserved=-1, posted=-1, started=-1, built=-1, first=-1, met=-1;
        double deadline=-1, failure=-1, retry=-1, lastDemand=state.tick;
        int conflicts, moves, outage, receiver=-1, attempt, obstacles;
        double restarted=-1, recovered=-1;
        double prerequisite=-1;
        float promised, actual;
        String reason="survey";
        boolean closed, external, recovering, atRisk;
        Entry(int id,Item item,int target){this.id=id;this.item=item;this.target=target;}
        void event(String message){
            if(reason.equals(message)) return;
            if(message.startsWith("waiting ") || message.startsWith("cancelled ") || message.startsWith("conflict ")){
                String why=message.toLowerCase(java.util.Locale.ROOT);
                if(external || why.contains("permission") || why.contains("player")) obstacles|=1;
                else if(why.contains("budget") || why.contains("missing") || why.contains("power") ||
                        why.contains("no ore") || why.contains("resources")) obstacles|=2;
                else if(why.contains("tiles free") || why.contains("no free side") || why.contains("terrain")) obstacles|=4;
                else if(why.contains("timeout") || why.contains("overlap") || why.contains("mixes") ||
                        why.contains("reserved") || why.contains("queued") || why.contains("claimed")) obstacles|=8;
                else obstacles|=16;
            }
            reason=message;
            Auto.log("works","#"+id+" "+item.name,message);
        }
        void conflict(String why){
            if(failure<0) failure=state.tick;
            conflicts++;
            recovering=true;
            event("conflict "+why);
        }
        void commit(float gain,double due,int receiver){
            if(feasible<0) feasible=state.tick;
            if(reserved<0){
                reserved=state.tick;
                promised=gain;
                deadline=due;
                this.receiver=receiver;
            }
            if(recovering){
                moves++;
                retry=state.tick;
                recovering=false;
            }
            event("reserved "+(++attempt)+" rate="+Math.round(gain)+" due="+(long)deadline+" receiver="+receiver+
                " windowTicks="+(long)DeliveryAudit.window(promised));
        }
        void receipt(String result,float rate,int dry){
            outage=Math.max(outage,dry);
            actual=rate;
            if(result.equals("first") || result.equals("sustained")){
                if(first<0) first=state.tick;
                if(result.equals("sustained") && met<0 && rate+.01f>=promised) met=state.tick;
            }
            if(result.equals("sustained") && rate+.01f>=promised && restarted>=0 && recovered<0) recovered=state.tick;
            atRisk=!result.equals("first") && (!result.equals("sustained") || rate+.01f<promised);
            event("delivery "+result+" rate="+Math.round(rate)+" outage="+outage);
        }
        void progress(){
            if(started<0) started=state.tick;
            if(retry>=0 && restarted<0) restarted=state.tick;
        }
    }
    private final Seq<Entry> history=new Seq<>();
    private final ObjectMap<Item,Entry> open=new ObjectMap<>();
    private double report;
    private int visible, detected;

    Entry find(Item item){return item==null?null:open.get(item);}
    Entry byId(long id){return id>0 && id<=history.size ? history.get((int)id-1) : null;}
    void reset(){
        history.clear();
        open.clear();
        report=0;
        visible=detected=0;
    }
    Entry need(Item item,int target){
        var e=open.get(item);
        if(e==null){
            e=new Entry(history.size+1,item,target);
            open.put(item,e);
            history.add(e);
            Auto.log("works","#"+e.id+" "+item.name,"need "+target);
        }
        e.lastDemand=state.tick;
        return e;
    }
    void demand(Seq<SupplyPlan.Goal> goals,CoreBuild core,WorkOrders works){
        for(var g:goals) need(g.item(),g.target());
        // A measurable recall proxy, independent of whether a route exists.
        // Each 2 s sample of an empty strategic material is one opportunity.
        for(Item i:new Item[]{mindustry.content.Items.silicon,mindustry.content.Items.metaglass,mindustry.content.Items.graphite}){
            if(core.items.get(i)>5) continue;
            visible++;
            if(goals.contains(g->g.item()==i) || works.has(i)) detected++;
        }
        for(var it=open.entries();it.hasNext;){
            Entry e=it.next().value;
            if(state.tick-e.lastDemand<1800 || works.has(e.item)) continue;
            if(e.reserved>=0 && e.met<0 && state.tick<=e.deadline) continue;
            if(core.items.get(e.item)<e.target && e.met<0) continue;
            e.closed=true;
            it.remove();
        }
        if(state.tick>=report){
            report=state.tick+1800;
            Auto.log("works","summary",summary());
        }
    }
    String summary(){
        int feasible=0,reserved=0,posted=0,started=0,built=0,first=0,met=0,due=0,onTime=0,clash=0,reassigned=0,maxDry=0,external=0;
        int restarted=0,recovered=0,unknown=0;
        int[] issues=new int[5];
        long[] total=new long[7];
        int[] n=new int[7];
        for(Entry e:history){
            if(e.feasible>=0) feasible++;
            if(e.reserved>=0) reserved++;
            if(e.posted>=0) posted++;
            if(e.started>=0) started++;
            if(e.built>=0) built++;
            if(e.first>=0) first++;
            if(e.met>=0) met++;
            if(e.deadline>=0 && e.deadline<=state.tick){
                due++;
                if(e.met>=0 && e.met<=e.deadline) onTime++;
            }
            if(e.external) external++;
            if(e.conflicts>0) clash++;
            if(e.moves>0) reassigned++;
            if(e.restarted>=0) restarted++;
            if(e.recovered>=0) recovered++;
            if(e.built>=0 && e.first<0) unknown++;
            for(int i=0;i<issues.length;i++) if((e.obstacles&(1<<i))!=0) issues[i]++;
            maxDry=Math.max(maxDry,e.outage);
            double[] stamps={e.found,e.feasible,e.reserved,e.posted,e.started,e.built,e.first,e.met};
            for(int j=0;j<n.length;j++) if(stamps[j]>=0 && stamps[j+1]>=stamps[j]){
                total[j]+=(long)(stamps[j+1]-stamps[j]);
                n[j]++;
            }
        }
        StringBuilder waits=new StringBuilder();
        for(int j=0;j<n.length;j++) waits.append(j>0?",":"").append(n[j]==0?"-":Long.toString(total[j]/n[j]));
        return "seen="+detected+"/"+visible+" needs="+history.size+" feasible="+feasible+" reserved="+reserved+
            " posted="+posted+" started="+started+" built="+built+" first="+first+" sustained="+met+
            " onTime="+onTime+"/"+due+" external="+external+" rebooked="+reassigned+"/"+clash+
            " restarted="+restarted+" recovered="+recovered+" blockers="+issues[0]+","+issues[1]+","+issues[2]+","+issues[3]+","+issues[4]+
            " unverified="+unknown+" dryTicks="+maxDry+" waitTicks="+waits;
    }
}
