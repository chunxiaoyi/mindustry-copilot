package claudectl;

/** Inventory is after existing commitments, before the repair and ammo
 * reserve. Rates are signed items per game minute. */
final class ProductionBudget{
    private ProductionBudget(){}

    static float minutes(float cost,float stock,float reserve,float capacity,float rate,boolean future){
        if(cost<=0) return 0;
        // Later steps without steady replenishment must retain their margin.
        float target=reserve+cost*(future && rate<=1 ? 1.1f : 1f);
        if(target>capacity) return Econ.never;
        if(stock>=target) return 0;
        if(!(rate>1)) return Econ.never;
        return Math.min(Econ.never,(target-stock)/rate);
    }

    static float ticks(float minutes){
        return Math.min(Econ.never,minutes*3600f);
    }

    /** A surplus at the start can be consumed while waiting for another
     * ingredient. Check the common payment time, not each earliest time. */
    static boolean retained(float cost,float stock,float reserve,float rate,float minutes){
        return rate>=0 || stock+minutes*rate>=reserve+cost;
    }
}
