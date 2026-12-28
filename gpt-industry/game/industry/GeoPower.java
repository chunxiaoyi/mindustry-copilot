package industry;

import arc.util.Log;
import java.util.*;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.Tiles;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import mindustry.world.blocks.power.PowerGraph;
import mindustry.world.blocks.power.PowerNode;
import mindustry.world.blocks.power.ThermalGenerator;

import static mindustry.Vars.*;
import static industry.RelayRoute.*;
import static mindustry.content.Blocks.*;

/** One session's unbuffered networks. All public estimates use power/second.
 * Place the loads, then these sites in order. Only vanilla proximity and auto-links are used. */
final class GeoPower {
    record Plan(List<Site> sites, double generation, double demand, double assigned,
                List<Site> loads, Building reuse) {}
    private record Supply(Site site, Building live, double output, double assigned, double rank) {}
    private record Grid(double generation, double assigned) {}
    private record Receipt(int id, Site site, Team team) {}

    private final Map<Building,Receipt> built = new IdentityHashMap<>();
    private final Map<Building,Turbine> turbines = new IdentityHashMap<>();

    // Spore delivery is intermittent. Count actual turbine energy, including
    // dry frames, over two consecutive windows. No credit for battery discharge.
    private static final class Turbine {
        double energy, previous, available;
        int ticks;
        PowerGraph grid;
        void observe(Building b) {
            var now=b.power.graph;
            if (!b.enabled || grid!=now || now.getBatteryStored()<=0) {
                grid=now;
                ticks=0;
                energy=previous=available=0;
                return;
            }
            energy+=b.getPowerProduction()*Math.min(1,b.timeScale());
            if (++ticks>=450) {
                double rate=energy*60/ticks;
                available=Math.min(previous,rate);
                previous=rate;
                ticks=0;
                energy=0;
            }
        }
    }

    boolean observe() {
        boolean changed=false;
        for (var e:turbines.entrySet()) {
            var b=e.getKey();
            if (!ours(b)) continue;
            var meter=e.getValue();
            boolean ready=meter.available>0;
            meter.observe(b);
            changed |= !ready && meter.available>0;
        }
        return changed;
    }
    private FuelPower fuel;
    private WaterPower water;
    private final Map<Tile,Site> pending = new IdentityHashMap<>();
    private final Set<Site> spans = new HashSet<>();
    private final Set<Plan> orders = Collections.newSetFromMap(new IdentityHashMap<>());
    private final ThermalGenerator plant = (ThermalGenerator)thermalGenerator;
    private final PowerNode small = (PowerNode)powerNode, large = (PowerNode)powerNodeLarge;
    private static final int OPTIONS = 8;
    private final int reach = (int)(large.laserRange * MAX_RELAYS);
    private Tiles indexed;
    private boolean[] warm;
    private ThermalLayout layout;
    private ThermalLayout.Tiling tiling;
    private int[] hotCells;
    private Team layoutTeam;
    private double layoutTick;
    private float watch;

    // A live order can leave a full drill's worth of spare capacity. Speed
    // its completion with a helper, but never spend that electricity in advance.
    boolean hasFutureSurplus() {
        for (Plan p : orders) if (p.generation >= p.assigned + 2*p.demand) return true;
        return false;
    }

    // The blast planner can only reuse generation credited in budget().
    // A remote plant still warrants a real network search.
    boolean hasReusableSource() {
        for (Building b : built.keySet()) if ((b.block == plant || turbines.containsKey(b)) && ours(b)) return true;
        return false;
    }

    void claim(Plan plan) {
        if (plan == null || !orders.add(plan)) return;
        for (var s : plan.loads) pending.put(s.tile(), s);
        for (var s : plan.sites) {
            pending.put(s.tile(), s);
            if (s.block()==surgeTower) spans.add(s);
        }
    }

    void drop(Plan plan) {
        if (plan == null || !orders.remove(plan)) return;
        for (var s : plan.loads) pending.remove(s.tile(), s);
        for (var s : plan.sites) {
            pending.remove(s.tile(), s);
            if (s.block()==surgeTower) spans.remove(s);
        }
    }

    boolean remember(Plan plan) {
        if (plan == null) return false;
        drop(plan);
        var drill = plan.loads.get(0).tile().build;
        if (drill == null || drill.power == null) return false;
        if (plan.reuse != null && (!ours(plan.reuse) || plan.reuse.power.graph != drill.power.graph)) {
            Log.warn("[industry] Unlinked reused grid at @", plan.loads.get(0));
            return false;
        }
        Team team = drill.team;
        var sites = new ArrayList<>(plan.loads);
        sites.addAll(plan.sites);
        for (Site site : sites) {
            var b = site.tile().build;
            if (!site.installed(team) || site.block().hasPower &&
                    (b.power == null || b.power.graph != drill.power.graph)) {
                Log.warn("[industry] Incomplete thermal network at @", site);
                return false;
            }
        }
        for (Site site : sites) {
            var b = site.tile().build;
            built.put(b, new Receipt(b.id, site, team));
            if (b.block==steamGenerator) turbines.computeIfAbsent(b,k->new Turbine());
        }
        return true;
    }

    private boolean ours(Building b) {
        Receipt r = built.get(b);
        return r != null && b.id == r.id && b.isValid() && r.site.tile().build == b && r.site.installed(r.team);
    }

    private boolean commissioned(Building b) {
        if (ours(b)) return true;
        Site s = pending.get(b.tile);
        return s != null && (b.block == s.block() ||
                b instanceof ConstructBuild c && !c.activeDeconstruct && c.current == s.block());
    }

    boolean adjacentStation(Building b, Team team) {
        return b!=null && b.team==team && b.block==plant && ours(b);
    }

    // At full output the consumers draw their configured usage, even if buffers are currently full.
    private static double draw(Block block) {
        return block.consPower == null || block.consPower.buffered ? 0 : block.consPower.usage * 60d;
    }

    private double generation(Tile anchor) {
        float heat = plant.sumAttribute(plant.attribute, anchor.x, anchor.y);
        return Math.max(0, heat + Math.min(0, plant.attribute.env())) * plant.powerProduction * 60d;
    }

    private Grid budget(PowerGraph graph) {
        double total = 0, assigned = 0;
        for (Building b : graph.all) {
            // A detached or partial job, a player attachment, or a replacement freezes reuse.
            if (!ours(b)) return null;
            if (b.block == plant && b.enabled)
                total += Math.min(1, b.timeScale()) * Math.min(generation(b.tile), b.getPowerProduction()*60d);
            if (turbines.containsKey(b)) {
                var meter=turbines.get(b);
                if (meter.grid==graph && graph.getBatteryStored()>0) total+=meter.available;
            }
            assigned += draw(b.block) * Math.max(1, b.timeScale());
        }
        for (Plan order : orders) {
            Building b = order.reuse;
            if (b != null && b.power != null && b.power.graph == graph) assigned += order.demand;
        }
        return new Grid(total, assigned);
    }

    // A comfort target for *spare* investment. It never changes the minimum
    // used to admit a production order. All rates are per second, not per tick.
    static double desired(double restart) {
        return restart<=0 ? 0 : restart + Math.max(1000,Math.min(15000,restart));
    }

    private long nextReview;

    /** Consider one independently payable addition to an actual connected grid.
     * Never spend predicted power, count another island or displace an active job. */
    IndustryOrder reinforce(Team team, Access access, Materials.Funding funds, long now,
                            java.util.function.Consumer<String> log) {
        if (now<nextReview || built.isEmpty() || !orders.isEmpty()) return null;
        nextReview=now+900;
        index();
        var roots=new TreeMap<Integer,Building>();
        for (var b:built.keySet()) {
            if (!ours(b) || b.power==null || b.team!=team ||
                    !(b.block instanceof PowerNode || b.block==plant || b.block==steamGenerator)) continue;
            roots.merge(b.power.graph.getID(),b,(a,c)->a.tile.pos()<c.tile.pos()?a:c);
        }
        var stock=new HashMap<mindustry.type.Item,Integer>();
        for (var item:content.items()) stock.put(item,funds.free(item));
        // Split one base-level comfort margin in proportion to restart load.
        // Do not grant another island's spare watts to this one.
        var accounts=new LinkedHashMap<Building,Grid>();
        double restart=0, available=0;
        for (var root:roots.values()) {
            var grid=budget(root.power.graph);
            if (grid==null || grid.assigned<=0) continue;
            accounts.put(root,grid);
            restart+=grid.assigned;
            available+=grid.generation;
        }
        if (restart<=0) return null;
        // Spare capacity is a single base preference. A remote surplus
        // never covers restart, or changes a production order's local budget.
        boolean comfortable=available>=desired(restart);
        double ratio=desired(restart)/restart;
        Plan winner=null;
        double best=0, goal=0;
        for (var root:accounts.keySet()) {
            var graph=root.power.graph;
            var grid=accounts.get(root);
            double target=ratio*grid.assigned, gap=target-grid.generation;
            if (gap<=0 || comfortable && grid.generation>=grid.assigned) continue;
            // Let a newly commissioned spore station complete its observation window.
            if (graph.all.contains(b->turbines.containsKey(b) && turbines.get(b).available<=0)
                    && graph.getBatteryStored()>0) continue;
            var anchor=built.get(root).site;
            var search=new Search(team,access,Set.of(),List.of(anchor),Math.min(gap,300));
            search.stock=stock;
            if (plant.unlockedNowHost() && plant.isPlaceable() && !plant.isBanned()) search.thermal();
            if (search.best==null) search.waterStation(true);
            var extra=search.best;
            if (extra==null || extra.sites.isEmpty()) continue;
            // Compare the useful fraction of the goal with capital put at risk.
            // A nearly exhausted input can make optional work worth deferring.
            double exposure=0;
            for (var e:Materials.bill(extra.sites).entrySet())
                exposure=Math.max(exposure,e.getValue()/(double)Math.max(1,funds.free(e.getKey())));
            double score=Math.min(gap,extra.generation)/target-exposure;
            if (score<=best) continue;
            best=score;
            goal=target;
            winner=new Plan(extra.sites,grid.generation+extra.generation,0,grid.assigned,
                    List.of(anchor),root);
        }
        if (winner==null) return null;
        log.accept("power expansion grid="+winner.reuse.power.graph.getID()+" restart="+winner.assigned+
                " goal="+goal+" projected="+winner.generation+" bill="+Materials.bill(winner.sites));
        return IndustryOrder.reinforcement(winner,funds.payer);
    }

    // Check a real route to a managed grid with insufficient capacity. No
    // transfer between islands, no credit from pending or buffered energy.
    record Extension(Plan addition,List<Site> relays,double watts) {}

    Extension extend(Team team, Access access, Set<Tile> occupied, List<Site> loads,
                     Map<mindustry.type.Item,Integer> stock) {
        if (built.isEmpty() || loads.isEmpty() || !plant.unlockedNowHost() ||
                !plant.isPlaceable() || plant.isBanned()) return null;
        double watts=loads.stream().mapToDouble(s->draw(s.block())).sum();
        if (watts<=0) return null;
        var link=new Search(team,access,occupied,loads,watts);
        link.stock=stock;
        var roots=link.sources(true);
        roots.sort(link.order);
        int remaining=OPTIONS;
        for (var root:roots) {
            if (--remaining<0) break;
            link.parts.clear();
            if (!link.wire(root.site) || !link.affordable()) continue;
            // The future plant and the extension must fit at the same time.
            var avoid=new WorkArea(access);
            avoid.avoid(link.parts);
            var balance=new HashMap<>(stock);
            Materials.bill(link.parts).forEach((i,n)->balance.merge(i,-n,Integer::sum));
            double deficit=root.assigned+watts-root.output;
            var station=new Search(team,avoid,occupied,List.of(root.site),deficit);
            station.stock=balance;
            station.thermal();
            // New generation can join another thermal already connected to
            // this same managed grid. Keep both the feeder and its bill.
            if (station.best==null && link.remoteSupply) {
                int taps=OPTIONS;
                for (var tap:roots) {
                    if (tap==root || tap.site.block()!=plant ||
                            tap.live.power.graph!=root.live.power.graph) continue;
                    station=new Search(team,avoid,occupied,List.of(tap.site),deficit);
                    station.stock=balance;
                    station.thermal();
                    if (station.best!=null || --taps==0) break;
                }
            }
            if (station.best==null) continue;
            var extra=station.best;
            var plan=new Plan(extra.sites,root.output+extra.generation,0,root.assigned,
                              List.of(root.site),root.live);
            return new Extension(plan,List.copyOf(link.parts),watts);
        }
        return null;
    }

    private void index() {
        if (indexed == world.tiles) return;
        indexed = world.tiles;
        layout=null;
        tiling=null;
        warm = new boolean[indexed.width * indexed.height];
        var cells=new arc.struct.IntSeq();
        // A 2x2 generator's anchor can be cold even if its other three cells are hot.
        for (Tile t : indexed) if (t.floor().attributes.get(plant.attribute) > 0) {
            cells.add(t.x+t.y*indexed.width);
            for (int dx = 0; dx < 2; dx++) for (int dy = 0; dy < 2; dy++)
                if (t.x >= dx && t.y >= dy) warm[(t.y-dy)*indexed.width+t.x-dx] = true;
        }
        hotCells=cells.toArray();
        watch = large.laserRange + 4;
        for (Block b : content.blocks()) if (b instanceof PowerNode n && n.autolink)
            watch = Math.max(watch, n.laserRange + 4);
    }

    // Simultaneous bids use one packing of actual vacant ground. A temporary
    // reservation cannot justify splitting a patch. Permissions, occupation
    // and auto-links are rechecked by Search.placeable for every real quote.
    private ThermalLayout packing(Team team) {
        if (layout!=null && layoutTeam==team && layoutTick==state.tick) return layout;
        if (tiling==null || layoutTeam!=team) {
            int w=indexed.width;
            var hot=new boolean[w*indexed.height];
            for (int i:hotCells) hot[i]=indexed.get(i%w,i/w).block()==air;
            tiling=new ThermalLayout.Tiling(w,indexed.height,hot,
                    i->Site.free(indexed.get(i%w,i/w),plant,0,team,cell->Access.OPEN));
        }
        layoutTeam=team;
        layoutTick=state.tick;
        layout=new ThermalLayout((x,y) -> {
            if (!indexed.in(x,y) || !warm[x+y*indexed.width] || !tiling.allows(x,y)) return 0;
            var t=indexed.get(x,y);
            return Site.free(t,plant,0,team,cell -> Access.OPEN) ? generation(t) : 0;
        });
        return layout;
    }

    boolean clear(Team team, Site site) {
        return clear(team,site,null);
    }

    private boolean clear(Team team, Site site, Set<PowerGraph> verified) {
        index();
        // A crossing must join exactly the two ends of its own project.
        // Even a friendly pole outranks its generator in the native search.
        // Exclude competing projects in both quotation orders. During
        // construction the project's own claimed endpoints are expected.
        boolean quoting=pending.get(site.tile())!=site;
        boolean crossing=quoting && site.block()==surgeTower;
        if (crossing) {
            for (var other:pending.values())
                if (other.block().hasPower && intercept(site,other)) return false;
        } else if (quoting && !spans.isEmpty()) {
            for (var tower:spans) if (intercept(site,tower)) return false;
        }
        float r = watch * tilesize;
        return !team.data().buildingTree.intersect(site.tile().worldx()-r, site.tile().worldy()-r, r*2, r*2, b -> {
            Block type = b instanceof ConstructBuild c ? c.current : b.block;
            if (type == null || !type.hasPower || !type.connectedPower ||
                    !intercept(site, new Site(b.tile, type, 0))) return false;
            if (crossing || !commissioned(b)) return true;
            // A player may have attached an unrelated load to our node outside this search.
            if (b.power != null && (verified==null || !verified.contains(b.power.graph))) {
                for (Building peer : b.power.graph.all)
                    if (!commissioned(peer)) return true;
                if (verified!=null) verified.add(b.power.graph);
            }
            return false;
        });
    }

    /** Guard automatically created links against later changes, without configuring player nodes. */
    boolean safe(Plan plan, Team team) {
        if (plan == null) return true;
        if (plan.reuse != null && !ours(plan.reuse)) return false;
        for (Site s : plan.loads) if (!avoidsOre(s) || !clear(team, s)) return false;
        for (Site s : plan.sites) if (!avoidsOre(s) || !clear(team, s)) return false;
        return true;
    }

    Plan plan(Team team, Access access, Set<Tile> occupied, Site drill, List<Site> pumps) {
        if (plant.size != 2 || drill == null || draw(drill.block()) <= 0) return null;
        index();
        var loads = new ArrayList<Site>();
        loads.add(drill);
        double demand = draw(drill.block());
        for (Site pump : pumps) if (draw(pump.block()) > 0) {
            loads.add(pump);
            demand += draw(pump.block());
        }
        for (var load : loads) if (!clear(team, load)) return null;
        var search = new Search(team, access, occupied, List.copyOf(loads), demand);
        search.reuse();
        if (search.best != null && search.best.sites.size() <= 1) return search.best;
        if (plant.unlockedNowHost() && plant.isPlaceable() && !plant.isBanned()) search.thermal();
        return search.best;
    }

    // Failure describes the furthest verified step of this bounded search.
    // It carries neither an executable grid nor permission to build a station.
    sealed interface Connection permits Service, Gap {}
    record Service(Plan grid, List<Site> mines) implements Connection {}
    enum Gap implements Connection { CONFLICT, NO_LOAD, NO_OFFER, NO_LINK, GRID_BUDGET, STARTER }

    Plan miningStation(Team team, Access access, Set<Tile> occupied, Site drill, List<Site> pumps,
                       Materials.Funding funds) {
        var devices=new ArrayList<Site>();
        devices.add(drill);
        devices.addAll(pumps);
        var stock=new HashMap<mindustry.type.Item,Integer>();
        for (var item:content.items()) stock.put(item,funds.free(item));
        // Allow a builder to bootstrap the first copper or lead stream. The
        // complete bill still has to pass Funding.gather and real payment.
        for (var item:List.of(mindustry.content.Items.copper,mindustry.content.Items.lead))
            stock.put(item,Math.max(stock.get(item),funds.payer.storageCapacity-funds.floors.getOrDefault(item,0)));
        for (var e:Materials.bill(devices).entrySet())
            if (stock.merge(e.getKey(),-e.getValue(),Integer::sum)<0) return null;
        var loads=devices.stream().filter(s->draw(s.block())>0).toList();
        for (var s:loads) if (!clear(team,s)) return null;
        double demand=loads.stream().mapToDouble(s->draw(s.block())).sum();
        var search=new Search(team,access,occupied,loads,demand);
        search.stock=stock;
        search.waterStation(true);
        return search.best;
    }

    // Do not let the lack of silicon, glass or titanium for the first
    // generator/long relay prevent the very industry which supplies it.
    Connection factory(Team team, Access access, Set<Tile> occupied, List<Site> loads,
                    Map<mindustry.type.Item,Integer> inventory, boolean heat, boolean advanced) {
        return factory(team,access,occupied,loads,inventory,heat,advanced,new HashMap<>());
    }

    // One synchronous survey uses a fixed team, permission view and world.
    // Its proposed buildings, prices and load reservations change on every bid.
    Connection factory(Team team, Access access, Set<Tile> occupied, List<Site> loads,
                    Map<mindustry.type.Item,Integer> inventory, boolean heat, boolean advanced,
                    Map<Site,Boolean> pads) {
        index();
        double demand=0;
        for (Site s:loads) {
            if (!clear(team,s)) return Gap.CONFLICT;
            demand+=draw(s.block());
        }
        if (demand<=0) return Gap.NO_LOAD;
        var search=new Search(team,access,occupied,List.copyOf(loads),demand);
        search.stock=inventory;
        search.pads=pads;
        search.reuse();
        if (heat && plant.unlockedNowHost() && plant.isPlaceable() && !plant.isBanned() &&
                (search.best==null || search.best.sites.size()>1)) search.thermal();
        if (search.best==null || search.best.sites.stream().filter(s -> s.block()==plant).count()>1)
            search.waterStation(advanced);
        if (search.best!=null) return new Service(search.best,search.waterMines);
        if (advanced && heat && search.remoteSupply && search.gap()==Gap.NO_LINK) {
            var extension=extend(team,access,occupied,search.loads,inventory);
            if (extension!=null) {
                var extra=extension.addition;
                var parts=new ArrayList<>(extra.sites);
                parts.addAll(extension.relays);
                return new Service(new Plan(List.copyOf(parts),extra.generation,demand,
                        extra.assigned,search.loads,extra.reuse),List.of());
            }
        }
        if (advanced) return search.gap();
        if (fuel==null) fuel=new FuelPower();
        for (var source:fuel.candidates(team,access,occupied,loads.get(0),demand,reach,s->clear(team,s))) {
            var taken=new HashSet<>(occupied);
            for (Site s:source.drills()) s.occupy(taken);
            var backup=new Search(team,access,taken,List.copyOf(loads),demand);
            backup.stock=inventory;
            backup.parts.addAll(source.generators());
            if (!backup.wire(source.generators().get(0)) || !backup.affordable()) {
                search.include(backup);
                continue;
            }
            return new Service(new Plan(List.copyOf(backup.parts),source.generation(),demand,0,
                    List.copyOf(loads),null),source.drills());
        }
        return search.gap();
    }

    private final class Search {
        final Team team;
        final Access access;
        final Set<Tile> occupied;
        final List<Site> loads;
        final List<Site> internal;
        final boolean remoteSupply;
        final Site drill;
        final double demand;
        final List<Site> parts = new ArrayList<>();
        Map<mindustry.type.Item,Integer> stock;
        private boolean triedLink, linked, missingStarter, shortOfParts;

        private void include(Search other) {
            triedLink|=other.triedLink;
            linked|=other.linked;
            missingStarter|=other.missingStarter;
            shortOfParts|=other.shortOfParts;
        }

        private Gap gap() {
            if (missingStarter) return Gap.STARTER;
            if (linked || shortOfParts && !triedLink) return Gap.GRID_BUDGET;
            return triedLink ? Gap.NO_LINK : Gap.NO_OFFER;
        }

        Plan best;
        double bestCost = Double.POSITIVE_INFINITY;

        Search(Team team, Access access, Set<Tile> occupied, List<Site> loads, double demand) {
            this.team = team;
            this.access = access;
            this.occupied = occupied;
            this.loads = loads;
            this.internal = loads.stream().filter(s->s.block() instanceof PowerNode).toList();
            this.remoteSupply = internal.size()>1 && loads.stream().anyMatch(s->s.block()==massDriver);
            this.drill = loads.get(0);
            this.demand = demand;
        }

        void reuse() { evaluate(sources(false)); }

        List<Supply> sources(boolean insufficient) {
            var candidates = new ArrayList<Supply>();
            var grids = new IdentityHashMap<PowerGraph,Grid>();
            for (Building b : built.keySet()) {
                if (b.team != team || !ours(b) || b.power == null || !b.within(drill.tile(), reach*tilesize)) continue;
                if (b.block instanceof PowerNode n) {
                    int free=n.maxNodes-b.power.links.size;
                    if (free<1) continue;
                    if (free<loads.size()) {
                        // A plant wired through its own poles needs one trunk.
                        // Other loads can still attach to this live pole before
                        // the trunk arrives. Allow for those and pending jobs.
                        if (internal.size()<2 || !canTap(b,free)) continue;
                    }
                } else if (b.block != plant && b.block!=steamGenerator) continue;
                var graph = b.power.graph;
                if (!grids.containsKey(graph)) grids.put(graph, budget(graph));
                Grid grid = grids.get(graph);
                if (grid==null || (grid.generation<grid.assigned+demand)!=insufficient) continue;
                candidates.add(new Supply(built.get(b).site, b, grid.generation, grid.assigned,
                        b.dst(drill.tile())/tilesize));
            }
            return candidates;
        }

        private boolean canTap(Building b,int free) {
            var source=built.get(b).site;
            for (var p:pending.values())
                if (p.block().hasPower && intercept(p,source) && --free<=0) return false;
            for (var load:loads)
                if (intercept(load,source) && --free<=0) return false;
            return true;
        }

        private final List<Supply> partial = new ArrayList<>();

        void thermal() {
            parts.clear();
            var candidates = new ArrayList<Supply>();
            int limit = reach;
            Tile root = drill.tile();
            for (int ring=0; ring<=limit; ring++) {
                for (int i=-ring; i<=ring; i++) {
                    hot(root.x+i,root.y-ring,candidates);
                    if (ring>0) hot(root.x+i,root.y+ring,candidates);
                    if (Math.abs(i)<ring) {
                        hot(root.x-ring,root.y+i,candidates);
                        hot(root.x+ring,root.y+i,candidates);
                    }
                }
                if (!candidates.isEmpty()) limit = Math.min(limit, ring + 12);
            }
            evaluate(candidates);
            if (best==null && stock!=null) combineGenerators();
        }

        // Work from strong deposits towards weaker ones. Each additional
        // generator must have its own free footprint and a real tie line.
        private void combineGenerators() {
            // Even free wiring cannot rescue an unaffordable group of
            // thermals. Bound production with the strongest sites, ignoring
            // overlap. Keep partial intact for a water station's starter.
            partial.sort(Comparator.comparingDouble(Supply::output).reversed().thenComparing(order));
            int max=partial.size();
            if (stock!=null) {
                var cost=new HashMap<mindustry.type.Item,Integer>();
                Materials.add(cost,plant,1);
                for (var e:cost.entrySet()) max=Math.min(max,stock.getOrDefault(e.getKey(),0)/e.getValue());
            }
            double upper=0;
            for (int i=0;i<max;i++) upper+=partial.get(i).output;
            if (upper+1e-6<demand) {
                if (max<partial.size()) shortOfParts=true;
                return;
            }
            for (int i=0;i<Math.min(OPTIONS,partial.size());i++) {
                var root=partial.get(i);
                parts.clear();
                parts.add(root.site);
                double total=root.output;
                for (var other:partial) {
                    if (total>=demand) break;
                    if (!placeable(other.site)) continue;
                    int mark=parts.size();
                    var nearest=parts.stream().min(Comparator.comparingDouble(s -> distance(s,other.site))).orElseThrow();
                    parts.add(other.site);
                    if (!affordable()) {
                        parts.remove(mark);
                        shortOfParts=true;
                        break;
                    }
                    if (!connect(nearest,other.site) || !affordable()) {
                        parts.subList(mark,parts.size()).clear();
                        continue;
                    }
                    total+=other.output;
                }
                if (total>=demand && wire(root.site) && affordable()) {
                    best=new Plan(List.copyOf(parts),total,demand,0,loads,null);
                    return;
                }
            }
        }

        void hot(int x, int y, List<Supply> candidates) {
            if (!indexed.in(x,y) || !warm[x+y*indexed.width]) return;
            Tile t = indexed.get(x,y);
            if (occupied.contains(t) || t.block() != air) return;
            double distance = t.dst(drill.tile()) / tilesize;
            if (distance > reach) return;
            double output = packing(team).output(x,y);
            if (output<=0) return;
            if (output < demand) {
                if (stock==null || output<=0) return;
                Site s=new Site(t,plant,0);
                if (placeable(s)) {
                    partial.add(new Supply(s,null,output,0,distance));
                    if (partial.size()>OPTIONS*OPTIONS) {
                        partial.sort(Comparator.comparingDouble(Supply::output).reversed().thenComparing(order));
                        partial.remove(partial.size()-1);
                    }
                }
                return;
            }
            double rank = distance - (output >= 2*demand ? 10 : 0) - output/120;
            if (candidates.size() == OPTIONS && rank > candidates.get(OPTIONS-1).rank) return;
            Site site = new Site(t, plant, 0);
            if (!placeable(site)) return;
            candidates.add(new Supply(site,null,output,0,rank));
            candidates.sort(order);
            if (candidates.size()>OPTIONS) candidates.remove(OPTIONS);
        }

        List<Site> waterMines=List.of();

        // A cold spore plant cannot start itself. Compare a complete, independently
        // bootstrapped water station with the bill for the thermals it can replace.
        // Net output excludes the pump, cultivation and all stored battery charge.
        void waterStation(boolean advanced) {
            if (stock==null) return;
            // Ordinary shallows supplied 1028/s after the station's own consumption.
            // Keep the starter out of steady supply and never sell battery discharge.
            double net=1000;
            if (demand>net) return;
            if (water==null) water=new WaterPower();
            // Only the thermal-start option competes with an existing
            // winner below. All rotations need the same equipment plus at
            // least that starter, even if the entire tie line were free.
            if (best!=null && (partial.isEmpty() || water.buildTime()+plant.buildTime>=
                    best.sites.stream().mapToDouble(s->s.block().buildTime).sum())) return;
            for (var layout:water.candidates(team,access,occupied,drill.tile())) {
                if (layout.stream().anyMatch(s -> !clear(team,s))) continue;
                var node=layout.get(0);
                parts.clear();
                parts.addAll(layout);
                if (!affordable()) {
                    shortOfParts=true;
                    continue;
                }
                var footprint=new HashSet<Tile>();
                for (var s:layout) s.occupy(footprint);
                var reserved=new HashSet<>(occupied);
                reserved.addAll(footprint);
                for (var t:footprint) for (int d=0;d<4;d++) reserved.add(t.nearby(d));
                for (var start:partial) {
                    if (start.output<60) continue;
                    parts.clear();
                    parts.addAll(layout.subList(1,layout.size()));
                    parts.add(node);
                    if (!placeable(start.site)) continue;
                    parts.add(start.site);
                    if (!affordable()) { shortOfParts=true; break; }
                    if (!connect(node,start.site) || !wire(node) || !affordable()) continue;
                    if (best!=null) {
                        // A more expensive power site needs a usable advantage.
                        double price=parts.stream().mapToDouble(s -> s.block().buildTime).sum();
                        double prior=best.sites.stream().mapToDouble(s -> s.block().buildTime).sum();
                        if (price>=prior) continue;
                    }
                    best=new Plan(List.copyOf(parts),net,demand,0,loads,null);
                    return;
                }
                if (best!=null) continue;
                if (advanced) {
                    // Supply the cold pump and cultivators without circularly
                    // relying on the very electric mine we want to start.
                    parts.clear();
                    parts.addAll(layout.subList(1,layout.size()));
                    parts.add(node);
                    if (!wire(node) || !affordable()) continue;
                    var starter=SolarStarter.plan(team,access,node,occupied,parts,stock,this::placeable);
                    if (starter.isEmpty()) {
                        missingStarter=true;
                        continue;
                    }
                    parts.addAll(starter);
                    best=new Plan(List.copyOf(parts),net,demand,0,loads,null);
                    return;
                }
                // A dedicated coal burner can bootstrap an otherwise isolated station.
                // Its mine cannot share a footprint with the station or any tie line.
                if (fuel==null) fuel=new FuelPower();
                for (var seed:fuel.candidates(team,access,reserved,node,60,reach,s->clear(team,s))) {
                    var taken=new HashSet<>(reserved);
                    for (Site s:seed.drills()) s.occupy(taken);
                    var start=new Search(team,access,taken,loads,demand);
                    start.stock=new HashMap<>(stock);
                    Materials.bill(seed.drills()).forEach((q,n) -> start.stock.merge(q,-n,Integer::sum));
                    if (start.stock.values().stream().anyMatch(n->n<0)) continue;
                    start.parts.addAll(layout.subList(1,layout.size()));
                    start.parts.add(node);
                    start.parts.addAll(seed.generators());
                    if (!start.connect(node,seed.generators().get(0)) ||
                            !start.wire(node) || !start.affordable()) {
                        include(start);
                        continue;
                    }
                    waterMines=seed.drills();
                    best=new Plan(List.copyOf(start.parts),net,demand,0,loads,null);
                    return;
                }
            }
        }

        final Comparator<Supply> order = Comparator.comparingDouble(Supply::rank).thenComparingInt(s -> s.site.tile().pos());

        boolean affordable() {
            if (stock==null) return true;
            for (var e:Materials.bill(parts).entrySet())
                if (stock.getOrDefault(e.getKey(),0)<e.getValue()) return false;
            return true;
        }

        boolean wire(Site first) {
            triedLink=true;
            if (internal.size()>1)
                return wireInternal(first);
            int mark=parts.size();
            for (Site load : loads) {
                Site source = first;
                for (Site s : parts) if (s.block().hasPower && distance(s, load) < distance(source, load)) source = s;
                if (!connect(source, load)) {
                    // A single factory pole may be on the far shore from a
                    // new thermal group. Price one trunk, not one per load.
                    if (internal.size()!=1 || stock==null || first.block()!=plant ||
                            first.tile().build!=null || !parts.contains(first)) return false;
                    parts.subList(mark,parts.size()).clear();
                    return wireInternal(first);
                }
            }
            linked=true;
            return true;
        }

        // The nearest internal nodes can be separated by an unbuildable
        // gap in the middle of a solid plant. Use a real peripheral relay
        // reaching every original node, then price the remote drills too.
        private boolean wireInternal(Site first) {
            var nodes=internal;
            if (!large.isPlaceable() || !large.unlockedNowHost() || large.isBanned()) return false;
            var center=nodes.get(0).tile();
            int r=(int)large.laserRange+1;
            Site tie=null;
            double score=Double.POSITIVE_INFINITY;
            for (int i=-r;i<=r;i++) for (int j=-r;j<=r;j++) {
                var t=world.tile(center.x+i,center.y+j);
                if (t==null || occupied.contains(t) || t.block()!=air) continue;
                var candidate=new Site(t,large,0);
                double cost=distance(first,candidate);
                if (cost>=score || !avoidsOre(candidate) ||
                        !nodes.stream().allMatch(n->linked(candidate,n)) || !placeable(candidate)) continue;
                score=cost;
                tie=candidate;
            }
            if (tie==null) return false;
            parts.add(tie);
            boolean crossing=!linked(tie,first) && !connect(first,tie);
            if (crossing && (nodes.size()!=1 || !canSpan())) return false;
            // A live node with limited spare links only supplies the trunk.
            // Branch the external drill and driver routes off the new poles.
            boolean trunkOnly=first.block() instanceof PowerNode n && ours(first.tile().build) &&
                    first.tile().build.power.links.size+loads.size()>n.maxNodes;
            Site root=trunkOnly || crossing ? tie:first;
            List<Site> fringe=null;
            for (var load:loads) {
                if (linked(tie,load) || hasInternalFeed(load)) continue;
                if (internal.stream().anyMatch(p->linked(p,load))) {
                    // A closer machine may take the last link. Finish the
                    // necessary branches before pricing a dedicated rescue.
                    if (fringe==null) fringe=new ArrayList<>();
                    fringe.add(load);
                } else if (!branch(root,load)) return false;
            }
            if (fringe!=null) for (var load:fringe) {
                if (parts.stream().noneMatch(p->p.block() instanceof PowerNode && linked(p,load)) &&
                        !branch(root,load)) return false;
            }
            // The tower has two sockets. Place it last, after the two
            // local networks have assembled. It is never a branch point.
            if (crossing) {
                var tower=RelayRoute.span(first,tie,this::placeable);
                if (tower==null) return false;
                parts.add(tower);
            }
            linked=true;
            return true;
        }

        private boolean canSpan() {
            var cost=new HashMap<mindustry.type.Item,Integer>();
            Materials.add(cost,surgeTower,1);
            for (var req:cost.entrySet())
                if (stock.getOrDefault(req.getKey(),0)<req.getValue()) return false;
            return true;
        }

        private boolean branch(Site root,Site load) {
            Site source=root;
            for (var s:parts) if (s.block().hasPower && distance(s,load)<distance(source,load)) source=s;
            return connect(source,load);
        }

        // v160.9 considers poles before loads, then shorter distances.
        // Touching buildings need no laser. Treat ties and independent
        // consumers conservatively, since their graphs may not yet be joined.
        private boolean hasInternalFeed(Site load) {
            for (var pole:internal) {
                if (touches(pole,load)) return true;
                if (!linked(pole,load)) continue;
                int spare=((PowerNode)pole.block()).maxNodes;
                double radius=distance(pole,load);
                for (var other:loads) {
                    if (other==pole || other==load || touches(pole,other)) continue;
                    var block=other.block();
                    if (!block.connectedPower) continue;
                    if (!(block instanceof PowerNode) &&
                            ((!block.outputsPower && !block.consumesPower) || distance(pole,other)>radius)) continue;
                    if (linked(pole,other) && --spare==0) break;
                }
                if (spare>0) return true;
            }
            return false;
        }

        void evaluate(List<Supply> candidates) {
            candidates.sort(order);
            int remaining = OPTIONS;
            for (Supply supply : candidates) {
                parts.clear();
                if (supply.live == null) parts.add(supply.site);
                if (wire(supply.site) && affordable()) {
                    double cost = 0;
                    for (Site s : parts) cost += s.block().buildTime;
                    if (supply.live == null && supply.output >= 2*demand) cost -= small.buildTime;
                    if (cost < bestCost) {
                        bestCost = cost;
                        best = new Plan(List.copyOf(parts), supply.output, demand, supply.assigned, loads, supply.live);
                    }
                }
                if (--remaining == 0 || bestCost <= 0) break;
            }
        }

        // Only one synchronous search. A later bid or construction check
        // must notice newly attached buildings, even on the same graph.
        private final Set<PowerGraph> verified=Collections.newSetFromMap(new IdentityHashMap<>());
        Map<Site,Boolean> pads;

        boolean placeable(Site s) {
            for (int i=0;i<s.block().size;i++) for (int j=0;j<s.block().size;j++) {
                Tile t=world.tile(s.tile().x+i,s.tile().y+j);
                if (t==null || occupied.contains(t)) return false;
            }
            for (Site other : parts) {
                float span = (s.block().size+other.block().size)*.5f;
                if (Math.abs(x(s)-x(other)) < span && Math.abs(y(s)-y(other)) < span) return false;
            }
            if (pads==null) pads=new HashMap<>();
            return pads.computeIfAbsent(s,this::openPad);
        }

        private boolean openPad(Site s) {
            for (int i=0; i<s.block().size; i++) for (int j=0; j<s.block().size; j++) {
                Tile t = world.tile(s.tile().x+i, s.tile().y+j);
                if (t == null || t.block() != air) return false;
                // Side by side thermals cannot exchange items. clear() still
                // protects other players' networks, including adjacent builds.
                for (int d=0;d<4;d++) {
                    var other=t.nearbyBuild(d);
                    if (other!=null && (s.block()!=plant || !adjacentStation(other,team))) return false;
                }
            }
            return clear(team,s,verified) && s.free(team, access);
        }

        boolean connect(Site source, Site target) {
            if (linked(source, target)) {
                if (!ours(source.tile().build) || touches(source, target)) return true;
                // When the node exists first, the new load does its own
                // anchor-centred tree query. A valid laser alone is insufficient.
                var graph = source.tile().build.power.graph;
                boolean[] found = {false};
                PowerNode.getNodeLinks(target.tile(), target.block(), team, b -> {
                    if (b.power.graph == graph) found[0] = true;
                });
                if (found[0]) return true;
            }
            if (RelayRoute.append(source,target,parts,stock!=null,this::placeable)) return true;
            return remoteSupply && PowerDetour.find(source,target,parts,this::placeable);
        }
    }
}
