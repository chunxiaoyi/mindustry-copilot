package exam.own;
import exam.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import static mindustry.Vars.*;
/** Ours. Two empty turrets, one load of ammo in the hand. */
public class Gunner extends Paper{
    Building[] t = new Building[2]; Unit foe;
    public void setup(Exam e){
        startMap(e, 900);
        e.hands.addItem(Items.graphite, 10);
        for(int i = 0; i < 2; i++){ int s = 2 * i - 1; t[i] = e.put(Blocks.duo, x + 9 * s, y, 0); add("deposit", "graphite", x + 9 * s, y, 0, "hand the carried graphite to the empty duo"); }
        lastX = x + (variant == 0 ? -15 : 15); lastY = y;
        order = "Defend the core. One dagger attacks from the marked tile at tick 300 and has to be dead by the end.";
        question(e, null, 1);
    }
    public void tick(Exam e){ if(e.tick == 300){ foe = UnitTypes.dagger.spawn(Team.crux, lastX * 8f, lastY * 8f); foe.controller(new AIController(){ @Override public void updateMovement(){ faceTarget(); } }); } }
    protected boolean act(Exam e, int i){ Unit u = e.hands; int n = t[i].acceptStack(Items.graphite, u.stack.amount, u); if(n <= 0) return false; Call.transferItemTo(u, Items.graphite, n, u.x, u.y, t[i]); return true; }
    public Exam.Mark mark(Exam e){ if(e.tick < until) return null; boolean p = foe.dead() && e.core.isValid(); return grade(p, p ? "clear" : "still there", "core", e.core.health); }
}
