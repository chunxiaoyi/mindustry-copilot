package claudectl;

import static mindustry.Vars.*;

/** A second objective for an otherwise unreachable inventory goal.
 * Use minutes, units and actual incremental core supply. Do not invent a
 * completion ETA or count output before the first shipment arrives. */
final class SupplyRelief{
    static final boolean enabled=Boolean.parseBoolean(System.getProperty("claudectl.partialSupply","true"));

    static float horizon(){
        float h=Book.horizon;
        if(state.rules.waves && state.rules.waveTimer && state.rules.winWave>0)
            h=Math.min(h,(Math.max(0,state.wavetime)+Math.max(0,state.rules.winWave-state.wave)*state.rules.waveSpacing)/3600f);
        return h;
    }

    static float value(float stock,float reserve,float cost,float drain,float added,float first,float horizon){
        if(!(drain>.5f && added>0 && first>=0 && first<horizon && stock>=cost)) return 0;
        // Paying now may cause an earlier outage, even if the eventual
        // production rate looks attractive. A free restart at zero is OK.
        float paid=stock-cost;
        if(cost>0 && (paid<drain*first || added*(stock/drain-first)<cost)) return 0;
        float need=Math.max(0,drain*horizon-Math.max(0,stock-reserve));
        float credit=Math.min(added,drain)*(horizon-first)-cost;
        // Reject trivial gains compared to the draw before the deadline.
        return credit>drain*horizon*Econ.worth ? Math.min(need,credit) : 0;
    }
}
