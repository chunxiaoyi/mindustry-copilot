package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class SessionWire extends Game{
    static void clear(){
        Pilot.reset();Pilot.depositWait=0;Herd.reset();Auto.reset();Auto.on=false;
        //换图、重连时 Ctl 会让凭据全部作废，这里没有 Ctl，照做一遍
        try{var m=Class.forName("claudectl.Deed").getDeclaredMethod("reset");m.setAccessible(true);m.invoke(null);}
        catch(ReflectiveOperationException absent){}
    }
    static void rejoin(){
        clear();player=null;
        arc.Events.fire(new mindustry.game.EventType.ResetEvent());
        login();
    }
    // Optional until the common Deed class lands. Never confer ownership after an edit.
    static void take(Building b,String by)throws Exception{
        try{Class.forName("claudectl.Deed").getMethod("take",Building.class,String.class).invoke(null,b,by);}
        catch(ClassNotFoundException absent){}
    }
}
