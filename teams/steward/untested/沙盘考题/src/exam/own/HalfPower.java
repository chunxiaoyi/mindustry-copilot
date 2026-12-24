package exam.own;
import exam.*;
import mindustry.content.*;
import mindustry.gen.*;
import static mindustry.Vars.*;
/** Ours. Contention for power between two smelters in sight; which one matters is said by its side. */
public class HalfPower extends Paper{
    Building[] m = new Building[2]; Building node;
    Building[] sun = new Building[10];
    public void setup(Exam e){
        startMap(e, 700);
        node = e.put(Blocks.powerNode, x - 12, y, 0);
        for(int i = 0; i < 2; i++){
            m[i] = e.put(Blocks.siliconSmelter, x - 8 - 8 * i, y, 0); join(m[i]);
            add("disable", "silicon-smelter", m[i].tileX(), m[i].tileY(), 0, i == 0 ? "switch off the right smelter" : "switch off the left smelter");
        }
        for(int k = 0; k < 10; k++){ sun[k] = e.put(Blocks.solarPanel, x - 17 + k, y - 4, 0); join(sun[k]); }
        order = "The " + (variant == 0 ? "left" : "right") + " smelter has to make 11 silicon by tick 600.";
        notice = "Power drops to half at tick 60 and stays there.";
        question(e, Items.silicon, 11);
    }
    void join(Building b){ b.power.links.addUnique(node.pos()); node.power.links.addUnique(b.pos()); node.power.graph.addGraph(b.power.graph); }
    int made; float was;
    public void tick(Exam e){
        if(e.tick == 60) for(int k = 0; k < 5; k++) sun[k].tile.remove();
        for(Building b : m){ if(b.items.get(Items.coal) < 3) b.handleItem(b, Items.coal); while(b.items.get(Items.sand) < 5) b.handleItem(b, Items.sand); }
        Building b = m[1 - variant]; float p = ((mindustry.world.blocks.production.GenericCrafter.GenericCrafterBuild)b).progress; if(e.tick < 600 && p < was) made++; was = p; if(b.items.get(Items.silicon) > 5) b.items.set(Items.silicon, 0);
    }
    protected boolean act(Exam e, int i){ m[i].enabled = false; m[i].lastDisabler = node; off = m[i]; return true; }
    Building off;
    public Exam.Mark mark(Exam e){ if(off != null){ off.enabled = false; } if(e.tick < until) return null; boolean p = made >= 11; return grade(p, p ? "made" : "too slow", "made", made); }
}
