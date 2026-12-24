package claudectl;

import arc.math.*;
import arc.struct.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;

import static mindustry.Vars.*;

/** Holds the bit sets of Site against the game's own answer, position by position. Exact <list> [blueprints per map] [seed] [from] [to] */
public class Exact{
    public static void main(String[] a) throws Exception{
        Seq<Pool.Row> maps = Pool.rows(a[0]);
        int n = a.length > 1 ? Integer.parseInt(a[1]) : 3;
        long seed = a.length > 2 ? Long.parseLong(a[2]) : 1;
        int from = a.length > 3 ? Integer.parseInt(a[3]) : 0, to = Math.min(maps.size, a.length > 4 ? Integer.parseInt(a[4]) : 9999);
        Lab.boot();
        Seq<Schematic> prints = Pool.prints(new String[]{"/root/w/deliver/D/prints", "/root/w/real"}, 0);
        long asked = 0, taken = 0;
        int wrongNo = 0, wrongYes = 0;
        for(int m = from; m < to; m++){
            Pool.Row r = maps.get(m);
            Rand rand = new Rand(seed * 31 + r.name.hashCode());
            Lab.open(r.file, r.save);
            Grid g = new Grid();
            Site.Field f = new Site.Field(g);
            for(int k = 0; k < n; k++){
                Schematic s = prints.get(rand.nextInt(prints.size));
                Print p = Print.of(s, rand.nextInt(4));
                if(Plant.refused(p.plans) != null) continue;
                Site.Turn t = new Site.Turn(f, p, true);
                long[] fit = t.rules.get(t.names.indexOf(x -> x.startsWith("free ground"))), odd = t.rules.get(t.names.indexOf(x -> x.startsWith("the special")));
                boolean plain = !p.plans.contains(b -> b.block instanceof Drill || b.block instanceof Pump);
                long[] ore = t.rules.get(t.names.indexOf(x -> x.startsWith("the right ore"))), wet = t.rules.get(t.names.indexOf(x -> x.startsWith("the right liquid")));
                Seq<int[]> at = new Seq<>();
                for(int i = 0; i < 4000; i++) at.add(new int[]{rand.nextInt(g.w), rand.nextInt(g.h)});
                //and those the sets call good
                Seq<int[]> good = new Seq<>();
                for(int y = 0; y < g.h; y++) for(int x = 0; x < g.w; x++) if((fit[x / 64 + y * f.words] & odd[x / 64 + y * f.words] & ore[x / 64 + y * f.words] & wet[x / 64 + y * f.words]) >>> x << 63 != 0) good.add(new int[]{x, y});
                for(int i = 0; i < 300 && good.any(); i++) at.add(good.get(rand.nextInt(good.size)));
                for(int[] q : at){
                    int x = q[0], y = q[1], w = x / 64 + y * f.words;
                    boolean yes = (fit[w] & odd[w] & ore[w] & wet[w]) >>> x << 63 != 0;
                    if(!yes && !plain) continue;
                    asked++;
                    String no = null;
                    boolean slot = false, dark = false;
                    for(BuildPlan b : p.at(x, y, true)){
                        if(no == null) no = Plan.whyNot(b.block, b.x, b.y, b.rotation, null);
                        for(int cx = Plan.lo(b.block, b.x); cx <= Plan.hi(b.block, b.x); cx++) for(int cy = Plan.lo(b.block, b.y); cy <= Plan.hi(b.block, b.y); cy++){
                            slot |= g.slot(cx, cy);
                            //the edge of a circle around an enemy core goes by the middle of each block, the sets go by its tiles
                            dark |= g.in(cx, cy) && (g.ground[cx + cy * g.w] & Grid.wall) != 0 && Build.validPlaceIgnoreUnits(mindustry.content.Blocks.conveyor, player.team(), cx, cy, 0, true, true) == false;
                        }
                    }
                    if(yes) taken++;
                    if(yes && no != null){
                        if(wrongYes++ < 25) System.out.println("WRONG YES " + r.name + " " + s.name() + " r" + p.rotation + " @ " + x + "," + y + ": " + no);
                    }else if(!yes && no == null && !slot && !dark && x + p.width <= g.w && y + p.height <= g.h){
                        if(wrongNo++ < 25){
                            StringBuilder why = new StringBuilder();
                            for(BuildPlan b : p.at(x, y, true)) for(int cx = Plan.lo(b.block, b.x); cx <= Plan.hi(b.block, b.x); cx++) for(int cy = Plan.lo(b.block, b.y); cy <= Plan.hi(b.block, b.y); cy++)
                                if(why.length() < 150 && (g.at(cx, cy) != null || (g.ground[cx + cy * g.w] & (Grid.wall | Grid.deep | Grid.offshore)) != 0)) why.append(b.block.name).append(" on ").append(cx).append(',').append(cy).append(" ").append(world.tile(cx, cy).floor().name).append('/').append(world.tile(cx, cy).block().name).append(" g").append(g.ground[cx + cy * g.w]).append("; ");
                            System.out.println("WRONG NO " + r.name + " " + s.name() + " r" + p.rotation + " @ " + x + "," + y + " " + why);
                        }
                    }
                }
            }
        }
        System.out.println(asked + " positions, " + taken + " of them good, wrong yes " + wrongYes + ", wrong no " + wrongNo);
        System.exit(0);
    }
}
