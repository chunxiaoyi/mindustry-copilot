package industry;

import java.util.*;
import arc.math.geom.Point2;
import arc.math.geom.Geometry;
import mindustry.game.Team;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.MassDriver;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.distribution.Conveyor;
import industry.DriverApproach.Bank;
import industry.DriverApproach.Pit;
import static industry.DriverApproach.clear;

import static mindustry.Vars.*;
import static mindustry.content.Blocks.*;

/** Price an isolated, single-mineral route from fresh ore to an internal
 * receiver. Links are built in reverse order so configuration is valid. */
final class DriverSupply {
    record Feed(List<Site> sites,double rate,Site sender,Site relay,double capacity) {}
    private final DriverApproach approach;
    enum Approach { DIRECT_FIRST, COMPARE }
    private final Approach search;
    private final Team team;
    private final Access access;
    private final GeoPower power;
    private final Drill drill=(Drill)blastDrill;
    private final MassDriver driver=(MassDriver)massDriver;
    private final Map<Item,List<Bank>> sources=new HashMap<>();
    private FactoryFeeds spurs;

    DriverSupply(Team team,Access access,GeoPower power) {
        this(team,access,power,Approach.DIRECT_FIRST);
    }

    DriverSupply(Team team,Access access,GeoPower power,Approach search) {
        this.search=search;
        this.team=team;
        this.access=access;
        this.power=power;
        approach=new DriverApproach(team,access);
    }

    private boolean available(Site site,Set<Tile> reserved) {
        int lo=-(site.block().size-1)/2;
        for (int i=lo;i<lo+site.block().size;i++) for (int j=lo;j<lo+site.block().size;j++)
            if (reserved.contains(world.tile(site.tile().x+i,site.tile().y+j))) return false;
        return power.clear(team,site);
    }

    private List<Bank> banks(Item item) {
        return sources.computeIfAbsent(item,i->approach.banks(i,search==Approach.COMPARE));
    }

    int count(Item item) { return banks(item).size(); }

    // Necessary geometric condition only. The middle pad must also fit
    // with a clear perimeter and join the restartable factory network.
    boolean reaches(Tile target,Item item) {
        if (target==null) return false;
        for (var bank:banks(item)) if (bank.sender().within(target,2*driver.range)) return true;
        return false;
    }

    private Site link(Tile from,Tile to) {
        return new Site(from,driver,0,new Point2(to.x-from.x,to.y-from.y));
    }

    // A receiving driver can unload sideways, including while configured
    // as a transmitter. Reserve all four edges before routing other inputs.
    private Site transfer(Tile from,Tile to,Set<Tile> occupied) {
        int cx=(from.x+to.x)/2,cy=(from.y+to.y)/2;
        int limit=(int)Math.ceil(driver.range/tilesize);
        for (int r=0;r<=limit;r++) for (int i=-r;i<=r;i++) for (int j=-r;j<=r;j++) {
            if (Math.abs(i)!=r && Math.abs(j)!=r) continue;
            Tile t=world.tile(cx+i,cy+j);
            if (t==null || !t.within(from,driver.range) || !t.within(to,driver.range) || !approach.sender(t)) continue;
            var mid=link(t,to);
            var area=new HashSet<Tile>();
            mid.buffer(area);
            if (Collections.disjoint(area,occupied) && power.clear(team,mid)) return mid;
        }
        return null;
    }

    private double capacity(Tile from,Site relay,Tile to) {
        // A shared pad alternates receiving and sending. Approximate its
        // full-packet cycle by the straight-through case (two half turns)
        // and one flight. Use the longer hop even on a bent link.
        double ticks=driver.reload;
        if (relay!=null) {
            Tile mid=relay.tile();
            double span=Math.max(Math.hypot(from.x-mid.x,from.y-mid.y),Math.hypot(to.x-mid.x,to.y-mid.y));
            ticks+=2*Math.ceil(180d/driver.rotateSpeed)+Math.ceil(span*tilesize/driver.bulletSpeed);
        }
        return 60d*driver.itemCapacity/ticks;
    }

    // Price one additional short trunk into the same sending driver. This is
    // a marginal option, never another sending pad or a withdrawal from home.
    Feed supplement(Feed base,Item item,double demand,Set<Tile> reserved) {
        double gap=Math.min(demand,base.capacity)-base.rate;
        if (gap<=0) return base;
        var used=new HashSet<>(reserved);
        var sender=base.sender;
        if (base.relay!=null) base.relay.buffer(used);
        var direct=new HashSet<Tile>();
        for (var site:base.sites) {
            site.occupy(used);
            if (site.block() instanceof Drill) site.occupy(direct);
        }
        if (spurs==null) spurs=new FactoryFeeds(team,access,true,s->power.clear(team,s));
        FactoryFeeds.Plan winner=null;
        double high=0;
        int tried=0;
        for (int offset:new int[]{0,1,-1}) for (int d=0;d<4;d++) {
            int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
            var t=world.tile(sender.tile().x-dx*2-dy*offset,sender.tile().y-dy*2+dx*offset);
            if (t==null || used.contains(t) || !clear(t,null)) continue;
            if (++tried>5) return join(base,winner);
            var spur=spurs.plan(t,d,item,gap,used,null,FactoryFeeds.Mode.WET);
            // All these drills deliver the same ore to one driver. A parallel
            // pass is fine. A bend fed from behind by a direct drill can
            // permanently starve the side input from the remote drill.
            if (spur==null || spur.sites().stream().anyMatch(s->s.block() instanceof Conveyor &&
                    direct.contains(s.tile().nearby((s.direction()+2)&3)))) continue;
            double cost=spur.sites().stream().mapToDouble(s->s.block().buildTime).sum();
            double score=Math.min(spur.rate(),gap)/(cost+blastDrill.buildTime);
            if (score>high) {
                high=score;
                winner=spur;
            }
            if (spur.rate()>=gap && spur.sites().size()<=2) return join(base,winner);
        }
        return join(base,winner);
    }

    private Feed join(Feed base,FactoryFeeds.Plan spur) {
        if (spur==null) return base;
        var sites=new ArrayList<>(base.sites);
        sites.addAll(spur.sites());
        return new Feed(sites,Math.min(base.rate+spur.rate(),base.capacity),base.sender,base.relay,base.capacity);
    }

    Feed find(Tile target,Item item,double demand,Set<Tile> reserved) {
        var options=new ArrayList<Bank>();
        double perCell=60d/drill.getDrillTime(item);
        // Match MassDriverBuild.linkValid. An exact-radius configuration
        // can be stored by the building but never dispatches a payload.
        boolean sand=item==mindustry.content.Items.sand;
        for (var bank:sand ? approach.nearbySand(target,reserved,s->available(s,reserved)) : banks(item))
            if (bank.sender().within(target,2*driver.range) && !reserved.contains(bank.sender())) options.add(bank);
        double boost=Math.pow(drill.liquidBoostIntensity,2);
        options.sort(Comparator.comparingDouble(b -> (1+b.sender().dst(target)/driver.range*.25) /
                Math.min(demand,b.cover()*perCell*boost)));
        Feed best=null;
        double high=0;
        int attempts=0;
        for (var b:options) {
            var origin=new Site(b.sender(),driver,0);
            if (!available(origin,reserved) || b.belt().stream().anyMatch(s->reserved.contains(s.tile()))) continue;
            var pits=new ArrayList<Pit>();
            for (var p:b.pits()) if (available(p.drill(),reserved)) pits.add(p);
            if (pits.isEmpty()) continue;
            var used=new HashSet<>(reserved);
            origin.occupy(used);
            for (var p:pits) p.drill().occupy(used);
            for (var s:b.belt()) s.occupy(used);
            var sites=new ArrayList<Site>();
            Site relay=null;
            if (!b.sender().within(target,driver.range)) {
                relay=transfer(b.sender(),target,used);
                if (relay==null) continue;
                relay.buffer(used);
                sites.add(relay);
            }
            var sender=link(b.sender(),relay==null ? target:relay.tile());
            sites.add(sender);
            sites.addAll(b.belt());
            double total=0;
            for (var p:pits) {
                var water=DrillWater.plan(p.drill().tile(),used,team,access);
                if (sand && water.fraction()==0) {
                    // A well priced for one drill must not also feed the
                    // next drill, nor discharge into a different water branch.
                    var isolated=new HashSet<>(used);
                    for (var other:pits) if (other!=p) other.drill().buffer(isolated);
                    for (var s:sites) if (s.block().hasLiquids) s.buffer(isolated);
                    water=DrillWater.well(p.drill().tile(),isolated,team,access);
                }
                sites.add(p.drill());
                sites.addAll(water.sites());
                for (var s:water.sites()) {
                    if (sand) s.buffer(used);
                    else s.occupy(used);
                }
                total+=p.cover()*perCell*water.speedMultiplier();
                if (total>=demand) break;
            }
            if (!b.belt().isEmpty()) total=Math.min(total,((Conveyor)titaniumConveyor).displayedSpeed);
            double ceiling=capacity(b.sender(),relay,target);
            total=Math.min(total,ceiling);
            double score=Math.min(demand,total)/(1+b.sender().dst(target)/driver.range*.25+sites.size()*.005);
            if (relay!=null) score*=.7;
            if (score>high) {
                high=score;
                best=new Feed(sites,total,sender,relay,ceiling);
            }
            if (++attempts>=12 || total>=demand) break;
        }
        return best;
    }
}
