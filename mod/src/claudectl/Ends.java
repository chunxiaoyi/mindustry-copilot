//选址走线
package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.storage.StorageBlock.*;

import static mindustry.Vars.*;

/** Turns "from the core", "from that belt", "into the vault at 440,300" into places where a line can start or end. */
public class Ends{
    /** Containers and vaults that share the core's stock. */
    static Seq<Building> stores(){
        Seq<Building> l = new Seq<>();
        for(Building b : player.team().data().buildings) if(b instanceof StorageBuild s && !(b instanceof CoreBuild) && s.linkedCore != null) l.add(b);
        return l;
    }

    /**
     * @param at a place on the map, or null for the core's stock
     * @param edge whether the core's own edge may be used
     */
    static Port source(Grid g, Item i, @Nullable int[] at, boolean edge){
        Port p = new Port(at == null ? "the core" : at[0] + "," + at[1]).item(i, 0);
        if(at == null){
            for(Building b : stores()) unload(g, p, b, i, 0f);
            p.docks.addAll(stores());
            if(p.ends.isEmpty() && !edge) throw new CmdError("no container or vault at the core has a free side for " + i.name + ". Put one there, or allow the core's own edge with edge=ok");
            if(edge) for(CoreBuild c : player.team().cores()) unload(g, p, c, i, 6f);
            if(p.ends.isEmpty()) throw new CmdError("no free place for an unloader at the core or its containers");
            p.rate = 11f;
            return p;
        }
        Building b = world.build(at[0], at[1]);
        if(b != null && b.team != player.team()) throw new CmdError("the building at " + at[0] + "," + at[1] + " isn't yours");
        if(b == null){
            if(!g.free(at[0], at[1])){
                if(!g.slot(at[0], at[1])) throw new CmdError(at[0] + "," + at[1] + " isn't free, a line for " + i.name + " can't start there");
                //a place at the core's edge that was named: an unloader goes there
                g.allow(at[0], at[1]);
                for(CoreBuild c : player.team().cores()) unload(g, p, c, i, 0f);
                p.ends.removeAll(e -> e.with.isEmpty() || e.with.first().x != at[0] || e.with.first().y != at[1]);
                if(p.ends.isEmpty()) throw new CmdError("no unloader fits at " + at[0] + "," + at[1]);
                p.rate = 11f;
                return p;
            }
            for(int d = 0; d < 4; d++) p.end(at[0], at[1], d);
            return p;
        }
        Flow f = g.flow();
        Flow.Node n = f.at(b.tile.x, b.tile.y);
        long bit = Flow.bit(i);
        if(b instanceof StorageBuild){
            if(b instanceof CoreBuild && !edge) return source(g, i, null, false);
            unload(g, p, b, i, 0f);
            if(!(b instanceof CoreBuild)) p.docks.add(b);
            p.rate = 11f;
        }else if(b.block instanceof Conveyor || b.block instanceof Duct){
            if(n != null && (n.items & ~bit) != 0) throw new CmdError("the belt at " + at[0] + "," + at[1] + " carries " + Flow.names(n.items) + ", not only " + i.name);
            int fx = b.tile.x + Geometry.d4x(b.rotation), fy = b.tile.y + Geometry.d4y(b.rotation);
            p.rate = b.block instanceof Conveyor c ? c.displayedSpeed : 0;
            if(g.free(fx, fy)) p.end(fx, fy, b.rotation);
            else{
                //in the middle of a belt: a router there gives half of it to the side
                Seq<Port.End> l = new Seq<>();
                boolean dirty = false;
                for(int s = 1; s <= 3; s += 2){
                    int d = (b.rotation + s) % 4, x = b.tile.x + Geometry.d4x(d), y = b.tile.y + Geometry.d4y(d);
                    if(g.free(x, y)) l.add(new Port.End(x, y, d).with(new BuildPlan(b.tile.x, b.tile.y, 0, Blocks.router), 0f));
                    else if(g.takes(Blocks.router, b.tile.x, b.tile.y, d, bit)) dirty = true;
                }
                if(dirty) throw new CmdError("a branch at " + at[0] + "," + at[1] + " would also run into what stands beside that belt, name another tile of it");
                p.ends.addAll(l);
                p.rate /= 2f;
            }
        }else{
            boolean gives = b.block instanceof Unloader || b.block instanceof MassDriver || b.block instanceof ItemBridge || n != null && ((n.holds | n.items) & bit) != 0;
            if(!gives) throw new CmdError(b.block.name + " at " + at[0] + "," + at[1] + " gives no " + i.name);
            p.around(g, Plan.lo(b.block, b.tile.x), Plan.lo(b.block, b.tile.y), Plan.hi(b.block, b.tile.x), Plan.hi(b.block, b.tile.y), false, false);
            if(b.block instanceof GenericCrafter c && c.outputItem != null) p.rate = c.outputItem.amount * 60f / c.craftTime;
        }
        if(p.ends.isEmpty()) throw new CmdError("no free tile beside " + b.block.name + " at " + at[0] + "," + at[1]);
        return p;
    }

    /** Places for an unloader around a store, each with the tile the belt starts on. */
    private static void unload(Grid g, Port p, Building b, Item i, float cost){
        if(Plan.available(Blocks.unloader) != null) return;
        long bit = Flow.bit(i);
        boolean core = b instanceof CoreBuild;
        for(Point2 e : Edges.getEdges(b.block.size)){
            int x = b.tile.x + e.x, y = b.tile.y + e.y;
            if(core && g.slot(x, y) && cost > 0) g.allow(x, y);
            if(!g.free(x, y)) continue;
            for(int d = 0; d < 4; d++){
                int bx = x + Geometry.d4x(d), by = y + Geometry.d4y(d);
                if(!g.free(bx, by)) continue;
                //it hands the item to everything beside it and takes it out of everything that holds some
                boolean clean = true;
                for(int o = 0; o < 4 && clean; o++){
                    if(o == d) continue;
                    Flow.Node n = g.flow().at(x + Geometry.d4x(o), y + Geometry.d4y(o));
                    if(n == null || n.block instanceof StorageBlock || n.block instanceof Unloader) continue;
                    clean = !g.takes(Blocks.unloader, x, y, o, bit) && (n.holds & bit) == 0;
                }
                if(clean) p.ends.add(new Port.End(bx, by, d).with(new BuildPlan(x, y, 0, Blocks.unloader, i), cost));
            }
        }
    }

    static Port sink(Grid g, Item i, @Nullable int[] at, boolean edge){
        Port p = new Port(at == null ? "the core" : at[0] + "," + at[1]).item(i, 0);
        if(at == null){
            for(Building b : stores()) into(g, p, b);
            p.docks.addAll(stores());
            if(p.ends.isEmpty() && !edge) throw new CmdError("no container or vault at the core has a free side left to take " + i.name + ". Name a place at the core's edge, like out=" + slotText(g) + ", or allow any with edge=ok");
            if(edge) for(CoreBuild c : player.team().cores()){
                for(Point2 e : Edges.getEdges(c.block.size)) g.allow(c.tile.x + e.x, c.tile.y + e.y);
                Port q = new Port("");
                into(g, q, c);
                for(Port.End e : q.ends){
                    e.cost += 6f;
                    p.ends.add(e);
                }
            }
            if(p.ends.isEmpty()) throw new CmdError("no free place at the core or its containers to bring " + i.name + " in");
            return p;
        }
        Building b = world.build(at[0], at[1]);
        if(b != null && b.team != player.team()) throw new CmdError("the building at " + at[0] + "," + at[1] + " isn't yours");
        if(b == null){
            if(g.slot(at[0], at[1])){
                //named, so it is meant: the line ends on this tile and leads into the core
                g.allow(at[0], at[1]);
                for(int d = 0; d < 4; d++) if(world.build(at[0] + Geometry.d4x(d), at[1] + Geometry.d4y(d)) instanceof CoreBuild) p.end(at[0], at[1], d);
                return p;
            }
            if(!g.free(at[0], at[1])) throw new CmdError(at[0] + "," + at[1] + " isn't free, the " + i.name + " line can't end there");
            for(int d = 0; d < 4; d++) p.end(at[0], at[1], d);
            return p;
        }
        long bit = Flow.bit(i);
        if(b instanceof CoreBuild && !edge) return sink(g, i, null, false);
        if(b instanceof StorageBuild){
            into(g, p, b);
            if(!(b instanceof CoreBuild)) p.docks.add(b);
        }
        else{
            Flow.Node n = g.flow().at(b.tile.x, b.tile.y);
            if(n != null && Flow.carrier(b.block) && (n.items & ~bit) != 0) throw new CmdError(b.block.name + " at " + at[0] + "," + at[1] + " carries " + Flow.names(n.items) + ", " + i.name + " would mix with it");
            into(g, p, b);
            p.ends.removeAll(e -> !g.takes(Blocks.conveyor, e.x, e.y, e.d, bit));
            if(p.ends.isEmpty()) throw new CmdError(b.block.name + " at " + at[0] + "," + at[1] + " takes no " + i.name + " from any free side");
        }
        if(p.ends.isEmpty()) throw new CmdError("no free tile beside " + b.block.name + " at " + at[0] + "," + at[1]);
        return p;
    }

    private static void into(Grid g, Port p, Building b){
        p.around(g, Plan.lo(b.block, b.tile.x), Plan.lo(b.block, b.tile.y), Plan.hi(b.block, b.tile.x), Plan.hi(b.block, b.tile.y), true, false);
    }

    /** Places beside a line of this round where another belt with the same item can run into it. */
    static Port join(Grid g, Track.Line l){
        Port p = new Port("the " + (l.item != null ? l.item.name + " belt" : l.liquid.name + " pipe"));
        p.item = l.item;
        p.liquid = l.liquid;
        for(BuildPlan c : l.plans) if((c.block instanceof Conveyor || c.block instanceof mindustry.world.blocks.liquid.Conduit) && g.at(c.x, c.y) == c.block) for(int s = 0; s < 4; s++) if(s != c.rotation){
            int x = c.x + Geometry.d4x(s), y = c.y + Geometry.d4y(s);
            if(g.free(x, y, l.liquid != null)) p.end(x, y, (s + 2) % 4);
        }
        return p;
    }

    /** Places beside a line of this round where a router in it could send a part off to somewhere else. */
    static Port branch(Grid g, Track.Line l){
        Port p = new Port("the " + l.item.name + " belt").item(l.item, l.limit / 2f);
        long bit = Flow.bit(l.item);
        for(BuildPlan c : l.plans) if(c.block instanceof Conveyor && g.at(c.x, c.y) == c.block){
            BuildPlan back = l.plans.find(o -> o.block instanceof Conveyor && o.rotation == c.rotation && o.x == c.x - Geometry.d4x(c.rotation) && o.y == c.y - Geometry.d4y(c.rotation)),
                front = l.plans.find(o -> o.block instanceof Conveyor && o.rotation == c.rotation && o.x == c.x + Geometry.d4x(c.rotation) && o.y == c.y + Geometry.d4y(c.rotation));
            if(back == null || front == null) continue;
            for(int s = 1; s <= 3; s += 2){
                int d = (c.rotation + s) % 4, o = (d + 2) % 4, x = c.x + Geometry.d4x(d), y = c.y + Geometry.d4y(d);
                if(!g.free(x, y) || g.takes(Blocks.router, c.x, c.y, o, bit)) continue;
                p.ends.add(new Port.End(x, y, d).with(new BuildPlan(c.x, c.y, 0, Blocks.router), 2f));
            }
        }
        return p;
    }

    /** Where a liquid can go: a building that takes it, or a free tile. */
    static Port basin(Grid g, Liquid l, int[] at){
        Port p = new Port(at[0] + "," + at[1]).liquid(l, 0);
        Building b = world.build(at[0], at[1]);
        if(b == null){
            if(!g.free(at[0], at[1], true)) throw new CmdError(at[0] + "," + at[1] + " isn't free, the " + l.name + " pipe can't end there");
            for(int d = 0; d < 4; d++) p.end(at[0], at[1], d);
            return p;
        }
        if(b.team != player.team()) throw new CmdError("the building at " + at[0] + "," + at[1] + " isn't yours");
        Drip.Pipe q = g.drip().at(b.tile.x, b.tile.y);
        if(q != null && Drip.carrier(b.block) && (q.liquids & ~Grid.bit(l)) != 0) throw new CmdError(b.block.name + " at " + at[0] + "," + at[1] + " carries " + Drip.names(q.liquids));
        p.around(g, Plan.lo(b.block, b.tile.x), Plan.lo(b.block, b.tile.y), Plan.hi(b.block, b.tile.x), Plan.hi(b.block, b.tile.y), true, true);
        p.ends.removeAll(e -> !g.drinks(Blocks.conduit, e.x, e.y, e.d, Grid.bit(l)));
        if(p.ends.isEmpty()) throw new CmdError(b.block.name + " at " + at[0] + "," + at[1] + " takes no " + l.name + " from any free side");
        return p;
    }

    /** A free place at the core's edge, as an example. */
    static String slotText(Grid g){
        for(CoreBuild c : player.team().cores()) for(Point2 e : Edges.getEdges(c.block.size)){
            int x = c.tile.x + e.x, y = c.tile.y + e.y;
            if(g.slot(x, y) && g.at(x, y) == null) return x + "," + y;
        }
        return "none is free";
    }
}
