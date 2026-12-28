package industry;

import java.util.*;
import java.util.function.Predicate;
import mindustry.world.blocks.power.PowerNode;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;
import static industry.RelayRoute.*;

/** Bounded alternate relay chain for a factory with remote supplies.
 * Only the chosen path is appended, in placement order. */
final class PowerDetour {
    private record Path(Site site, Path prev, int depth, double estimate) {
        boolean overlaps(Site candidate) {
            for (Path p=this;p!=null;p=p.prev) {
                float w=(candidate.block().size+p.site.block().size)*.5f;
                if (Math.abs(x(candidate)-x(p.site))<w && Math.abs(y(candidate)-y(p.site))<w) return true;
            }
            return false;
        }
    }

    static boolean find(Site from,Site target,List<Site> parts,Predicate<Site> open) {
        PowerNode large=(PowerNode)powerNodeLarge, small=(PowerNode)powerNode;
        double hop=large.laserRange+large.size*.5;
        if (distance(from,target)>hop*(MAX_RELAYS+1)) return false;
        var queue=new PriorityQueue<Path>(Comparator.comparingDouble(Path::estimate)
                .thenComparingInt(Path::depth).thenComparingInt(p->p.site.tile().pos())
                .thenComparingInt(p->p.site.block().size));
        var tried=new HashSet<Site>();
        queue.add(new Path(from,null,0,0));
        int budget=2*MAX_RELAYS;
        while (!queue.isEmpty() && budget-->0) {
            var p=queue.remove();
            for (var node:List.of(large,small)) {
                if (!node.autolink || node.size>2 || !node.isPlaceable() ||
                        !node.unlockedNowHost() || node.isBanned()) continue;
                int r=(int)Math.ceil(node.laserRange+p.site.block().size*.5+1);
                for (int i=-r;i<=r;i++) for (int j=-r;j<=r;j++) {
                    var t=world.tile(p.site.tile().x+i,p.site.tile().y+j);
                    if (t==null || t.block()!=air) continue;
                    var s=new Site(t,node,0);
                    if (!reaches(s,p.site,node.laserRange-.1f) || tried.contains(s) || p.overlaps(s)) continue;
                    if (!linked(s,p.site) || !tried.add(s) || !avoidsOre(s) || !open.test(s)) continue;
                    if (linked(s,target)) {
                        var path=new ArrayDeque<Site>();
                        path.addFirst(s);
                        for (;p.prev!=null;p=p.prev) path.addFirst(p.site);
                        parts.addAll(path);
                        return true;
                    }
                    if (p.depth+1>=MAX_RELAYS) continue;
                    double left=distance(s,target);
                    queue.add(new Path(s,p,p.depth+1,p.depth+1+left/hop*1.5));
                }
            }
        }
        return false;
    }
}
