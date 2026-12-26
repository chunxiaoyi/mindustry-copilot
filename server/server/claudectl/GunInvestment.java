package claudectl;

import arc.math.Mathf;
import arc.struct.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import static mindustry.Vars.*;

/** Re-price a whole discretionary battery against the other guns and paid work.
 * No predicted deliveries from designs, proposed routes or nominal unloader speed. */
final class GunInvestment{
    static final boolean enabled = Boolean.parseBoolean(System.getProperty("claudectl.investmentA", "true"));
    static final boolean trace = Boolean.getBoolean("claudectl.batteryTrace");
    enum Cause{emergency, deadline, jump, surplus, legacy}
    record Request(Cause cause,int wave,int gap,float minutes,float ready){
        boolean optional(){return cause == Cause.surplus || cause == Cause.jump;}
    }
    static final Request legacy = new Request(Cause.legacy,0,0,0,0);
    static Request due(int wave,int gap,float left,float ready){
        return new Request(left <= .8f + .1f*gap ? Cause.emergency : Cause.deadline,wave,gap,left,ready);
    }
    record Quote(int count,Item round,Item limiting,int cost,int budget,int reserve,String reason){}

    private static float fills(ItemTurret gun,Item item){
        return gun.maxAmmo / Math.max(.001f,gun.ammoTypes.get(item).ammoMultiplier);
    }

    // A second steady source may reduce the reserve down to the published
    // floor. It cannot pay for the first load or construction before delivery.
    static int guard(int floor,float demand,float confirmed,float minutes){
        return Math.max(floor,Mathf.ceil(Math.max(0,demand-confirmed)*minutes));
    }

    static Quote quote(CoreBuild core,ItemTurret kind,GunRow row,Item preferred,int count,Request ask){
        Item line = row == null ? null : row.item;
        Item round = line != null && kind.ammoTypes.containsKey(line) && core.items.has(line) ? line : preferred;
        if(ask.cause == Cause.legacy || !enabled && !trace || state.rules.infiniteResources || core.team.rules().infiniteResources)
            return new Quote(count,round,null,0,0,0,"free");
        boolean urgent = ask.cause == Cause.emergency;
        if(round == null || !kind.ammoTypes.containsKey(round))
            return new Quote(urgent ? count : 0,null,null,0,0,0,"no-round");
        // A new optional battery normally takes a fresh unloader. Leave the
        // last approaches to live industrial requests. This does not affect
        // existing rows, emergency orders or independent coastal defenses.
        if(ask.cause == Cause.surplus && row!=null && line==null && row.many()==0 &&
            Auto.board.managed && CoreHub.on && Auto.board.supply.goals.any() &&
            CoreHub.keepIntakes(core,Auto.board.supply))
            return new Quote(0,round,null,0,0,0,"keep-intakes");
        int room = Math.min(count,Math.max(0,ask.gap));
        String reason = room == count ? "funded" : "forecast";
        int[] cost = new int[content.items().size];
        for(ItemStack s : kind.requirements) cost[s.item.id] += Math.round(s.amount*state.rules.buildCostMultiplier);
        // Commission and reload once. Charge construction and shells together
        // when the same item buys both. Side structures are checked by grow().
        cost[round.id] += Mathf.ceil(fills(kind,round)) * 2;
        float[] burn = new float[cost.length], reserve = new float[cost.length];
        SupplyPlan supply = Auto.board.supply;
        for(var gun : Solo.turrets()){
            ItemTurret type = (ItemTurret)gun.block;
            Item now = AmmoDemand.serving(gun);
            GunRow owner = GunRow.of(gun);
            if(now == null && owner != null) now = owner.item;
            if(now == null || !type.ammoTypes.containsKey(now)) continue;
            float rate = AmmoDemand.draw(gun,now);
            reserve[now.id] += 2*fills(type,now);
            burn[now.id] += rate;
            // Protect an alternative only for guns whose primary has run out.
            // One backup per gun, even when several ammunition types would fit.
            if(now != round && !core.items.has(now) && type.ammoTypes.containsKey(round)){
                reserve[round.id] += 2*fills(type,round);
                burn[round.id] += rate*type.ammoTypes.get(now).ammoMultiplier/type.ammoTypes.get(round).ammoMultiplier;
            }
        }
        Item limit = null;
        int price = 0, left = 0, kept = 0;
        float margin = Float.POSITIVE_INFINITY;
        for(Item i : content.items()){
            if(cost[i.id] == 0) continue;
            var stock = supply.get(i);
            float minutes = Math.max(1,stock.lead/60);
            // Only credit recent verified receipts, never a quoted factory.
            float income = stock.verified >= 0 && state.tick>=stock.verified &&
                state.tick-stock.verified <= 3600 && !stock.outpaced ? stock.offered : 0;
            int floor = Math.max(Book.floor(i),Mathf.ceil(reserve[i.id]));
            int guard = guard(floor,burn[i.id],income,minutes);
            // SupplyPlan already includes unposted Works and posted plans (by tile).
            int committed = Math.max(stock.promised, Book.promised.get(i) + Auto.board.works.held(i,null))
                + Book.kept.get(i) + Book.commissioning.get(i);
            int free = Math.max(0,core.items.get(i)-committed-guard);
            if(free/(float)cost[i.id] < margin){
                margin = free/(float)cost[i.id];
                limit = i;
                price = cost[i.id];
                left = free;
                kept = guard;
            }
            if(free/cost[i.id] < room){
                room = free/cost[i.id];
                reason = "reserve";
            }
            // If this purchase spends a possible round for the battery, and
            // reliable replenishment isn't established, keep the option open
            // until there is only one supply lead left before construction.
            if(ask.cause == Cause.surplus && kind.ammoTypes.containsKey(i) && income <= 0 &&
                ask.minutes - ask.ready > minutes && room > 0){
                room = 0;
                reason = "await-supply";
                limit = i;
                price = cost[i.id];
                left = free;
                kept = guard;
                break;
            }
        }
        // A deadline can take a smaller batch, an imminent breach retains the
        // original right to use reserves. Never veto the first line on a forecast.
        if(urgent || ask.cause == Cause.deadline && room == 0){
            room = Math.min(count,Math.max(1,ask.gap));
            reason = "priority";
        }
        return new Quote(room,round,limit,price,left,kept,reason);
    }

    static void note(Request ask,ItemTurret kind,GunRow row,int offered,Quote q,boolean accepted){
        if(!trace) return;
        Neck n = row==null ? GunRow.aim : row.neck;
        Auto.log("battery",ask.cause.name(),kind.name+" wave="+ask.wave+" left="+ask.minutes+
            " ready="+ask.ready+" gap="+ask.gap+" route="+(n==null?"unknown":n.px+","+n.py)+
            " row="+(row==null?"none":row.x+","+row.y)+" belt="+(row==null?"none":row.item)+
            " round="+q.round+" offered="+offered+" budgeted="+q.count+" limit="+q.limiting+
            " cost="+q.cost+" free="+q.budget+" guard="+q.reserve+" reason="+q.reason+" submitted="+accepted);
    }
}
