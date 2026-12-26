package claudectl;

import arc.*;
import arc.graphics.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.net.*;

import static mindustry.Vars.control;
import static mindustry.Vars.headless;
import static mindustry.Vars.net;
import static mindustry.Vars.netServer;
import static mindustry.Vars.state;

/**
 * Whose hands the algorithms use. On a client that is the person's own player. On a dedicated server nobody sits there, so it is
 * a player of our own without a line to anybody: the core's unit, which flies, pays and builds like everybody else's.
 */
public class Seat{
    public static Player player;
    private static final Queue<BuildPlan> plans = new Queue<>();
    /** false: the seat stays empty, an admin sent it away */
    static boolean wanted = true;
    static boolean yielded;

    static Queue<BuildPlan> lastPlans(){
        return control != null ? control.input.lastPlans : plans;
    }

    /** On a client: the player object can be another one after a reset. */
    static void follow(){
        player = Vars.player;
        Events.run(Trigger.preDraw, () -> player = Vars.player);
        Events.on(ResetEvent.class, e -> player = Vars.player);
        Events.on(WorldLoadBeginEvent.class, e -> player = Vars.player);
    }

    static boolean seated(){
        return headless && player != null && player.isAdded();
    }

    static void tick(){
        if(!headless || !net.server() || !state.isGame()) return;
        if(Bench.now != null && !yielded && (!seated() || player.con == null)){
            Bench.lostSeat(1);
            return;
        }
        if(player != null && player.con != null && player.con.kicked && wanted){
            wanted = false;
            Bench.lostSeat(1);
            Auto.set(null, false);
            Log.warn("[claude-control] Copilot disconnected, algorithms off. See the server kick reason.");
        }
        if(!wanted){
            leave();
            return;
        }
        int room = SeatCapacity.available();
        if(room == 0){
            yieldSeat();
            return;
        }
        if(!seated()){
            boolean returning = yielded;
            sit();
            if(returning){
                SeatAudit.join(1,player);
                Bench.note("capacity restored");
            }
        }
        Swarm.reconcile(room);
    }

    private static void yieldSeat(){
        if(yielded) return;
        yielded = true;
        Swarm.reconcile(0);
        SeatAudit.retire(1,"capacity");
        if(seated()){
            Unit u = player.dead() ? null : player.unit();
            if(u != null){
                Plan.guard(u);
                for(BuildPlan q : u.plans) if(q != Pilot.assistPlan && Plan.owner(q) != null)
                    Pilot.waiting.addUnique(q);
                u.plans.clear();
                u.mineTile = null;
            }
            disconnect(player);
        }
        String why = "Copilot 已全部让位，服务器需保留一个空位，名额恢复后自动返回";
        Bench.note(why);
        Log.info(why);
        Call.sendMessage(why);
    }

    static void disconnect(Player p){
        if(!p.isAdded()) return;
        Unit u = p.dead() ? null : p.unit();
        if(u != null && u.spawnedByCore && u.stack.amount > 0){
            var core = u.closestCore();
            if(core != null && u.within(core,Vars.itemTransferRange) && Pilot.room(core,u.item(),u.stack.amount))
                Call.transferInventory(p,core);
            if(u.stack.amount > 0)
                Auto.log("swarm","capacity","could not return "+u.stack.amount+" "+u.item().name+" before leaving");
        }
        p.remove();
        if(u != null && u.isAdded() && u.spawnedByCore) Call.unitDespawn(u);
        Call.playerDisconnect(p.id);
    }

    /** The one who sits there exists from the start, so that nothing has to ask. */
    static void sit0(){
        if(player != null) return;
        player = create(1);
    }

    static Player create(int number){
        Player p = Player.create();
        p.name = "mindustry_copilot" + (number == 1 ? "" : "_" + number);
        p.color.set(Color.valueOf(number == 1 ? "d97757" : "61c5f5"));
        p.locale = "zh_CN";
        return p;
    }

    /** A local, in-process pilot cannot flood the server over the network.
     * Do not charge accelerated placement to a real-time network quota. */
    static final class LocalActions extends Ratekeeper{
        @Override public boolean allow(long spacing,int cap){ return true; }
    }

    /** Keep the gameplay cooldown for item deliveries in simulated milliseconds. */
    static final class SimulationRate extends Ratekeeper{
        private long previous=-1;
        @Override public boolean allow(long spacing,int cap){
            long now=(long)(state.tick*1000.0/60.0);
            if(previous<0 || now<previous || now-lastTime>spacing){
                occurences=0;
                lastTime=now;
            }
            previous=now;
            return ++occurences<=cap;
        }
        @Override public void reset(){
            super.reset();
            previous=-1;
        }
    }

    static void sit(){
        sit0();
        if(SeatCapacity.available() == 0){
            yieldSeat();
            return;
        }
        yielded = false;
        occupy(player, 1);
        plans.clear();
        wanted = true;
    }

    static void occupy(Player p, int number){
        String suffix = number == 1 ? "" : "-" + number;
        p.con = new NetConnection("seat" + suffix){
            @Override public void send(Object object, boolean reliable){}
            @Override public void close(){}
        };
        p.con.uuid = p.con.usid = "claude-seat" + suffix;
        p.con.player = p;
        p.reset();
        p.team(number == 1 ? netServer.assignTeam(p) : player.team());
        p.add();
        if(Bench.on && (Booth.on || Boolean.getBoolean("claudectl.fast"))){
            p.getInfo().rate=new LocalActions();
            p.itemDepositRate=new SimulationRate();
        }
    }

    static void leave(){
        yielded = false;
        Swarm.clear();
        if(player != null && player.isAdded()) player.remove();
    }
}
