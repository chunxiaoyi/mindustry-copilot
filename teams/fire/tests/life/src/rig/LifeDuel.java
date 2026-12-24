package rig;

import arc.math.*;
import arc.struct.*;
import claudectl.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/**
 * How long two waves stay without water when 2 of the 25 pieces of their line are lost together with 60 other buildings.
 * mode=a: 6 polys work through the game's own list. mode=b: Lifeline asks, the own unit builds that first and the polys help it.
 * mode=c: as b, but the polys go on with their list. field=far: the other 60 stand by the core, field=near: right beside the line.
 */
public class LifeDuel{
    static Block[] mix; //filled after the content is there

    public static void main(String[] a) throws Exception{
        String mode = "a", field = "far";
        int seeds = 10;
        for(String s : a){
            if(s.startsWith("mode=")) mode = s.substring(5);
            if(s.startsWith("field=")) field = s.substring(6);
            if(s.startsWith("seeds=")) seeds = Integer.parseInt(s.substring(6));
        }
        Rig.boot("/tmp/duel-" + ProcessHandle.current().pid());
        LifeTest.life = new Lifeline();
        mix = new Block[]{Blocks.titaniumConveyor, Blocks.titaniumConveyor, Blocks.titaniumConveyor, Blocks.titaniumConveyor, Blocks.powerNode, Blocks.battery, Blocks.titaniumWallLarge, Blocks.graphitePress, Blocks.siliconSmelter};
        FloatSeq secs = new FloatSeq();
        StringBuilder each = new StringBuilder();
        for(int i = 0; i < seeds; i++){
            float t = one(1000 + i, mode, field.equals("near"));
            secs.add(t);
            each.append(" ").append(t < 0 ? "never" : String.format("%.0f", t));
        }
        for(int i = 0; i < secs.size; i++) if(secs.get(i) < 0) secs.set(i, 999);
        secs.sort();
        System.out.printf("mode=%s field=%s: median %.1f s, worst %.1f s, best %.1f s  (%s )%n", mode, field, (secs.get((seeds - 1) / 2) + secs.get(seeds / 2)) / 2, secs.peek(), secs.first(), each);
        System.exit(0);
    }

    static float one(long seed, String mode, boolean near){
        Rig.blank(150, 150, Blocks.darksandTaintedWater, seed);
        Rand r = new Rand(seed);
        Building core = Rig.put(Blocks.coreFoundation, 110, 40, 0);
        Rig.play();
        for(Item i : content.items()) core.items.set(i, 9000);
        Me.join(UnitTypes.beta, core.x, core.y);
        LifePeek.clear(Auto.board);
        LifePeek.calm();
        LifeTest.life.reset();
        Plant.build(60, 60);
        for(int[] p : new int[][]{{26, 66}, {27, 65}, {27, 67}}) Rig.put(Blocks.mechanicalPump, p[0], p[1], 0);
        Seq<Building> line = new Seq<>();
        for(int x = 27; x < 52; x++) line.add(Rig.put(Blocks.conduit, x, 66, 0));
        Building knot = Rig.put(Blocks.liquidRouter, 52, 66, 0);
        Building w1 = Rig.put(Blocks.wave, 53, 66, 0), w2 = Rig.put(Blocks.wave, 51, 67, 0);
        Seq<Building> others = new Seq<>();
        int ox = near ? 16 : 86, oy = near ? 74 : 50;
        for(int i = 0; i < 90; i++) others.add(Rig.put(mix[i % mix.length], ox + i % 10 * 4, oy + i / 10 * 4, 0));
        Seq<Unit> polys = new Seq<>();
        for(int i = 0; i < 6; i++){
            Unit u = UnitTypes.poly.create(Team.sharded);
            u.set(core.x + r.range(30f), core.y + r.range(30f));
            u.add();
            ((CommandAI)u.controller()).command(UnitCommand.rebuildCommand);
            polys.add(u);
        }
        for(int i = 0; i < 1800; i++){
            Rig.tick();
            if(!mode.equals("a") && i % 20 == 0) LifeTest.round();
        }
        if(!core.isValid() || others.contains(b -> !b.isValid())) throw new IllegalStateException("the map overlaps itself");
        if(w1.liquids.currentAmount() < 0.5f || w2.liquids.currentAmount() < 0.5f) throw new IllegalStateException("no water at the start");

        Seq<Building> hit = new Seq<>();
        others.sort(b -> r.random(1f));
        for(int i = 0; i < 60; i++) hit.add(others.get(i));
        int p = r.random(0, 24), q = (p + r.random(1, 24)) % 25;
        hit.add(line.get(p), line.get(q));
        hit.sort(b -> r.random(1f));
        for(Building b : hit) b.kill();
        //as if they had been shooting: what is left behind the break is used up
        for(int i = Math.min(p, q); i < 25; i++) if(line.get(i).isValid()) line.get(i).liquids.clear();
        knot.liquids.clear();
        w1.liquids.clear();
        w2.liquids.clear();

        Board.Need doing = null;
        for(int t = 1; t <= 600 * 60; t++){
            if(!mode.equals("a")){
                Me.tick();
                if(t % 20 == 1){
                    LifeTest.round();
                    Seq<Board.Need> l = Auto.board.all(Board.Kind.BUILD);
                    Board.Need top = l.isEmpty() ? null : l.first();
                    if(top != doing){
                        player.unit().plans.clear();
                        if(top != null) for(BuildPlan b : top.plans) player.unit().addBuild(b.copy());
                        doing = top;
                        if(mode.equals("b")) Me.command(polys, top != null ? UnitCommand.assistCommand : UnitCommand.rebuildCommand);
                    }
                }
            }
            Rig.tick();
            if(w1.liquids.currentAmount() > 0.5f && w2.liquids.currentAmount() > 0.5f) return t / 60f;
        }
        return -1;
    }
}
