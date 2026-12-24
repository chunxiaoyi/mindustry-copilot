package exam.own;
import exam.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.input.*;
import static mindustry.Vars.*;
/** Ours. Handing over: a friend collects from one of two containers; one belt has to be turned towards the right one, the other has to go on feeding the core. */
public class Pickup extends Paper{
    Building[] gate = new Building[2], box = new Building[2];
    int got;
    public void setup(Exam e){
        startMap(e, 800);
        for(int i = 0; i < 2; i++){
            int row = y + (2 * i - 1);
            belt(e, x - 14, x - 2, row);
            gate[i] = world.build(x - 7, row);
            box[i] = e.put(Blocks.container, x - 7, row + (i == 0 ? -2 : 1), 0); watch(box[i].tileX(), box[i].tileY());
            for(int j = 0; j < 7; j++) world.build(x - 8 - j, row).handleStack(Items.silicon, 1, null);
            add("rotate", "conveyor", x - 7, row, i == 0 ? 3 : 1, "divert to the container");
        }
        lastX = box[variant].tileX(); lastY = box[variant].tileY();
        order = "Teammate collects 5 silicon from the marked container at tick 600. The core needs 5 silicon as well.";
        question(e, Items.silicon, 5);
    }
    protected boolean act(Exam e, int i){ InputHandler.rotateBlock(null, gate[i], i == 1); return true; }
    public void tick(Exam e){ if(e.tick == 600) got = box[variant].items.get(Items.silicon); }
    public Exam.Mark mark(Exam e){ if(e.tick < until) return null; int n = e.core.items.get(Items.silicon); boolean p = got >= 5 && n >= 5; return grade(p, p ? "handed over" : "missing", "box", got, "core", n); }
}
