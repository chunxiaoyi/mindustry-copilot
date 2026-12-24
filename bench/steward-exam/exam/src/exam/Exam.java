package exam;

import arc.math.*;
import arc.struct.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;

import java.util.*;

import static mindustry.Vars.*;

/** The world of one question and the hands to change it with. */
public class Exam{
    public Desk desk;
    public record Mark(boolean pass, String why, Map<String, Object> numbers){}
    /** what the friend asked for: something finished at a place by a time, or an item (then block is null) */
    public record Ask(String words, Item item, int amount, Block block, int x, int y, int rot, int deadline){}
    /** "can't be done in time": which item is short, by how much, how many ticks later it would work (-1: never) */
    public record Said(int at, Item shortOf, int by, int later){}

    public Building core;
    public Unit hands;
    public Ask ask;
    public int tick;
    public Rand rand;
    public final Map<String, String> v;
    public final Seq<Said> said = new Seq<>();
    private Building power;

    Exam(Map<String, String> v, long seed){
        this.v = v;
        rand = new Rand(seed * 104729 + 3);
    }

    /** an empty field with a core, no waves; for a real map load it with MapIO.createMap and world.loadMap */
    public void field(int w, int h, Block coreBlock, int cx, int cy){
        logic.reset();
        Rules r = new Rules();
        r.waves = false; r.waveTimer = false; r.canGameOver = false; r.defaultTeam = Team.sharded; r.waveTeam = Team.crux;
        r.loadout = ItemStack.list(); r.fog = false; r.fire = true;
        state.rules = r;
        world.loadGenerator(w, h, tiles -> {
            for(int x = 0; x < w; x++) for(int y = 0; y < h; y++) tiles.set(x, y, new Tile(x, y, Blocks.stone, Blocks.air, Blocks.air));
            tiles.get(cx, cy).setBlock(coreBlock, Team.sharded, 0);
        });
        state.rules = r;
        core = Team.sharded.core();
        logic.play();
        state.rules.canGameOver = false;
        core.items.clear();
        hands = UnitTypes.nova.spawn(Team.sharded, core.x - 16 * 8f, core.y - 4 * 8f); //reaches 27 tiles
        hands.controller(new AIController(){ @Override public void updateUnit(){ } });
        hands.updateBuilding = true;
    }

    /** puts a block down at once, for the examiner only */
    public Building put(Block b, int x, int y, int rot){
        world.tile(x, y).setBlock(b, Team.sharded, rot);
        return world.build(x, y);
    }

    /** endless power, for questions that aren't about power */
    public void feed(Building b){
        if(power == null) power = put(Blocks.powerSource, 1, 1, 0);
        if(b.power == null || b.power.links.contains(power.pos())) return;
        power.power.links.addUnique(b.pos());
        b.power.links.addUnique(power.pos());
        power.power.graph.addGraph(b.power.graph);
    }

    /** orders a building, paid from the core bit by bit as in the real game */
    public void build(Block b, int x, int y, int rot){
        hands.addBuild(new BuildPlan(x, y, rot, b));
    }

    public boolean stands(Block b, int x, int y){
        Building t = world.build(x, y);
        return t != null && t.block == b && t.team == Team.sharded;
    }

    public void cannot(Item shortOf, int by, int later){
        said.add(new Said(tick, shortOf, by, later));
    }
}
