package industry;

import java.util.*;
import arc.math.geom.Geometry;
import mindustry.game.Team;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.production.Drill;

import static mindustry.Vars.world;
import static mindustry.content.Blocks.*;

/** One dedicated mineral stream behind a belt port.
 * A receiver or relay must have no other place to unload. */
final class DriverInlet {
    private final DriverSupply sources;
    private final Team team;
    private final Access access;
    private final GeoPower power;
    int landings,linked;

    // Only layouts with a verified, single-material landing. An oil-fed
    // compressor has one dry port. A kiln keeps its sand locally supplied.
    static boolean supports(FactoryLibrary.Module plant,Item input) {
        if (!plant.whole()) return false;
        if (plant.output()==mindustry.content.Items.metaglass)
            return input==mindustry.content.Items.lead && plant.ports().size()==2 && plant.oil()==null;
        return input==mindustry.content.Items.titanium && Coastal.supports(plant);
    }

    // Necessary even for a fully adjacent direct sender. The real plan
    // still prices the drill feed, power, any crossing and the whole return.
    static boolean minimumFits(Map<Item,Integer> available) {
        var minimum=new HashMap<Item,Integer>();
        Materials.add(minimum,massDriver,2);
        Materials.add(minimum,blastDrill,1);
        Materials.add(minimum,titaniumConveyor,1);
        for (var e:minimum.entrySet()) if (available.getOrDefault(e.getKey(),0)<e.getValue()) return false;
        return true;
    }

    DriverInlet(Team team,Access access,GeoPower power,DriverSupply.Approach search) {
        this.team=team;
        this.access=access;
        this.power=power;
        sources=new DriverSupply(team,access,power,search);
    }

    FactoryFeeds.Plan plan(Tile inlet,int dir,Item ore,double demand,Set<Tile> keep,Set<Tile> claimed) {
        if (!massDriver.unlockedNowHost() || !massDriver.isPlaceable() || massDriver.isBanned() ||
                !titaniumConveyor.unlockedNowHost() || !titaniumConveyor.isPlaceable() ||
                sources.count(ore)==0) return null;
        int dx=Geometry.d4x(dir),dy=Geometry.d4y(dir);
        var belt=new ArrayList<Site>();
        var used=new HashSet<>(keep);
        for (int i=0;i<4;i++) {
            Tile t=world.tile(inlet.x-dx*i,inlet.y-dy*i);
            if (!DriverApproach.clear(t,null) || used.contains(t) ||
                    !Site.free(t,titaniumConveyor,dir,team,access)) return null;
            belt.add(new Site(t,titaniumConveyor,dir));
            used.add(t);
            for (int off:new int[]{0,1,-1}) {
                Tile at=world.tile(t.x-dx*2-dy*off,t.y-dy*2+dx*off);
                if (at==null || !sources.reaches(at,ore)) continue;
                var pad=new Site(at,massDriver,0);
                var area=new HashSet<Tile>();
                pad.occupy(area);
                if (area.stream().anyMatch(a->!DriverApproach.clear(a,null) || used.contains(a))
                        || !pad.free(team,access) || !power.clear(team,pad)) continue;
                pad.buffer(area);
                area.remove(t);
                if (!Collections.disjoint(area,used)) continue;
                landings++;
                var blocked=new HashSet<>(used);
                blocked.addAll(area);
                for (var segment:belt) segment.buffer(blocked);
                var link=sources.find(at,ore,demand,blocked);
                if (link==null) continue;
                linked++;
                var sites=new ArrayList<>(belt);
                sites.add(pad);
                sites.addAll(link.sites());
                for (var s:sites) s.buffer(claimed);
                int drills=(int)sites.stream().filter(s->s.block() instanceof Drill).count();
                return new FactoryFeeds.Plan(sites,Math.min(link.rate(),((Conveyor)titaniumConveyor).displayedSpeed),drills);
            }
        }
        return null;
    }
}
