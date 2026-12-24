package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class AutoWire extends Game{
    static class Fault extends Algo{
        Building b;int calls;
        Fault(Building b){super("fault",1,"trip");this.b=b;on=true;}
        public void run(Board board){calls++;b.enabled=false;throw new IllegalStateException("fixture fault");}
        public void stop(){b.enabled=true;}
    }
    static void trip(HaulWire h)throws Exception{
        HaulAuto failing=new HaulAuto(){
            public void run(Board b){throw new IllegalStateException("test haul fault");}
        };
        var f=HaulAuto.class.getDeclaredField("man");f.setAccessible(true);f.set(failing,h.man);
        Auto.algos.clear();Auto.algos.add(failing);Auto.on=true;failing.on=true;
        for(int i=0;i<3;i++){Auto.tick();state.tick+=61;}
        Slice.finish(); // the round that trips may be cut off in the middle of tidying up; the game would go on ticking, so the fixture lets it end
        Auto.algos.clear();Auto.on=false;
    }
    static int fault(Building b,boolean manual){
        Fault a=new Fault(b);Auto.algos.clear();Auto.algos.add(a);Auto.on=true;
        for(int i=0;i<(manual?1:3);i++){Auto.tick();state.tick++;}
        if(manual)Auto.set(a,false);
        Auto.algos.clear();Auto.on=false;return a.calls;
    }
}
