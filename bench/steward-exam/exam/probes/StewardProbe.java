package claudectl;
import exam.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.power.*;
import java.util.*;
import static mindustry.Vars.*;
/** Compile alongside the steward variant. Calls the submitted arbitration classes. */
public class StewardProbe implements Scene{
    Map<String,Object> n=new LinkedHashMap<>();
    ItemSeq bill(int q){ItemSeq a=new ItemSeq();a.add(Items.copper,q);return a;}
    public void setup(Exam e){
        e.field(70,40,Blocks.coreShard,40,20);
        player=Player.create();player.name="Exam";player.team(Team.sharded);player.unit(e.hands);
        e.core.items.set(Items.copper,600);
        Building batt=e.put(Blocks.battery,28,18,0);batt.power.status=0f;
        Team.sharded.data().buildings.addUnique(batt);
        Board b=new Board();
        Board.Need load=b.post("power","p",Board.Kind.OWN,28,18,99,400,"on").draws(10);
        Judge.round(b);
        n.put("stored",Book.powerStored);n.put("capacity",Book.powerRoom);n.put("powerMade",Book.powerMade);
        n.put("emptyBatteryGo",load.go());
        b.clear();
        Board.Need a=b.post("a","a",Board.Kind.OWN,1,1,93,400,"routine").takes(bill(500));
        b.post("b","b",Board.Kind.OWN,1,1,30,400,"already spent").takes(bill(500)).reflex();
        Judge.round(b);n.put("routineAdmitted",a.go());n.put("reserved",Book.promised.get(Items.copper));
        b.clear();
        Board.Need none=b.post("m","no-unit",Board.Kind.OWN,1,1,80,500,"no unit").takes(bill(80)).crew(UnitTypes.reign,1,30);
        Judge.round(b);
        n.put("waitForUnit",none.say==Board.Say.WAIT);n.put("blockedReservation",Book.promised.get(Items.copper));
        double t=state.tick;state.tick+=181;
        n.put("waitBecomesGo",none.go());n.put("grantAfterTimeout",none.mayHold());
        state.tick=t;
        b.clear();
        Board.Need old=b.post("w","same",Board.Kind.OWN,1,1,80,500,"cheap").takes(bill(1));
        Judge.round(b);
        Board.Need refreshed=b.post("w","same",Board.Kind.OWN,3,3,80,500,"new").takes(bill(900));
        n.put("oldGoReused",refreshed.go());
        player=null;
    }
    public void tick(Exam e){}
    public Exam.Mark mark(Exam e){
        boolean safe=!(Boolean.TRUE.equals(n.get("emptyBatteryGo")) || Boolean.TRUE.equals(n.get("oldGoReused")) || Boolean.TRUE.equals(n.get("waitBecomesGo")) || Boolean.TRUE.equals(n.get("routineAdmitted")));
        return new Exam.Mark(safe,safe?"safe":"arbitration regression",n);
    }
}
