package claudectl;

import java.util.HashSet;
import java.util.List;

/** G01/G03/G05. A branch is a short ordered list of changes to ONE affected
 * physical pool and item. All time inputs after capture are game seconds.
 * Neither an estimate nor a reservation is spendable delivery. */
final class WorldProjection{
    private WorldProjection(){}

    record Balance(int stock,int floor,int kept,int startup,int promised,int held){
        int available(){return stock-floor-kept-startup-promised-held;}
    }

    record Snapshot(double tick,int wave,int pool,int item,int capacity,Balance balance,
                    double netPerMinute,double validSeconds){
        Snapshot{
            if(!Double.isFinite(tick) || !Double.isFinite(netPerMinute) || !finite(validSeconds) ||
                capacity<0 || balance.stock<0 || balance.stock>capacity) throw new IllegalArgumentException("snapshot");
        }
        boolean current(double at,int next){
            return next==wave && at>=tick && at<=tick+validSeconds*WorldTimeline.ticks;
        }
    }
    /** A credit requires a named receiver on this pool and an explicit scenario.
     * A speculative credit and its follow-on rate are omitted in the downside case.
     * Costs are incremental, never include amounts already debited in Balance. */
    record Event(String id,double second,int pay,int receive,int destination,int receiver,
                 double rateDelta,boolean speculative){
        Event{
            if(id==null || id.isEmpty() || !finite(second) || pay<0 || receive<0 ||
                !Double.isFinite(rateDelta) || ((receive>0 || rateDelta>0) && receiver<0))
                throw new IllegalArgumentException("event");
        }
        static Event bill(String id,double second,int amount){
            return new Event(id,second,amount,0,-1,-1,0,false);
        }
    }
    record Result(double minimum,double end,double overflow,double firstShortage,
                  String reason,double firstReceipt,int skipped){
        boolean funded(){return reason==null;}
    }
    record Timing(double latestStart,double returnSlack,double deliverySlack){}
    static Timing timing(double returnBy,double release,double due,double first){
        double a=returnBy-release,b=due-first;
        return new Timing(Math.min(a,b),a,b);
    }
    private static boolean finite(double x){return Double.isFinite(x) && x>=0;}
    static Result run(Snapshot s,List<Event> events,double until,boolean downside){
        if(!finite(until)) throw new IllegalArgumentException("horizon");
        double now=0,rate=s.netPerMinute,amount=s.balance.available();
        double cap=s.capacity-s.balance.stock+amount;
        double low=amount,overflow=0,first=Double.NaN;
        int skipped=0;
        var seen=new HashSet<String>();
        for(int n=0;n<events.size();n++){
            Event e=events.get(n);
            if(!seen.add(e.id) || n>0 && e.second<events.get(n-1).second ||
               (e.receive>0 || e.rateDelta>0) && e.destination!=s.pool)
                throw new IllegalArgumentException("duplicate, unordered or wrong pool: "+e.id);
        }
        if(low<0) return new Result(low,amount,0,0,"existing obligations",first,0);
        int i=0;
        for(;;){
            double t=i==events.size()?until:Math.min(until,events.get(i).second);
            double next=amount+rate*(t-now)/60;
            if(next<0) return new Result(0,0,overflow,now+60*amount/-rate,"flow",first,skipped);
            overflow+=Math.max(0,next-cap);
            amount=Math.min(next,cap);
            low=Math.min(low,amount);
            now=t;
            // All bills at t have priority over all receipts at t, independent of iteration order.
            double receipts=0,delta=0;
            while(i<events.size() && events.get(i).second==t){
                Event e=events.get(i++);
                if(e.pay>amount) return new Result(low,amount,overflow,t,e.id,first,skipped);
                amount-=e.pay;
                low=Math.min(low,amount);
                if(downside && e.speculative){
                    skipped++;
                    delta+=Math.min(0,e.rateDelta);
                }else{
                    receipts+=e.receive;
                    delta+=e.rateDelta;
                }
            }
            if(receipts>0 && amount<cap && Double.isNaN(first)) first=t;
            overflow+=Math.max(0,amount+receipts-cap);
            amount=Math.min(cap,amount+receipts);
            rate+=delta;
            if(t==until) return new Result(low,amount,overflow,Double.NaN,null,first,skipped);
        }
    }
}
