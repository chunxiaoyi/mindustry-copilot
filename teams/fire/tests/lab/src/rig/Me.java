package rig;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;

import static mindustry.Vars.*;

/** A player's unit without a person: flies to what it has to build and builds it at the normal speed and price. */
public class Me{
    public static void join(UnitType type, float x, float y){
        Vars.player = Player.create();
        player.name = "me";
        player.team(Team.sharded);
        Unit u = type.create(Team.sharded);
        u.set(x, y);
        u.add();
        player.unit(u);
        player.set(x, y);
        player.add();
    }

    /** every tick: towards the first plan until it is in reach */
    public static void tick(){
        if(player == null || player.dead()) return;
        Unit u = player.unit();
        u.updateBuilding = true;
        if(u.plans.isEmpty()) return;
        var p = u.buildPlan();
        float d = Mathf.dst(u.x, u.y, p.drawx(), p.drawy());
        if(d > u.type.buildRange - 40f){
            Vec2 v = new Vec2(p.drawx() - u.x, p.drawy() - u.y).limit(u.speed());
            u.movePref(v);
        }
        player.set(u);
    }

    /** stand-in for the unit commander: while anybody asks for HOLD, builders help instead of rebuilding */
    public static void command(Seq<Unit> builders, UnitCommand c){
        for(Unit u : builders) if(u.isValid() && u.controller() instanceof CommandAI ai && ai.currentCommand() != c) ai.command(c);
    }
}
