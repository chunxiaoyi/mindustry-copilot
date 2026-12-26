package claudectl;

/** Production accounting without game state. Item rates are per minute,
 * power is per second, and construction and payback times are seconds. */
final class ProductionLedger{
    private ProductionLedger(){}

    /** A blocked branch wastes surplus. It cannot cause an unloader to
     * withdraw additional stock just because one of the inlets is full. */
    static float incoming(float made,float used,float overflow,float inlet){
        if(inlet<=0) return 0;
        return Math.min(inlet,Math.max(0,made-used-overflow));
    }

    /** Pass zero withdrawal capacity for a line disconnected from the core. */
    static float net(float made,float used,float overflow,float inlet,float withdrawal){
        if(made<used) return withdrawal>0 ? Math.max(-withdrawal,made-used) : 0;
        return incoming(made,used,overflow,inlet);
    }

    /** One signed correction. Ignore small shortfalls in expected deposits,
     * but keep real withdrawals when the line already runs at a deficit. */
    static float correction(float expected,float observed){
        float delta=observed-expected;
        return delta<0 && -delta<expected*0.1f ? 0 : delta;
    }

    /** The old line is valued with its feed restored. A temporary outage
     * must never make an otherwise marginal replacement look attractive. */
    static boolean improves(float capacity,float output){
        return capacity>0 && Float.isFinite(output) && output>=capacity*1.25f && output-capacity>=20;
    }

    static boolean pays(float capacity,float output,float grid,float draw,float seconds){
        return improves(capacity,output) && draw<=Math.max(0,grid) &&
            Float.isFinite(seconds) && seconds>=0 && seconds*capacity<=600f*(output-capacity);
    }

    static float extra(float gain,float seconds,float horizon){
        return gain*Math.max(0,horizon-seconds)/60f;
    }

    /** Independent evidence from the successor line and from core stock,
     * after subtracting what the old factory could have supplied alone. */
    static boolean verified(float capacity,float delivered,double net){
        return capacity>0 && Float.isFinite(delivered) && Double.isFinite(net) &&
            delivered>=capacity*1.2f && net>=capacity*1.1f;
    }
}
