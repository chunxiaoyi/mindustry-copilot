package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.blocks.production.Drill;
import static mindustry.content.Blocks.*;
import static mindustry.content.Items.*;
import static mindustry.Vars.*;

/** Obtain a material that the next drill itself requires.
 * A dry laser with its own supply chain, only for the first thorium stream. */
final class FirstOre {
    private final Drill laser=(Drill)laserDrill;
    private final Map<Item,Integer> cost=new HashMap<>(), next=new HashMap<>();
    FirstOre() {
        Materials.add(cost,laser,1);
        Materials.add(next,blastDrill,1);
    }
    private long retry;
    private List<Tile> anchors;
    private FactoryGround ground;
    private record Candidate(Site pit, Tile port, int coverage, double rank) {}
    private record Saving(IndustryOrder order,Map<Item,Integer> budget,long expires) {}
    private Saving saving;
    void release() { saving=null; }

    // A priceable project can wait one estimated minute for observed lines
    // to supply the rest. It grants no build rights. Requote when funded.

    IndustryOrder choose(Unit u,Access access,Materials.Funding funds,Map<Item,Double> flow,
                          SurveyTurns turns,Consumer<String> log) {
        if (turns.advanced() || flow.containsKey(thorium) || funds.free(thorium)>=next.getOrDefault(thorium,0)
                || laser.isBanned() || !laser.unlockedNowHost() || !laser.canBeBuilt()
                || conveyor.isBanned() || !conveyor.unlockedNowHost()) {saving=null;return null;}
        for (var e:cost.entrySet()) if (funds.free(e.getKey())<e.getValue() && !flow.containsKey(e.getKey())) {saving=null;return null;}
        if (saving!=null) {
            var plan=saving.order;
            if (turns.clock()>=saving.expires || plan.sites().stream().anyMatch(s->!s.free(u.team,access))) {
                saving=null;
                retry=turns.clock()+900;
                return null;
            }
            else if (saving.budget.entrySet().stream().anyMatch(e -> funds.free(e.getKey())<e.getValue())) return null;
            else {saving=null;retry=0;}
        }
        if (turns.clock()<retry) return null;
        retry=turns.clock()+900;
        if (anchors==null) {
            anchors=new ArrayList<>();
            for(Tile t:world.tiles) if (t.drop()==thorium) anchors.add(t);
        }
        if (anchors.isEmpty()) return null;
        var routes=turns.routes;
        routes.rebuild(funds.payer,access,true,conveyor,true);
        var offers=new ArrayList<Candidate>();
        for(Tile a:anchors) {
            var pit=new Site(a,laser,0);
            if (!pit.free(u.team,access)) continue;
            int hits=0;
            boolean clear=true;
            for(int dx=-1;dx<=1;dx++) for(int dy=-1;dy<=1;dy++) {
                Tile tile=world.tile(a.x+dx,a.y+dy);
                if (ReturnRoutes.adjacentBuilding(tile,null)) clear=false;
                if (tile.drop()==thorium && laser.canMine(tile)) hits++;
            }
            if (!clear || hits<=4) continue;
            Tile port=null;
            for(int d=0;d<4;d++) for(int j=-1;j<=1;j++) {
                Tile t=switch(d){
                    case 0 -> world.tile(a.x+j,a.y+2);
                    case 1 -> world.tile(a.x+j,a.y-2);
                    case 2 -> world.tile(a.x+2,a.y+j);
                    default -> world.tile(a.x-2,a.y+j);
                };
                if(t!=null && routes.direction(t)>=0 && (port==null || routes.cost(t)<routes.cost(port))) port=t;
            }
            if (port!=null) offers.add(new Candidate(pit,port,hits,hits/(90.0+routes.cost(port))));
        }
        if(ground==null) ground=new FactoryGround();
        offers.sort(Comparator.comparingDouble(Candidate::rank).reversed());
        int tries=0;
        var sampled=new ArrayList<Tile>();
        for(var o:offers) {
            if (tries>=24) break;
            var a=o.pit.tile();
            if(sampled.stream().anyMatch(t->Math.abs(a.x-t.x)<3 && Math.abs(a.y-t.y)<3))continue;
            sampled.add(a);
            tries++;
            var cells=new HashSet<Tile>();
            o.pit.occupy(cells);
            var belts=new ArrayList<Site>();
            Tile end=o.port;
            while(end!=null && end.build==null && routes.direction(end)>=0 && cells.add(end)){
                belts.add(new Site(end,conveyor,routes.direction(end)));
                end=end.nearby(routes.direction(end));
            }
            if (end==null || end.build==null || ReturnRoutes.coreOf(end.build)==null) continue;
            var stock=new HashMap<Item,Integer>();
            for(Item i:content.items())stock.put(i,funds.free(i));
            cost.forEach((i,n) -> stock.merge(i,-n,Integer::sum));
            var connection=turns.power.factory(u.team,access,cells,List.of(o.pit),stock,ground.heat(),false);
            if (!(connection instanceof GeoPower.Service service)) continue;
            var sites=new ArrayList<Site>();
            sites.add(o.pit);
            sites.addAll(service.grid().sites());
            sites.addAll(service.mines());
            int n=sites.size();
            sites.addAll(belts);
            var bill=Materials.bill(sites);
            var order=new IndustryOrder(thorium,end.build,List.copyOf(sites),o.coverage*60d/laser.getDrillTime(thorium),
                                         service.grid(),n,null);
            if(bill.entrySet().stream().allMatch(e->funds.free(e.getKey())>=e.getValue())){
                saving=null;
                log.accept("first ore commit="+o.pit+" coverage="+o.coverage+" bill="+bill+
                        " receiver="+end.build.tile.x+","+end.build.tile.y+order.drillRecord());
                return order;
            }
            if(saving==null && bill.entrySet().stream().allMatch(e->
                   funds.free(e.getKey())+60*flow.getOrDefault(e.getKey(),0d)>=e.getValue())) {
                saving=new Saving(order,bill,turns.clock()+3600);
            }
        }
        log.accept("first ore attempts="+tries+" saving="+(saving==null?"none":saving.budget));
        return null;
    }

    boolean saving() { return saving!=null; }

    // Projected work competes for advanced inputs and land only in planning.
    // Workers never see a lower payment floor or spend forecast income.
    Materials.Funding budget(Unit u, WorkArea a, Materials.Funding funds){
        if(saving==null)return funds;
        return funds.avoid(u,a,saving.order.sites(),saving.budget);
    }
}
