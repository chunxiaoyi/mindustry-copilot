package industry;

import java.util.List;
import java.util.function.Predicate;
import mindustry.world.Tile;
import mindustry.world.blocks.power.PowerNode;
import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

/** Physical route only. The caller supplies occupancy, authority and graph checks.
 * Append a complete relay chain or leave the caller's sites unchanged. */
final class RelayRoute {
    private RelayRoute() {}
    static final int MAX_RELAYS=10;

    static float x(Site s) { return s.tile().x + s.block().offset / tilesize; }
    static float y(Site s) { return s.tile().y + s.block().offset / tilesize; }

    static boolean touches(Site a, Site b) {
        float dx = Math.abs(x(a)-x(b)), dy = Math.abs(y(a)-y(b));
        float span = (a.block().size + b.block().size) * .5f;
        return (dx < span && dy <= span) || (dx <= span && dy < span);
    }

    // v160.9 PowerNode.overlaps tests the laser circle against the target footprint.
    static boolean reaches(Site node, Site target, float range) {
        float radius = target.block().size * .5f;
        float dx = Math.max(0, Math.abs(x(node)-x(target)) - radius);
        float dy = Math.max(0, Math.abs(y(node)-y(target)) - radius);
        return dx*dx + dy*dy <= range*range;
    }

    static boolean linked(Site source, Site target) {
        return touches(source, target) || source.block() instanceof PowerNode n &&
                reaches(source, target, n.laserRange - .1f) && !PowerNode.insulated(source.tile(), target.tile());
    }

    static boolean intercept(Site proposal, Site other) {
        return touches(proposal, other) ||
                other.block() instanceof PowerNode p && p.autolink && reaches(other, proposal, p.laserRange) ||
                proposal.block() instanceof PowerNode q && reaches(proposal, other, q.laserRange);
    }

    static double distance(Site a, Site b) {
        return Math.hypot(x(a)-x(b), y(a)-y(b));
    }

    // Surface ore has priority over a convenient straight laser. A bounded
    // search failure is not evidence that every off-ore route is impossible.
    static boolean avoidsOre(Site site) {
        if (!(site.block() instanceof PowerNode)) return true;
        int size=site.block().size, min=-(size-1)/2;
        for (int i=min;i<min+size;i++) for (int j=min;j<min+size;j++) {
            Tile tile=world.tile(site.tile().x+i,site.tile().y+j);
            if (tile==null || tile.drop()!=null && !tile.drop().lowPriority ||
                    tile.floor().attributes.get(mindustry.world.meta.Attribute.heat)>0) return false;
        }
        return true;
    }

    static boolean append(Site source, Site target, List<Site> parts, boolean budgeted,
                          Predicate<Site> placeable) {
        var small=(PowerNode)powerNode;
        var large=(PowerNode)powerNodeLarge;
        double length = distance(source, target);
        if (length > large.laserRange*MAX_RELAYS) return false;
        for (PowerNode node : new PowerNode[]{small,large}) {
            if (node.size > 2 || !node.autolink || !node.isPlaceable() ||
                    !node.unlockedNowHost() || node.isBanned()) continue;
            int first = Math.max(1, (int)Math.ceil((length-(source.block().size+target.block().size)*.5)
                    / (node.laserRange-.1)) - 1);
            int last = node == small && !budgeted ? 1 : Math.min(MAX_RELAYS,first+1);
            for (int count=first; count<=last; count++) {
                int mark = parts.size();
                Site prior = source;
                for (int j=count; j>0; j--) {
                    Site point = bridge(node, prior, target, j, placeable);
                    if (point == null) break;
                    parts.add(point);
                    prior = point;
                    if (linked(point, target)) return true;
                }
                while (parts.size()>mark) parts.remove(parts.size()-1);
            }
        }
        return false;
    }

    static Site span(Site source, Site target, Predicate<Site> placeable) {
        var tower=(PowerNode)surgeTower;
        if (!tower.autolink || tower.size!=2 || !tower.canBeBuilt() || !tower.isPlaceable() ||
                !tower.unlockedNowHost() || tower.isBanned() ||
                distance(source,target)>2*tower.laserRange+(source.block().size+target.block().size)*.5) return null;
        return bridge(tower,source,target,1,placeable);
    }

    private static Site bridge(PowerNode node, Site prior, Site target, int remaining, Predicate<Site> placeable) {
        int x0 = Math.round(x(prior)+(x(target)-x(prior))/(remaining+1)-node.offset/tilesize);
        int y0 = Math.round(y(prior)+(y(target)-y(prior))/(remaining+1)-node.offset/tilesize);
        // With only one possible long span the first clear site may be
        // well off the centre line, outside a competing pole's reach.
        int radius=node==surgeTower ? (int)Math.ceil(node.laserRange+1):6;
        for (int r=0; r<=radius; r++) {
            for (int i=-r; i<=r; i++) for (int j=-r; j<=r; j+=Math.abs(i)==r ? 1 : 2*r) {
                Tile t = world.tile(x0+i,y0+j);
                if (t == null || t.block()!=air) continue;
                Site at = new Site(t,node,0);
                if (!linked(at,prior) || remaining==1 && !linked(at,target) || !avoidsOre(at) || !placeable.test(at)) continue;
                if (remaining>1 && distance(at,target)>=distance(prior,target)) continue;
                return at;
            }
        }
        return null;
    }
}
