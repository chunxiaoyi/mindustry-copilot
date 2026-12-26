package claudectl;

import arc.struct.*;
import mindustry.gen.*;
import mindustry.world.blocks.power.*;

import static mindustry.Vars.*;

/**
 * Too little power makes everything slow at once, the guns and the pumps of the power plant too, and then there is even less.
 * So a part goes dark on purpose, the part that is worth least for its power, and comes back when there is enough again. Only
 * laser links are cut, and only of machines that hang on nothing else, so nobody behind them loses anything.
 */
final class Shed extends Algo{
    /** what we cut off, and from which node */
    private final Seq<Building[]> dark = new Seq<>();
    private final IntFloatMap short_ = new IntFloatMap(), plenty = new IntFloatMap();

    Shed(){
        super("shed", 60, "when the power runs short, turns off what is worth least for it, and on again later");
        on = false;
    }

    @Override
    public void reset(){
        dark.clear();
        short_.clear();
        plenty.clear();
    }

    @Override
    public void stop(){
        for(Building[] d : dark) if(d[0].isValid() && d[1].isValid()) Wire.want(d[0], d[1], true);
        dark.clear();
    }

    @Override
    public String line(){
        return dark.isEmpty() ? null : dark.size + " dark: " + dark.toString(", ", d -> d[1].block.name + "@" + d[1].tile.x + "," + d[1].tile.y);
    }

    /** The one node a machine hangs on, null when it is joined to others in any other way. */
    private static Building node(Building b){
        Seq<Building> l = b.getPowerConnections(new Seq<>());
        return l.size == 1 && l.first().block instanceof PowerNode && Wire.linked(l.first(), b) ? l.first() : null;
    }

    @Override
    public void run(Board board){
        dark.removeAll(d -> !d[0].isValid() || !d[1].isValid());
        ObjectSet<PowerGraph> seen = new ObjectSet<>();
        for(Building b : player.team().data().buildings) if(b.power != null && b.power.graph.consumers.size + b.power.graph.producers.size > 1 && seen.add(b.power.graph)) look(b.power.graph);
    }

    private void look(PowerGraph g){
        int id = g.getID();
        float made = g.getLastPowerProduced() * 60f, wants = g.getLastPowerNeeded() * 60f, room = g.getLastCapacity(), left = room <= 0 ? 0 : g.getLastPowerStored() / room;
        boolean lacks = wants > made * 1.02f && left < 0.1f;
        short_.put(id, lacks ? short_.get(id, 0f) + 1 : 0);
        plenty.put(id, !lacks && (left > 0.5f || wants < made * 0.95f) ? plenty.get(id, 0f) + 1 : 0);
        if(short_.get(id, 0f) >= 5){
            short_.put(id, 0);
            Seq<Building> l = new Seq<>();
            for(Building b : g.consumers) if(Worth.draws(b) > 0 && Worth.rank(b) < Float.MAX_VALUE && Deed.holds(b) && node(b) != null) l.add(b);
            l.sort(Worth::rank);
            float miss = wants - made;
            int n = 0;
            StringBuilder who = new StringBuilder();
            for(Building b : l){
                if(miss <= 0) break;
                miss -= Worth.draws(b);
                Building at = node(b);
                Wire.want(at, b, false);
                dark.add(new Building[]{at, b});
                n++;
                who.append(n == 1 ? "" : ", ").append(b.block.name).append('@').append(b.tile.x).append(',').append(b.tile.y);
            }
            if(n > 0) Auto.log(name, Math.round(made) + " power for " + Math.round(wants), "turned off " + n + ": " + who);
        }else if(plenty.get(id, 0f) >= 10 && dark.any()){
            //the one that is worth most comes back first, when its power is there
            float spare = made - wants + (left > 0.9f ? made * 0.05f : 0);
            Building[] back = null;
            for(Building[] d : dark) if(d[0].power.graph == g && d[1].block.consPower.usage * 60f <= spare && (back == null || Worth.rank(d[1]) > Worth.rank(back[1]))) back = d;
            if(back == null) return;
            plenty.put(id, 0);
            dark.remove(back, true);
            Wire.want(back[0], back[1], true);
            Building b = back[1];
            Auto.log(name, "power enough again", "turned on " + b.block.name + "@" + b.tile.x + "," + b.tile.y);
        }
    }
}
