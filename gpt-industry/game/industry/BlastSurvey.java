package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.content.Blocks;
import mindustry.content.Items;
import mindustry.game.Team;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.production.Drill;

import static mindustry.Vars.*;

/** Compare a delivered stream with its pump, generator, grid, return path and full bill.
 * Terrain narrows the shortlist. Every winning package is quoted from the live world. */
final class BlastSurvey {
    record Plant(GeoPower.Plan grid, int coverage, double water, int equipment) {}
    private record Offer(OreParcels.Patch patch, Tile port, double rank) {}
    private final Unit unit;
    private final Team team;
    private final Access access;
    private final Materials.Funding funds;
    private final Map<Item,Double> supply;
    private final SurveyTurns turns;
    private ReturnRoutes routes;
    private boolean crossing, isolated;
    private boolean titaniumApproach;
    private final Consumer<String> log;
    private final Drill drill = (Drill)Blocks.blastDrill;
    private final Conveyor basic = (Conveyor)Blocks.conveyor, fast = (Conveyor)Blocks.titaniumConveyor;
    private final Map<Item,Integer> first = new LinkedHashMap<>();
    private final Map<Item,Integer> minimum;
    private final Set<Tile> noConnection = new HashSet<>();
    private int reachable, tried, noGrid, noFunds, feasible, payable, watered, deferred;
    private final Map<Item,Integer> options = new LinkedHashMap<>();
    private final Map<Item,Integer> waterChecks = new HashMap<>();
    private boolean mapped;
    private double best;
    private MineSurvey.Line winner;

    BlastSurvey(Unit unit, Access access, Materials.Funding funds, Map<Item,Double> supply,
                SurveyTurns turns, Consumer<String> log) {
        this.unit = unit;
        team = unit.team;
        this.access = access;
        this.funds = funds;
        this.supply = supply;
        this.turns = turns;
        routes = turns.routes;
        this.log = log;
        Materials.add(first, drill, 1);
        // A commissioned grid can remove the need to buy a new thermal source.
        minimum = new LinkedHashMap<>(first);
        if (!turns.advanced() && !turns.power.hasReusableSource())
            Materials.add(minimum, Blocks.thermalGenerator, 1);
    }

    private static boolean available(Block block) {
        return block.isPlaceable() && block.unlockedNowHost() && block.canBeBuilt() && !block.isBanned();
    }

    // Used only after the normal mine and factory choices have been exhausted.
    MineSurvey.Line bridge() {
        if (!turns.plan.checkBridge(turns.clock()) ||
                turns.parcels==null || !turns.advanced() || !available(drill) ||
                !available(fast) && !available(basic)) return null;
        for (var e:minimum.entrySet()) if (funds.free(e.getKey())<e.getValue()) return null;
        var missing=new LinkedHashSet<Item>();
        for (var p:turns.parcels.candidates) if (!supply.containsKey(p.item())) missing.add(p.item());
        if (missing.isEmpty()) return null;
        crossing=true;
        var corridor=turns.parcels.corridor(access,true);
        var belt=available(basic)?basic:fast;
        routes=new ReturnRoutes();
        routes.rebuild(funds.payer,corridor,true,belt);
        if (routes.extend(funds.payer,corridor,belt)) shortlist(turns.parcels,null,missing);
        if (!isolated) turns.plan.disconnected(turns.clock());
        log.accept("bridge survey reachable="+reachable+" priced="+tried+" viable="+feasible+
                " payable="+payable+" noGrid="+noGrid+" unfunded="+noFunds+
                " options="+options+" winner="+(winner==null?"-":winner.item()));
        return winner;
    }

    MineSurvey.Line choose(Item blocked) { return choose(blocked,null); }

    MineSurvey.Line choose(Item blocked,Set<Item> targets) {
        var ground = turns.parcels;
        boolean research = available(drill) && !minimum.containsKey(blocked)
                && (available(basic) || available(fast));
        // A teammate's projected income doesn't fund this order. Check high-tier
        // inputs first to avoid an unnecessary whole-world hand-mining search.
        if (research) for (var e : minimum.entrySet()) {
            if (funds.free(e.getKey()) < e.getValue() && !unit.canMine(e.getKey())) {
                funds.thresholds.put(e.getKey(), e.getValue());
                research = false;
            }
        }
        if (research) research = Double.isFinite(funds.gather(minimum));
        if (!research && available(drill) && !minimum.containsKey(blocked))
            turns.evidence.record(turns.clock(),log,funds,"gate","blast-drill",null,minimum);
        if (research && ground == null) ground = turns.parcels = new OreParcels();
        boolean powerPossible=research && (turns.advanced() || ground.hasHeat() || turns.power.hasReusableSource());
        if (powerPossible && !ground.candidates.isEmpty()) {
            routes.mineReturns(funds.payer, ground.corridor(access,true), available(basic) ? basic : fast, false);
            mapped = true;
            var reachableItems = shortlist(ground, blocked, targets);
            // Heat can surround a whole ore field. If there is no route at
            // all for an unserved mineral, also price narrow crossings. Do
            // not relax whole-pit reservations or external authorizations.
            var missing = new LinkedHashSet<Item>();
            for (var patch : ground.candidates)
                if ((targets==null || targets.contains(patch.item())) &&
                        !reachableItems.contains(patch.item()) && supply.getOrDefault(patch.item(), 0d) == 0)
                    missing.add(patch.item());
            if (!missing.isEmpty()) {
                routes.mineReturns(funds.payer, ground.corridor(access,false), available(basic) ? basic : fast, true);
                mapped = false;
                log.accept("blast heat-crossing candidates=" + missing);
                shortlist(ground, blocked, missing);
            }
        }
        String reason = !research ? "technology-or-materials" : !powerPossible ? "no-power-source"
                : reachable == 0 ? "no-compatible-exit" : noGrid >= tried && noFunds == 0 ? "grid" : "bill-or-output";
        log.accept("blast survey=" + (winner == null ? reason : "complete") +
                " parcels=" + (ground == null ? "unchecked" : ground.reserved()) +
                " reachable=" + reachable + " priced=" + tried + " viable=" + feasible +
                " payable=" + payable + " wet=" + watered + " options=" + options +
                " noGrid=" + noGrid + " unfunded=" + noFunds + " deferredBids=" + deferred +
                " freeCu=" + funds.free(Items.copper) + " freeTi=" + funds.free(Items.titanium)
                + " freeTh=" + funds.free(Items.thorium) + " freeSi=" + funds.free(Items.silicon));
        return winner;
    }

    void describe() {
        if (winner != null) {
            var plant = winner.plant();
            var grid = plant.grid();
            var bill = Materials.bill(winner.sites());
            log.accept("blast reserve=" + winner.sites().get(0) + " coverage=" + plant.coverage +
                    " water=" + plant.water + " powerPerSecond=" + grid.generation() +
                    " demand=" + grid.demand() + " assigned=" + grid.assigned() +
                    " belt=" + winner.sites().get(plant.equipment).block() +
                    " gatherTicks=" + Math.round(funds.gather(bill)) + " supplySites=" + grid.sites());
        }
    }

    private Set<Item> shortlist(OreParcels ground, Item blocked, Set<Item> only) {
        var groups = new LinkedHashMap<Item,List<Offer>>();
        for (var patch : ground.candidates) {
            if (only != null && !only.contains(patch.item())) continue;
            var candidate = offer(patch);
            if (candidate != null) groups.computeIfAbsent(patch.item(), k -> new ArrayList<>()).add(candidate);
        }
        titaniumApproach = !supply.containsKey(Items.titanium) && groups.containsKey(Items.titanium);
        for (var group : groups.values()) {
            group.sort(Comparator.comparingDouble(Offer::rank).reversed());
            var selected = new ArrayList<Tile>();
            int start = feasible;
            for (var offer : group) {
                Tile a = offer.patch.anchor();
                if (selected.stream().anyMatch(t -> Math.abs(t.x-a.x)<4 && Math.abs(t.y-a.y)<4)) continue;
                selected.add(a);
                quote(offer, blocked);
                if (feasible - start >= 4 || selected.size() >= 14) break;
            }
        }
        return groups.keySet();
    }

    /** Protect optional land only for a currently financed alternative.
     * Real occupied sites and active orders always remain in access. */
    Access prepareAlternative() {
        // A failed grid search only releases the particular parcel tested, for
        // this quotation. It never licenses construction on a teammate's land.
        // A newly occupied edge can disqualify a previously clear 4x4.
        // The older lines themselves and all outstanding claims still stand.
        if (winner != null) for (var patch : turns.parcels.candidates) {
            if (patch.count() != 16 || patch.item() == Items.thorium || !OreParcels.hasNeighbor(patch.anchor())) continue;
            var site = new Site(patch.anchor(), drill, 0);
            if (site.empty()) site.occupy(noConnection);
        }
        Access low = winner != null ? turns.parcels.corridor(access, true, noConnection)
                : turns.parcels == null ? access : turns.parcels.expansion(access, team);
        if (!mapped || winner == null || !noConnection.isEmpty() || !available(basic))
            routes.rebuild(funds.payer, low, true);
        return low;
    }

    private Offer offer(OreParcels.Patch patch) {
        Tile a = patch.anchor();
        if (patch.count() < drill.size || !new Site(a, drill, 0).free(team, access)) return null;
        // Never let the drill dump sideways into an existing line.
        Tile port = null;
        for (int i=-1; i<=2; i++) {
            for (int d=0; d<4; d++) {
                Tile t = switch (d) {
                    case 0 -> world.tile(a.x-2, a.y+i);
                    case 1 -> world.tile(a.x+3, a.y+i);
                    case 2 -> world.tile(a.x+i, a.y-2);
                    default -> world.tile(a.x+i, a.y+3);
                };
                if (t == null) continue;
                if (t.build != null) return null;
                if (routes.direction(t) < 0) continue;
                if (port != null && (routes.cost(t) > routes.cost(port) ||
                        routes.cost(t) == routes.cost(port) && (!routes.centered(t) || routes.centered(port)))) continue;
                if (patch.count() == 16 || !crosses(t, a)) port = t;
            }
        }
        if (port == null) return null;
        reachable++;
        double rank = utility(patch.item()) * patch.count() /
                (1 + routes.cost(port)/1200.0 + unit.dst(a)/unit.type.speed/3600);
        return new Offer(patch, port, rank);
    }

    private boolean crosses(Tile start, Tile a) {
        for (Tile t=start; t.build==null; t=routes.next(t))
            if (t.x >= a.x-1 && t.x <= a.x+2 && t.y >= a.y-1 && t.y <= a.y+2) return true;
        return false;
    }

    private boolean accumulating(Item item) {
        double rate = supply.getOrDefault(item, 0d);
        return turns.processing.accumulating(item, funds.payer.items.get(item), rate)
                && turns.demand.pressure(item, funds.free(item), rate, turns.clock(), 0) < 1;
    }

    boolean paced;

    // Repeated capacity that is already accumulating should not consume
    // a larger share of a pressured input than it adds to its own stream.
    // Keep comparing other lines. A supply task never enters this branch.
    private boolean crowded(Item item,double output,Map<Item,Integer> bill) {
        if (!accumulating(item)) return false;
        double growth=output/(supply.get(item)+output);
        for (var e:bill.entrySet()) {
            var input=e.getKey();
            if (input==item) continue;
            double rate=supply.getOrDefault(input,0d);
            int free=funds.free(input);
            double share=e.getValue()/Math.max(1,free+60*rate);
            if (share<=growth || turns.demand.pressure(input,free,rate,turns.clock(),e.getValue())<=1)
                continue;
            if (!paced) log.accept("pace ore="+item+" input="+input+" free="+free+
                    " bill="+e.getValue()+" growth="+growth+" share="+share);
            paced=true;
            return true;
        }
        return false;
    }

    private double utility(Item item) {
        // Keep first-source comparisons intact. For repeat lines, include
        // recent spending on complete projects (power, transport and plants).
        // Only the pressure still above one supply window even with another
        // lane merits a bonus. Routine turnover must not displace first supply.
        double rate = supply.getOrDefault(item, 0d);
        double pressure = rate == 0 ? 0 : turns.demand.pressure(item, funds.free(item),
                rate + fast.displayedSpeed, turns.clock(), 0);
        // Preserve the immediate cost of the next drill as a separate need.
        int due = first.getOrDefault(item, 0);
        double stockWeight = 1 + due / (double)Math.max(1, funds.free(item) + due);
        return (stockWeight + Math.max(0, pressure - 1)) / (1 + rate / fast.displayedSpeed);
    }

    private void quote(Offer offer, Item blocked) {
        var patch = offer.patch;
        if (!turns.parcels.unchanged(patch)) return;
        tried++;
        var site = new Site(patch.anchor(), drill, 0);
        var occupied = new HashSet<Tile>();
        site.occupy(occupied);
        boolean coversOre=false;
        Tile from=null, end = offer.port;
        while (end.build == null) {
            if (!occupied.add(end)) return;
            if (end.overlay().itemDrop!=null) coversOre=true;
            if (crossing && routes.jump(end)!=null) from=end;
            end = routes.next(end);
        }
        // Do not pave another deposit for a redundant line when this
        // mineral is already accumulating and there is no spending pressure.
        if (coversOre && blocked==null && accumulating(patch.item())) return;
        if (crossing) {
            if (from==null || from==offer.port) return;
            Tile to=routes.jump(from);
            for (Tile pad:new Tile[]{from,to}) {
                Tile allowed=pad==from?pad.nearby((routes.direction(pad)+2)&3):routes.next(pad);
                for (int d=0;d<4;d++) {
                    Tile t=pad.nearby(d);
                    if (t!=null && t!=allowed && occupied.contains(t)) return;
                }
            }
            isolated=true;
            // Keep water, generating stations and power links off both edges.
            for (Tile pad:new Tile[]{from,to}) for (int d=0;d<4;d++) {
                var t=pad.nearby(d);
                if (t!=null) occupied.add(t);
            }
        }
        // A hand-mineable shortage is a delay, including the pump's copper.
        // Price the whole bill once for each physical alternative.
        var wet = DrillWater.plan(site.tile(), occupied, team, turns.parcels.corridor(access, true));
        if (!crossing && wet.sites().isEmpty() && !supply.containsKey(patch.item()) && turns.advanced())
            wet=DrillWater.extended(site.tile(),occupied,team,turns.parcels.corridor(access,true));
        int before = noFunds;
        // A powered well competes with the dry line on the same drill and
        // return. Include its electric load, material bill and footprint.
        boolean wellFunded=false;
        if (!crossing && wet.sites().isEmpty() && !supply.containsKey(patch.item()) && turns.advanced()) {
            var well=DrillWater.well(site.tile(),occupied,team,turns.parcels.corridor(access,true));
            if (!well.sites().isEmpty())
                wellFunded=price(site,offer,blocked,end,new HashSet<>(occupied),well);
        }
        if (price(site, offer, blocked, end, new HashSet<>(occupied), wet) || wellFunded
                || !wet.sites().isEmpty() && price(site, offer, blocked, end, occupied, new DrillWater.Plan(List.of(), 0, 0))) {
            feasible++;
            noFunds = before;
        } else if (before == noFunds) {
            noGrid++;
            site.occupy(noConnection);
        } else noFunds = before + 1;
    }

    private record BeltBid(MineSurvey.Line line,double value,boolean losesDrill) {}

    private boolean price(Site site, Offer offer, Item blocked, Tile end, Set<Tile> occupied, DrillWater.Plan wet) {
        var patch = offer.patch;
        for (var s : wet.sites()) {
            s.occupy(occupied);
            if (s.block()==Blocks.bridgeConduit)
                for (int d=0;d<4;d++) {
                    var cell=s.tile().nearby(d);
                    if (cell!=null) occupied.add(cell);
                }
        }
        var power = turns.power.plan(team, turns.parcels.corridor(access,false), occupied, site, wet.sites());
        // A mine that cannot reach a credited grid or a thermal source can also
        // commission a complete cold-start station. Bound the expensive shoreline
        // search per ore, never substitute a smaller drill after a failed quote.
        if (power==null && turns.advanced() && waterChecks.merge(patch.item(),1,Integer::sum)<=4)
            power=turns.power.miningStation(team,turns.parcels.corridor(access,false),
                    occupied,site,wet.sites(),funds);
        if (power == null) return false;
        var equipment = new ArrayList<Site>();
        equipment.add(site);
        equipment.addAll(wet.sites());
        equipment.addAll(power.sites());
        double output = patch.count()*60.0 / drill.getDrillTime(patch.item()) * wet.speedMultiplier();
        // Price both real routes. A fast belt earns its titanium through
        // throughput and earlier arrivals; a basic belt can run from copper alone.
        boolean funded = false, inHand = false;
        BeltBid preferred=null;
        for (Conveyor belt : new Conveyor[]{fast, basic}) {
            if (!available(belt)) continue;
            var sites = new ArrayList<>(equipment);
            for (Tile t=offer.port; t!=end; t=routes.next(t)) {
                if (crossing && routes.jump(t)!=null) {
                    var to=routes.jump(t);
                    var outlet=new Site(to,Blocks.itemBridge,0);
                    var inlet=new Site(t,Blocks.itemBridge,0,new arc.math.geom.Point2(to.x-t.x,to.y-t.y));
                    if (!inlet.free(team,access) || !outlet.free(team,access)) { sites=null; break; }
                    sites.add(outlet);
                    sites.add(inlet);
                    t=to;
                    continue;
                }
                var step = new Site(t, belt, routes.direction(t));
                if (!step.free(team, access)) { sites = null; break; }
                sites.add(step);
            }
            if (sites == null) continue;
            var bill = Materials.bill(sites);
            if (blocked != null && bill.containsKey(blocked)) continue;
            double gathering = funds.gather(bill);
            if (gathering!=0 && (crossing || wet.sites().stream().anyMatch(s->s.block()==Blocks.bridgeConduit))) continue;
            if (!Double.isFinite(gathering)) {
                funds.declined(patch.item(),bill);
                turns.evidence.record(turns.clock(),log,funds,"bill","blast-"+patch.item(),site.tile(),bill);
                continue;
            }
            funded = true;
            if (gathering == 0) inHand = true;
            // Do not borrow the builders' mining time to duplicate a stream
            // already accumulating through both observation windows. Keep
            // the feasible quote distinct from a grid failure. Receipts
            // can wake the team before the regular resurvey.
            else if (blocked == null && accumulating(patch.item())) {
                deferred++;
                bill.forEach((item, due) -> {
                    if (due > funds.free(item)) funds.thresholds.merge(item, due, Math::min);
                });
                continue;
            }
            double delivered = Math.min(output, belt.displayedSpeed);
            if (blocked==null && crowded(patch.item(),delivered,bill)) continue;
            double build = 0;
            for (var s : sites) build += s.block().buildTime;
            build /= unit.type.buildSpeed * state.rules.buildSpeed(team);
            double ticks = gathering + build + unit.dst(site.tile())/unit.type.speed +
                    routes.steps(offer.port)/belt.speed;
            double scarcity = 0;
            for (var e : bill.entrySet()) {
                if (!unit.canMine(e.getKey()))
                    scarcity += e.getValue()/(double)Math.max(1, funds.free(e.getKey()));
            }
            double value = delivered * utility(patch.item()) * (patch.count()/16d) /
                    (1 + ticks/(180*60) + scarcity + routes.cost(offer.port)/3600d);
            // Where a titanium patch has a real outlet, distinguish two
            // payable routes that differ on whether we can still buy its drill.
            // No minimum is imposed when neither alternative preserves it.
            boolean losesDrill=titaniumApproach && blocked==null && patch.item()!=Items.titanium &&
                    funds.free(Items.titanium)-bill.getOrDefault(Items.titanium,0)<first.getOrDefault(Items.titanium,0);
            if (preferred!=null && (preferred.losesDrill==losesDrill ? value<=preferred.value : losesDrill)) continue;
            var plant = new Plant(power, patch.count(), wet.fraction(), equipment.size());
            var line = new MineSurvey.Line(patch.item(), end.build, List.copyOf(sites), 1,
                    routes.steps(offer.port), delivered, plant);
            preferred=new BeltBid(line,value,losesDrill);
        }
        if (preferred!=null && preferred.value>best) {
            best=preferred.value;
            winner=preferred.line;
        }
        if (funded) {
            if (inHand) payable++;
            if (wet.fraction() > 0) watered++;
            options.merge(patch.item(), 1, Integer::sum);
        } else noFunds++;
        return funded;
    }
}
