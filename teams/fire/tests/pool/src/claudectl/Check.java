package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.*;
import rig.*;

import static mindustry.Vars.*;

/** Test helper, not part of the mod: water accepted only when it is there, units held only near the fire, belts taken only with proof. */
public class Check{
    static int bad;
    static void is(String what, boolean ok){ System.out.println((ok ? "ok   " : "FAIL ") + what); if(!ok) bad++; }
    static Object get(Object o, String f) throws Exception{ var x = o.getClass().getDeclaredField(f); x.setAccessible(true); return x.get(o); }
    static void run(int n){ for(int i = 0; i < n; i++){ Rig.tick(); Peek.tick(); Me.tick(); } }
    static Building core;

    static void fresh(){
        Rig.blank(200, 100, Blocks.darksand, 5);
        core = Rig.put(Blocks.coreFoundation, 20, 50, 0);
        Rig.play();
        for(var i : content.items()) core.items.set(i, 4000);
        Herd.reset(); Deed.reset();
        Me.join(UnitTypes.beta, core.x, core.y);
    }

    static Unit poly(float x, float y, UnitCommand c){
        Unit u = UnitTypes.poly.create(Team.sharded); u.set(x * 8, y * 8); u.add(); ((CommandAI)u.controller()).command(c); return u;
    }
    static UnitCommand does(Unit u){ return ((CommandAI)u.controller()).currentCommand(); }

    @SuppressWarnings("unchecked")
    static void water(String m) throws Exception{
        fresh();
        Firewatch g = new Firewatch(); Peek.set(g, Peek.crew());
        Hose.Spot s = new Hose.Spot(); s.block = (LiquidTurret)Blocks.wave; s.x = 40; s.y = 50;
        for(int x = 36; x <= 39; x++) s.plans.add(new BuildPlan(x, 50, 0, Blocks.conduit));
        s.plans.add(new BuildPlan(40, 50, 0, Blocks.wave));
        for(int x = 36; x <= 39; x++) if(!(m.equals("piece missing") && x == 38)) Rig.put(Blocks.conduit, x, 50, m.equals("turned") && x == 38 ? 2 : 0);
        Rig.put(Blocks.wave, 40, 50, 0);
        if(!m.equals("dry")) Rig.put(Blocks.liquidSource, 35, 50, 0).configureAny(Liquids.water);
        ((Seq<Hose.Spot>)get(g, "asked")).add(s);
        run(300);
        boolean early = Auto.board.get("fireguard:40,50") != null;
        run(900);
        boolean open = Auto.board.get("fireguard:40,50") != null, told = Auto.board.get("fireguard:40,50:dry") != null, wet = world.build(40, 50).liquids.currentAmount() > 1f;
        int rot = world.build(38, 50) == null ? -1 : world.build(38, 50).rotation;
        if(m.equals("right") || m.equals("piece missing")) is("water, " + m + ": done and quiet", wet && !open && !told && rot == 0);
        else{
            is("water, " + m + ": not taken for done, told, not turned back", early && !wet && told && rot == (m.equals("turned") ? 2 : 0));
            Log.info("@", Auto.board.get("fireguard:40,50:dry"));
            if(m.equals("turned")) world.build(38, 50).rotation = 0; else Rig.put(Blocks.liquidSource, 35, 50, 0).configureAny(Liquids.water);
            run(900);
            is("water, " + m + ": quiet again once somebody mended it", Auto.board.get("fireguard:40,50:dry") == null);
        }
    }

    static void hold(){
        fresh();
        for(Unit u : Groups.unit) if(u != player.unit()) u.remove();
        //a lost building far from the fire, big enough to last
        Team.sharded.data().plans.addLast(new Teams.BlockPlan(180, 50, (short)0, Blocks.thoriumReactor, null));
        Unit busy = poly(178, 50, UnitCommand.rebuildCommand), idle = null, other = null;
        Hold h = new Hold(); Peek.set(h);
        for(int i = 0; i < 90; i++) run(1);
        boolean working = busy.buildPlan() != null;
        Team.sharded.data().plans.clear();
        for(int i = 0; i < 60; i++){ Board.Need n = Auto.board.post("test", "fire1:hold", Board.Kind.HOLD, 60, 50, 80, 60, "x"); n.amount = 12; run(1); }
        is("hold: builds elsewhere, left alone", working && busy.buildPlan() != null && does(busy) == UnitCommand.rebuildCommand);
        //idle builders join whoever builds, however far away; here nobody does
        busy.remove(); world.tile(180, 50).remove();
        idle = poly(60, 50, UnitCommand.rebuildCommand); other = poly(62, 50, UnitCommand.rebuildCommand); Unit miner = poly(61, 52, UnitCommand.assistCommand);
        for(int i = 0; i < 60; i++){ Board.Need n = Auto.board.post("test", "fire1:hold", Board.Kind.HOLD, 60, 50, 80, 60, "x"); n.amount = 12; run(1); }
        is("hold: idle ones wait", does(idle) == UnitCommand.assistCommand && does(other) == UnitCommand.assistCommand);
        ((CommandAI)other.controller()).command(UnitCommand.moveCommand); ((CommandAI)other.controller()).commandPosition(new arc.math.geom.Vec2(400, 400)); other.lastCommanded = "friend";
        run(3);
        Auto.board.drop("fire1:hold"); run(60);
        is("hold: back to rebuilding afterwards", does(idle) == UnitCommand.rebuildCommand && Herd.held("hold").isEmpty());
        is("hold: a friend's order stands", does(other) == UnitCommand.moveCommand);
        is("hold: who assisted before still does", does(miner) == UnitCommand.assistCommand);
        h.stop(); h.stop();
    }

    static void belts(boolean proof) throws Exception{
        fresh();
        Douse d = new Douse(); Peek.set(d);
        Building gen = Rig.put(Blocks.combustionGenerator, 60, 50, 0);
        gen.items.add(Items.coal, 1);
        for(int x = 50; x < 60; x++){ Building b = Rig.put(Blocks.conveyor, x, 50, 0); b.lastAccessed = player.coloredName(); }
        run(2);
        for(int x = 50; x < 60; x++){ Building b = world.build(x, 50); b.handleStack(Items.coal, 1, null); if(proof) Deed.take(b, "fire"); }
        Douse.Site s = new Douse.Site("fire9"); s.x = 60; s.y = 50; s.tiles.add(60 + 50 * world.width()); s.near.add(gen);
        var m = Douse.class.getDeclaredMethod("starve", Board.class, Douse.Site.class); m.setAccessible(true); m.invoke(d, Auto.board, s);
        is("belts " + (proof ? "with proof: three are taken out" : "that only carry our name: none taken, told instead"), proof ? s.cut.size == 3 : s.cut.isEmpty() && Auto.board.get("fire9:feed") != null);
        if(!proof) return;
        //somebody put a wall where one of them was: it isn't built over
        world.tile(s.cut.first().x, 50).setBlock(Blocks.copperWall, Team.sharded, 0);
        for(BuildPlan c : s.cut) if(world.build(c.x, 50).block == Blocks.conveyor) world.tile(c.x, 50).remove();
        s.out = true;
        var p = Douse.class.getDeclaredMethod("putBack", Board.class, Douse.Site.class); p.setAccessible(true); p.invoke(d, Auto.board, s);
        is("belts: the two empty places are put back, the wall stays", Auto.board.get("fire9:back") != null && Auto.board.get("fire9:back").plans.size == 2);
    }

    public static void main(String[] a) throws Exception{
        Rig.boot("/tmp/check-" + ProcessHandle.current().pid());
        for(String m : new String[]{"right", "piece missing", "turned", "dry"}) water(m);
        hold();
        belts(false); belts(true);
        System.out.println(bad == 0 ? "all ok" : bad + " failed");
        System.exit(0);
    }
}
