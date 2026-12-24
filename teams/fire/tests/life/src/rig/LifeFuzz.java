package rig;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import claudectl.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/**
 * Random supply lines, partly wrong on purpose. Does Lifeline's opinion (there is a way for the water) agree with what the water
 * really does? Then random pieces are shot: do the pieces it asks for bring the water back, and would fewer have done?
 */
public class LifeFuzz{
    static final Block[] pipes = {Blocks.conduit, Blocks.conduit, Blocks.pulseConduit, Blocks.platedConduit, Blocks.platedConduit};
    static Seq<Building> all = new Seq<>();
    static Building turret;
    static String text = "";

    static boolean free(Block b, int x, int y){
        int lo = -(b.size - 1) / 2;
        for(int i = 0; i < b.size; i++) for(int k = 0; k < b.size; k++) if(world.tile(x + lo + i, y + lo + k) == null || world.build(x + lo + i, y + lo + k) != null) return false;
        return true;
    }

    static Building put(Block b, int x, int y, int rot){
        Building o = Rig.put(b, x, y, rot);
        all.add(o);
        return o;
    }

    /** the anchor for a block that touches tile fx,fy when coming in direction d, with a random shift along the edge */
    static int[] anchor(Block b, int fx, int fy, int d, Rand r){
        int s = b.size, lo = (s - 1) / 2, hi = s / 2, shift = r.random(0, s - 1) - lo;
        int x = fx + (d == 0 ? 1 + lo : d == 2 ? -1 - hi : -shift), y = fy + (d == 1 ? 1 + lo : d == 3 ? -1 - hi : -shift);
        return new int[]{x, y};
    }

    static boolean make(Rand r){
        all.clear();
        text = "";
        Block pump = r.chance(0.3) ? Blocks.rotaryPump : r.chance(0.2) ? Blocks.waterExtractor : Blocks.mechanicalPump;
        int x = 30, y = 30, d = r.random(0, 3);
        if(!free(pump, x, y)) return false;
        put(pump, x, y, 0);
        text += pump.name;
        //a random tile on the pump's edge
        int[] at = leave(pump, x, y, d, r);
        x = at[0]; y = at[1];
        int steps = r.random(3, 11);
        for(int i = 0; i < steps; i++){
            float k = r.random(1f);
            int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d);
            if(k < 0.5f){
                Block b = pipes[r.random(0, pipes.length - 1)];
                int nd = r.chance(0.7) ? d : (d + (r.chance(0.5) ? 1 : 3)) % 4;
                if(r.chance(0.04)) nd = r.random(0, 3);
                if(!free(b, nx, ny)) return false;
                put(b, nx, ny, nd);
                text += " " + b.name + nd;
                x = nx; y = ny; d = nd;
            }else if(k < 0.62f){
                if(!free(Blocks.liquidJunction, nx, ny)) return false;
                put(Blocks.liquidJunction, nx, ny, 0);
                text += " junction";
                x = nx; y = ny;
                if(r.chance(0.08)) d = (d + 1) % 4;
            }else if(k < 0.8f){
                Block b = r.chance(0.5) ? Blocks.liquidRouter : r.chance(0.5) ? Blocks.liquidContainer : Blocks.liquidTank;
                int[] c = anchor(b, x, y, d, r);
                if(!free(b, c[0], c[1])) return false;
                put(b, c[0], c[1], 0);
                text += " " + b.name;
                d = r.chance(0.6) ? d : (d + (r.chance(0.5) ? 1 : 3)) % 4;
                at = leave(b, c[0], c[1], d, r);
                x = at[0]; y = at[1];
            }else{
                Block b = r.chance(0.7) ? Blocks.bridgeConduit : Blocks.phaseConduit;
                int nd = r.chance(0.7) ? d : (d + (r.chance(0.5) ? 1 : 3)) % 4, len = r.random(1, b == Blocks.bridgeConduit ? 4 : 9);
                int ex = nx + Geometry.d4x(nd) * len, ey = ny + Geometry.d4y(nd) * len;
                if(!free(b, nx, ny) || !free(b, ex, ey)) return false;
                Building s = put(b, nx, ny, 0), e = put(b, ex, ey, 0);
                if(!r.chance(0.04)) s.configureAny(e.pos());
                if(r.chance(0.04)) e.configureAny(s.pos());
                text += " " + b.name + len;
                x = ex; y = ey;
                d = r.chance(0.6) ? nd : r.chance(0.8) ? (nd + (r.chance(0.5) ? 1 : 3)) % 4 : (nd + 2) % 4;
            }
        }
        int[] c = anchor(Blocks.wave, x, y, d, r);
        if(!free(Blocks.wave, c[0], c[1])) return false;
        turret = Rig.put(Blocks.wave, c[0], c[1], 0);
        //some clutter that may or may not be a short cut
        for(int i = 0; i < 6; i++){
            Building n = all.random(r);
            Block b = r.chance(0.6) ? pipes[r.random(0, pipes.length - 1)] : r.chance(0.5) ? Blocks.liquidRouter : Blocks.liquidJunction;
            int cx = n.tile.x + r.random(-2, 2), cy = n.tile.y + r.random(-2, 2);
            if(free(b, cx, cy)) put(b, cx, cy, r.random(0, 3));
        }
        return true;
    }

    static int[] leave(Block b, int x, int y, int d, Rand r){
        int lo = (b.size - 1) / 2, hi = b.size / 2, shift = r.random(-lo, hi);
        return new int[]{d == 0 ? x + hi : d == 2 ? x - lo : x + shift, d == 1 ? y + hi : d == 3 ? y - lo : y + shift};
    }

    static boolean opinion(){
        LifeTest.round();
        return LifeTest.life.line().contains("all have");
    }

    /** empties everything and looks whether water comes to the turret */
    static boolean flows(){
        for(Building b : Team.sharded.data().buildings) if(b.liquids != null) b.liquids.clear();
        for(int i = 0; i < 900; i++){
            Rig.tick();
            if(turret.liquids.currentAmount() > 0.0005f) return true;
        }
        return false;
    }

    static void run(int cases, long from){
        int made = 0, agree = 0, wet = 0, broken = 0, back = 0, least = 0, asked = 0, quiet = 0;
        String wrong = "";
        for(long seed = from; made < cases; seed++){
            Rand r = new Rand(seed * 7919);
            LifeTest.map(60, 60);
            for(int x = 0; x < 60; x++) for(int y = 0; y < 60; y++) if((x * 7 + y * 13) % 5 == 0) world.tile(x, y).setFloor(Blocks.darksand.asFloor());
            Team.sharded.rules().cheat = true; //phase conduits and pumps run without a grid
            if(!make(r)) continue;
            made++;
            Rig.tick();
            boolean says = opinion(), does = flows();
            if(says == does) agree++;
            else if(wrong.length() < 1500) wrong += "\n     seed " + seed + " says " + says + " does " + does + ": " + text;
            if(does) wet++;
            if(!says || !does) continue;

            //shoot one to four pieces
            Seq<Building> shot = all.copy();
            shot.shuffle();
            shot.sort(b -> r.random(1f));
            shot.truncate(r.random(1, 4));
            for(Building b : shot) b.kill();
            if(opinion()){
                quiet++;
                if(!LifeTest.builds().isEmpty() || !flows()) wrong += "\n     seed " + seed + " says still whole: " + text;
                continue;
            }
            broken++;
            if(LifeTest.builds().size == 1) asked++;
            else{ wrong += "\n     seed " + seed + " after shots: " + LifeTest.show() + " " + text; continue; }
            Seq<BuildPlan> plans = LifeTest.builds().first().plans.copy();
            //would any smaller set of the lost pieces have been enough?
            boolean fewer = false;
            for(int m = 0; m < 1 << shot.size; m++){
                if(Integer.bitCount(m) >= plans.size) continue;
                Seq<Building> up = new Seq<>();
                for(int i = 0; i < shot.size; i++) if((m >> i & 1) == 1){
                    Building b = shot.get(i);
                    Object cfg = Team.sharded.data().plans.find(p -> p.x == b.tile.x && p.y == b.tile.y).config;
                    LifeTest.raise(new BuildPlan(b.tile.x, b.tile.y, b.rotation, b.block, cfg));
                    up.add(b.tile.build);
                }
                fewer |= opinion();
                for(Building b : up) b.kill();
            }
            if(!fewer) least++; else wrong += "\n     seed " + seed + " fewer pieces would do: " + text;
            opinion();
            for(BuildPlan p : plans) LifeTest.raise(p);
            boolean whole = opinion() && LifeTest.board.all(null).isEmpty();
            if(whole && flows()) back++; else wrong += "\n     seed " + seed + " rebuilt but no water (" + whole + "): " + text;
        }
        LifeTest.check("random lines: opinion and water agree (" + agree + " of " + made + ", water in " + wet + ")", agree == made, wrong);
        LifeTest.check("random shots: line not cut -> no need (" + quiet + "), cut -> one need (" + asked + " of " + broken + ")", asked == broken, wrong);
        LifeTest.check("random shots: no smaller set would do (" + least + " of " + broken + ")", least == broken, wrong);
        LifeTest.check("random shots: asked pieces rebuilt -> need gone, water flows (" + back + " of " + broken + ")", back == broken, wrong);
    }

    /** Random grids of nodes, batteries and a generator in front of a rotary pump; pieces are shot and put up again in any order. */
    static void grids(int cases, long from){
        int made = 0, cut = 0, agree = 0, once = 0, back = 0, twice = 0, least = 0;
        String wrong = "";
        for(long seed = from; made < cases; seed++){
            Rand r = new Rand(seed * 104729);
            LifeTest.map(100, 100);
            all.clear();
            text = "";
            Building last = put(r.chance(0.5) ? Blocks.rtgGenerator : Blocks.rtgGenerator, 50, 50, 0);
            last.items.add(Items.thorium, 10);
            int steps = r.random(1, 5);
            boolean good = true;
            for(int i = 0; i <= steps && good; i++){
                boolean end = i == steps;
                Block b = end ? Blocks.rotaryPump : r.chance(0.6) ? Blocks.powerNode : r.chance(0.5) ? Blocks.powerNodeLarge : Blocks.battery;
                boolean touch = r.chance(0.25) || !(last.block instanceof mindustry.world.blocks.power.PowerNode) && !(b instanceof mindustry.world.blocks.power.PowerNode);
                int x, y;
                if(touch){
                    int d = r.random(0, 3);
                    int[] at = leave(last.block, last.tile.x, last.tile.y, d, r), c = anchor(b, at[0], at[1], d, r);
                    x = c[0]; y = c[1];
                }else{
                    x = last.tile.x + r.random(-5, 5); y = last.tile.y + r.random(-5, 5);
                }
                if(!free(b, x, y)){ good = false; break; }
                Building n = put(b, x, y, 0);
                text += " " + b.name + (touch ? "+" : "~");
                if(!touch){
                    Building node = last.block instanceof mindustry.world.blocks.power.PowerNode ? last : n, other = node == last ? n : last;
                    if(!((mindustry.world.blocks.power.PowerNode)node.block).linkValid(node, other)){ good = false; break; }
                    if(node.power.graph != other.power.graph) node.configureAny(other.pos());
                }
                last = n;
            }
            if(!good) continue;
            Building pump = last;
            int d = r.random(0, 3);
            int[] at = leave(pump.block, pump.tile.x, pump.tile.y, d, r), c = anchor(Blocks.wave, at[0], at[1], d, r);
            if(!free(Blocks.wave, c[0], c[1])) continue;
            turret = Rig.put(Blocks.wave, c[0], c[1], 0);
            LifeTest.ticks(40);
            if(!opinion()){ wrong += "\n     grid seed " + seed + " not whole at the start: " + text; made++; continue; }
            made++;
            Seq<Building> shot = all.copy();
            shot.sort(b -> r.random(1f));
            shot.truncate(r.random(1, 4));
            for(Building b : shot) b.kill();
            //batteries that are left could run it for a while
            for(Building b : Team.sharded.data().buildings) if(b.block == Blocks.battery) b.power.status = 0;
            LifeTest.ticks(2);
            boolean says = opinion();
            if(says == flows()) agree++; else wrong += "\n     grid seed " + seed + " says " + says + ": " + text;
            if(says) continue;
            cut++;
            Building p = world.build(pump.tile.x, pump.tile.y);
            boolean done = false;
            for(int round = 0; round < 3 && !done; round++){
                opinion();
                IntSet seen = new IntSet();
                Seq<BuildPlan> plans = new Seq<>();
                for(Board.Need n : LifeTest.builds()) for(BuildPlan q : n.plans){ if(!seen.add(Point2.pack(q.x, q.y))) twice++; plans.add(q); }
                if(round == 0 && plans.size <= shot.size) least++;
                plans.sort(q -> r.random(1f));
                for(BuildPlan q : plans){
                    LifeTest.raise(q);
                    if(q.block == Blocks.rtgGenerator) world.build(q.x, q.y).items.add(Items.thorium, 10);
                }
                LifeTest.ticks(20);
                done = opinion() && flows();
                if(done){ back++; if(round == 0) once++; }
            }
            if(!done) wrong += "\n     grid seed " + seed + " no water after three rounds: " + text + " " + LifeTest.show();
        }
        LifeTest.check("random grids: opinion and pump agree (" + agree + " of " + made + ")", agree == made, wrong);
        LifeTest.check("random grids: rebuilt in random order -> pump runs, water flows (" + back + " of " + cut + ", " + once + " with the first set)", back == cut && once == cut, wrong);
        LifeTest.check("random grids: no piece in two needs, never more than was shot", twice == 0 && least == cut, twice + " " + least + wrong);
    }
}
