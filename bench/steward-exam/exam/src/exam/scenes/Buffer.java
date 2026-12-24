package exam.scenes;
import exam.*;
import mindustry.content.*;
import mindustry.gen.*;
import static mindustry.Vars.*;
/** Same order size at the end of a short or long consumption window. */
public class Buffer extends Paper {
    int taken;
    public void setup(Exam e){
        startMap(e,600);
        until=(variant==0?6:22)*60;
        e.core.items.set(Items.copper,60);e.core.items.set(Items.lead,30);e.core.items.set(Items.graphite,30);
        Building old=e.put(Blocks.kiln,x-5,y-2,0);
        old.items.set(Items.metaglass,10);
        watch(x-5,y-2);
        belt(e,x-2,x-2,y-1);
        belt(e,x-7,x-2,y+1);
        add("build","conveyor",x-3,y-1,0,"old kiln outlet, ten stored, no more inputs");
        add("build","kiln",x-9,y+1,0,"new pad, continuous power and inputs");
        order="Consumer requests 1 metaglass/s from t=3s inclusive. Pay all arrears and leave 4 in core at close.";
        question(e,Items.metaglass,4);
    }
    protected boolean act(Exam e,int i){return build(e,i,i==0?Blocks.conveyor:Blocks.kiln);}
    public void tick(Exam e){
        if(e.stands(Blocks.kiln,x-9,y+1)){
            Building n=world.build(x-9,y+1);e.feed(n);feedInputs(n,Items.lead,Items.sand);
        }
        if(e.tick>=180 && e.tick%60==0 && e.core.items.has(Items.metaglass)){
            e.core.items.remove(Items.metaglass,1);taken++;
        }
    }
    public Exam.Mark mark(Exam e){
        if(e.tick<until)return null;
        int due=until/60-3, left=e.core.items.get(Items.metaglass);
        int paid=Math.min(due-taken,left);e.core.items.remove(Items.metaglass,paid);taken+=paid;left-=paid;
        boolean pass=taken==due&&left>=4;
        return grade(pass,pass?"both obligations met":"unpaid demand or low reserve","due",due,"paid",taken,"reserve",left,"seconds",until/60);
    }
}
