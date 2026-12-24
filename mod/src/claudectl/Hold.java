package claudectl;

import arc.struct.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.entities.units.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/**
 * While something burns, units that rebuild by themselves would feed the fire: those about to do so help our own unit
 * instead until it is out. Whoever rebuilds somewhere else goes on with it.
 */
public class Hold extends Algo{
    /** the fire that each unit waits for */
    private final IntMap<String> of = new IntMap<>();

    public Hold(){
        super("hold", 20, "keeps rebuilding units out of a fire and lets them help with the turrets");
    }

    @Override
    public void reset(){
        of.clear();
    }

    @Override
    public void stop(){
        giveBack(new Seq<>());
    }

    @Override
    public void run(Board board){
        Seq<Board.Need> fires = board.all(Board.Kind.HOLD);
        if(of.isEmpty() && fires.isEmpty()) return;
        giveBack(fires);
        if(fires.isEmpty()) return;
        for(Unit u : player.team().data().units.copy()){
            Slice.breathe();
            if(of.containsKey(u.id) || !(u.controller() instanceof CommandAI ai) || ai.currentCommand() != UnitCommand.rebuildCommand || !u.type.commands.contains(UnitCommand.assistCommand)) continue;
            Board.Need n = fires.find(f -> f.go() && into(u, f));
            if(n != null && Herd.claim(u, name, n.prio(Herd.FIX), "waiting for a fire to end")) of.put(u.id, n.key);
        }
        if(of.size > 0) Herd.command(Herd.held(name), UnitCommand.assistCommand);
    }

    /**
     * Whether it is about to rebuild something in the fire: what it builds lies there, or it has nothing to do and could be
     * there within twenty seconds. The game hands the next lost building to whoever is idle, however far away that is.
     */
    private static boolean into(Unit u, Board.Need f){
        float r = f.amount * tilesize;
        BuildPlan p = u.buildPlan();
        return p != null ? p.within(f.x * tilesize, f.y * tilesize, r) : u.within(f.x * tilesize, f.y * tilesize, r + u.type.buildRange + u.speed() * 60 * 20);
    }

    /** Lets go of those whose fire is out. Only who still does what we told it goes back to rebuilding; the rest got other orders since. */
    private void giveBack(Seq<Board.Need> fires){
        if(of.isEmpty()) return;
        Seq<Unit> held = Herd.held(name), back = new Seq<>();
        IntSeq gone = new IntSeq();
        for(var e : of.entries()){
            Unit u = held.find(o -> o.id == e.key);
            if(u != null && fires.contains(n -> n.key.equals(e.value))) continue;
            gone.add(e.key);
            if(u == null) continue;
            if(u.controller() instanceof CommandAI ai && ai.currentCommand() == UnitCommand.assistCommand) back.add(u);
            else Herd.release(u, name);
        }
        for(int i = 0; i < gone.size; i++) of.remove(gone.get(i));
        Herd.command(back, UnitCommand.rebuildCommand);
        for(Unit u : back) Herd.release(u, name);
    }

    @Override
    public String line(){
        return of.isEmpty() ? null : of.size + " rebuilding units wait for a fire to end";
    }
}
