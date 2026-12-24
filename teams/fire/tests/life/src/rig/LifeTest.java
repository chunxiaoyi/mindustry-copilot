package rig;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import claudectl.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;

import static mindustry.Vars.*;

/** Checks of claudectl.Lifeline against the real game logic. */
public class LifeTest{
    static final Board board = Auto.board;
    static Lifeline life;
    static int ok, bad;
    static CoreHolder core = new CoreHolder();

    static class CoreHolder{ Building b; }

    static void check(String name, boolean good, Object seen){
        if(good) ok++; else bad++;
        System.out.println((good ? "ok   " : "FAIL ") + name + (good ? "" : "   got: " + seen));
    }

    static void map(int w, int h){
        Rig.blank(w, h, Blocks.darksandTaintedWater, 7);
        core.b = Rig.put(Blocks.coreFoundation, 5, h - 6, 0);
        Rig.play();
        for(Item i : content.items()) core.b.items.set(i, 9000);
        Me.join(UnitTypes.alpha, 5 * 8, (h - 6) * 8);
        LifePeek.clear(board);
        LifePeek.calm();
        life.reset();
    }

    static void ticks(int n){
        for(int i = 0; i < n; i++){
            Rig.tick();
            if(i % 20 == 19) round();
        }
    }

    static void round(){
        LifePeek.tidy(board);
        life.run(board);
    }

    static Seq<Board.Need> builds(){ return board.all(Board.Kind.BUILD); }
    static Seq<Board.Need> tells(){ return board.all(Board.Kind.TELL); }

    static String show(){
        StringBuilder s = new StringBuilder();
        for(Board.Need n : board.all(null)){
            s.append("[").append(n.key).append(" ").append(n.kind).append(" u").append(n.urgency).append("/").append(board.urgency(n)).append(" after ").append(n.after).append(" '").append(n.what).append("'");
            for(BuildPlan p : n.plans) s.append(" ").append(p.block.name).append("@").append(p.x).append(",").append(p.y);
            s.append("] ");
        }
        return s.length() == 0 ? "nothing on the board" : s.toString();
    }

    /** the plans of the only BUILD need are exactly these, in this order */
    static boolean only(Building... gone){
        return builds().size == 1 && same(builds().first(), gone);
    }

    static boolean same(Board.Need n, Building... gone){
        if(n.plans.size != gone.length) return false;
        for(int i = 0; i < gone.length; i++){
            BuildPlan p = n.plans.get(i);
            if(p.block != gone[i].block || p.x != gone[i].tile.x || p.y != gone[i].tile.y || p.block.rotate && p.rotation != gone[i].rotation) return false;
        }
        return true;
    }

    /** as if a builder finished it: same calls as the game makes */
    static void raise(BuildPlan p){
        Tile t = world.tile(p.x, p.y);
        Build.beginPlace(null, p.block, Team.sharded, p.x, p.y, p.rotation, p.config);
        ConstructBlock.constructed(t, p.block, null, (byte)p.rotation, Team.sharded, p.config);
    }

    static void raiseAll(){
        for(Board.Need n : builds()) for(BuildPlan p : n.plans.copy()) if(world.build(p.x, p.y) == null) raise(p);
    }

    /** as if a player had taken it down */
    static void takeDown(int x, int y){
        Block b = world.build(x, y).block;
        if(!(b instanceof ConstructBlock)) Build.beginBreak(player.unit(), Team.sharded, x, y);
        ConstructBlock.deconstructFinish(world.tile(x, y), b instanceof ConstructBlock ? ((ConstructBlock.ConstructBuild)world.build(x, y)).current : b, player.unit());
    }

    static void link(Building a, Building b){ a.configureAny(b.pos()); }

    static boolean fills(Building turret, int secs){
        turret.liquids.clear();
        for(int i = 0; i < secs * 60; i++){
            Rig.tick();
            if(i % 20 == 19) round();
            if(turret.liquids.currentAmount() > 1f){
                round();
                return true;
            }
        }
        return false;
    }

    static Seq<Building> pipe(Block b, int x1, int x2, int y){
        Seq<Building> l = new Seq<>();
        for(int x = x1; x <= x2; x++) l.add(Rig.put(b, x, y, 0));
        return l;
    }

    static void pumps(int x, int y){
        for(int i = 0; i < 3; i++) Rig.put(Blocks.mechanicalPump, x - i, y, 0);
        //pumps don't hand on to each other, so all three have to touch the line
    }

    public static void main(String[] a) throws Exception{
        Rig.boot("/tmp/life-" + ProcessHandle.current().pid());
        life = new Lifeline();
        Auto.log("test", "first line", "opens the file"); //the first one costs 40 ms, whoever writes it
        if(a.length > 0 && a[0].equals("timing")){
            timing();
            System.exit(0);
        }
        lines();
        bridges();
        sources();
        branches();
        power();
        people();
        crew();
        LifeFuzz.run(a.length > 0 ? Integer.parseInt(a[0]) : 250, a.length > 1 ? Integer.parseInt(a[1]) : 1);
        LifeFuzz.grids(a.length > 0 ? Integer.parseInt(a[0]) : 250, a.length > 1 ? Integer.parseInt(a[1]) : 1);
        plant();
        timing();
        System.out.println(ok + " ok, " + bad + " FAIL");
        System.exit(bad == 0 ? 0 : 1);
    }

    static void lines(){
        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        Seq<Building> l = pipe(Blocks.conduit, 11, 30, 10);
        Building w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(600);
        check("line whole: no need", board.all(null).isEmpty() && w.liquids.currentAmount() > 0.5f, show());
        l.get(8).kill();
        round();
        check("line cut in the middle: that piece, urgency 45, found in the next round", only(l.get(8)) && builds().first().urgency == 45, show());
        Board.Need first = builds().first();
        ticks(200);
        check("same need object after ten seconds of refreshing", builds().size == 1 && builds().first() == first, show());
        raiseAll();
        round();
        check("rebuilt: need gone", board.all(null).isEmpty(), show());
        check("rebuilt: water arrives in the turret", fills(w, 30), w.liquids.currentAmount());
        check("still no need after that", board.all(null).isEmpty(), show());

        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 50, 10);
        w = Rig.put(Blocks.wave, 51, 10, 0);
        ticks(600);
        l.get(30).kill(); l.get(5).kill(); l.get(17).kill();
        round();
        check("three gaps in 40 tiles: all three, source side first", only(l.get(5), l.get(17), l.get(30)), show());
        raise(builds().first().plans.first());
        round();
        check("one of three back: same need with two pieces left", only(l.get(17), l.get(30)), show());
        raiseAll();
        check("three gaps closed: water arrives, need gone", fills(w, 40) && board.all(null).isEmpty(), show());

        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.platedConduit, 11, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(600);
        l.get(3).kill(); l.get(4).kill();
        round();
        check("plated conduit: two pieces", only(l.get(3), l.get(4)), show());
        raiseAll();
        check("plated conduit rebuilt: water arrives, need gone", fills(w, 30) && board.all(null).isEmpty(), show());

        //a router beside a plated conduit gives it nothing, a conduit does
        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 15, 9, 0);
        pipe(Blocks.platedConduit, 14, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        LifePeek.wait(w, "fire:x");
        ticks(300);
        check("pump beside a plated conduit is no source", w.liquids.currentAmount() < 0.1f && tells().size == 1, show());
        Rig.put(Blocks.mechanicalPump, 20, 8, 0);
        Rig.put(Blocks.conduit, 20, 9, 1);
        ticks(80);
        check("conduit into its side is one", fills(w, 30) && board.all(null).isEmpty(), show());

        //junction
        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        pipe(Blocks.conduit, 11, 19, 10);
        Building j = Rig.put(Blocks.liquidJunction, 20, 10, 0);
        pipe(Blocks.conduit, 21, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(600);
        j.kill();
        round();
        check("junction lost", only(j), show());
        raiseAll();
        check("junction rebuilt: water arrives, need gone", fills(w, 30) && board.all(null).isEmpty(), show());
    }

    static void bridges(){
        for(int which = 0; which < 3; which++){
            map(80, 40);
            Rig.put(Blocks.mechanicalPump, 10, 10, 0);
            pipe(Blocks.conduit, 11, 15, 10);
            Building s = Rig.put(Blocks.bridgeConduit, 16, 10, 0), e = Rig.put(Blocks.bridgeConduit, 19, 10, 0);
            link(s, e);
            pipe(Blocks.conduit, 20, 30, 10);
            Building w = Rig.put(Blocks.wave, 31, 10, 0);
            ticks(600);
            String name = which == 0 ? "bridge start lost" : which == 1 ? "bridge end lost" : "both bridge pieces lost";
            if(which != 1) s.kill();
            if(which != 0) e.kill();
            round();
            check(name, which == 0 ? only(s) : which == 1 ? only(e) : only(s, e), show());
            raiseAll();
            check(name + ", rebuilt: water arrives, need gone", fills(w, 30) && board.all(null).isEmpty(), show());
        }
    }

    static void sources(){
        map(80, 40);
        Building p = Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        Seq<Building> l = pipe(Blocks.conduit, 11, 30, 10);
        Building w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(600);
        p.kill();
        round();
        check("pump lost", only(p), show());
        raiseAll();
        check("pump rebuilt: water arrives, need gone", fills(w, 30) && board.all(null).isEmpty(), show());
        Building p2 = Rig.put(Blocks.mechanicalPump, 16, 9, 0);
        Rig.tick();
        world.build(10, 10).kill();
        round();
        check("one of two pumps lost: still fed, no need", board.all(null).isEmpty(), show());
        p2.kill(); l.get(2).kill();
        round();
        check("both pumps and a piece behind one lost: the nearer way with one piece", only(p2), show());

        //tank
        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 19, 10);
        Building t = Rig.put(Blocks.liquidTank, 21, 10, 0);
        pipe(Blocks.conduit, 23, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(300);
        t.liquids.set(Liquids.water, 1500);
        l.get(4).kill();
        round();
        check("tank still full: urgency 30 and how long it lasts", only(l.get(4)) && builds().first().urgency == 30 && builds().first().what.contains("tank lasts 7"), show());
        t.liquids.clear();
        round();
        ticks(100);
        check("tank empty: urgency 45", only(l.get(4)) && builds().first().urgency == 45, show());
        t.kill();
        round();
        check("tank lost too: both, source side first", only(l.get(4), t), show());
        raiseAll();
        check("tank and piece rebuilt: need gone", board.all(null).isEmpty() || roundEmpty(), show());
    }

    static boolean roundEmpty(){ round(); return board.all(null).isEmpty(); }

    static void branches(){
        map(80, 60);
        Rig.put(Blocks.mechanicalPump, 10, 20, 0);
        Seq<Building> l = pipe(Blocks.conduit, 11, 19, 20);
        Building r = Rig.put(Blocks.liquidRouter, 20, 20, 0);
        Seq<Building> up = new Seq<>(), down = new Seq<>();
        for(int i = 1; i <= 8; i++){ up.add(Rig.put(Blocks.conduit, 20, 20 + i, 1)); down.add(Rig.put(Blocks.conduit, 20, 20 - i, 3)); }
        Building w1 = Rig.put(Blocks.wave, 20, 29, 0), w2 = Rig.put(Blocks.wave, 20, 10, 0);
        ticks(900);
        check("router with two branches: both have water", w1.liquids.currentAmount() > 0.5f && w2.liquids.currentAmount() > 0.5f && board.all(null).isEmpty(), show());
        r.kill();
        round();
        check("router with two branches lost: one need, one piece, two turrets", only(r) && builds().first().what.contains("2 wave turrets"), show());
        up.get(3).kill(); down.get(5).kill(); l.get(1).kill();
        round();
        boolean one = builds().size == 1 && builds().first().plans.size == 4;
        ObjectSet<Integer> seen = new ObjectSet<>();
        if(one) for(BuildPlan p : builds().first().plans) seen.add(Point2.pack(p.x, p.y));
        check("pieces in the trunk and both branches: one need, four pieces, none twice, trunk first", one && seen.size == 4 && builds().first().plans.first().x == 12 && builds().first().plans.get(1).block == Blocks.liquidRouter, show());
        raiseAll();
        round();
        up.get(3).tile.build.kill(); down.get(5).tile.build.kill();
        round();
        check("only the branches cut: two needs with one piece each", builds().size == 2 && builds().allMatch(n -> n.plans.size == 1) && builds().get(0).plans.first().y != builds().get(1).plans.first().y, show());
        raiseAll();
        check("all rebuilt: water in both, no need", fills(w1, 40) && fills(w2, 40) && board.all(null).isEmpty(), show());

        //two waves on one line
        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 30, 10);
        Building rr = Rig.put(Blocks.liquidRouter, 31, 10, 0);
        w1 = Rig.put(Blocks.wave, 32, 10, 0);
        w2 = Rig.put(Blocks.wave, 30, 11, 0);
        ticks(900);
        l.get(6).kill(); l.get(12).kill();
        round();
        check("two waves on one line: one need", only(l.get(6), l.get(12)) && builds().first().what.contains("2 wave turrets"), show());
        String key = builds().first().key;
        LifePeek.wait(w2, "fire:1");
        board.post("fire", "fire:1", Board.Kind.TELL, 40, 10, 80, 100000, "fire");
        round();
        check("a fire waits for one of them: base 60, after it, 80 altogether, same need", builds().size == 1 && builds().first().key.equals(key) && builds().first().urgency == 60 && "fire:1".equals(builds().first().after) && board.urgency(builds().first()) == 80, show());
    }

    /** solar panels far off, a chain of nodes, a rotary pump, a line, a wave */
    static Building[] powered(boolean phase){
        map(100, 60);
        Building sun = Rig.put(Blocks.rtgGenerator, 5, 20, 0);
        sun.items.add(Items.thorium, 10);
        Building n1 = Rig.put(Blocks.powerNode, 8, 20, 0), n2 = Rig.put(Blocks.powerNode, 13, 20, 0);
        link(n1, sun); link(n1, n2);
        Building p, w;
        if(phase){
            p = Rig.put(Blocks.mechanicalPump, 15, 26, 0);
            pipe(Blocks.conduit, 16, 16, 26);
            Building s = Rig.put(Blocks.phaseConduit, 17, 26 - 2, 0);
            Rig.put(Blocks.conduit, 17, 26, 3); Rig.put(Blocks.conduit, 17, 25, 3);
            Building e = Rig.put(Blocks.phaseConduit, 27, 24, 0);
            link(s, e); link(n2, s);
            w = Rig.put(Blocks.wave, 28, 24, 0);
            ticks(900);
            return new Building[]{sun, n1, n2, p, w, s, e};
        }
        p = Rig.put(Blocks.rotaryPump, 17, 20, 0);
        link(n2, p);
        pipe(Blocks.conduit, 19, 30, 20);
        w = Rig.put(Blocks.wave, 31, 20, 0);
        ticks(600);
        return new Building[]{sun, n1, n2, p, w};
    }

    static void power(){
        Building[] b = powered(false);
        check("rotary pump on a node: water, no need", b[4].liquids.currentAmount() > 0.5f && board.all(null).isEmpty(), show());
        b[2].kill();
        ticks(20);
        check("only node of the pump lost: one need for the node, waits for nothing", only(b[2]) && builds().first().after == null, show());
        LifePeek.wait(b[4], "fire:2");
        board.post("fire", "fire:2", Board.Kind.TELL, 40, 10, 77, 100000, "fire");
        round();
        check("with a fire: the power need waits for the fire", only(b[2]) && "fire:2".equals(builds().first().after) && board.urgency(builds().first()) == 77, show());
        raiseAll();
        check("node rebuilt: pump runs, water arrives, need gone", fills(b[4], 20) && builds().isEmpty(), show());

        b = powered(false);
        b[1].kill(); b[2].kill();
        ticks(20);
        check("two nodes lost: both, grid side first", only(b[1], b[2]), show());
        //in reverse: the second node doesn't know the first one any more, unless the plan tells it
        BuildPlan one = builds().first().plans.get(0), two = builds().first().plans.get(1);
        raise(two); raise(one);
        check("rebuilt in the wrong order: linked all the same", fills(b[4], 20) && builds().isEmpty(), show());

        for(int order = 0; order < 4; order++){
            b = powered(false);
            if(order % 2 == 0){ b[3].kill(); b[2].kill(); }else{ b[2].kill(); b[3].kill(); }
            LifePeek.wait(b[4], "fire:3");
            board.post("fire", "fire:3", Board.Kind.TELL, 40, 10, 90, 100000, "fire");
            ticks(20);
            Board.Need water = builds().find(n -> n.plans.contains(p -> p.block == Blocks.rotaryPump)), pow = builds().find(n -> n.plans.contains(p -> p.block == Blocks.powerNode));
            if(order < 2) check("pump and node lost (" + (order == 0 ? "pump" : "node") + " first): two needs, fire > water > power, 90 for all", builds().size == 2 && water != null && pow != null && "fire:3".equals(water.after) && water.key.equals(pow.after) && water.urgency == 60 && board.urgency(water) == 90 && board.urgency(pow) == 90, show());
            if(water == null || pow == null) continue;
            Seq<BuildPlan> l = new Seq<>();
            if(order < 2) l.addAll(water.plans).addAll(pow.plans); else l.addAll(pow.plans).addAll(water.plans);
            for(BuildPlan p : l) raise(p);
            check("  rebuilt " + (order < 2 ? "pump" : "node") + " first: water arrives, needs gone", fills(b[4], 20) && builds().isEmpty(), show());
        }

        b = powered(false);
        b[0].kill();
        ticks(20);
        check("the generator itself lost", only(b[0]), show());

        b = powered(true);
        check("phase conduit with power: water, no need", b[4].liquids.currentAmount() > 0.5f && board.all(null).isEmpty(), show());
        b[2].kill();
        ticks(20);
        check("phase conduit without power: need for the node", only(b[2]), show());
        b[5].kill();
        ticks(20);
        check("phase conduit start lost as well: water need and power need after it", builds().size == 2 && builds().contains(n -> n.plans.size == 1 && n.plans.first().block == Blocks.phaseConduit) && builds().contains(n -> n.after != null && n.plans.first().block == Blocks.powerNode), show());
        raiseAll();
        check("phase conduit and node rebuilt: water arrives, needs gone", fills(b[4], 30) && builds().isEmpty(), show());

        //two batteries with a diode between them, only the far one is charged
        map(100, 60);
        Building sun = Rig.put(Blocks.rtgGenerator, 4, 20, 0);
        sun.items.add(Items.thorium, 10);
        Building b1 = Rig.put(Blocks.battery, 6, 20, 0), di = Rig.put(Blocks.diode, 7, 20, 0), b2 = Rig.put(Blocks.battery, 8, 20, 0);
        Building p = Rig.put(Blocks.rotaryPump, 9, 20, 0);
        pipe(Blocks.conduit, 11, 20, 20);
        Building w = Rig.put(Blocks.wave, 21, 20, 0);
        ticks(1200);
        boolean ran = w.liquids.currentAmount() > 0.5f;
        di.kill();
        b2.power.status = 0;
        ticks(60);
        check("diode lost, battery behind it empty: need for the diode", ran && only(di), show());

        //power is there but no piece is missing: nothing to build
        b = powered(false);
        b[0].tile.remove();
        LifePeek.wait(b[4], "fire:4");
        ticks(200);
        check("power gone with nothing destroyed: told once, no BUILD", builds().isEmpty() && tells().size == 1 && tells().first().what.contains("no power"), show());
    }

    static void people(){
        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        Seq<Building> l = pipe(Blocks.conduit, 11, 30, 10);
        Building w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(300);
        takeDown(18, 10);
        boolean never = true;
        for(int i = 0; i < 95; i++){ ticks(20); never &= builds().isEmpty(); }
        check("a player took a piece down: never asked for", never, show());
        check("  instead told once: no water line, urgency 25", tells().size == 1 && tells().first().urgency == 25 && tells().first().what.equals("wave turret has no water line"), show());
        board.drop(tells().first().key);
        ticks(400);
        check("  told once means once", board.all(null).isEmpty(), show());

        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(300);
        l.get(7).kill();
        round();
        Build.beginPlace(null, Blocks.conduit, Team.sharded, 18, 10, 0, null);
        round();
        check("somebody is rebuilding it: still in the need", only(l.get(7)), show());
        takeDown(18, 10);
        never = Team.sharded.data().plans.size == 1; //the game's list still has it
        for(int i = 0; i < 20; i++){ ticks(20); never &= builds().isEmpty(); }
        check("a player took the half built piece down, the list still has it: never asked for", never, show());

        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(300);
        l.get(7).kill();
        raise(new BuildPlan(18, 10, 0, Blocks.battery));
        never = true;
        for(int i = 0; i < 20; i++){ ticks(20); never &= builds().isEmpty(); }
        check("replaced by another block: never asked for", never, show());
        world.build(18, 10).kill();
        ticks(20);
        check("  nor when that block is lost in turn", builds().isEmpty(), show());

        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(300);
        l.get(7).kill();
        raise(new BuildPlan(18, 10, 0, Blocks.liquidRouter));
        round();
        check("replaced by a router that carries the water: no need", board.all(null).isEmpty(), show());

        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(300);
        l.get(7).kill(); l.get(9).kill();
        round();
        Team.sharded.data().plans.clear();
        ticks(100);
        check("list cleared: own memory still knows", only(l.get(7), l.get(9)), show());
        double t = state.tick;
        state.tick += 60 * 60 * 10 + 5;
        ticks(100);
        check("forgotten after ten minutes", builds().isEmpty(), show());

        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(300);
        l.get(7).kill();
        round();
        mindustry.input.InputHandler.deletePlans(player, new int[]{Point2.pack(18, 10)});
        ticks(100);
        check("a player wiped the ghost away: not asked for", builds().isEmpty(), show());

        //only in the list: destroyed before the mod was there
        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(300);
        l.get(7).kill();
        life.reset();
        ticks(20);
        check("destroyed before the start, only the game's list has it", only(l.get(7)), show());

        //upgrade by a player: a hole for a moment, nobody else's business
        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(300);
        for(int x = 14; x < 20; x++) Build.beginPlace(null, Blocks.pulseConduit, Team.sharded, x, 10, 0, null);
        ticks(100);
        check("pieces being upgraded: nothing asked, nothing told", board.all(null).isEmpty(), show());

        //slag on purpose
        map(80, 40);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        w.liquids.add(Liquids.slag, 8);
        ticks(2400);
        check("wave that is fed slag: left alone", board.all(null).isEmpty(), show());

        //a real unit builds what the need says
        map(80, 40);
        Rig.put(Blocks.mechanicalPump, 10, 10, 0);
        l = pipe(Blocks.conduit, 11, 15, 10);
        Building s = Rig.put(Blocks.bridgeConduit, 16, 10, 0), e = Rig.put(Blocks.bridgeConduit, 19, 10, 0);
        link(s, e);
        pipe(Blocks.conduit, 20, 30, 10);
        w = Rig.put(Blocks.wave, 31, 10, 0);
        ticks(600);
        l.get(4).kill(); s.kill(); e.kill();
        round();
        boolean three = builds().size == 1 && builds().first().plans.size == 3;
        if(three) for(BuildPlan p : builds().first().plans) player.unit().addBuild(p.copy());
        int secs = 0;
        for(; secs < 60 && !board.all(null).isEmpty(); secs++) for(int i = 0; i < 3; i++){ for(int k = 0; k < 20; k++){ Me.tick(); Rig.tick(); } round(); }
        check("built by a real unit from the need's plans: need gone, water arrives", three && board.all(null).isEmpty() && fills(w, 30), show());
    }

    /** the mod's own Crew takes the needs, nobody else builds */
    static void crew(){
        for(int grows = 0; grows < 2; grows++){
            Building[] b = powered(false);
            Building p1 = world.build(22, 20), p2 = world.build(27, 20);
            Algo crew = LifePeek.crew();
            LifePeek.wait(b[4], "fire:9");
            board.post("fire", "fire:9", Board.Kind.TELL, 40, 10, 80, 1000000, "fire");
            p1.kill();
            if(grows == 0){ p2.kill(); b[3].kill(); b[2].kill(); }
            int t = 0;
            for(; t < 120 * 60 && (t < 60 || !builds().isEmpty()); t++){
                if(grows == 1 && t == 25) p2.kill();
                if(t % 20 == 0){ round(); crew.run(board); }
                Me.tick();
                Rig.tick();
            }
            if(grows == 0) check("the mod's own Crew builds line, pump and node: needs gone, water arrives (after " + t / 60 + " s)", builds().isEmpty() && fills(b[4], 30), show());
            else System.out.println("     a second piece lost while Crew works on the first: closed after " + t / 60 + " s");
        }
    }

    static void plant(){
        Rig.blank(150, 150, Blocks.darksandTaintedWater, 11);
        core.b = Rig.put(Blocks.coreFoundation, 110, 40, 0);
        Rig.play();
        for(Item i : content.items()) core.b.items.set(i, 9000);
        Me.join(UnitTypes.alpha, 110 * 8, 40 * 8);
        LifePeek.clear(board);
        LifePeek.calm();
        life.reset();
        Plant.build(60, 60);
        Main.waves(60, 60, "six");
        int seen = 0;
        String what = "";
        for(int i = 0; i < 900; i++){
            for(int k = 0; k < 20; k++) Rig.tick();
            round();
            if(!board.all(null).isEmpty()){ seen++; what = show(); }
        }
        check("healthy plant with six waves for five minutes: never a need", seen == 0 && life.line().startsWith("6 water turrets, all"), seen + " rounds, " + what + " " + life.line());
    }

    /** 5000 buildings, 40 waves on 8 long lines */
    static void timing(){
        map(300, 300);
        Seq<Seq<Building>> trunks = new Seq<>();
        Seq<Building> turrets = new Seq<>();
        for(int k = 0; k < 8; k++){
            int y = 20 + k * 30;
            Rig.put(Blocks.mechanicalPump, 20, y, 0);
            Seq<Building> t = new Seq<>();
            for(int x = 21; x < 171; x++){
                boolean r = x % 30 == 20;
                t.add(Rig.put(r ? Blocks.liquidRouter : Blocks.pulseConduit, x, y, 0));
                if(r) turrets.add(Rig.put(Blocks.wave, x, y + 1, 0));
            }
            trunks.add(t);
        }
        Seq<Building> others = new Seq<>();
        for(int i = 0; others.size + trunks.sumf(t -> t.size) + turrets.size < 5000; i++) others.add(Rig.put(i % 7 == 0 ? Blocks.battery : i % 5 == 0 ? Blocks.powerNode : Blocks.titaniumConveyor, 180 + i % 100, 10 + i / 100 * 2, 0));
        for(int i = 0; i < 30; i++) for(int k = 0; k < 20; k++){ Rig.tick(); if(k == 0) round(); }
        System.out.println("     buildings " + Team.sharded.data().buildings.size + ", turrets " + turrets.size + ", " + life.line());

        double healthy = measure(300, null);
        Rand r = new Rand(5);
        //things keep breaking all over the base, lines included, and nobody rebuilds
        float[] worst = {0};
        double busy = measure(300, () -> {
            for(int i = 0; i < 2; i++){ Building b = others.random(r); if(b != null && b.isValid()) b.kill(); }
            if(r.chance(0.1)){ Building b = trunks.random(r).random(r); if(b.isValid()) b.kill(); }
        });
        String then0 = life.line() + ", " + builds().size + " needs";
        //every line broken at once
        for(Seq<Building> t : trunks) for(int i = 0; i < 5; i++){ Building b = t.random(r); if(b.isValid()) b.kill(); }
        double all = measure(300, null);
        System.out.println("     one round on average (worst): healthy " + ms(healthy, 0) + ", under fire " + ms(busy, 1) + ", all 8 lines broken " + ms(all, 2) + "   (" + then0 + ")");
        check("timing: under 3 ms on average in all three", healthy < 3 && busy < 3 && all < 3, healthy + " " + busy + " " + all);

        //the worst case for the power side: rotary pumps, every node in front of them gone, 400 other power pieces gone as well
        map(300, 300);
        Seq<Building> nodes = new Seq<>();
        for(int k = 0; k < 8; k++){
            int y = 20 + k * 30;
            Building sun = Rig.put(Blocks.rtgGenerator, 10, y, 0), n = Rig.put(Blocks.powerNode, 14, y, 0), p = Rig.put(Blocks.rotaryPump, 19, y, 0);
            sun.items.add(Items.thorium, 10);
            link(n, sun); link(n, p);
            nodes.add(n);
            for(int x = 21; x < 171; x++){
                boolean knot = x % 30 == 20;
                Rig.put(knot ? Blocks.liquidRouter : Blocks.pulseConduit, x, y, 0);
                if(knot) Rig.put(Blocks.wave, x, y + 1, 0);
            }
        }
        others.clear();
        while(Team.sharded.data().buildings.size < 5000){
            int i = others.size;
            others.add(Rig.put(i % 7 == 0 ? Blocks.battery : i % 5 == 0 ? Blocks.powerNode : Blocks.titaniumConveyor, 180 + i % 100, 10 + i / 100 * 2, 0));
        }
        for(int i = 0; i < 30; i++) for(int k = 0; k < 20; k++){ Rig.tick(); if(k == 0) round(); }
        boolean fine = life.line().contains("all have");
        for(Building b : nodes) b.kill();
        int gone = 0;
        for(Building b : others) if(gone < 400 && b.block != Blocks.titaniumConveyor){ b.kill(); gone++; }
        double dark = measure(300, null);
        System.out.println("     every pump without power, 400 other power pieces gone: " + ms(dark, 3) + "   (" + life.line() + ", " + builds().size + " needs)");
        boolean eight = builds().size == 8;

        //total blackout: one grid of 1000 buildings with 150 nodes that have lines to spare, its generator and 400 batteries gone
        map(300, 300);
        Seq<Building> gens = new Seq<>();
        for(int i = 0; i < 6; i++){
            gens.add(Rig.put(Blocks.rtgGenerator, 150, 132 + i * 4, 0));
            gens.peek().items.add(Items.thorium, 10);
        }
        Seq<Building> cells = new Seq<>();
        for(int x = 0; x < 35; x++) for(int y = 0; y < 40; y++) cells.add(Rig.put(x % 3 == 1 && y % 3 == 1 ? Blocks.powerNode : Blocks.battery, 152 + x, 130 + y, 0));
        for(int x = 0; x < 300; x++) for(int y = 0; y < 300; y++) if(y < 130 || y > 169) world.tile(x, y).setFloor(Blocks.darksand.asFloor());
        for(int k = 0; k < 34; k++){
            Rig.put(Blocks.waterExtractor, 152 + k % 17 * 2, k < 17 ? 170 : 128, 0);
            Rig.put(Blocks.wave, 152 + k % 17 * 2, k < 17 ? 172 : 126, 0);
        }
        ticks(200);
        boolean lively = life.line().startsWith("34 water turrets, all");
        for(Building b : gens) b.kill();
        int out = 6;
        for(int i = 0; i < cells.size && out < 400; i += 2) if(cells.get(i).block == Blocks.battery){ cells.get(i).kill(); out++; }
        for(Building b : Team.sharded.data().buildings) if(b.block == Blocks.battery) b.power.status = 0;
        double black = measure(300, null);
        String then = life.line() + ", " + builds().size + " needs";
        boolean single = builds().size == 1 && !then.contains("nothing");
        double raid = measure(200, () -> { for(int i = 0; i < 2; i++){ Building b = cells.random(new Rand(cells.size + (long)state.tick + i)); if(b.isValid()) b.kill(); } });
        System.out.println("     same blackout while two more fall in every round: " + ms(raid, 5));
        System.out.println("     total blackout of one big grid, " + out + " power pieces gone: " + ms(black, 4) + "   (" + then + ")");
        check("timing: blackout under 3 ms on average, one need for the grid", lively && black < 3 && single, lively + " " + black + " " + raid + " " + show());
        check("timing: power case under 3 ms on average", fine && dark < 3 && eight, fine + " " + dark);
    }

    static double[] worst = new double[6];
    static int[] over = new int[6];
    static final java.lang.management.ThreadMXBean clock = java.lang.management.ManagementFactory.getThreadMXBean();
    static int which;

    static String ms(double avg, int i){ return arc.util.Strings.fixed((float)avg, 3) + " (" + arc.util.Strings.fixed((float)worst[i], 2) + ", " + over[i] + " of 300 rounds over 4) ms"; }

    static double measure(int rounds, Runnable before){
        double sum = 0;
        for(int i = 0; i < rounds; i++){
            for(int k = 0; k < 20; k++) Rig.tick();
            if(before != null) before.run();
            LifePeek.tidy(board);
            //time of this thread alone: other jobs run on the same machine
            long t = clock.getCurrentThreadCpuTime();
            life.run(board);
            double d = (clock.getCurrentThreadCpuTime() - t) / 1e6;
            worst[which] = Math.max(worst[which], d);
            if(d > 4) over[which]++;
            sum += d;
        }
        which++;
        return sum / rounds;
    }
}
