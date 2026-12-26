package claudectl;

import arc.math.geom.*;
import mindustry.ai.*;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.net.Packets.*;
import mindustry.type.*;

import static mindustry.Vars.*;

/**
 * Stands before the game's own Call on a server. A client sends a request and a server that refuses it only shrugs; called straight
 * on the server the refusal is an exception in the middle of the game loop and takes the whole server down. Here it is a shrug again.
 */
public class Call extends mindustry.gen.Call{
    static int refused;

    private static void ask(Runnable r){
        try{
            r.run();
        }catch(ValidateException e){
            refused++;
        }
    }

    public static void adminRequest(Player p, AdminAction a, Object o){
        ask(() -> mindustry.gen.Call.adminRequest(p, a, o));
    }

    public static void commandUnits(Player p, int[] ids, Building b, Unit u, Vec2 at, boolean queue, boolean last){
        ask(() -> mindustry.gen.Call.commandUnits(p, ids, b, u, at, queue, last));
    }

    public static void setUnitCommand(Player p, int[] ids, UnitCommand c){
        ask(() -> mindustry.gen.Call.setUnitCommand(p, ids, c));
    }

    public static void setUnitStance(Player p, int[] ids, UnitStance s, boolean on){
        ask(() -> mindustry.gen.Call.setUnitStance(p, ids, s, on));
    }

    public static void tileConfig(Player p, Building b, Object o){
        ask(() -> mindustry.gen.Call.tileConfig(p, b, o));
    }

    public static void requestItem(Player p, Building b, Item i, int n){
        ask(() -> mindustry.gen.Call.requestItem(p, b, i, n));
    }

    public static void transferInventory(Player p, Building b){
        ask(() -> mindustry.gen.Call.transferInventory(p, b));
    }

    public static void unitControl(Player p, Unit u){
        ask(() -> mindustry.gen.Call.unitControl(p, u));
    }

    public static void unitClear(Player p){
        ask(() -> mindustry.gen.Call.unitClear(p));
    }

    public static void dropItem(float angle){
        ask(() -> {
            if(headless) mindustry.input.InputHandler.dropItem(Seat.player, angle);
            else mindustry.gen.Call.dropItem(angle);
        });
    }

    public static void sendChatMessage(String s){
        ask(() -> mindustry.gen.Call.sendChatMessage(s));
    }
}
