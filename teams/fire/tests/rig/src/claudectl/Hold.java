package claudectl;

import arc.struct.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/** While something burns, units that rebuild by themselves would feed the fire: they help our own unit instead until it is out. */
public class Hold extends Algo{
    private boolean holding;
    /** what each unit did before, given back afterwards */
    private final IntMap<UnitCommand> was = new IntMap<>();

    public Hold(){
        super("hold", 20, "keeps rebuilding units out of a fire and lets them help with the turrets");
    }

    @Override
    public void reset(){
        holding = false;
        was.clear();
    }

    @Override
    public void stop(){
        if(!holding) return;
        ObjectMap<UnitCommand, Seq<Unit>> back = new ObjectMap<>();
        for(Unit u : Herd.held(name)) back.get(was.get(u.id, UnitCommand.rebuildCommand), Seq::new).add(u);
        for(var e : back){
            Herd.command(e.value, e.key);
            for(Unit u : e.value) Herd.release(u, name);
        }
        holding = false;
        was.clear();
    }

    @Override
    public void run(Board board){
        if(board.all(Board.Kind.HOLD).isEmpty()){
            stop();
            return;
        }
        for(Unit u : player.team().data().units){
            if(was.containsKey(u.id) || !(u.controller() instanceof CommandAI ai) || ai.currentCommand() != UnitCommand.rebuildCommand || !u.type.commands.contains(UnitCommand.assistCommand)) continue;
            if(Herd.claim(u, name, Herd.FIX, "waiting for a fire to end")) was.put(u.id, UnitCommand.rebuildCommand);
        }
        Seq<Unit> l = Herd.held(name);
        if(l.isEmpty()) return;
        holding = true;
        Herd.command(l, UnitCommand.assistCommand);
    }

    @Override
    public String line(){
        return holding ? was.size + " rebuilding units wait for a fire to end" : null;
    }
}
