package industry;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mindustry.content.Blocks;
import mindustry.content.Liquids;
import mindustry.game.Team;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.production.Pump;
import mindustry.world.consumers.ConsumeLiquid;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.world;

/** One isolated blast drill. The caller owns the drill, belt and other reservations.
 * On vanilla v160.9 even one shallow mechanical pump delivers 7/s against 6/s.
 * An optional bridge search runs only after the ordinary route fails. */
public final class DrillWater {
    private DrillWater() {}
    private static final int MAX_PIPES = 12;
    private static final Plan DRY = new Plan(List.of(), 0, 0);

    public record Plan(List<Site> sites, double fraction, double power) {
        public Plan { sites = List.copyOf(sites); }

        /** Steady progress ratio at full electricity with an uncongested output.
         * DrillBuild applies speed directly and again through its warmup. */
        public double speedMultiplier() {
            double speed = 1 + (((Drill) Blocks.blastDrill).liquidBoostIntensity - 1) * fraction;
            return speed * speed;
        }
    }

    private record Step(Tile tile, int direction, Step downstream, int pipes, boolean crossed) {}
    // Span only a narrow, empty gap between buildings. Keep both pads
    // isolated and their inlet/outlet straight. Install the receiving end first.
    private static boolean gap(Tile tile, Set<Tile> held) {
        return tile!=null && tile.block()==Blocks.air && !held.contains(tile)
                && tile.floor().attributes.get(Attribute.heat)<=0 &&
                (tile.drop()==null || tile.drop().lowPriority);
    }
    private static boolean pad(Tile tile,Team team,Access access,Set<Tile> held) {
        if (ReturnRoutes.adjacentBuilding(tile,null)) return false;
        for (int d=0;d<4;d++) {
            var edge=tile.nearby(d);
            if (edge!=null && held.contains(edge)) return false;
        }
        return Site.free(tile,Blocks.bridgeConduit,0,team,access);
    }
    private static Step reach(Step next, int back, Team team, Access access, Set<Tile> held) {
        var bridge=(mindustry.world.blocks.distribution.ItemBridge)Blocks.bridgeConduit;
        if (!pad(next.tile,team,access,held)) return null;
        var from=next.tile;
        Step best=null;
        for (int hops=1;hops<=bridge.range;hops++) {
            from=from.nearby(back);
            if (!gap(from,held) || !access.at(from).allowed()) break;
            if (hops<2 || !pad(from,team,access,held)) continue;
            best=new Step(from,next.direction,next,next.pipes+1,true);
        }
        return best;
    }

    public static Plan plan(Tile anchor, Set<Tile> reserved, Team team, Access access) {
        return plan(anchor, reserved, team, access, null);
    }

    /** available is spendable stock after reservations, or null for a geometry quote.
     * Build from the receiver outwards, then install the pump. Power is per tick. */
    public static Plan plan(Tile anchor, Set<Tile> reserved, Team team, Access access, Map<Item,Integer> available) {
        return search(anchor,reserved,team,access,affordablePipes(available));
    }

    // Geometry only. A longer line to an otherwise dry first supply must
    // still pass the independent full-order payment and power checks.
    static Plan extended(Tile anchor, Set<Tile> reserved, Team team, Access access) {
        var bridge=(mindustry.world.blocks.distribution.ItemBridge)Blocks.bridgeConduit;
        if (bridge.hasPower || !bridge.isPlaceable() || !bridge.unlockedNowHost() ||
                bridge.isBanned() || !bridge.canBeBuilt()) return DRY;
        return search(anchor,reserved,team,access,MAX_PIPES+bridge.range);
    }

    private static float demand() {
        float demand=0;
        for (var c:Blocks.blastDrill.optionalConsumers)
            if (c instanceof ConsumeLiquid l && l.liquid==Liquids.water) demand+=l.amount;
        return demand;
    }

    // A well touching only this dedicated drill. No tap into any live pipes.
    static Plan well(Tile anchor,Set<Tile> reserved,Team team,Access access) {
        var pump=(mindustry.world.blocks.production.SolidPump)Blocks.waterExtractor;
        if (!pump.isPlaceable() || !pump.unlockedNowHost() || pump.size!=2 ||
                Blocks.blastDrill.size!=4 || pump.result!=Liquids.water) return DRY;
        double demand=demand();
        if (demand<=0) return DRY;
        Plan best=DRY;
        for (int edge:new int[]{-3,3}) for (int offset=-2;offset<=2;offset++) {
            next: for (int side=0;side<2;side++) {
                int x=anchor.x+(side==0 ? edge:offset), y=anchor.y+(side==0 ? offset:edge);
                for (int i=x;i<x+2;i++) for (int j=y;j<y+2;j++) {
                    var t=world.tile(i,j);
                    if (!gap(t,reserved) || ReturnRoutes.adjacentBuilding(t,null)) continue next;
                }
                var site=new Site(world.tile(x,y),pump,0);
                if (!site.free(team,access)) continue;
                double fraction=Math.min(1,FactoryGround.wellEfficiency(pump,site.tile())*pump.pumpAmount/demand);
                if (fraction>best.fraction()) best=new Plan(List.of(site),fraction,pump.consPower.usage);
                if (fraction>=1) return best;
            }
        }
        return best;
    }

    private static Plan search(Tile anchor, Set<Tile> reserved, Team team, Access access, int limit) {
        if (!Blocks.mechanicalPump.isPlaceable() || !Blocks.mechanicalPump.unlockedNowHost()) return DRY;
        if (limit < 0) return DRY;
        if (!Blocks.conduit.isPlaceable() || !Blocks.conduit.unlockedNowHost()) limit = 0;
        float demand = demand();
        if (demand <= 0) return DRY;

        // Reverse breadth-first search from each edge tile. The origin square is
        // marked occupied even when reserved contains only the outgoing belt.
        boolean extend=limit>MAX_PIPES;
        int extra=extend ? ((mindustry.world.blocks.distribution.ItemBridge)Blocks.bridgeConduit).range : 0;
        int size = Blocks.blastDrill.size, pad = limit + 1 + extra, width = size + 2 * pad;
        int left = anchor.x - (size - 1) / 2, bottom = anchor.y - (size - 1) / 2;
        boolean[] seen = new boolean[width * width];
        var queue = new ArrayDeque<Step>();
        for (int x = 0; x < size; x++) for (int y = 0; y < size; y++) {
            seen[(y + pad) * width + x + pad] = true;
            if (x != 0 && y != 0 && x != size - 1 && y != size - 1) continue;
            Tile t = world.tile(left + x, bottom + y);
            if (t == null) return DRY;
            queue.add(new Step(t, 0, null, 0,false));
        }
        Plan best = DRY;
        while (!queue.isEmpty()) {
            Step next = queue.remove();
            for (int i = 0; i < 4; i++) {
                int dir = (next.direction + i) % 4; // try a straight continuation first
                Tile t = next.tile.nearby((dir + 2) % 4);
                if (t == null) continue;
                if (extend && !next.crossed && next.pipes>=2 && next.pipes+1<limit &&
                        i==0 && ReturnRoutes.adjacentBuilding(t,null)) {
                    var jump=reach(next,(dir+2)%4,team,access,reserved);
                    if (jump!=null) {
                        int j=(jump.tile.y-bottom+pad)*width+jump.tile.x-left+pad;
                        if (!seen[j]) {
                            seen[j]=true;
                            queue.add(jump);
                        }
                    }
                }
                if (i>0 && next.crossed && !next.downstream.crossed) continue;
                int index = (t.y - bottom + pad) * width + t.x - left + pad;
                if (seen[index]) continue;
                seen[index] = true;
                if (reserved.contains(t) || t.block() != Blocks.air || ReturnRoutes.adjacentBuilding(t, null)
                        || t.floor().attributes.get(Attribute.heat) > 0
                        || (t.drop() != null && !t.drop().lowPriority)) continue;
                if ((!extend || next.crossed) && t.floor().liquidDrop == Liquids.water &&
                        Site.free(t, Blocks.mechanicalPump, 0, team, access)) {
                    double flow = ((Pump) Blocks.mechanicalPump).pumpAmount * t.floor().liquidMultiplier;
                    double fraction = Math.min(1, flow / demand);
                    if (fraction > best.fraction) {
                        var sites = new ArrayList<Site>(next.pipes + 1);
                        for (Step s = next; s.downstream != null; s = s.downstream) {
                            if (s.crossed && !s.downstream.crossed) {
                                var a=s.tile;
                                var b=s.downstream.tile;
                                sites.add(new Site(a,Blocks.bridgeConduit,0,new arc.math.geom.Point2(b.x-a.x,b.y-a.y)));
                                sites.add(new Site(b,Blocks.bridgeConduit,0));
                                s=s.downstream;
                            } else sites.add(new Site(s.tile, Blocks.conduit, s.direction));
                        }
                        java.util.Collections.reverse(sites);
                        sites.add(new Site(t, Blocks.mechanicalPump, 0));
                        if (next.crossed && !isolated(sites)) continue;
                        best = new Plan(sites, fraction, 0);
                        if (fraction == 1) return best;
                    }
                }
                if (next.pipes < limit && Site.free(t, Blocks.conduit, dir, team, access))
                    queue.add(new Step(t, dir, next, next.pipes + 1,next.crossed));
            }
        }
        return best;
    }

    // A later bend of this very path can come back beside the bridge.
    // Admit only one adjacent pipe or pump per end, already aligned by reach().
    private static boolean isolated(List<Site> sites) {
        for (var pad:sites) if (pad.block()==Blocks.bridgeConduit) {
            int adjacent=0;
            for (var site:sites)
                if (Math.abs(pad.tile().x-site.tile().x)+Math.abs(pad.tile().y-site.tile().y)==1)
                    adjacent++;
            if (adjacent!=1) return false;
        }
        return true;
    }

    private static int affordablePipes(Map<Item,Integer> available) {
        if (available == null) return MAX_PIPES;
        var pump = new HashMap<Item,Integer>();
        var pipe = new HashMap<Item,Integer>();
        Materials.add(pump, Blocks.mechanicalPump, 1);
        Materials.add(pipe, Blocks.conduit, 1);
        for (var e : pump.entrySet())
            if (available.getOrDefault(e.getKey(), 0) < e.getValue()) return -1;
        int limit = MAX_PIPES;
        for (var e : pipe.entrySet()) {
            int left = available.getOrDefault(e.getKey(), 0) - pump.getOrDefault(e.getKey(), 0);
            limit = Math.min(limit, left / e.getValue());
        }
        return limit;
    }
}
