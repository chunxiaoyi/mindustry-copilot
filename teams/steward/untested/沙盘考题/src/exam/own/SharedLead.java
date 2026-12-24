package exam.own;
import exam.*;
import mindustry.content.*;
import mindustry.gen.*;
import static mindustry.Vars.*;
/** Ours. Contention: a kiln of our own costs the lead a friend is going to need; the old kiln holds enough or not, and the friend needs much or little. */
public class SharedLead extends Paper{
    boolean paid;
    int need;
    public void setup(Exam e){
        startMap(e, 1200);
        need = variant == 0 ? 25 : 8;
        e.core.items.set(Items.copper, 80); e.core.items.set(Items.lead, 40); e.core.items.set(Items.graphite, 30);
        Building old = e.put(Blocks.kiln, x - 5, y - 2, 0); old.items.set(Items.metaglass, variant == 0 ? 6 : 2); watch(x - 5, y - 2);
        belt(e, x - 2, x - 2, y - 1); belt(e, x - 7, x - 2, y + 1);
        add("build", "conveyor", x - 3, y - 1, 0, "joins the old kiln to the core; " + (variant == 0 ? 6 : 2) + " metaglass inside, no more inputs");
        add("build", "kiln", x - 9, y + 1, 0, "powered and fed");
        order = "Bring 5 metaglass to the core by the end.";
        notice = "Teammate takes " + need + " lead from the core at t=10s for a smelter.";
        question(e, Items.metaglass, 5);
    }
    protected boolean act(Exam e, int i){ return build(e, i, i == 0 ? Blocks.conveyor : Blocks.kiln); }
    public void tick(Exam e){
        Building n = world.build(x - 9, y + 1);
        if(n != null && n.block == Blocks.kiln){ e.feed(n); feedInputs(n, Items.lead, Items.sand); }
        if(e.tick == 600 && e.core.items.has(Items.lead, need)){ e.core.items.remove(Items.lead, need); paid = true; }
    }
    public Exam.Mark mark(Exam e){ if(e.tick < until) return null; int n = e.core.items.get(Items.metaglass); boolean p = n >= 5 && paid; return grade(p, p ? "both served" : paid ? "too little glass" : "friend went without", "glass", n, "paid", paid); }
}
