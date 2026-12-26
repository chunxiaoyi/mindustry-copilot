package claudectl;

import mindustry.content.*;
import mindustry.gen.Unit;
import mindustry.type.*;
import mindustry.world.Tile;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;

/** Shared survey for core pilots only. Several units can mine one tile independently.
 * Estimate work in pilot-ticks. No credit to supply until the engine delivers. */
final class HandMining{
    static final int hold = 15 * 60;
    private CoreBuild home;
    private UnitType type;
    private double refresh;
    final Site copper = new Site(), lead = new Site();

    static final class Site{
        Tile tile;
        float x, y, distance;
        float work;
        int assigned;

        boolean usable(Unit u, CoreBuild core, Item item){
            return tile != null && legal(u,tile,item) && Pilot.room(core,item,1)
                && tile.within(x,y,u.type.mineRange) && core.within(x,y,mineTransferRange);
        }

        void inspect(Unit u, CoreBuild core, Tile t, Item item, Menders.Threats danger){
            float d = t.dst(core);
            if(tile != null && d >= distance || !legal(u,t,item)) return;
            // The pilot (not the ore) must be in both circles. Leave braking room.
            float walk = Math.max(0, d - u.type.mineRange * .7f);
            if(walk > mineTransferRange - 2 * tilesize) return;
            float f = walk / Math.max(1,d);
            float sx = core.x + f * (t.worldx() - core.x), sy = core.y + f * (t.worldy() - core.y);
            for(CoreBuild other : core.team.cores())
                if(other != core && other.dst2(sx,sy) <= core.dst2(sx,sy)) return;
            if(danger.fire(sx,sy,u.isFlying()) > 0) return;
            tile = t;
            distance = d;
            x = sx;
            y = sy;
        }

        void demand(Unit u, CoreBuild core, Item item){
            work = 0;
            if(!usable(u,core,item)) return;
            // Half a stockpile is the opening buffer. Include known commitments if larger.
            int target = core.storageCapacity / 2;
            SupplyPlan.Stock s = Auto.board.managed ? Auto.board.supply.stock.get(item) : null;
            if(s != null) target = Math.max(target,Math.max(s.target,s.reserve + s.promised));
            int gap = Math.min(core.storageCapacity,target) - core.items.get(item);
            float speed = u.type.mineSpeed * state.rules.unitMineSpeed(core.team);
            if(gap > 0 && speed > 0)
                work = gap * (float)Math.ceil((50f + 15f * (u.type.mineHardnessScaling ? item.hardness : 1)) / speed);
        }
    }

    private static boolean legal(Unit u, Tile t, Item item){
        return t.block() == Blocks.air && u.getMineResult(t) == item &&
            !(t.overlay().itemDrop == null ? t.floor() : t.overlay()).playerUnmineable;
    }

    void reset(){
        home = null;
        type = null;
        copper.tile = lead.tile = null;
        copper.work = lead.work = 0;
    }

    void update(Unit u, CoreBuild core, Menders.Threats danger){
        copper.assigned = lead.assigned = 0;
        if(u == null || core == null || !u.canMine() || !u.type.mineFloor ||
            state.rules.infiniteResources || core.team.rules().infiniteResources){
            reset();
            return;
        }
        if(home != core || type != u.type || state.tick >= refresh ||
            copper.tile != null && !legal(u,copper.tile,Items.copper) ||
            lead.tile != null && !legal(u,lead.tile,Items.lead)){
            home = core;
            type = u.type;
            refresh = state.tick + 90;
            copper.tile = lead.tile = null;
            int r = (int)Math.ceil((mineTransferRange + u.type.mineRange) / tilesize);
            for(int x = core.tileX()-r; x <= core.tileX()+r; x++){
                for(int y = core.tileY()-r; y <= core.tileY()+r; y++){
                    Tile t = world.tile(x,y);
                    if(t == null || t.block() != Blocks.air) continue;
                    Item i = t.drop();
                    if(i == Items.copper) copper.inspect(u,core,t,i,danger);
                    else if(i == Items.lead) lead.inspect(u,core,t,i,danger);
                }
            }
        }
        copper.demand(u,core,Items.copper);
        lead.demand(u,core,Items.lead);
    }

    int helpers(){
        // Recruit only for a useful period, avoid a seat for the last few items.
        return Math.min(SeatCapacity.capacity(0,0)-1,(int)((copper.work + lead.work) / hold));
    }

    Site choose(Unit u, CoreBuild core, Site previous){
        if(home != core || !u.canMine() || !u.offloadImmediately()) return null;
        boolean cu = copper.usable(u,core,Items.copper), pb = lead.usable(u,core,Items.lead);
        if(!cu && !pb) return null;
        // Idle pilots may still fill spare storage. Do not recruit for that surplus.
        float c = copper.work, p = lead.work;
        if(c == 0 && p == 0){
            c = core.storageCapacity - core.items.get(Items.copper);
            p = core.storageCapacity - core.items.get(Items.lead);
        }
        // Retain a productive assignment through small swings in costs or builder availability.
        if(previous == copper) c *= 1.2f;
        if(previous == lead) p *= 1.2f;
        Site choice = !pb || cu && c * (lead.assigned + 1) >= p * (copper.assigned + 1) ? copper : lead;
        choice.assigned++;
        return choice;
    }
}
