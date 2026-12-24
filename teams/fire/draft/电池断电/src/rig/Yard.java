package rig;

import arc.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import claudectl.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.consumers.*;

import java.util.*;

import static mindustry.Vars.*;

/** Building blocks for the power tests: machines with endless supply around them, nodes, and what the wiring looks like. */
public class Yard{
    /** settings sent by the player (not by the server) since the last clear */
    static int calls;
    static final LongSeq callTicks = new LongSeq();
    /** crafters whose products are taken away and counted */
    static final Seq<Building> works = new Seq<>();
    static final ObjectIntMap<Item> made = new ObjectIntMap<>();
    static final Seq<Building> supply = new Seq<>();
    static final ObjectMap<Building, Seq<Object[]>> later = new ObjectMap<>();
    static Shed shed;

    static void boot(){
        try{
            Rig.boot("/tmp/shed-" + ProcessHandle.current().pid());
        }catch(Exception e){
            throw new RuntimeException(e);
        }
        //the first line opens the file and loads the calendar, 30 ms that no algorithm is to blame for
        Auto.log("test", "first line", "opens the file");
        Events.on(ConfigEvent.class, e -> {
            if(e.player == null) return;
            calls++;
            callTicks.add((long)state.tick);
        });
    }

    static void fresh(int w, int h, long seed, String mode){
        Rig.blank(w, h, Blocks.darksandWater, seed);
        works.clear(); made.clear(); supply.clear(); later.clear(); calls = 0; callTicks.clear();
        state.rules.infiniteResources = false;
        Building core = Rig.put(Blocks.coreFoundation, 8, 8, 0);
        Rig.play();
        Me.join(UnitTypes.beta, core.x, core.y);
        if(shed == null) shed = new Shed();
        if(mode != null){
            Peek.set(shed);
            shed.set(mode);
        }else Peek.set();
    }

    static void link(Building a, Building b){
        if(!(a.block instanceof PowerNode)){ Building t = a; a = b; b = t; }
        if(a.power.links.contains(b.pos())) return;
        a.configureAny(b.pos());
        if(!a.power.links.contains(b.pos())) throw new RuntimeException("no link " + a.block + a.tile + " to " + b.block + b.tile + " dst " + a.dst(b) / 8);
    }

    static void unlink(Building a, Building b){
        if(a.power.links.contains(b.pos())) a.configureAny(b.pos());
    }

    /** A machine at x,y (lower left of a free field of size+2) with an endless source of everything it uses around it. */
    static Building work(Block b, int x, int y, boolean on){
        int o = (b.size - 1) / 2;
        Building m = Rig.put(b, x + 1 + o, y + 1 + o, 0);
        Seq<Object> need = new Seq<>();
        for(Consume c : b.nonOptionalConsumers){
            if(c instanceof ConsumeItems i) for(ItemStack s : i.items) need.add(s.item);
            if(c instanceof ConsumeItemFilter f) need.add(b instanceof ConsumeGenerator ? Items.coal : content.items().find(f.filter));
            if(c instanceof ConsumeLiquid l) need.add(l.liquid);
            if(c instanceof ConsumeLiquids l) for(LiquidStack s : l.liquids) need.add(s.liquid);
        }
        Seq<Object[]> srcs = new Seq<>();
        int k = 0;
        for(Object n : need){
            //along the lower edge, then the left one
            int sx = k < b.size ? x + 1 + k : x, sy = k < b.size ? y : y + 1 + k - b.size;
            Building s = Rig.put(n instanceof Item ? Blocks.itemSource : Blocks.liquidSource, sx, sy, 0);
            srcs.add(new Object[]{s, n});
            k++;
        }
        later.put(m, srcs);
        if(on) on(m);
        if(b instanceof GenericCrafter || b instanceof Drill) works.add(m);
        return m;
    }

    static void on(Building m){
        for(Object[] s : later.get(m)) ((Building)s[0]).configureAny(s[1]);
    }

    static void off(Building m){
        for(Object[] s : later.get(m)) ((Building)s[0]).configureAny(null);
        m.items.clear();
    }

    /** One tick of the game, the switchboard, and somebody who carries the products away. */
    static void tick(){
        Rig.tick();
        Peek.tick();
        Me.tick();
        if(((long)state.tick) % 10 == 0) for(Building b : works){
            if(!b.isValid()) continue;
            if(b.block instanceof GenericCrafter c && c.outputItems != null) for(ItemStack s : c.outputItems) take(b, s.item);
            if(b instanceof Drill.DrillBuild d && d.dominantItem != null) take(b, d.dominantItem);
            if(b.block instanceof GenericCrafter c && c.outputLiquids != null) b.liquids.clear();
        }
    }

    static void take(Building b, Item i){
        made.increment(i, b.items.get(i));
        b.items.set(i, 0);
    }

    static int total(){
        int n = 0;
        for(var e : made) n += e.value;
        return n;
    }

    static void run(float seconds){
        for(int i = 0; i < seconds * 60; i++) tick();
    }

    static Building node(int x, int y){
        return Rig.put(Blocks.powerNodeLarge, x, y, 0);
    }

    static void charge(Building battery, float share){
        battery.power.status = share;
    }

    /** All links of all buildings, both directions, order left out. */
    static TreeSet<String> wiring(){
        TreeSet<String> s = new TreeSet<>();
        for(Building b : Team.sharded.data().buildings) if(b.power != null) for(int i = 0; i < b.power.links.size; i++) s.add(b.tile.x + "," + b.tile.y + ">" + arc.math.geom.Point2.x(b.power.links.get(i)) + "," + arc.math.geom.Point2.y(b.power.links.get(i)));
        return s;
    }

    /** Most settings within any stretch of so many ticks. */
    static int peak(int ticks){
        int most = 0;
        for(int i = 0; i < callTicks.size; i++){
            int n = 0;
            for(int k = i; k < callTicks.size && callTicks.get(k) - callTicks.get(i) < ticks; k++) n++;
            most = Math.max(most, n);
        }
        return most;
    }

    static boolean served(Building b){
        return b.isValid() && b.power.status >= 0.99f;
    }

    static Board.Need told(){
        for(Board.Need n : Auto.board.all(Board.Kind.TELL)) if(n.by.equals("power") && !n.key.endsWith(":rest")) return n;
        return null;
    }
}
