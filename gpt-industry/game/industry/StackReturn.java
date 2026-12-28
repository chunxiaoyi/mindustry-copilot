package industry;

import java.util.*;
import mindustry.gen.Building;
import mindustry.world.Tile;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.meta.Attribute;

import static mindustry.content.Blocks.plastaniumConveyor;

/** A stack belt's last tile is a router. Isolate each outlet from neighbours
 * including the other run. The usual return tree predates the proposed body,
 * so a run may have to go round it before rejoining the tree. */
record StackReturn(Building receiver,List<Site> sites) {
    private record Step(Tile tile,Step prev,int dir,int cost,int priority) {}

    static StackReturn find(Tile start,int incoming,Set<Tile> blocked,ReturnRoutes routes,Access access,CoreBuild home) {
        return find(start,incoming,blocked,routes,access,home,plastaniumConveyor);
    }

    // A second belt can need a different path from the shared return tree.
    static StackReturn find(Tile start,int incoming,Set<Tile> blocked,ReturnRoutes routes,Access access,
                            CoreBuild home,mindustry.world.Block belt) {
        if (start==null || routes.direction(start)<0 || blocked.contains(start)) return null;
        var next=new PriorityQueue<>(Comparator.comparingInt(Step::priority)
                .thenComparingInt(s->s.tile.pos()));
        var visited=new HashSet<Tile>();
        next.add(new Step(start,null,incoming,0,0));
        while (!next.isEmpty() && visited.size()<1800) {
            Step node=next.remove();
            Tile here=node.tile;
            if (!visited.add(here)) continue;
            if (here.build!=null) {
                List<Site> path=new ArrayList<>();
                for (Step s=node;s.prev!=null;s=s.prev) {
                    var site=new Site(s.prev.tile,belt,s.dir);
                    if (!site.free(home.team,access)) return null;
                    path.add(site);
                }
                Collections.reverse(path);
                return new StackReturn(here.build,path);
            }
            for (int k=0;k<4;k++) {
                int d=(routes.direction(here)+k)&3;
                Tile to=here.nearby(d);
                if (to==null || visited.contains(to) || blocked.contains(to)) continue;
                if (to.build!=null) {
                    // The terminal unloads through a router. A last-tile
                    // elbow is not a reliable native stack unloading end.
                    if (belt==plastaniumConveyor && node.dir!=d) continue;
                    var port=to.build;
                    if (port.items!=home.items || port.team!=home.team || ReturnRoutes.coreOf(port)==null ||
                            ReturnRoutes.adjacentBuilding(here,port)) continue;
                } else if (routes.direction(to)<0 || ReturnRoutes.adjacentBuilding(here,null)) continue;
                int cost=node.cost+10+(node.dir>=0 && node.dir!=d ? 4:0)
                        +(here.overlay().itemDrop==null ? 0:22)+(here.floor().attributes.get(Attribute.heat)>0 ? 60:0);
                next.add(new Step(to,node,d,cost,cost+routes.cost(to)));
            }
        }
        return null;
    }
}
