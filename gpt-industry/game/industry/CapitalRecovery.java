package industry;

import mindustry.type.Item;
import mindustry.world.modules.ItemModule;

/** Recent net accumulation in one core pool, sampled once per team.
 * A ranking hint for discretionary work, never a promise of stock. */
final class CapitalRecovery {
    private static final int STEP=600;
    private static final int HALF=3;
    private final int[][] balances=new int[2*HALF+1][];
    private int cursor;
    private long last=-1;

    void observe(ItemModule pool,long now) {
        if (now%STEP!=0 || now==last) return;
        if (last>=0 && now-last!=STEP) java.util.Arrays.fill(balances,null);
        var items=mindustry.Vars.content.items();
        var row=new int[items.size];
        for (var i:items) row[i.id]=pool.get(i);
        balances[cursor]=row;
        cursor=(cursor+1)%balances.length;
        last=now;
    }

    double replacement(Item item,int stock,double rate) {
        if (balances[cursor]==null || rate<=0) return 0;
        // The weaker of two half-minutes. Charge new spending immediately,
        // never extrapolate an isolated deposit or a reduction of the floor.
        int a=balances[cursor][item.id];
        int b=balances[(cursor+HALF)%balances.length][item.id];
        int c=balances[(cursor+2*HALF)%balances.length][item.id];
        return net(a,b,Math.min(c,stock),rate);
    }

    static double net(int start,int mid,int end,double rate) {
        return Math.max(0,Math.min(60*rate,2d*Math.min(mid-start,end-mid)));
    }
}
