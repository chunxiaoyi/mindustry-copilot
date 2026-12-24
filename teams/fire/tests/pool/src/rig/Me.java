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
        join(type, x, y, Team.sharded);
    }

    public static void join(UnitType type, float x, float y, Team team){
        silentControl();
        Vars.player = Player.create();
        player.name = "me";
        player.team(team);
        Unit u = type.create(team);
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

    /** with a player the game's logic variables ask the client's music player what it plays; an empty one says nothing */
    static void silentControl(){
        if(control != null) return;
        try{
            var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            var u = (sun.misc.Unsafe)f.get(null);
            var c = (mindustry.core.Control)u.allocateInstance(mindustry.core.Control.class);
            c.sound = (mindustry.audio.SoundControl)u.allocateInstance(mindustry.audio.SoundControl.class);
            Vars.control = c;
        }catch(Exception e){
            throw new RuntimeException(e);
        }
    }
}
