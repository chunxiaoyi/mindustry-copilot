package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class CmdWire extends Game{
    static final class Recorder extends mindustry.net.Net{
        Seq<Object> packets=new Seq<>();
        Recorder(){super(null);}
        public boolean active(){return true;}
        public boolean client(){return true;}
        public boolean server(){return false;}
        public void send(Object p,boolean reliable){packets.add(p);}
    }
    static String runLine(String s){
        Ctl.Batch b=new Ctl.Batch(s);
        try{Cmd.run(b,s);b.look();return b.out.toString();}
        catch(CmdError denied){return "denied "+denied.getMessage();}
    }
    static void say(String s){
        try{NetCtl.say(new Ctl.Batch(""),s);}catch(CmdError rejected){}
    }
}
