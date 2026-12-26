package claudectl;

import mindustry.content.Items;
import static mindustry.Vars.*;

/** One opportunity to price local silicon before the optional engineering
 * line spends its startup funds. Never debits Book or blocks defense. */
final class SiliconStart{
    static final boolean enabled=Boolean.parseBoolean(System.getProperty("claudectl.siliconStart","true"));
    static final int buffer=700,refill=500;
    private double start=-1;
    private int target;
    private int quote=-1;

    void reset(){
        start=-1;
        quote=-1;
        target=0;
    }

    boolean pending(){
        return start>=0 && state.tick>=start && state.tick-start<60*(quote<0?20:45);
    }

    void request(SupplyPlan plan){
        if(enabled && pending()) plan.request(Items.silicon,target,70,"before-builders");
    }

    void surveyed(int silicon){
        if(enabled && pending()) quote=silicon;
    }

    boolean defer(int stock,int free,int bill,boolean supplied){
        if(!enabled || supplied || free<bill || bill<=0) return false;
        if(start<0){
            // A survey must *precede* the low-stock trigger. Leave time
            // for the same refill batch as the ordinary demand planner.
            if(IndustryWindow.trace) Auto.log("strategy","silicon budget","stock="+stock+" free="+free+" builders="+bill);
            if(free-bill>=buffer+refill) return false;
            start=state.tick;
            target=stock+buffer+refill-(free-bill);
            if(IndustryWindow.trace) Auto.log("strategy","silicon survey","target="+target);
        }
        if(!pending()) return false;
        // Once a quote exists, only defer if the two projects actually
        // compete for the remaining silicon. A failed search releases now.
        return quote<0 ? free-bill<buffer+refill : quote<=free && quote>free-bill;
    }
}
