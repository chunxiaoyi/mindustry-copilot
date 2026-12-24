package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class PilotWire extends Game{
    static void drop(){Pilot.dropOff(me);}
    static void serve(){Pilot.restock(me);}
    static void deliver(Building b){Pilot.jobs.add(Pilot.put(b));}
    static void pair(Building from,Building to){Pilot.jobs.add(Pilot.take(from,Items.copper,2));deliver(to);}
    // Desktop Pilot.tick also drives control.input. Pump its queue without a GUI.
    static boolean step(){
        if(Pilot.jobs.isEmpty())return true;
        Pilot.Job j=Pilot.jobs.first(); j.age++;
        if(j.tick(me))Pilot.jobs.remove(0);
        return Pilot.jobs.isEmpty();
    }
    static boolean failed(){return Pilot.lastFail!=null;}
    static void runJobs(){for(int i=0;i<20;i++){boolean done=step();ticks(2);if(done)break;}}
}
