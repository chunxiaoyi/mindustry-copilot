package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class HerdWire extends Game{
    static boolean take(Unit u){return Herd.claim(u,"mine",5,"test");}
    static void send(Unit u){Herd.move(Seq.with(u),400,240);}
}
