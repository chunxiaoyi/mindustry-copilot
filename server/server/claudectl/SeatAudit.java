package claudectl;

import mindustry.gen.Player;
import mindustry.game.Team;
import mindustry.net.NetConnection;
import arc.util.serialization.JsonValue;
import arc.util.serialization.JsonWriter;
import static mindustry.Vars.*;

/** Bench-only ledger. Player life and unit life have different boundaries. */
final class SeatAudit{
    private static final java.util.TreeMap<Integer,Slot> live = new java.util.TreeMap<>();
    private static JsonValue history;
    private static Team team;
    private static int failed;
    private static String reason;

    private static final class Slot{
        final Player pilot;
        final NetConnection connection;
        final int number;
        final long start = (long)state.tick;
        int unit = -1, lives, completed;
        float x, y, flown;

        Slot(int number, Player pilot){
            this.number = number;
            this.pilot = pilot;
            connection = pilot.con;
        }

        String failure(){
            if(pilot.con == null || pilot.con != connection) return "connection";
            if(pilot.con.kicked) return "kicked";
            if(!pilot.isAdded()) return "removed";
            if(pilot.team() != team) return "team";
            if(number == 1 && (!Seat.wanted || pilot != Seat.player)) return "leader";
            return null;
        }

        void sample(){
            if(pilot.dead()){
                unit = -1;
                return;
            }
            var body = pilot.unit();
            if(unit != body.id){
                unit = body.id;
                lives++;
            }else flown += body.dst(x, y) / tilesize;
            x = body.x;
            y = body.y;
        }

        JsonValue row(String exit){
            var o = new JsonValue(JsonValue.ValueType.object);
            o.addChild("seat", new JsonValue(number));
            o.addChild("start", new JsonValue(start));
            o.addChild("end", new JsonValue((long)state.tick));
            o.addChild("exit", new JsonValue(exit));
            o.addChild("lives", new JsonValue(lives));
            o.addChild("flown", new JsonValue(Math.round(flown)));
            o.addChild("built", new JsonValue(completed));
            return o;
        }
    }

    static void start(){
        live.clear();
        history = new JsonValue(JsonValue.ValueType.array);
        team = Seat.player.team();
        reason = "";
        failed = 0;
        if(Seat.seated()) join(1,Seat.player);
    }

    static void join(int n, Player p){
        if(history != null) live.put(n,new Slot(n, p));
    }

    static void built(Player p){
        if(history != null && p != null) for(Slot s : live.values()) if(s.pilot == p) s.completed++;
    }

    static void retire(int n){
        retire(n,"shrink");
    }

    static void retire(int n,String exit){
        Slot slot = live.remove(n);
        if(history == null || slot == null) return;
        check(slot);
        history.addChild(slot.row(failed == n ? reason : exit));
    }

    private static void check(Slot s){
        if(failed != 0) return;
        String why = s.failure();
        if(why != null){
            failed = s.number;
            reason = why;
        }
    }

    static int invalid(boolean movement){
        if(history == null) return 0;
        for(Slot s : live.values()){
            check(s);
            if(movement && failed == 0) s.sample();
        }
        return failed;
    }

    static String end(){
        if(history == null) return "[]";
        invalid(false);
        for(Slot s : live.values())
            history.addChild(s.row(s.number == failed ? reason : "end"));
        var finished = history;
        history = null;
        live.clear();
        return finished.toJson(JsonWriter.OutputType.json);
    }
}
