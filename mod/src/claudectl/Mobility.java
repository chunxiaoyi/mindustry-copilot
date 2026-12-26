package claudectl;

import mindustry.ai.Pathfinder;
import mindustry.type.UnitType;
import mindustry.world.Tile;

/** Movement is independent of which ammunition can hit the target. A ground
 * bullet can hit a ship, but a ground route says nothing about that ship. */
enum Mobility{
    foot(1,Pathfinder.costGround),
    legs(2,Pathfinder.costLegs),
    ship(4,Pathfinder.costNaval),
    hover(8,Pathfinder.costHover),
    air(16,Pathfinder.costNone);

    final int bit, cost;
    static final int surface=foot.bit|legs.bit|ship.bit|hover.bit;

    Mobility(int bit,int cost){
        this.bit=bit;
        this.cost=cost;
    }

    static Mobility of(UnitType t){
        if(t.flying) return air;
        if(t.naval || t.flowfieldPathType==Pathfinder.costNaval) return ship;
        if(t.flowfieldPathType==Pathfinder.costLegs || t.allowLegStep && t.legPhysicsLayer) return legs;
        if(t.flowfieldPathType==Pathfinder.costHover) return hover;
        return foot;
    }

    /** Static terrain, ignoring destructible structures. Terrain reachability
     * is only an upper bound. It cannot certify a route is under fire. */
    boolean terrain(Tile t){
        if(t==null) return false;
        if(this==air) return true;
        if(this==legs) return !t.legSolid();
        if(t.solid() && t.build==null) return false;
        return this==ship ? t.floor().isLiquid : this==hover || !t.floor().isDeep();
    }
}
