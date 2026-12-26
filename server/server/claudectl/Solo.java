package claudectl;

import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.content.*;
import mindustry.entities.bullet.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.*;

import static claudectl.Seat.player;
import static mindustry.Vars.*;

/**
 * The simple way to play alone, the one that better ones have to beat: drills on what the core lacks, turrets where the
 * enemy comes in, ammunition by a branch of the nearest mining belt and by hand until that stands.
 */
public class Solo extends Algo{
    private Ctl.Batch sent;
    private String what;
    private double busySince = -1, lastRebuild;
    private int leftBefore;
    private final ObjectMap<String, Double> notBefore = new ObjectMap<>();
    final ObjectIntMap<String> misses = new ObjectIntMap<>();

    static @arc.util.Nullable Solo now;

    /** the main line by prices, or the old list of cases */
    static final boolean priced = !Boolean.getBoolean("claudectl.list");
    /** idle hands dig */
    static final boolean hand = !Boolean.getBoolean("claudectl.nohand");
    private final MainLine main = new MainLine(this);
    private final FrontSupport support = new FrontSupport();
    private final CoreExpansion storage=new CoreExpansion();
    private final DrillUpgrade drillUpgrade=new DrillUpgrade();

    /** Whether the turrets would hold so many times what the next waves bring, with shells in them and nothing lost lately. */
    boolean spare(float times){
        int guns = turrets().size, dry = turrets().count(t -> !t.hasAmmo());
        //a row of easy waves makes it believe in itself, but whoever calls them faster also has less time to grow
        float sober = Math.min(1f, 1.5f / trust);
        return guns >= 4 && dry <= guns / 8 && (judged < 2 || calm >= 1) && strength(true) * sober >= times && strength(false) * sober >= times;
    }

    /** What comes together when that wave is called right after the ones before it, in waves of its own size. */
    float heap(int w){
        float most = 1;
        for(boolean air : new boolean[]{false, true}){
            float[] h = new float[3];
            for(int k = 0; k < 3; k++) for(SpawnGroup g : Broods.all()) if(g.type.flying == air) h[k] += hardness(g, w - k);
            if(h[0] > 0) most = Math.max(most, Math.min(2.5f, 1f + 0.6f * h[1] / h[0] + 0.25f * h[2] / h[0]));
        }
        return most;
    }

    /** Whether the next wave can come now on top of who is still here, on the way to the one that the guns were put up for. */
    boolean leaps(){
        if(state.wave >= main.leap) return false;
        int guns = turrets().size, dry = turrets().count(t -> !t.hasAmmo());
        if(guns < 4 || dry > guns / 8 || judged >= 2 && calm < 1) return false;
        float sober = Math.min(1f, 1.5f / trust);
        for(boolean air : new boolean[]{false, true}){
            float alive = 0, next = 0, last = 0;
            for(Unit u : Groups.unit) if(u.team != player.team() && u.isFlying() == air && !u.spawnedByCore) alive += u.health + u.shield;
            for(SpawnGroup g : Broods.all()) if(g.type.flying == air){
                next += hardness(g, state.wave);
                last += hardness(g, main.leap);
            }
            if(next > 0 && at(air, state.wave) * sober / (1f + alive / next) < 1.15f) return false;
            //the last one of the row has to be held as well
            if(last > 0 && at(air, main.leap) * sober < 1.15f) return false;
        }
        return true;
    }

    Solo(){
        super("solo", 60, "plays alone in the simplest way: drills, turrets towards the enemy, ammunition by hand");
        on = false;
        now = this;
    }

    @Override
    public void reset(){
        sent = null;
        busySince = -1;
        lastRebuild = 0;
        notBefore.clear();
        misses.clear();
        jammed.clear();
        saving = -1;
        barren.clear();
        unfit.clear();
        spent.clear();
        pushed = -9;
        guard.reset();
        wiped = 0;
        lodes.clear();
        Lode.reset();
        said.clear();
        blocked.clear();
        starved = false;
        dark = -1;
        keep.clear();
        counted = -1e9;
        liked = null;
        calm = manned = 0;
        CoreSide.reset();
        trust = 1.5f;
        judged = 0;
        then = null;
        GunRow.reset();
        support.reset();
        storage.reset();
        drillUpgrade.reset();
        main.resetIdle();
        fuel=new OilSteam();
        industry = new LocalIndustry();
        Skies.reset();
    }

    @Override
    public String line(){
        return player.team().core() == null ? null : drills(null) + " drills, " + turrets().size + " turrets" + (what == null ? "" : ", " + what);
    }

    @Override
    public void run(Board board){
        CoreBuild core = player.team().core();
        Unit builder = player.unit();
        if(core == null || builder == null || player.dead()) return;
        if(storage.resume(core)) return;
        if(drillUpgrade.resume(core)) return;
        int builderId = builder.id;
        if(board.managed) industry.outlook(board,core,this);
        if(!Blaze.tiles().isEmpty()) support.fire();
        industry.supply(core);
        if(player.unit() != builder || builder.id != builderId || player.dead()) return;
        if((player.team().data().plans.size >= 12 || builder.plans.size >= 4)
            && (player.team().data().countType(UnitTypes.poly) > 0 || player.team().data().countType(UnitTypes.mega) > 0))
            for(Algo a : Auto.algos) if(a.name.equals("hands")) a.on = true;
        //idle hands dig: half as much again as the first mine brings, and it costs nothing
        if(hand){
            Item by = Pilot.queueEmpty() && sent == null ? main.byHand(core) : null;
            if(by != Pilot.digItem){
                Pilot.digItem = by;
                Pilot.digTile = null;
            }
        }
        for(ItemTurret.ItemTurretBuild t : turrets()){
            Seq<Item> now = Pilot.supplies.get(t);
            //what they are brought is thought over once a wave
            if(now != null && core.items.get(now.first()) >= 20 && (!shells || state.tick < notBefore.get("shells", -1e9))) continue;
            Item a = ammo((ItemTurret)t.block, core);
            if(a != null) Pilot.supplies.put(t, Seq.with(a));
        }
        if(state.tick >= notBefore.get("shells", -1e9)) notBefore.put("shells", state.tick + 60 * 40);
        if(sent != null){
            if(sent.done.getCount() > 0) return;
            boolean bad = sent.failed || sent.out.indexOf("✗") >= 0;
            //what was lost is put back piece by piece: some that can't doesn't make it a failure
            boolean part = bad && (what.equals("rebuild") || what.equals("line")) && sent.out.toString().contains("+ ");
            if(part) bad = false;
            if(bad) misses.increment(what);
            else if(then != null) then.run();
            then = null;
            if(what.startsWith("mine ")){
                //the ore there is used up, whichever way its belt would go
                if(bad && sent.out.indexOf("no spot within") >= 0) barren.get(content.item(what.substring(5)), IntSeq::new).add(went);
                else if(bad && sent.out.indexOf("no way to lay") >= 0 && blocked.increment(went) >= 2){
                    //neither into another line nor home on its own: some other field then
                    barren.get(content.item(what.substring(5)), IntSeq::new).add(went);
                    misses.put("join " + what.substring(5), 0);
                }
                else if(bad && joins) misses.increment("join " + what.substring(5));
                else if(bad && sent.out.indexOf("no way to lay") < 0) barren.get(content.item(what.substring(5)), IntSeq::new).add(went);
                else{
                    misses.put(what, 0);
                    misses.put("join " + what.substring(5), 0);
                }
            }
            if(sent.out.indexOf("no way to lay") >= 0) jammed.add(what);
            if(lode && bad && (what.equals("press") || what.equals("smelter") || what.startsWith("mine "))){
                //whatever it was, the next best place is asked for first; what is there today may be gone in a few minutes
                (what.equals("press") ? spent : what.equals("smelter") ? unfit : barren.get(content.item(what.substring(5)), IntSeq::new)).add(went);
                lodes.clear();
            }
            if(!lode && what.equals("press") && bad && sent.out.indexOf("no way to lay") < 0) barren.get(content.item("coal"), IntSeq::new).add(went);
            //what is too little for a smelter still feeds a press
            if(what.equals("smelter") && bad) unfit.add(went);
            boolean field = what.startsWith("mine ") && misses.get(what, 0) < 8 || (what.equals("feed") || what.equals("press") || what.equals("smelter")) && misses.get(what, 0) % 6 != 5;
            notBefore.put(what, state.tick + (bad ? field ? 120 : what.equals("rebuild") ? 1800 : 1200.0 * misses.get(what, 1) : 300));
            Auto.log(name, what, bad || part ? (part ? "in part: " : "did not work: ") + first(sent.out.toString()) + why(sent.out.toString()) : "ordered: " + first(sent.out.toString()));
            sent = null;
        }
        if(may("ammunition")){
            notBefore.put("ammunition", state.tick + 180);
            for(GunRow row : GunRow.all) if(row.reserveAmmo(core)) break;
        }
        if(Guard.off){
            if(rescue(core)) return;
        }else guard.run(board);
        if(hand) main.survey(core,board);
        if(lode && state.tick - wiped > 60 * 60 * 5){
            wiped = state.tick;
            barren.clear();
            spent.clear();
            unfit.clear();
            blocked.clear();
            for(String k : new String[]{"press", "smelter", "post", "join copper", "join lead", "join sand", "join titanium"}) misses.remove(k);
        }
        //a gap in the line lets everything through: it comes before whatever else is under way
        //one pair of hands does it all: under fire there is a gap every few seconds, and after each the guns get their turn
        //A large job can keep the queue busy for minutes. Offer the front a short turn even then.
        if((!turn || !Pilot.queueEmpty() && may("busy line")) && may("line") && GunRow.gaps().any() && order("line", "rebuild line first")){
            notBefore.put("busy line", state.tick + 60 * 12);
            turn = share;
            return;
        }
        if(player.unit() != builder || builder.id != builderId || player.dead()) return;
        if(!Pilot.queueEmpty()){
            int left = Pilot.waiting.size + Pilot.held.size + builder.plans.size;
            if(busySince < 0 || left < leftBefore) busySince = state.tick;
            leftBefore = left;
            if(state.tick - busySince < 60 * 90) return;
            busySince = -1;
            order("cancel all", "cancel all");
            return;
        }
        busySince = -1;
        if(laying >= 0){
            Seal.hurry = share && Math.min(strength(true), strength(false)) < 1f;
            //as long as the walls took the hands are there for everything else, while more than walls is missing
            if(Seal.hurry) rest = state.tick + Math.min(60 * 90, state.tick - laying);
            laying = -1;
        }

        if(may("storage") && misses.get("storage",0)<4 && core.healthf()>=0.9f && turrets().size>=2 &&
            !Groups.unit.contains(u -> u.team==state.rules.waveTeam && u.within(core,33*tilesize))){
            String depot=Depot.expand(core);
            if(depot!=null && order("storage",depot)) return;
            // Open space can disappear early. Shortening a working belt
            // can wait until the standing battery is loaded and adequate.
            if(spare(1f) && storage.begin(core)) return;
            notBefore.put("storage",state.tick+300);
        }
        if(support.restore(this, core)) return;
        if(support.mines(core)) return;
        if(support.reinforce(this, core)) return;
        if(player.team().data().plans.size > 0 && state.tick - lastRebuild > 1800){
            lastRebuild = state.tick;
            if(order("rebuild", "rebuild funded")) return;
        }
        if(support.banks(core)) return;
        if(feed(core)) return;
        if(support.watch(this,core)) return;
        if(support.shore(this, core)) return;
        if(hand && main.prepare(core,false)) return;
        if(board.canExpand() && industry.expand(core)) return;
        if(drillUpgrade.begin(core)) return;
        if(priced){
            int rich = 0;
            for(String i : new String[]{"graphite", "titanium", "silicon"}) if(core.items.get(content.item(i)) > 1500) rich++;
            boolean ordered = main.run(core, margin * (1f + (wallsFirst ? 0f : rich * 0.5f)));
            if(hand && !ordered && sent==null) main.idle(core);
            turn = false;
            return;
        }
        int copper = drills(content.item("copper")), lead = drills(content.item("lead")), guns = turrets().size;
        if(copper < 6 && dig("copper", 6) || lead < 3 && dig("lead", 3)) return;
        //shells that go through armor and drills that bring half as much again both start with a little graphite; later there is no room left at the core
        if(guns >= 2 && press(core, 1)) return;
        //copper pays for drills, belts, turrets and ammunition alike: it comes before lead until twenty drills dig it
        if(guns >= 2 + state.wave / 2 && copper < 20 && dig("copper", 6)) return;
        learn();
        //more of them don't help while the ones that stand have nothing to shoot
        //(one that nothing in the store fits stays empty whatever happens, it must not keep the others from coming)
        int dry = turrets().count(t -> !t.hasAmmo() && ammo((ItemTurret)t.block, core) != null);
        //whoever has plenty can afford to be safe
        int rich = 0;
        for(String i : new String[]{"graphite", "titanium", "silicon"}) if(core.items.get(content.item(i)) > 1500) rich++;
        float enough = margin * (1f + rich * 0.5f);
        //what doesn't fit into the core any more is lost, so guns cost nothing now
        if(core.items.get(content.item("copper")) >= core.storageCapacity * 0.9f) enough *= 3f;
        boolean weak = guns < 120 && dry <= 2 + guns / 4 && (strength(true) < enough || strength(false) < enough || guns < 4 + state.wave / 3);
        if(core.items.get(content.item("graphite")) >= (siliconNext(core) ? 220 : 80) && upgrade(core)) return;
        //a base that holds grows first, the margin on top comes after it
        boolean holds = guns >= 4 + state.wave / 3 && strength(true) >= 1f && strength(false) >= 1f;
        //guns are bought with what comes in: from a full purse both are paid, so the factories don't wait for them
        boolean free = holds || !weak || core.items.get(content.item("copper")) > 600 && core.items.get(content.item("lead")) > 250;
        if(free && faster(core)) return;
        if(free && works(core)) return;
        if(free && workers(core)) return;
        if(holds && bigger(core)) return;
        //the first one feeds the drills, the next ones the guns
        //one keeps the drills in graphite, then the coal that is left goes into silicon first
        if(free && press(core, misses.get("smelter", 0) >= 4 && !siliconNext(core) ? 6 : Math.min(6, smelters() + 1))) return;
        //titanium is what better guns and faster belts are made of
        if(free && copper >= 12 && drills(content.item("titanium")) < 5 && dig("titanium", 5)) return;
        if(weak && gun(core)) return;
        int cu = core.items.get(content.item("copper")), pb = core.items.get(content.item("lead"));
        if(copper < 120 && cu < core.storageCapacity / 2 && (cu <= pb || copper < 2 * lead) && dig("copper", 6)) return;
        //lead buys little early on, its drills cost the copper that turrets and shells are made of
        if(lead < 30 && pb < Math.min(1000, core.storageCapacity / 2) && pb < 2 * cu + 200 && dig("lead", 6)) return;
        if(drills(content.item("titanium")) < 10 && dig("titanium", 5)) return;
        if(!weak && core.items.get(content.item("graphite")) >= (siliconNext(core) ? 220 : 40)) upgrade(core);
        if(hand && sent==null) main.idle(core);
    }

    /** The first line that says what was refused, when that isn't the first of all. */
    private static String why(String s){
        StringBuilder o = new StringBuilder();
        String[] a = s.trim().split("\n");
        for(int i = 1; i < a.length && o.length() < 500; i++) if((a[i].contains("⚠") || a[i].contains("✗")) && !a[i].contains("nothing was ordered")) o.append(" | ").append(a[i].trim());
        return o.toString();
    }

    /** The first line, and what comes after it when that is only the order again. */
    private static String first(String s){
        s = s.trim();
        String[] l = s.split("\n");
        s = l[0].trim() + (l[0].startsWith("✗") && l.length > 1 ? " " + l[1].trim() : "");
        return s.length() > 220 ? s.substring(0, 220) + "…" : s;
    }

    boolean order(String key, String line){
        if(state.tick < notBefore.get(key, -1e9)) return false;
        what = key;
        sent = new Ctl.Batch(line);
        Ctl.submit(sent);
        return true;
    }

    /** Whether it isn't too soon to ask for that again. */
    boolean may(String key){
        return state.tick >= notBefore.get(key, -1e9);
    }

    /** The best drill for it that the core can pay two of. */
    @Nullable Drill digger(Item i, CoreBuild core){
        Drill best = null;
        for(Block b : content.blocks()){
            if(!(b instanceof Drill d) || d.tier < i.hardness || d.size > 3 || d.buildVisibility != BuildVisibility.shown || d.consPower != null) continue;
            boolean can = true;
            for(ItemStack s : d.requirements) if(core.items.get(s.item) - (i.name.equals("titanium") ? 0 : kept(s.item, core)) < s.amount * 2 * state.rules.buildCostMultiplier) can = false;
            if(can && (best == null || d.drillTime < best.drillTime)) best = d;
        }
        return best;
    }

    /** How a new mine would get its ore home: how many drills its belt has room for, and how long that belt is. */
    static final class Way{
        int drills;
        float length;
    }

    @Nullable Way way(Item i, CoreBuild core, Tile at, Drill d, int n){
        Seq<Trunk> ways = trunks(i, core);
        float each = Spot.perMinute(d,i)*0.8f, most = 0;
        for(Trunk t : ways) most = Math.max(most, t.room);
        boolean closed = ways.size >= doors(i, core);
        if(closed) n = Mathf.clamp((int)(most / each), 0, n);
        if(n == 0) return null;
        Building b = join(i, core, at, each * n);
        if(closed && b == null) return null;
        Way w = new Way();
        w.drills = n;
        w.length = (b != null && (closed || jammed.contains("mine " + i.name) || b.dst(at) < at.dst(core) * 0.8f) && misses.get("join " + i.name, 0) < 4 ? b.dst(at) : at.dst(core)) / tilesize;
        return w;
    }

    static int presses(){
        int n = 0;
        for(Building b : player.team().data().buildings) if(b.block == Blocks.graphitePress) n++;
        return n;
    }

    /** Only with a drill that the core can pay right now: a queue that waits for something nobody makes blocks everything behind it. */
    boolean dig(String item, int n){
        CoreBuild core = player.team().core();
        Item i = content.item(item);
        if(!indexer.hasOre(i)) return false;
        Drill best = digger(i, core);
        //a field close by is soon full: look further each time nothing was found
        if(best == null) return false;
        if(lode) return dig(i, lode(i, best, core, n), best, core);
        String to = "";
        if(state.tick < notBefore.get("mine " + item, -1e9)) return false;
        Tile at = field(i, core);
        if(at == null){
            if(i.name.equals("copper") && drills(i) < 20) starved = true;
            if(state.tick >= notBefore.get("told " + item, -1e9)){
                notBefore.put("told " + item, state.tick + 60 * 240);
                int near = 0, far = 0, out = 0, shot = 0;
                for(Tile t : world.tiles) if(t.build == null && t.drop() == i && t.block() == Blocks.air){
                    if(Shelled.reached(t.x, t.y)) shot++;
                    else if(!Neck.open && Neck.outside(t.x, t.y)) out++;
                    else if(t.dst(core) > 75 * tilesize) far++;
                    else near++;
                }
                Auto.log(name, "no field of " + item + " left", drills(i) + " drills; free ore tiles: " + near + " near, " + far + " further off, " + out + " beyond the line, " + shot + " under their guns");
            }
            return false;
        }
        //the core has few sides and other things want in as well: from some point on lines of one kind run together
        //lines of one kind run together until the belt is full, only then the next one opens a way in of its own
        Seq<Trunk> ways = trunks(i, core);
        int in = ways.size;
        float each = Spot.perMinute(best,i)*0.8f, most = 0;
        for(Trunk t : ways) most = Math.max(most, t.room);
        //no more drills than the belt has room for
        if(in >= doors(i, core)) n = Mathf.clamp((int)(most / each), 0, n);
        Building b = n == 0 ? null : join(i, core, at, each * n);
        if(b != null && (in >= doors(i, core) || jammed.contains("mine " + item) || b.dst(at) < at.dst(core) * 0.8f) && misses.get("join " + item, 0) < 4) to = " to=" + b.tile.x + "," + b.tile.y;
        else if(in >= doors(i, core)){
            if(state.tick >= notBefore.get("told " + item, -1e9)){
                notBefore.put("told " + item, state.tick + 60 * 120);
                Auto.log(name, item + " has no way in left", trunks(i, core).toString(", ", t -> Math.round(t.load) + " on a belt for " + Math.round(t.load + t.room) + " (" + t.drills.size + " drills, " + t.belts.size + " belts)") + "; next field " + at.x + "," + at.y + (b == null ? ", nothing to join" : ", joining failed " + misses.get("join " + item, 0)));
            }
            return false;
        }
        //a line that can't be paid blocks the queue, the first drills of a kind are worth waiting for
        float price = 1.2f * at.dst(core) / tilesize + 40;
        if(core.items.get(content.item("copper")) + 60 < price) return drills(i) == 0 && turrets().size >= 2 && save();
        if(!order("mine " + item, "mine " + item + " " + n + " drill=" + best.name + " near=" + at.x + "," + at.y + " r=9 pays=" + (drills(i) < 6 ? 60 : item.equals("titanium") ? 12 : 4) + to)) return false;
        went = at.pos();
        joins = !to.isEmpty();
        return true;
    }

    /** every patch of ore reckoned up instead of the closest one that is big enough */
    static final boolean lode = !Boolean.getBoolean("claudectl.nolode");

    private static final class Found{
        double at;
        Lode lode;
    }

    /** what was reckoned last, by what it is for: the ground doesn't change every second */
    private final ObjectMap<String, Found> lodes = new ObjectMap<>();

    private @Nullable Lode known(String key, Prov<Lode> f){
        Found k = lodes.get(key);
        if(k != null && state.tick >= k.at && state.tick - k.at < 60 * 8) return k.lode;
        lodes.put(key, k = new Found());
        k.at = state.tick;
        return k.lode = f.get();
    }

    private final Lode.Purse purse = new Lode.Purse(){
        @Override
        public float have(Item i){
            return Math.max(0, player.team().core().items.get(i) - keep.get(i, 0));
        }

        @Override
        public float comes(Item i){
            return income(i);
        }
    };

    /** The best place to dig it, {@code most} drills at most. */
    @Nullable Lode lode(Item i, Drill d, CoreBuild core, int most){
        return known(i.name + d.name + most, () -> {
            Lode.Use u = new Lode.Use(i, i);
            u.most = most;
            Seq<Trunk> l = trunks(i, core);
            return Lode.best(u, d, core, misses.get("join " + i.name, 0) < 4 ? l : new Seq<>(), l.size < doors(i, core) && !jammed.contains("mine " + i.name), barren.get(i), purse);
        });
    }

    /** The best place for a machine that lives on one ore and stands beside it. */
    @Nullable Lode beside(GenericCrafter m, Item ore, float eats, int more, Drill d, CoreBuild core, @Nullable IntSeq dead){
        return known(m.name + d.name, () -> {
            Item out = m.outputItem.item;
            Lode.Use u = new Lode.Use(ore, out).beside(m, 1);
            u.eats = eats;
            u.ratio = m.outputItem.amount * 3600f / m.craftTime / eats;
            u.most = Math.max(2, Mathf.ceil(eats / Onsite.full(d, ore) - 0.12f)) + more;
            u.ahead = 10;
            Seq<Trunk> l = trunks(out, core);
            return Lode.best(u, d, core, l, l.size < doors(out, core), dead, purse);
        });
    }

    boolean dig(Item i, @Nullable Lode v, Drill d, CoreBuild core){
        String key = "mine " + i.name;
        if(state.tick < notBefore.get(key, -1e9)) return false;
        if(v == null){
            want(i);
            return false;
        }
        if(core.items.get(Items.copper) + 60 < 1.05f * (v.way + v.along) + 25) return drills(i) == 0 && turrets().size >= 2 && save();
        if(v.out) switch(covered(v.x, v.y, v.drills, core)){
            case 0 -> {
                return true;
            }
            case 2 -> {
                return false;
            }
            case -1 -> {
                barren.get(i, IntSeq::new).add(Point2.pack(v.x, v.y));
                lodes.clear();
                return false;
            }
        }
        if(!order(key, "mine " + i.name + " " + v.drills + " drill=" + d.name + " near=" + v.x + "," + v.y + " r=" + v.reach() + (v.to == null ? "" : " to=" + v.to.tile.x + "," + v.to.tile.y))) return false;
        went = Point2.pack(v.x, v.y);
        joins = v.to != null;
        lodes.clear();
        Lode.reset();
        return true;
    }

    /** Nothing of it is left on this side of the line: when we live on it the line has to let us out. */
    void want(Item i){
        if(i == Items.copper ? income(i) > 600 : income(i == Items.coal ? Items.graphite : i == Items.sand ? Items.silicon : i) > 30) return;
        for(Tile t : world.tiles) if(t.build == null && t.drop() == i && t.block() == Blocks.air && Neck.outside(t.x, t.y)){
            if(!starved) Auto.log(name, "no " + i.name, "none left on this side, there is some beyond the line");
            starved = true;
            return;
        }
    }

    private static final boolean posts = !Boolean.getBoolean("claudectl.noposts");

    /**
     * What stands outside the line needs guns of its own, and they come first. Where the enemy walks past it would take a
     * second line, so nothing is laid there at all.
     * @return 1 when it is looked after, 0 while the guns are on their way, 2 when they have to wait, -1 when that place is no good
     */
    private int covered(int x, int y, int drills, CoreBuild core){
        if(!posts || !Neck.outside(x, y)) return 1;
        Tile foe = Seal.passes(x, y);
        if(foe != null && Mathf.dst(foe.x, foe.y, x, y) < 28){
            Auto.log(name, "outside", x + "," + y + " lies " + Math.round(Mathf.dst(foe.x, foe.y, x, y)) + " tiles from the way they take: nothing is laid there");
            return -1;
        }
        for(Building b : player.team().data().buildings) if(b instanceof Drill.DrillBuild && b.within(x * tilesize, y * tilesize, 20 * tilesize)) drills++;
        int need = Math.min(12, 4 + drills / 6) - GunRow.posted(x, y);
        if(need <= 0) return 1;
        if(misses.get("post", 0) >= 3) return -1;
        if(state.tick < notBefore.get("post", -1e9) || core.items.get(Items.copper) < 40 * need + 60) return 2;
        boolean established=GunRow.established(core);
        if(established && (!Plan.pays(Blocks.salvo,2) || Plan.available(Blocks.salvo)!=null)) return 2;
        return order("post", "battery " + (established?"salvo 2":"duo "+need) + " post=" + x + "," + y) ? 0 : 2;
    }

    boolean press(CoreBuild core, @Nullable Lode v, Drill d){
        if(!starter(core,Items.graphite)) return false;
        if(v == null || state.tick < notBefore.get("press", -1e9)) return false;
        if(v.out){
            int c = covered(v.x, v.y, v.drills, core);
            if(c == -1){
                spent.add(Point2.pack(v.x, v.y));
                lodes.clear();
            }
            if(c != 1) return c == 0;
        }
        if(!order("press", "onsite graphite-press near=" + v.x + "," + v.y + " drill=" + d.name + " r=" + v.reach() + " least=0.1" + (v.to == null ? "" : " to=" + v.to.tile.x + "," + v.to.tile.y))) return false;
        went = Point2.pack(v.x, v.y);
        joins = false;
        saving = -1;
        lodes.clear();
        Lode.reset();
        return true;
    }

    /** The best coal for one more press; drills that are easy to pay do, it is the ore under them that counts. */
    @Nullable Lode pressed(Drill d, CoreBuild core){
        GenericCrafter p = (GenericCrafter)Blocks.graphitePress;
        return beside(p, Items.coal, Onsite.eats(p), 2, d, core, spent);
    }

    /** fields where no drill found a place, and the one that the last order was for */
    private final ObjectMap<Item, IntSeq> barren = new ObjectMap<>();
    private final IntSeq unfit = new IntSeq(), spent = new IntSeq();
    private double wiped;
    private int went;
    /** how often no belt was found from there */
    private final IntIntMap blocked = new IntIntMap();
    private boolean joins;

    /** The closest place where such ore lies together: a single tile beside the core is no field. */
    @Nullable Tile field(Item i, CoreBuild core){
        Tile near = field(i, core, 75, 0);
        //once the ore around the core is dug, a hundred more belts still pay for themselves within a few minutes, on a field that fills them
        if(near != null) return near;
        //by prices the length of the belt is part of the price
        if(priced) return field(i, core, i == content.item("coal") ? 130 : 160, 9);
        //a gun does four times as much with graphite as with copper: the first press is worth any belt
        if(i == content.item("coal")) return core.items.get(content.item("copper")) > 260 ? field(i, core, 130, 9) : null;
        //nothing of it anywhere near: a long line is the only one there is, once the copper for it doesn't hurt
        if(drills(i) < 6) return core.items.get(content.item("copper")) > 900 ? field(i, core, 160, 9) : null;
        Tile rich = field(i, core, 160, 16);
        return rich != null ? rich : field(i, core, 160, 10);
    }

    private @Nullable Tile field(Item i, CoreBuild core, float reach, int least){
        return field(i, core, reach, least, barren.get(i));
    }

    private @Nullable Tile field(Item i, CoreBuild core, float reach, int least, @Nullable IntSeq dead){
        int w = world.width(), h = world.height();
        int[] sum = new int[(w + 1) * (h + 1)];
        for(int y = 0; y < h; y++) for(int x = 0; x < w; x++){
            Tile t = world.rawTile(x, y);
            boolean is = t.build == null && t.drop() == i && (t.block() == Blocks.air || t.block().alwaysReplace) && !GunRow.holds(x, y) && !Shelled.reached(x, y) && (Neck.open && reach <= 75 || !Neck.outside(x, y));
            sum[x + 1 + (y + 1) * (w + 1)] = (is ? 1 : 0) + sum[x + (y + 1) * (w + 1)] + sum[x + 1 + y * (w + 1)] - sum[x + y * (w + 1)];
        }
        Tile best = null;
        float value = Float.MAX_VALUE;
        int dug = drills(i);
        for(int y = 3; y < h - 3; y++) for(int x = 3; x < w - 3; x++){
            int n = sum[x + 4 + (y + 4) * (w + 1)] - sum[x - 3 + (y + 4) * (w + 1)] - sum[x + 4 + (y - 3) * (w + 1)] + sum[x - 3 + (y - 3) * (w + 1)];
            if(n < Math.max(least, dug < 6 ? 4 : 8)) continue;
            float far = Mathf.dst(x, y, core.tile.x, core.tile.y);
            if(far > reach) continue;
            //a full field is worth a longer belt
            float v = far + (24 - Math.min(n, 24)) * 1.2f;
            if(v >= value) continue;
            boolean no = false;
            if(dead != null) for(int k = 0; k < dead.size && !no; k++) no = Math.abs(Point2.x(dead.get(k)) - x) < 5 && Math.abs(Point2.y(dead.get(k)) - y) < 5;
            if(no) continue;
            value = v;
            best = world.rawTile(x, y);
        }
        return best;
    }

    private final ObjectFloatMap<String> said = new ObjectFloatMap<>();

    /** Why nothing is ordered, at most every five minutes. */
    private boolean quiet(String what, String why){
        if(state.tick - said.get(what, -1e9f) < 60 * 120) return false;
        said.put(what, (float)state.tick);
        Auto.log(name, what, "waits: " + why);
        return false;
    }

    /** Graphite is pressed where the coal lies: as many drills as one press eats, and one belt brings the graphite home. */
    boolean press(CoreBuild core, int most){
        if(!starter(core,Items.graphite)) return false;
        Item coal = content.item("coal"), graphite = content.item("graphite");
        if(coal == null || !(content.block("graphite-press") instanceof GenericCrafter p) || !indexer.hasOre(coal) || Plan.available(p) != null || core.items.get(graphite) > core.storageCapacity / 2) return false;
        if(!lode && misses.get("press", 0) >= (priced ? 8 : 4) || state.tick < notBefore.get("press", -1e9)) return false;
        int n = 0;
        for(Building b : player.team().data().buildings) if(b.block == p) n++;
        if(n >= most) return false;
        if(lode){
            Drill k = digger(coal, core);
            Lode v = k == null ? null : pressed(k, core);
            if(v == null) return quiet("press", k == null ? "no drill for coal" : "no coal within reach");
            ObjectIntMap<Item> all = new ObjectIntMap<>();
            for(ItemStack q : p.requirements) all.increment(q.item, 0, q.amount);
            for(ItemStack q : k.requirements) all.increment(q.item, 0, q.amount * v.drills);
            all.increment(Items.copper, 0, (int)(1.1f * (v.along + v.way)) + 20);
            for(var q : all) if(core.items.get(q.key) < q.value) return (q.key == Items.copper || drills(q.key) > 0) && n == 0 && save();
            return press(core, v, k);
        }
        Tile ore = priced ? pit(core) : field(coal, core);
        //a line that long pays for itself too late
        if(ore == null || ore.dst(core) > (n == 0 ? 130 : 90) * tilesize) return quiet("press", ore == null ? "no coal field left" : "the next coal is " + (int)(ore.dst(core) / tilesize) + " tiles away");
        Building line = n == 0 ? null : join(graphite, core, ore, 35);
        if(n > 0 && line == null && trunks(graphite, core).size >= doors(graphite, core)) return quiet("press", "no line of graphite has room and the core no entrance for another");
        float far = (line != null ? line.dst(ore) : ore.dst(core)) / tilesize;
        Drill d = null;
        for(Block x : content.blocks()) if(x instanceof Drill k && k.tier >= coal.hardness && k.size <= 2 && k.consPower == null && k.buildVisibility == BuildVisibility.shown && Plan.available(k) == null
            && core.items.has(k.requirements, Onsite.balanced(p, k) + 1) && (d == null || k.tier > d.tier)) d = k;
        if(d == null || core.items.get(content.item("copper")) < 75 + 12 * 5 + 1.3f * far + 40 || !core.items.has(p.requirements)){
            //waiting only helps for what somebody digs
            for(ItemStack q : p.requirements) if(core.items.get(q.item) < q.amount && drills(q.item) == 0) return false;
            return n == 0 && save();
        }
        if(!order("press", "onsite graphite-press near=" + ore.x + "," + ore.y + " drill=" + d.name + " r=9" + (line == null ? "" : " to=" + line.tile.x + "," + line.tile.y))) return false;
        went = ore.pos();
        joins = false;
        saving = -1;
        return true;
    }

    /** what becomes true when the order that is out has been accepted */
    private @Nullable Runnable then;

    /** since when nothing is bought because something better is close to being paid */
    private double saving = -1;

    /** True while it is worth waiting for: a minute and a half at a time, then others get their turn, and not with a wave at the door that the guns can't hold. */
    private boolean save(){
        if(saving < 0 || state.tick - saving > 60 * 210) saving = state.tick;
        return state.tick - saving < 60 * 90 && (state.enemies == 0 || strength(true) >= 1f && strength(false) >= 1f);
    }

    /** ores whose lines don't find a way to the core any more: they join a belt that carries the same */
    private final ObjectSet<String> jammed = new ObjectSet<>();

    /** One way into the core with all that leads to it: what it carries, and how much of it a minute at most. */
    static class Trunk{
        final Seq<Building> belts = new Seq<>(), drills = new Seq<>();
        float load, room;
        Item item;
    }

    static Seq<Building> stores(CoreBuild core){
        Seq<Building> l=Seq.with((Building)core);
        for(Building b:core.proximity) if(b instanceof StorageBlock.StorageBuild s && s.linkedCore==core) l.add(b);
        return l;
    }

    /** The lines that bring only this into the core, each with everything that joins it on the way. */
    static Seq<Trunk> trunks(Item i, CoreBuild core){
        Flow flow = new Grid().flow();
        Seq<Trunk> l = new Seq<>();
        for(Building store:stores(core)) for(Building b : store.proximity){
            if(!(b instanceof Conveyor.ConveyorBuild c) || c.next != store) continue;
            Flow.Node f = flow.at(b.tile.x, b.tile.y);
            if(f == null || (f.items & Flow.bit(i)) == 0) continue;
            Trunk t = new Trunk();
            t.item = i;
            l.add(t);
            float most = Float.MAX_VALUE;
            IntSet seen = new IntSet();
            Seq<Building> open = Seq.with(b);
            seen.add(b.pos());
            while(open.any()){
                Building at = open.pop();
                Flow.Node n = flow.at(at.tile.x, at.tile.y);
                if(at instanceof Conveyor.ConveyorBuild k){
                    if(n != null && n.items == Flow.bit(i)) t.belts.add(at);
                    if(at.within(core, 8 * tilesize)) most = Math.min(most, ((Conveyor)k.block).displayedSpeed * 60f);
                }
                for(Building p : at.proximity){
                    if(p.team != at.team || seen.contains(p.pos())) continue;
                    if(p instanceof Drill.DrillBuild d){
                        seen.add(p.pos());
                        t.drills.add(p);
                        if(d.dominantItem != null) t.load += DrillFlow.capacity(d);
                    }else if(p.block instanceof Junction){
                        //what crosses there is another line: only what comes straight through belongs to this one
                        int dir = p.relativeTo(at);
                        Building q = p;
                        while(q != null && q.block instanceof Junction && dir >= 0) q = q.nearby((dir + 2) % 4);
                        if(q == null || q.team != at.team) continue;
                        if(q instanceof Conveyor.ConveyorBuild k ? k.rotation == dir : q instanceof mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild e && world.tile(e.link) == null) if(seen.add(q.pos())) open.add(q);
                    }else if(p instanceof Conveyor.ConveyorBuild k ? k.next == at : p instanceof mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild e && world.tile(e.link) == null && !(at instanceof mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild)){
                        seen.add(p.pos());
                        open.add(p);
                    }
                }
                if(at instanceof mindustry.world.blocks.distribution.ItemBridge.ItemBridgeBuild e) for(int k = 0; k < e.incoming.size; k++){
                    Building from = world.build(e.incoming.get(k));
                    if(from != null && seen.add(from.pos())) open.add(from);
                }
            }
            t.room = (most == Float.MAX_VALUE ? 300f : most) - t.load;
        }
        return l;
    }

    /** A belt that is nearly full gets replaced by the faster one, all the way from its first drill, before another way into the core is thought of. */
    boolean faster(CoreBuild core){
        Item ti = content.item("titanium");
        if(ti == null || !(Blocks.titaniumConveyor instanceof Conveyor fast) || Plan.available(fast) != null || state.tick < notBefore.get("faster belt", -1e9) || misses.get("faster belt", 0) > 5) return false;
        int have = core.items.get(ti) - 150;
        if(have < 40) return false;
        for(Item i : new Item[]{Items.copper, Items.graphite, Items.lead, Items.sand, ti}){
            if(core.items.get(i) > core.storageCapacity * 0.8f) continue;
            for(Trunk t : trunks(i, core)){
                if(t.room > 60) continue;
                Seq<BuildPlan> l = new Seq<>();
                //only the part that more than one mine shares carries that much: what is closest to the core comes first
                for(Building b : t.belts) if(b.block == Blocks.conveyor) l.add(new BuildPlan(b.tile.x, b.tile.y, b.rotation, fast));
                if(l.isEmpty() || l.size > have) continue;
                Cmd.handed = l;
                return order("faster belt", "handed titanium belt for the " + i.name);
            }
        }
        return false;
    }

    /** how many small carriers there should be right now: three to begin with, more when guns run dry or silicon lies about */
    private int crew(CoreBuild core){
        int si = core.items.get(content.item("silicon")), n = 3;
        if(turrets().count(t -> !t.hasAmmo()) > 3) n += 2;
        if(si > core.storageCapacity * 0.3f) n += 2;
        if(si > core.storageCapacity * 0.6f) n += 3;
        return Math.min(n, mindustry.entities.Units.getCap(player.team()));
    }

    /** Free ground near the core for something that is fed by hand, on the side where its power comes from. */
    private @Nullable Tile yard(CoreBuild core, Tile from, Block b){
        Tile best = null;
        float near = Float.MAX_VALUE;
        for(int dx = -18; dx <= 18; dx++) for(int dy = -18; dy <= 18; dy++){
            Tile t = world.tile(core.tile.x + dx, core.tile.y + dy);
            if(t == null || Math.max(Math.abs(dx), Math.abs(dy)) < core.block.size / 2 + 5) continue;
            float d = Mathf.len(dx, dy) + 0.7f * t.dst(from) / tilesize;
            if(d >= near) continue;
            boolean free = true;
            for(int x = -2; x <= 2 && free; x++) for(int y = -2; y <= 2 && free; y++){
                Tile o = world.tile(t.x + x, t.y + y);
                free = o != null && o.build == null && o.drop() == null && Plan.whyNot(Blocks.copperWall, o.x, o.y, 0, null) == null;
            }
            if(!free) continue;
            near = d;
            best = t;
        }
        return best;
    }

    /** The factory for them as something to be bought. */
    static final class Hangar{
        final ObjectFloatMap<Item> takes = new ObjectFloatMap<>();
        float work;
        arc.func.Boolp go;
    }

    private boolean ask;
    private @Nullable Hangar hangar;

    /** What it takes, null when it stands or can't be had. Keeps the one that stands supplied. */
    @Nullable Hangar hangar(CoreBuild core){
        ask = true;
        hangar = null;
        workers(core);
        ask = false;
        return hangar;
    }

    /**
     * Small flyers that dig copper and lead by themselves and carry shells and materials when something is short. Their factory
     * takes power from coal where possible, otherwise from a ring of panels. Materials are brought by hand.
     */
    LocalIndustry industry = new LocalIndustry();
    boolean starter(CoreBuild core,Item product){
        return industry.starter(core,product);
    }
    private OilSteam fuel = new OilSteam();
    private boolean workers(CoreBuild core){
        if(!(Blocks.airFactory instanceof UnitFactory f) || Plan.available(f) != null || UnitTypes.mono.isBanned() || !UnitTypes.mono.unlockedNowHost()) return false;
        UnitFactory.UnitFactoryBuild there = null;
        for(Building b : player.team().data().buildings) if(b instanceof UnitFactory.UnitFactoryBuild u && b.block == f && !industry.dedicated(b)) there = u;
        int have = player.team().data().countType(UnitTypes.mono);
        if(have > 0) for(Algo a : Auto.algos) if(!a.on && (a.name.equals("haul") || a.name.equals("mine") || a.name.equals("crew"))){
            a.on = true;
            Auto.log(name, a.name, "switched on: there are carriers now");
        }
        Item si = content.item("silicon"), pb = content.item("lead");
        if(there != null){
            if(have < crew(core)) quiet("carriers", have + " of " + crew(core) + ", the factory holds " + there.items.get(si) + " silicon and " + there.items.get(pb) + " lead, " + (int)(there.power.status * 100) + " % power, " + (int)(there.fraction() * 100) + " % of the next one, makes " + there.unit());
            if(have < crew(core) && core.items.get(si) >= 60) Pilot.supplies.put(there, Seq.with(si, pb));
            else Pilot.supplies.remove(there);
            return false;
        }
        if(state.tick < notBefore.get("carriers", -1e9) || misses.get("carriers", 0) >= 4) return false;
        // Existing hangars still get supplies above. Every path below adds
        // a loose factory, even when its power comes from a blueprint.
        if(!starter(core,null)) return false;
        //coal burns for nothing, panels take the silicon that the carriers are made of
        Tile pit = priced && Plan.available(Blocks.combustionGenerator) == null && misses.get("carriers", 0) < 2 ? field(content.item("coal"), core, 70, 6) : null;
        if(pit != null){
            int gens = Mathf.ceil(f.consPower.usage / ((mindustry.world.blocks.power.PowerGenerator)Blocks.combustionGenerator).powerProduction - 0.15f), wires = Mathf.ceil(pit.dst(core) / tilesize / 5.2f);
            ObjectIntMap<Item> all = new ObjectIntMap<>();
            for(ItemStack i : f.requirements) all.increment(i.item, 0, i.amount);
            for(ItemStack i : Blocks.combustionGenerator.requirements) all.increment(i.item, 0, i.amount * gens);
            for(ItemStack i : Blocks.mechanicalDrill.requirements) all.increment(i.item, 0, i.amount * gens * 3);
            for(ItemStack i : Blocks.powerNode.requirements) all.increment(i.item, 0, i.amount * wires);
            if(ask){
                hangar = new Hangar();
                for(var e : all) hangar.takes.put(e.key, e.value * state.rules.buildCostMultiplier);
                hangar.work = (f.buildTime + gens * (Blocks.combustionGenerator.buildTime + 3 * Blocks.mechanicalDrill.buildTime) + wires * Blocks.powerNode.buildTime) / 3600f;
                hangar.go = () -> workers(core);
                return false;
            }
            for(var e : all) if(core.items.get(e.key) < e.value * state.rules.buildCostMultiplier + 20) return false;
            Tile at = yard(core, pit, f);
            if(at == null) return false;
            try{
                BuildPlan factory = new BuildPlan(at.x, at.y, 0, f, UnitTypes.mono);
                Seq<BuildPlan> plant = Spot.lit(factory, f.consPower.usage * 60f, pit.x, pit.y, i -> core.items.get(i));
                //The last power node often lands directly in front of the output. A finished payload cannot leave there.
                int exit = -1;
                for(int dir = 0; dir < 4; dir++){
                    int x = at.x + Geometry.d4x(dir) * (f.size / 2 + 1), y = at.y + Geometry.d4y(dir) * (f.size / 2 + 1);
                    if(Plan.whyNot(Blocks.copperWall, x, y, 0, plant) == null){
                        exit = dir;
                        break;
                    }
                }
                if(exit < 0) throw new CmdError("no free exit for the carriers");
                factory.rotation = exit;
                Cmd.handed = plant;
            }catch(CmdError e){
                misses.increment("carriers");
                return quiet("carriers", e.getMessage());
            }
            //A bare x,y ends the description in Cmd.words and becomes an unexpected argument.
            return order("carriers", "handed factory for small carriers, its power from " + gens + " generators on coal@" + pit.x + "," + pit.y);
        }
        if(misses.get("carriers",0)==0){
            Seq<BuildPlan> oil=fuel.hangar(core);
            if(oil!=null){
                if(ask){
                    hangar=new Hangar();
                    for(ItemStack k:Plan.cost(oil).toSeq()) hangar.takes.put(k.item,k.amount);
                    for(BuildPlan p:oil) hangar.work+=p.block.buildTime/3600f;
                    hangar.go=() -> workers(core);
                    return false;
                }
                Cmd.handed=oil;
                return order("carriers",oil.size<=2?"handed hangar on spare steam power":"handed oil to coal steam module and hangar");
            }
        }
        if(!(Blocks.solarPanel instanceof mindustry.world.blocks.power.SolarGenerator sun) || Plan.available(sun) != null) return false;
        float light = state.rules.solarMultiplier * Math.max(0f, 1f + Attribute.light.env() - (state.rules.lighting ? state.rules.ambientLight.a : 0f));
        int need = light <= 0.05f ? 99 : Mathf.ceil(f.consPower.usage * 1.02f / (sun.powerProduction * light));
        if(need > 13) return false;
        float mul = state.rules.buildCostMultiplier;
        ObjectIntMap<Item> cost = new ObjectIntMap<>();
        for(ItemStack i : f.requirements) cost.increment(i.item, 0, i.amount);
        for(ItemStack i : sun.requirements) cost.increment(i.item, 0, i.amount * need);
        if(ask){
            hangar = new Hangar();
            for(var e : cost) hangar.takes.put(e.key, e.value * mul);
            hangar.work = (f.buildTime + need * sun.buildTime) / 3600f;
            hangar.go = () -> workers(core);
            return false;
        }
        for(var e : cost) if(core.items.get(e.key) < e.value * mul + (e.key == si ? 35 : 60)) return false;
        Tile best = null;
        float near = Float.MAX_VALUE;
        for(int dx = -18; dx <= 18; dx++) for(int dy = -18; dy <= 18; dy++){
            Tile t = world.tile(core.tile.x + dx, core.tile.y + dy);
            float d = Mathf.len(dx, dy);
            if(t == null || d >= near || Math.max(Math.abs(dx), Math.abs(dy)) < core.block.size / 2 + 5) continue;
            boolean free = true;
            for(int x = -2; x <= 2 && free; x++) for(int y = -2; y <= 2 && free; y++){
                Tile o = world.tile(t.x + x, t.y + y);
                free = o != null && o.build == null && o.drop() == null && Plan.whyNot(sun, o.x, o.y, 0, null) == null;
            }
            if(!free) continue;
            near = d;
            best = t;
        }
        if(best == null) return false;
        Seq<BuildPlan> l = Seq.with(new BuildPlan(best.x, best.y, 0, f, UnitTypes.mono));
        //round the factory one after the other: each touches the one before it, so all of them hang together. What it makes comes out in front
        int[][] ring = {{-2,0},{-2,1},{-2,2},{-1,2},{0,2},{1,2},{2,2},{-2,-1},{-2,-2},{-1,-2},{0,-2},{1,-2},{2,-2}};
        for(int k = 0; k < need; k++) l.add(new BuildPlan(best.x + ring[k][0], best.y + ring[k][1], 0, sun));
        Cmd.handed = l;
        return order("carriers", "handed factory for small carriers with " + need + " solar panels");
    }

    /** The next size of core once it can be paid: more than twice the room, and three times as hard to break. Nothing may lie on the ground it takes in addition. */
    boolean bigger(CoreBuild core){
        CoreBlock to = null;
        for(Block b : content.blocks()) if(b instanceof CoreBlock c && c.size > core.block.size && c.buildVisibility == BuildVisibility.shown && Plan.available(c) == null && (to == null || c.size < to.size)) to = c;
        if(to == null || state.tick < notBefore.get("bigger core", -1e9) || misses.get("bigger core", 0) >= 4) return false;
        for(ItemStack i : to.requirements) if(core.items.get(i.item) < i.amount * state.rules.buildCostMultiplier + (i.item.name.equals("copper") ? 300 : 0)) return false;
        ObjectSet<Building> there = new ObjectSet<>();
        for(Tile t : core.tile.getLinkedTilesAs(to, new Seq<>())){
            if(t == null) return false;
            if(t.build != null && t.build != core){
                if(t.build.team != core.team) return false;
                there.add(t.build);
            }
        }
        //what fed the belts that go feeds the core itself afterwards
        if(there.size > 0) return order("room for the core", there.toSeq().toString("\n", b -> "remove " + b.tile.x + "," + b.tile.y));
        return order("bigger core", "build " + to.name + " " + core.tile.x + "," + core.tile.y);
    }

    /** How many ways into the core one kind may take: the small core has twelve, and everything needs one. */
    private static int doors(Item i, CoreBuild core){
        IntSet access=new IntSet();
        var shared=stores(core);
        if(shared.size>1) for(Building store:shared) for(Point2 e:Edges.getEdges(store.block.size)){
            Tile t=world.tile(store.tile.x+e.x,store.tile.y+e.y);
            if(t!=null && (t.build==null && !t.solid() && !t.floor().isDeep() && t.floor().placeableOn ||
                t.build instanceof Conveyor.ConveyorBuild belt && belt.next==store)) access.add(t.pos());
        }
        int sides=Math.max(core.block.size,access.size/4);
        return i.name.equals("copper") ? sides : i.name.equals("lead") ? Math.max(2, sides / 2) : Math.max(1, sides / 3);
    }

    /** The belt that carries only this, has room for so much more a minute, and is closest to such ore; null when there is none. */
    static @Nullable Building join(Item i, CoreBuild core, Tile ore, float more){
        Building best = null;
        for(Trunk t : trunks(i, core)) if(t.room >= more) for(Building b : t.belts){
            if(b.within(core, 5 * tilesize)) continue;
            if(best == null || b.dst2(ore) < best.dst2(ore)) best = b;
        }
        return best;
    }

    /** The fastest simple drill for it that the core can pay so many of. */
    private @Nullable Drill drill(Item i, int n, CoreBuild core){
        Drill best = null;
        for(Block b : content.blocks()) if(b instanceof Drill d && d.tier >= i.hardness && d.size <= 2 && d.consPower == null && d.buildVisibility == BuildVisibility.shown && Plan.available(d) == null && core.items.has(d.requirements, n) && (best == null || d.drillTime < best.drillTime)) best = d;
        return best;
    }

    /** since when generators stand and none of them runs */
    private double dark = -1;

    /** Whether the silicon plant is what the graphite is being saved for. */
    private boolean siliconNext(CoreBuild core){
        if(!starter(core,Items.silicon)) return false;
        Item si = content.item("silicon");
        if(si == null || misses.get("silicon", 0) >= 5 || !indexer.hasOre(content.item("coal")) || !indexer.hasOre(content.item("sand"))) return false;
        for(Building b : player.team().data().buildings) if(b.block instanceof GenericCrafter g && g.outputItem != null && g.outputItem.item == si) return false;
        return true;
    }

    /**
     * Silicon: a single smelter beside the coal with just the drills it eats, its own generator between them and one belt of sand.
     * More coal means another one. Where no such place is found the blueprint of four gets a power station and its own mines.
     */
    private boolean works(CoreBuild core){
        if(!starter(core,Items.silicon)) return false;
        Item si = content.item("silicon"), coal = content.item("coal");
        if(si == null || core.items.get(si) > core.storageCapacity / 2 || !indexer.hasOre(coal) || !indexer.hasOre(content.item("sand"))) return false;
        int smelters = 0, gens = 0, lit = 0, presses = 0;
        for(Building b : player.team().data().buildings){
            if(b.block instanceof GenericCrafter g && g.outputItem != null && g.outputItem.item == si) smelters++;
            if(b.block instanceof GenericCrafter g && g.outputItem != null && g.outputItem.item.name.equals("graphite")) presses++;
            if(b.block == Blocks.combustionGenerator){
                gens++;
                if(b.getPowerProduction() > 0f) lit++;
            }
        }
        for(Building b : player.team().data().buildings) if(b.block instanceof GenericCrafter g && g.outputItem != null && g.outputItem.item == si && b instanceof GenericCrafter.GenericCrafterBuild c && c.warmup < 0.5f)
            quiet("smelter " + b.tile.x + "," + b.tile.y, "holds " + b.items.get(coal) + " coal, " + b.items.get(content.item("sand")) + " sand, " + b.items.get(si) + " silicon, power " + (b.power == null ? 1 : b.power.status));
        int cu = core.items.get(content.item("copper")), pb = core.items.get(content.item("lead")), gr = core.items.get(content.item("graphite"));
        if(misses.get("smelter", 0) < 4){
            //one press, one smelter, and so on: both live on the same coal
            if(presses == 0 || smelters >= Math.min(presses, 5) || !(Blocks.siliconSmelter instanceof GenericCrafter m) || Plan.available(m) != null) return false;
            if(state.tick < notBefore.get("smelter", -1e9)) return false;
            Tile at = coal(core);
            if(at == null){
                //no coal worth it anywhere: the other way
                misses.put("smelter", 4);
                return false;
            }
            if(cu < 330 || pb < 90) return smelters == 0 && save();
            Building line = join(si, core, at, 90);
            if(!order("smelter", "onsite silicon-smelter near=" + at.x + "," + at.y + " r=10" + (line == null ? "" : " to=" + line.tile.x + "," + line.tile.y))) return false;
            went = at.pos();
            joins = false;
            return true;
        }
        if(Shelf.prints.find(p -> p.makes == si) == null || smelters >= 2 || misses.get("silicon", 0) >= 5) return false;
        //the graphite is for the drills, without them the plant would stand there half fed
        if(cu < 550 || pb < 230 || gr < 125) return false;
        if(gens == 0 && misses.get("station", 0) < 3){
            Tile at = field(coal, core);
            return at != null && order("station", "station 60 near=" + at.x + "," + at.y);
        }
        if(gens == 0) return false;
        if(lit > 0) dark = -1;
        else if(dark < 0) dark = state.tick;
        //the first coal is still on its way: asking now would only be refused, and every refusal costs minutes
        if(lit == 0 && state.tick - dark < 60 * 150) return false;
        return order("silicon", "plant " + (smelters == 0 ? "4硅" : "6硅") + " sand=mine coal=mine edge=ok power=ok least=0.15");
    }

    /** Coal enough for a press: a full field further off rather than a few tiles close by. */
    @Nullable Tile pit(CoreBuild core){
        Item coal = content.item("coal");
        for(int least = 18; least >= 9; least -= 3) for(int far = 60; far <= 130; far += 70){
            Tile t = field(coal, core, far, least);
            if(t != null) return t;
        }
        //a few tiles are better than none: without graphite nothing but copper comes out of the guns
        return field(coal, core);
    }

    @Nullable Tile coal(CoreBuild core){
        if(lode){
            Drill d = digger(Items.coal, core);
            Lode v = d == null ? null : beside((GenericCrafter)Blocks.siliconSmelter, Items.coal, 120f, 1, d, core, unfit);
            //a smelter with its generator is too dear to stand idle most of the time
            return v == null || v.dug < 62f ? null : world.tile(v.x, v.y);
        }
        Tile at = null;
        for(int least = 20; least >= 11 && at == null; least -= 3) at = field(content.item("coal"), core, 80, least, unfit);
        return at;
    }

    boolean smelt(CoreBuild core){
        if(!starter(core,Items.silicon)) return false;
        Item si = content.item("silicon");
        Tile at = coal(core);
        if(at == null) return false;
        int c = covered(at.x, at.y, 8, core);
        if(c == -1){
            unfit.add(at.pos());
            lodes.clear();
        }
        if(c != 1) return c == 0;
        Building line = join(si, core, at, 90);
        if(!order("smelter", "onsite silicon-smelter near=" + at.x + "," + at.y + " r=10" + (line == null ? "" : " to=" + line.tile.x + "," + line.tile.y))) return false;
        went = at.pos();
        joins = false;
        return true;
    }

    private static int smelters(){
        int n = 0;
        for(Building b : player.team().data().buildings) if(b.block == Blocks.siliconSmelter) n++;
        return n;
    }

    private static int drills(@Nullable Item i){
        int n = 0;
        for(Building b : player.team().data().buildings) if(b instanceof Drill.DrillBuild d && (i == null || d.dominantItem == i)) n++;
        return n;
    }

    static Seq<ItemTurret.ItemTurretBuild> turrets(){
        Seq<ItemTurret.ItemTurretBuild> l = new Seq<>();
        for(Building b : player.team().data().buildings) if(b instanceof ItemTurret.ItemTurretBuild t) l.add(t);
        return l;
    }

    private static float worth(BulletType b, ItemTurret t){
        return (b.damage + b.splashDamage) * t.shoot.shots * 60f / t.reload;
    }

    static @Nullable Item ammo(ItemTurret t, CoreBuild core){
        if((t == Blocks.spectre || t == Blocks.salvo || t == Blocks.fuse) && GunRow.thorium(core, t)) return Items.thorium;
        if(GunRow.glass(core,t)) return Items.metaglass;
        Item best = null;
        float score = 0;
        //a few shells for every gun that stands make a stock: what is less goes to the ones in front
        float many = shells ? 40 + 3 * turrets().size : 800;
        ObjectIntMap<UnitType> wave = shells ? coming() : null;
        for(Item i : t.ammoTypes.keys()) if(core.items.get(i) >= 30){
            //what is scarce is needed for something else
            float w = (wave == null || wave.isEmpty() ? worth(t.ammoTypes.get(i), t) : 0.01f + AmmoWorth.worth(t, t.ammoTypes.get(i), wave)) * Math.min(1f, core.items.get(i) / many);
            if(best == null || w > score){
                score = w;
                best = i;
            }
        }
        return best;
    }

    static final boolean shells = !Boolean.getBoolean("claudectl.noshells");
    private static ObjectIntMap<UnitType> foes_ = new ObjectIntMap<>();
    private static int foesOf = -1;

    /** what comes in the next waves */
    static ObjectIntMap<UnitType> coming(){
        if(foesOf != state.wave || foes_.isEmpty()){
            foesOf = state.wave;
            foes_ = AmmoWorth.foes(player.team(), ahead);
        }
        return foes_;
    }

    /** What the guns that stand would shoot best, out of what this map has: the same guns with better shells are worth more than more guns. */
    ObjectFloatMap<Item> better(){
        ObjectFloatMap<Item> l = new ObjectFloatMap<>();
        ObjectIntMap<Block> kinds = new ObjectIntMap<>();
        for(var t : turrets()) kinds.increment(t.block, 0, 1);
        kinds.increment(Blocks.duo, 0, 8);
        for(var k : kinds){
            ItemTurret t = (ItemTurret)k.key;
            Item best = null;
            float top = 0;
            for(Item i : t.ammoTypes.keys()){
                if(!had(i)) continue;
                float w = AmmoWorth.worth(t, t.ammoTypes.get(i), coming());
                if(w > top * 1.1f){
                    top = w;
                    best = i;
                }
            }
            if(best != null) l.increment(best, 0f, 5f * k.value);
        }
        return l;
    }

    /** Whether the ground gives it, at once or with one machine. */
    private static boolean had(Item i){
        return indexer.hasOre(i) || i == Items.graphite && indexer.hasOre(Items.coal) || i == Items.silicon && indexer.hasOre(Items.coal) && indexer.hasOre(Items.sand) || i == Items.metaglass && indexer.hasOre(Items.lead) && indexer.hasOre(Items.sand);
    }

    // ---- how much is enough ----

    /** so many times what the coming waves need, and how many waves ahead */
    static float margin = Float.parseFloat(System.getProperty("claudectl.margin", "2"));
    static final int ahead = 4;
    /** what a turret costs besides its price, as a part of the stock: one more that somebody has to bring shells to */
    static final float place = 0.025f;

    /** What one turret takes off such a unit while it walks through its range. */
    private static float bite(ItemTurret t, BulletType b, UnitType u){
        if(u.flying ? !t.targetAir || !b.collidesAir : !t.targetGround || !b.collidesGround) return 0;
        float range = t.range + b.rangeChange, seconds = Mathf.clamp(range * 1.2f / Math.max(0.05f, u.speed * 60f), 2f, 15f);
        //who shoots further stays outside, only what stands in front of it gets hurt
        if(u.maxRange > range) seconds *= 0.4f;
        //shells land where the target was, and nothing hits what has come too close
        if(b instanceof ArtilleryBulletType) seconds *= Mathf.clamp(0.4f / Math.max(0.05f, u.speed), 0.2f, 1f) * (t.shoot.shots > 1 ? 1f : 0.35f);
        if(t.minRange > 0) seconds *= 0.8f;
        return AmmoWorth.against(t, b, u) * seconds;
    }

    private static float hardness(SpawnGroup g, int wave){
        return (g.type.health * (g.effect == null ? 1f : Math.max(1f, g.effect.healthMultiplier)) + g.getShield(wave)) * g.getSpawned(wave);
    }

    /**
     * How much better the turrets do than reckoned: learned from what the waves really did. A wave that takes no turret with it
     * says that there is more than enough, one that shoots turrets down says the opposite. What falls far out says nothing.
     */
    private float trust = 1.5f;
    /** how many times over the guns outweighed the last wave: one that was no match teaches nothing about the next */
    private float tested;
    private int broken;
    /** guns at the narrow way in when the wave began, and waves since the last one was lost */
    private int manned, calm;
    /** no copper left to dig on this side, and few drills on it */
    boolean starved;
    private int judged, lost;

    void learn(){
        int now = Shelled.gunsLost;
        if(state.wave == judged) return;
        if(judged > 0 && state.wave > judged && turrets().any()){
            int n = now - lost;
            int other = Shelled.othersLost - broken;
            //an easy wave says little about the ones to come, so it is slow to believe in itself and quick to doubt
            trust = Mathf.clamp(n >= 8 || other >= 40 ? trust * 0.65f : n >= 3 || other >= 12 ? trust * 0.85f : n == 0 && (!shells || tested < 2.5f) ? trust * 1.12f : trust, 0.5f, shells ? 2f : 3f);
        }
        int line = GunRow.ahead(), let = Leaks.now;
        String leaked = Leaks.settle();
        if(!leaked.isEmpty()) Auto.log(name, "let in", "wave " + judged + ": " + leaked);
        prove(player.team().core());
        CoreBuild core = player.team().core();
        if(judged > 0 && core != null && Neck.all(core).any()){
            //most of the guns that held it are gone although they were put back all the time: that place can't be held
            if(manned >= 5 && now - lost >= manned && line < manned * 0.6f){
                Auto.log(name, "line", "broken at " + Neck.all(core).first() + ": back to the next narrow place");
                Neck.back(Neck.all(core).first());
                calm = 0;
            }
        }
        calm = now == lost && (!Leaks.on || let < 3) ? calm + 1 : 0;
        //a line that people walk through is not to be trusted beyond what was reckoned
        if(Leaks.on && let > 2) trust = Math.max(0.5f, Math.min(trust, 1.5f) * 0.9f);
        //what lies on the enemy's side of the line is only gone for while the line holds without a scratch
        //(sooner where the ore on this side is dug and there isn't enough of it to hold the line for long)
        //a core that can't take any more has nothing to lose out there but a few drills
        boolean brim = core != null && core.items.get(content.item("copper")) >= core.storageCapacity * 0.9f && core.items.get(content.item("lead")) >= core.storageCapacity * 0.6f;
        Neck.strong = calm >= 3 && strength(false) >= 1.6f;
        //factories go into safe ground, 99 times out of 100; when there is no copper left on this side there is no choice
        if(!Boolean.getBoolean("claudectl.outside")) Neck.open = starved && calm >= 1;
        else Neck.open = calm >= 4 && trust >= 1.3f || (starved || brim) && calm >= 1;
        if(calm >= 5 && trust >= 1.5f && (!Neck.firm || Neck.strong) && Neck.forward()) Auto.log(name, "line", "five waves without a loss: further out again");
        if(lode && !Boolean.getBoolean("claudectl.nopush") && core != null) push(core);
        tested = Math.min(at(true, state.wave), at(false, state.wave)) / trust;
        manned = line;
        judged = state.wave;
        lost = now;
        broken = Shelled.othersLost;
    }

    /**
     * A store full of copper wins nothing when the coal lies on their side. While the line holds without a scratch and there is
     * plenty to build another one with, it goes out as far as what we lack: that ground is counted many times over.
     */
    private int pushed = -9;

    private void push(CoreBuild core){
        float holds = strength(false);
        if(calm < 3 || !Neck.all(core).any() || core.items.get(Items.copper) < Math.min(3000, core.storageCapacity * 0.5f) || holds < 1.6f || state.wave - pushed < 4){
            Auto.log(name, "line stays", "wave " + state.wave + ", " + calm + " waves without a loss, holds " + Strings.fixed(holds, 1) + " times, trust " + Strings.fixed(trust, 1) + ", weakest " + GunRow.aim + " of " + Neck.all(core).size);
            return;
        }
        for(Item i : new Item[]{Items.coal, Items.titanium, Items.sand}){
            Item of = i == Items.coal ? Items.graphite : i == Items.sand ? Items.silicon : i;
            if(!indexer.hasOre(i) || income(of) > 40 || core.items.get(of) > 600) continue;
            Drill d = digger(i, core);
            if(d == null) continue;
            Lode v = i == Items.coal ? pressed(d, core) : lode(i, d, core, 5);
            if(v != null && !v.out && v.score > 0) continue;
            if(Neck.out(i)){
                pushed = state.wave;
                Auto.log(name, "line", "further out, the " + i.name + " lies on their side: now " + Neck.all(core).toString("; "));
                calm = 0;
            }
            return;
        }
    }

    /** The turrets against the hardest of the coming waves, in the air or on the ground: 1 when they just get through it. */
    private float strength(boolean air){
        float worst = Float.POSITIVE_INFINITY;
        for(int w = state.wave; w <= state.wave + ahead; w++) worst = Math.min(worst, at(air, w));
        return worst;
    }

    /** The same for one wave. */
    float at(boolean air, int w){
        float worst = Float.POSITIVE_INFINITY;
        CoreBuild core = player.team().core();
        boolean outside = core != null && Neck.all(core).any();
        if(each && !air && outside){
            //every way in has to hold by itself, guns at the other one don't help there
            Neck weak = null;
            for(Neck n : Neck.all(core)){
                float need = need(n, core, w) * asked(n);
                if(need > 0 && trust(n) / need < worst){
                    worst = trust(n) / need;
                    weak = n;
                }
            }
            if(w == state.wave || GunRow.aim == null) GunRow.aim = weak;
            return worst;
        }
        Seq<ItemTurret.ItemTurretBuild> guns = turrets();
        int from = 1;
        if(!air && state.hasSpawns()) from = Math.max(1, spawner.getSpawns().size);
        {
            float need = 0;
            for(SpawnGroup g : Broods.all()) if(g.type.flying == air){
                float hp = hardness(g, w);
                if(hp <= 0) continue;
                float take = 0;
                for(ItemTurret.ItemTurretBuild t : guns){
                    BulletType b = t.hasAmmo() ? t.peekAmmo() : null;
                    //what flies doesn't come past the guns that hold the way in
                    if(air && !Skies.on && outside && !t.within(core, 35 * tilesize)) continue;
                    if(b != null) take += bite((ItemTurret)t.block, b, g.type) * (air && Skies.on ? Skies.share(t.team, g.type, t.x, t.y, ((ItemTurret)t.block).range + b.rangeChange) : 1f);
                }
                //what one kind needs adds to what the others need, they come together
                need += hp * (g.spawn == -1 ? from : 1) / Math.max(1f, take);
            }
            if(need > 0) worst = Math.min(worst, 1f / need);
        }
        return worst * trust;
    }

    /**
     * How many more turrets of a kind that wave takes: what they all have to shoot away, over what each of them does to
     * whoever walks through its range. The same reckoning as {@link #at}, solved for the number.
     */
    int count(ItemTurret kind, int wave, float enough, CoreBuild core){
        return count(kind, wave, enough, core, true, true);
    }

    int count(ItemTurret kind, int wave, float enough, CoreBuild core, boolean ground, boolean sky){
        Item a = ammo(kind, core);
        if(a == null) a = kind.ammoTypes.keys().toSeq().first();
        BulletType b = kind.ammoTypes.get(a);
        int most = 0;
        for(boolean air : new boolean[]{false, true}){
            if(air ? !sky : !ground) continue;
            int from = !air && state.hasSpawns() ? Math.max(1, spawner.getSpawns().size) : 1;
            Seq<float[]> foes = new Seq<>();
            for(SpawnGroup g : Broods.all()) if(g.type.flying == air){
                float hp = hardness(g, wave), each = bite(kind, b, g.type);
                if(hp <= 0 || each <= 0) continue;
                foes.add(new float[]{hp * (g.spawn == -1 ? from : 1), taken(air, g.type, core), each});
            }
            if(each && !air && Neck.all(core).any()){
                // Keep unlocated threats in the general budget until the engine
                // supplies their route. No wall bonus for a missing route.
                boolean unlocated=Broods.all().contains(g->!g.type.flying && hardness(g,wave)>0 &&
                    !Neck.found().contains(n->n.takes(g.type)));
                int sum = 0;
                for(Neck k : Neck.all(core)){
                    Seq<float[]> here = new Seq<>();
                    float ask = asked(k);
                    for(SpawnGroup g : Broods.all()) if(!g.type.flying && k.takes(g.type)){
                        float hp = hardness(g, wave), one = bite(kind, b, g.type);
                        if(hp > 0 && one > 0) here.add(new float[]{hp * (g.spawn == -1 ? k.crowd : 1), taken(k, g.type, core, wave), one * (1f + (Neck.kind(g.type) == 1 ? held(k, wave) / 8f : 0))});
                    }
                    for(int n = 0; n <= 40; n++){
                        float need = 0;
                        for(float[] f : here) need += f[0] / Math.max(1f, f[1] + n * f[2]);
                        if(need * ask * enough <= trust(k) || n == 40){
                            sum += n;
                            break;
                        }
                    }
                }
                most = Math.max(most, Math.min(40, sum));
                if(!unlocated) continue;
            }
            for(int n = 0; n <= 40; n++){
                float need = 0;
                for(float[] f : foes) need += f[0] / Math.max(1f, f[1] + n * f[2]);
                most = Math.max(most, n);
                if(need * enough <= trust) break;
            }
        }
        return Math.max(1, most);
    }

    static final boolean each = !Boolean.getBoolean("claudectl.oneline");

    /** what a line is to have to spare: it holds even when so much of its guns are gone or have nothing to shoot */
    static final float cushion = Float.parseFloat(System.getProperty("claudectl.cushion", "0.1"));

    private static final boolean honest = !Boolean.getBoolean("claudectl.nohonest");
    private static final float most = Float.parseFloat(System.getProperty("claudectl.most", "1.3"));
    private static final boolean timed = !Boolean.getBoolean("claudectl.notimed");

    /** What a wave has at one way in, over what the guns there take off it on its way. */
    private float need(Neck n, CoreBuild core, int w){
        float need = 0;
        for(SpawnGroup g : Broods.all()) if(!g.type.flying && n.takes(g.type)){
            float hp = hardness(g, w);
            if(hp > 0) need += hp * (g.spawn == -1 ? n.crowd : 1) / Math.max(1f, taken(n, g.type, core, w));
        }
        return need;
    }

    /** How far to believe the reckoning: at a place where they were seen to die, as far as that bears it out. */
    private float trust(Neck n){
        return timed && n.proved > 0 ? n.proved : trust;
    }

    /**
     * The clock knows better than any reckoning whether there are guns enough: how long it takes from the first hit until they
     * are down. As long as that is no more than the wall can bear the guns are worth what is asked for, and when it takes
     * twice as long they are worth half of it.
     */
    private void prove(CoreBuild core){
        if(!timed || core == null) return;
        for(Neck n : Neck.found()){
            if(n.seconds <= 0 && n.leaked <= 0) continue;
            float need = need(n, core, Math.max(1, state.wave - 1)), says = margin * need * Leaks.fine / Math.max(0.5f, n.seconds);
            if(need <= 0) continue;
            //the clock only runs for those that were shot down. Whoever got in was not: then it was too little, however fast the others fell
            boolean in = honest && n.leaked > 0;
            if(in) says = Math.min(says, need * margin * (0.9f - 0.5f * n.leaked));
            //a handful that falls at once says little about a crowd: never believe much more than was reckoned
            says = Mathf.clamp(says, 0.05f, most);
            //one wave is one wave: half of what was known stays
            n.proved = n.proved <= 0 || in && says < n.proved ? says : Mathf.sqrt(n.proved * says);
            Auto.log(name, "clock", "wave " + (state.wave - 1) + " at " + n.x + "," + n.y + ": " + Strings.fixed(n.seconds, 1) + " s from the first hit to the end, " + (in ? Math.round(n.leaked * 100) + " % got in" : n.seconds <= Leaks.fine ? "guns enough" : "too few guns") + ", worth " + Strings.fixed(n.proved, 2) + " of what is reckoned · rows of wall " + Seal.stands(n, 12));
        }
    }

    /** How many times what was reckoned one way in has to hold: a little to spare everywhere. Where somebody gets through the wall grows first, only what no wall stops asks for guns. */
    private float asked(Neck n){
        float memory=1f+0.35f*DefenseSectors.pressure(n);
        return (Leaks.on ? Math.max(memory,Math.max(n.step, Math.min(n.extra, (n.kinds & 1) != 0 ? 1.25f : 2f))) : 1f) * (1f + cushion);
    }

    /** What the turrets at one way in take off one kind that walks, with the ones at home that everybody has to pass. */
    private float taken(Neck n, UnitType u, CoreBuild core, int wave){
        float take = 0, held = Neck.kind(u) == 1 ? held(n, wave) : 0;
        for(ItemTurret.ItemTurretBuild t : turrets()){
            BulletType b = t.hasAmmo() ? t.peekAmmo() : null;
            if(b==null || !t.enabled) continue;
            if(Mobility.of(u)==Mobility.ship){
                if(!n.reaches(t)) continue;
            }else if(!t.within(n.px * tilesize, n.py * tilesize, 28 * tilesize) && !t.within(core, 18 * tilesize)) continue;
            float does = bite((ItemTurret)t.block, b, u);
            //as long as the wall stands they stand before it, and whatever reaches that far goes on shooting
            if(held > 0 && does > 0 && t.within(n.x * tilesize, n.y * tilesize, ((ItemTurret)t.block).range + b.rangeChange + 2 * tilesize)) does += AmmoWorth.against((ItemTurret)t.block, b, u) * held * (u.maxRange > ((ItemTurret)t.block).range + b.rangeChange ? 0.4f : 1f);
            take += does * lasts(t, b);
        }
        return take;
    }

    /** How much of a wave a gun can keep shooting: what it holds when full, and what its belt or the hands bring meanwhile. */
    private float lasts(ItemTurret.ItemTurretBuild t, BulletType b){
        if(!GunRow.fed) return 1f;
        ItemTurret k = (ItemTurret)t.block;
        GunRow r = GunRow.of(t);
        //hands bring a dozen rounds twenty times a minute, whoever they go to
        float each = r != null && r.item != null ? r.supply() * b.ammoMultiplier / Math.max(1, r.many()) : 250f / Math.max(1, byHand());
        float fight = 25f, uses = 60f / k.reload * b.reloadMultiplier * k.ammoPerShot;
        return Mathf.clamp((k.maxAmmo * 0.8f + each / 60f * fight) / Math.max(0.1f, uses * fight), 0.3f, 1f);
    }

    /** What all turrets together take off one kind. */
    private float taken(boolean air, UnitType u, CoreBuild core){
        boolean outside = Neck.all(core).any();
        float take = 0;
        for(ItemTurret.ItemTurretBuild t : turrets()){
            BulletType b = t.hasAmmo() ? t.peekAmmo() : null;
            if(b == null || air && !Skies.on && outside && !t.within(core, 35 * tilesize)) continue;
            take += bite((ItemTurret)t.block, b, u) * (air && Skies.on ? Skies.share(t.team, u, t.x, t.y, ((ItemTurret)t.block).range + b.rangeChange) : 1f);
        }
        return take;
    }

    /** Better drills in the place of the old ones, a few at a time, once there are turrets enough. */
    private boolean upgrade(CoreBuild core){
        Better b = better(core, 0);
        return b != null && order("better drills", b.old.toString("\n", x -> "build " + b.to.name + " " + x.tile.x + "," + x.tile.y));
    }

    static final class Better{
        Seq<Building> old;
        Drill to;
    }

    /** @param many so many, whether they can be paid or not; 0 for what the core pays */
    @Nullable Better better(CoreBuild core, int many){
        Seq<Building> old = new Seq<>();
        Drill to = null;
        for(Building b : player.team().data().buildings) if(b instanceof Drill.DrillBuild d && DrillUpgrade.eligible(d)){
            for(Block x : content.blocks()) if(x instanceof Drill n && n.size == b.block.size && n.tier > ((Drill)b.block).tier && n.consPower == null && n.buildVisibility == BuildVisibility.shown && Plan.available(n) == null && (to == null || n.tier >= to.tier)) to = n;
            if(to != null && ((Drill)b.block).tier < to.tier) old.add(b);
        }
        if(to == null || old.isEmpty()) return null;
        //what the belt can't take along or the machine can't eat is dug for nothing
        ObjectSet<Building> full = new ObjectSet<>();
        for(Item i : content.items()) if(drills(i) > 0) for(Trunk t : trunks(i, core)) if(t.room < 12) full.addAll(t.drills);
        for(Building p : player.team().data().buildings) if(p.block instanceof GenericCrafter m && Onsite.eats(m) > 0){
            float dug = 0;
            Seq<Building> its = new Seq<>();
            for(Building b : player.team().data().buildings) if(b instanceof Drill.DrillBuild d && d.dominantItem == Onsite.ore(m).item && b.within(p, 12 * tilesize)){
                its.add(b);
                dug += DrillFlow.capacity(d);
            }
            if(dug > Onsite.eats(m) * 0.92f) full.addAll(its);
        }else if(p.block instanceof mindustry.world.blocks.power.ConsumeGenerator) for(Building b : p.proximity) if(b instanceof Drill.DrillBuild) full.add(b);
        //a machine on two ores: its coal lies beside it, its sand comes from anywhere
        float sandNeed = 0, sandDug = 0;
        for(Building p : player.team().data().buildings) if(p.block instanceof GenericCrafter m && Brew.ores(m) != null) for(ItemStack k : Brew.ores(m)){
            float need = k.amount * 3600f / m.craftTime, dug = 0;
            if(k.item == Items.sand){
                sandNeed += need;
                continue;
            }
            Seq<Building> its = new Seq<>();
            for(Building b : player.team().data().buildings) if(b instanceof Drill.DrillBuild d && d.dominantItem == k.item && b.within(p, 16 * tilesize)){
                its.add(b);
                dug += DrillFlow.capacity(d);
            }
            if(dug > (need + 30) * 0.92f) full.addAll(its);
        }
        for(Building b : player.team().data().buildings) if(b instanceof Drill.DrillBuild d && d.dominantItem == Items.sand) sandDug += DrillFlow.capacity(d);
        for(Building b : old) if(((Drill.DrillBuild)b).dominantItem == Items.sand ? sandDug > sandNeed * 0.85f : core.items.get(((Drill.DrillBuild)b).dominantItem) > core.storageCapacity * 0.5f) full.add(b);
        old.removeAll(full::contains);
        if(old.isEmpty()) return null;
        int n = Math.min(6, old.size);
        if(many == 0) for(ItemStack i : to.requirements) n = Math.min(n, (int)((core.items.get(i.item) - kept(i.item, core)) / 2 / Math.max(1f, i.amount * state.rules.buildCostMultiplier)));
        if(n < 1) return null;
        //graphite and silicon hang on coal, everything else can wait
        old.sort(b -> b.dst2(core) * (((Drill.DrillBuild)b).dominantItem.name.equals("coal") ? 0.001f : ((Drill.DrillBuild)b).dominantItem.name.equals("sand") ? 0.1f : 1f));
        old.truncate(n);
        Better r = new Better();
        r.old = old;
        r.to = to;
        return r;
    }

    /** Turrets that no belt leads to get a branch of a belt that carries ammunition anyway. */
    static final boolean share = !Boolean.getBoolean("claudectl.noshare");
    /** walls were the last thing that was ordered: now it is the turn of something else */
    private boolean turn;
    /** since when walls are being put up, and until when no new rows are begun */
    private double laying = -1, rest = -1e9;

    private boolean masons(String what, String line){
        if(!order(what, line)) return false;
        turn = share;
        laying = state.tick;
        return true;
    }

    private boolean feed(CoreBuild core){
        if(state.tick < notBefore.get("feed", -1e9)) return false;
        if(turrets().size >= 4 && may("depot") && misses.get("depot", 0) < 4){
            String box = Depot.wanted(core);
            if(box != null) return order("depot", box);
        }
        if(GunRow.hungry() != null) return order("feed", "battery feed");
        if(core.items.get(content.item("copper")) > 160 && !turn && misses.get("wall", 0) < 5 && state.tick >= notBefore.get("wall", -1e9) && GunRow.bare() != null) return masons("wall", "battery wall");
        //the ways that nobody watches are shut before the one with the guns, or they would go there
        if(core.items.get(content.item("copper")) > 260 && !turn && turrets().size >= 3 && misses.get("seal", 0) < 5 && state.tick >= notBefore.get("seal", -1e9) && Seal.missing(core, false).any()) return masons("seal", "battery seal");
        //walls are there to be shot at while the guns shoot: whichever gives more for its price goes first
        if(Seal.thickOn && !turn && state.tick >= rest && turrets().size >= 4 && state.tick >= notBefore.get("thick", -1e9) && misses.get("thick", 0) < 5 && core.items.get(Items.copper) > 260){
            int rows = moreWall(core);
            if(rows > 0) return masons("thick", "battery thick " + rows);
            if(better(core)) return true;
            notBefore.put("thick", state.tick + 60 * 8);
        }
        if(turrets().size < 3) return false;
        Flow flow = new Grid().flow();
        Seq<ItemTurret.ItemTurretBuild> dry = turrets().select(t -> {
            if(GunRow.holds(t.tile.x, t.tile.y)) return false;
            Flow.Node n = flow.at(t.tile.x, t.tile.y);
            return n == null || Flow.gets(n) == 0;
        });
        if(dry.isEmpty() || dry.size < 3 && !GunRow.established(core)){
            notBefore.put("feed", state.tick + 600);
            return false;
        }
        return feedGroup(core,flow,dry);
    }

    // Group by ammunition first. A single Salvo next to six Cyclones should
    // not keep selecting thorium for the entire district.
    boolean feedGroup(CoreBuild core,Flow flow,Seq<ItemTurret.ItemTurretBuild> dry){
        var mid=dry.max(t -> (1f+DefenseSectors.priority(t))*dry.sumf(o -> o.within(t,6*tilesize) ? (o.hasAmmo()?1:2)*o.block.size : 0));
        var near=dry.select(o -> o.within(mid,9*tilesize));
        ObjectFloatMap<Item> demand=new ObjectFloatMap<>();
        for(var gun:near) for(Item i:((ItemTurret)gun.block).ammoTypes.keys()){
            if(gun.block==Blocks.scatter && i!=Items.metaglass && core.items.get(Items.metaglass)>=120) continue;
            demand.increment(i,0f,(gun.hasAmmo()?1f:2f)*gun.block.size);
        }
        Building best = null;
        Item with = null;
        float score = Float.POSITIVE_INFINITY;
        Seq<Building> can = new Seq<>();
        ObjectFloatMap<Building> rank=new ObjectFloatMap<>();
        for(Building b : player.team().data().buildings){
            if(!(b instanceof Conveyor.ConveyorBuild) || misses.get("branch " + b.pos(), 0) > 0) continue;
            Flow.Node n = flow.at(b.tile.x, b.tile.y);
            if(n == null || Long.bitCount(n.items) != 1) continue;
            Item i = null;
            for(Item o : content.items()) if(n.items == Flow.bit(o)) i = o;
            if(i == null || !demand.containsKey(i) || !b.within(mid,60*tilesize)) continue;
            float d = (b.dst(mid) / tilesize+12)/demand.get(i,1);
            if(branches){can.add(b);rank.put(b,d);}
            if(d < score){
                score = d;
                best = b;
                with = i;
            }
        }
        //most tiles of a belt have something beside them that a router would feed as well: ask before one is named
        if(branches && can.any()){
            can.sort(b -> rank.get(b,Float.MAX_VALUE));
            best = null;
            Grid g = new Grid();
            int asked = 0, probes=0;
            float benefit=0;
            for(Building b : can){
                Flow.Node n = flow.at(b.tile.x, b.tile.y);
                Item i = content.items().find(o -> n.items == Flow.bit(o));
                if(++asked > 120) break;
                Port source;
                try{
                    source=Ends.source(g, i, new int[]{b.tile.x, b.tile.y}, false);
                }catch(CmdError no){
                    continue;
                }
                //one that brings a handful of shells is no better than two hands
                if(GunRow.rate(flow,b, i, null) < Math.min(60, 4f * near.count(t->((ItemTurret)t.block).ammoTypes.containsKey(i)))) continue;
                // A clean tap can still be boxed in a tile later. Compare
                // a handful of actual routes before choosing a branch.
                var targets=near.select(t->((ItemTurret)t.block).ammoTypes.containsKey(i))
                    .map(t->new BuildPlan(t.tile.x,t.tile.y,0,t.block));
                if(++probes>4) break;
                Shells.Result route=Shells.spread(new Grid(),i,targets,source);
                if(route.fed==0 || route.plans.isEmpty() || !Plant.fits(route.plans)) continue;
                float value=route.fed/(4f+0.15f*route.plans.size);
                if(value>benefit){
                    best=b;
                    with=i;
                    benefit=value;
                }
                if(route.fed>=Math.min(6,targets.size)) break;
            }
        }
        if(best == null){
            supplyNote(mid.tile,"no clean branch with a live source for "+near.size+" guns");
            notBefore.put("feed", state.tick + 1200);
            return false;
        }
        Item shell=with;
        near.removeAll(t->!((ItemTurret)t.block).ammoTypes.containsKey(shell));
        supplyNote(mid.tile,with.name+" from "+best.tile.x+","+best.tile.y+" for "+near.size+" compatible guns");
        int x0=near.min(t->t.tile.x).tile.x,x1=near.max(t->t.tile.x).tile.x,y0=near.min(t->t.tile.y).tile.y,y1=near.max(t->t.tile.y).tile.y;
        //each place is tried once, when it doesn't work the next one along the belt gets its turn
        misses.put("branch " + best.pos(), 1);
        return order("feed", "ammo " + x0 + "," + y0 + " " + x1 + "," + y1 + " item=" + with.name + " from=" + best.tile.x + "," + best.tile.y);
    }

    private static final boolean branches = !Boolean.getBoolean("claudectl.nobranch");

    private void supplyNote(Tile at,String detail){
        if(!may("supply note")) return;
        notBefore.put("supply note",state.tick+600);
        Auto.log(name,"supply at "+at.x+","+at.y,detail);
    }

    /** seconds that the walls at that place hold up such a wave, with everything shooting at them that finds room to */
    private float held(Neck n, int wave){
        if(!Seal.thickOn) return 0;
        return held(standing(n), wave, n);
    }

    private float held(float health, int wave, Neck n){
        float dps = 0, many = 0;
        for(SpawnGroup g : Broods.all()) if(!g.type.flying){
            float k = g.getSpawned(wave) * (g.spawn == -1 ? n.crowd : 1);
            dps += k * g.type.dpsEstimate;
            many += k;
        }
        //they shoot at two or three places at once, and no more than a dozen of them have room to
        return dps <= 0 ? 0 : Math.min(45f, health * 1.5f / (dps * Math.min(1f, 12f / many)));
    }

    private final ObjectFloatMap<Neck> stood = new ObjectFloatMap<>();
    private double stoodAt = -1e9;

    private float standing(Neck n){
        if(state.tick < stoodAt || state.tick - stoodAt > 60 * 4){
            stoodAt = state.tick;
            stood.clear();
        }
        if(!stood.containsKey(n)) stood.put(n, Seal.standing(n));
        return stood.get(n, 0f);
    }

    private static final boolean wallsFirst = !Boolean.getBoolean("claudectl.gunsfirst");

    private int watched(Neck n){
        return turrets().count(t -> t.within(n.px * tilesize, n.py * tilesize, 28 * tilesize));
    }

    /**
     * Rows of wall that have to stand before so many guns get another one: the wall is there to be shot at, the guns do the
     * shooting. One layer of large walls are two rows; three layers are what a base has later on, two where there is no room.
     */
    private static int must(int guns){
        if(Seal.squares) return guns < 2 ? 0 : guns < 6 ? 2 : guns < 12 ? 4 : 6;
        return guns < 4 ? 0 : guns < 7 ? 1 : guns < 12 ? 2 : guns < 20 ? 4 : 6;
    }

    /** The way in on foot that the next gun would go to, null when it goes elsewhere. */
    private @Nullable Neck gate(){
        Neck n = GunRow.aim != null && Neck.found().contains(GunRow.aim) ? GunRow.aim : Neck.found().firstOpt();
        return n == null || (n.kinds & 1) == 0 ? null : n;
    }

    /** Whether the core pays a good piece of it and keeps something. */
    private static boolean pays(Seq<BuildPlan> l, CoreBuild core, int keep){
        ObjectIntMap<Item> goes = new ObjectIntMap<>();
        int n = 0;
        for(BuildPlan p : l){
            if(n++ >= 12) break;
            for(ItemStack i : p.block.requirements) goes.increment(i.item, 0, i.amount);
        }
        for(var e : goes) if(core.items.get(e.key) < e.value + keep) return false;
        return true;
    }

    /** Orders the walls that are due at the way in before it gets more guns. @return 0 nothing is due, 1 ordered, -1 they are due and can't be paid yet */
    private int wallsDue(CoreBuild core){
        if(!wallsFirst || !Seal.thickOn || misses.get("thick", 0) >= 5) return 0;
        if(share && (turn || state.tick < rest)) return 0;
        Neck n = gate();
        if(n == null) return 0;
        int must = must(watched(n)) + (n.extra > 1.15f ? 2 : 0);
        if(must == 0 || Seal.stands(n, must) >= must) return 0;
        for(int r = 1; r <= must; r++){
            Seq<BuildPlan> l = Seal.thick(core, r, false);
            if(l.isEmpty()) continue;
            if(!may("thick")) return -1;
            return pays(l, core, 30) && masons("thick", "battery thick " + r) ? 1 : -1;
        }
        return 0;
    }

    /** How many rows the walls should have now, 0 when there are enough: more the longer the game lasts and the fuller the core is, until they hold a wave up for as long as the guns need. */
    private int moreWall(CoreBuild core){
        if(Neck.found().isEmpty()) return 0;
        Neck n = gate();
        if(n == null) n = Neck.found().find(k -> (k.kinds & 1) != 0);
        if(n == null) return 0;
        int stock = core.items.get(Seal.wallAt(core, 1).requirements[0].item), late = Seal.squares ? state.wave < 5 ? 2 : state.wave < 10 ? 4 : 6 : state.wave < 5 ? 1 : state.wave < 10 ? 2 : state.wave < 16 ? 4 : 6;
        int want = Math.max(must(watched(n)), late) + (n.extra > 1.15f ? 2 : 0);
        //a full store has nothing better to do, as long as there is room and it still helps
        if(stock > core.storageCapacity * 0.5f && held(n, state.wave + ahead) < 40f) want = Math.max(want, Seal.squares ? 8 : 12);
        for(int r = 1; r <= want; r++){
            Seq<BuildPlan> l = Seal.thick(core, r, false);
            if(l.any()) return pays(l, core, r <= 2 ? 120 : 400) ? r : 0;
        }
        return 0;
    }

    /** The hardest walls that lie about in the core, in place of the ones that stand. */
    private boolean better(CoreBuild core){
        if(!wallsFirst || !Seal.thickOn || !may("better") || misses.get("better", 0) >= 5) return false;
        notBefore.put("better", state.tick + 60 * 10);
        if(Neck.found().isEmpty() || Seal.better(core, 1).isEmpty()) return false;
        notBefore.remove("better");
        return masons("better", "battery better 6");
    }

    /** Guns that no belt feeds: two hands bring shells to so many and no more, however many stand there. */
    int byHand(){
        if(state.tick < counted2 || state.tick - counted2 > 60 * 10){
            counted2 = state.tick;
            Flow flow = new Grid().flow();
            Boolf<ItemTurret.ItemTurretBuild> dry = t -> {
                Flow.Node n = flow.at(t.tile.x, t.tile.y);
                if(n == null || Flow.gets(n) == 0) return true;
                //a belt that brings next to nothing is none
                GunRow r = GunRow.of(t);
                return GunRow.fed && r != null && r.supply() < 2f * r.many();
            };
            CoreBuild core = player.team().core();
            //beside the core the hands have no way to go: three of those are as much work as one at the line
            int home = !GunRow.onsite || core == null ? 0 : turrets().count(t -> dry.get(t) && t.within(core, 24 * tilesize));
            handed = turrets().count(dry) - home + (home + 2) / 3;
        }
        return handed;
    }

    int byBelt(){
        return turrets().size - byHand();
    }

    static final int hands = Integer.getInteger("claudectl.hands", 60);
    private double counted2 = -1e9;
    private int handed;

    /** Among what the core can pay: what does most for the part of the stock that it takes, and for a place that has to be fed. */
    private final Guard guard = new Guard();

    /** the kind that can stand in time, null when there is time for the best one */
    @Nullable ItemTurret force;

    private boolean lastAir;
    private static final boolean turns = !Boolean.getBoolean("claudectl.noturns");

    /** The weaker side gets the next one. When both are too weak they take turns: what nothing stops in the air is no reason to let everybody in at the gate. */
    boolean gun(CoreBuild core){
        float up = strength(true), low = strength(false);
        //Ground guns can look strong against air on paper and still miss the flight path.
        //Cover it once there is a front, but never buy anti-air on a ground-only wave list.
        if(force == null && turrets().size >= 6 && low >= 1f && glassCover(core, 2) && gun(core, true)) return true;
        boolean air = up < low;
        if(turns && up < 1f && low < 1f) air = !lastAir;
        if(gun(core, air)){
            lastAir = air;
            return true;
        }
        //the other side only as far as it needs some: a hundred guns for the sky that never fire are no use to anybody
        if(!turns || force != null || (air ? low : up) >= (surplus(core) ? 3f : 1f)) return false;
        if(!gun(core, !air)) return false;
        lastAir = !air;
        return true;
    }

    private boolean glassCover(CoreBuild core, int limit){
        if(core.items.get(Items.metaglass) < 240 || Plan.available(Blocks.scatter) != null || !Plan.pays(Blocks.scatter, 2)
            || turrets().count(t -> t.block == Blocks.scatter) >= limit) return false;
        for(var e : coming()) if(e.key.flying && e.key.canAttack && e.value > 0) return true;
        return false;
    }

    private boolean gun(CoreBuild core, boolean air){
        ObjectIntMap<UnitType> foes = AmmoWorth.foes(player.team(), ahead), some = new ObjectIntMap<>();
        for(var e : foes) if(e.key.flying == air) some.put(e.key, e.value);
        if(some.isEmpty()) some.put(air ? UnitTypes.flare : UnitTypes.dagger, 1);
        ItemTurret pick = null, wish = null;
        float score = 0, hope = 0;
        int guns = turrets().size;
        boolean established=GunRow.established(core);
        if(established && GunRow.starter(force)) force=null;
        keep.clear();
        for(Block b : content.blocks()){
            if(established && GunRow.starter(b)) continue;
            if(!(b instanceof ItemTurret t) || t.size > 3 || (air ? !t.targetAir : !t.targetGround) || Plan.available(t) != null || force != null && b != force && (air ? force.targetAir : force.targetGround)) continue;
            Item a = ammo(t, core);
            if(a == null || core.items.get(a) < 200 && drills(a) == 0 && !a.name.equals("graphite")) continue;
            float share = 0, wait = 0;
            for(ItemStack s : t.requirements){
                float n = s.amount * state.rules.buildCostMultiplier, have = Math.max(0, core.items.get(s.item) - (s.item.name.equals("graphite") && siliconNext(core) && misses.get("smelter", 0) >= 4 ? 130 : 0)), comes = income(s.item);
                //the ones that stand need something to shoot as well
                float miss = n + (s.item.name.equals("copper") ? guns >= 12 ? Math.min(300, 6 * guns) : 40 : s.item.name.equals("lead") ? 40 : 5) - have;
                if(miss > 0) wait = Math.max(wait, comes < 8 ? 1000 : miss / comes);
                //what comes in every minute counts like what is there: a small stock that fills up again is no reason to keep off
                share += n / Math.max(1f, Math.max(have, comes * 5));
            }
            if(wait > 4) continue;
            //what it shoots away in a minute of fire, out of what comes in: a belt of copper keeps three duos firing, or a dozen salvos
            BulletType with = t.ammoTypes.get(a);
            float eats = 3600f / t.reload * with.reloadMultiplier * t.ammoPerShot / Math.max(1f, with.ammoMultiplier);
            float upkeep = 0.25f * eats / Math.max(60f, income(a) + core.items.get(a) / 10f);
            float take = 0, all = 0;
            for(var e : some){
                take += bite(t, t.ammoTypes.get(a), e.key) * e.value;
                all += e.value;
            }
            //every further one needs ground and shells: with many of them standing it had better be a strong one
            float v = take / all / (share + upkeep + place + 0.002f * guns);
            if(!air && force == null && t == Blocks.fuse && Neck.found().contains(GunRow.aim)){
                float cover = GunRow.bankCoverage(GunRow.aim, t);
                if(cover >= 0) v *= cover < 0.35f ? cover : 0.7f + 0.65f * cover;
            }
            if(wait > 0){
                v /= 1 + wait / 4;
                if(v > hope){
                    hope = v;
                    wish = t;
                }
            }else if(v > score){
                score = v;
                pick = t;
            }
        }
        //the better one is a few minutes away: nobody else gets what it is made of, and while the line holds nothing else is bought
        if(air && force == null && glassCover(core, 6)){
            pick = (ItemTurret)Blocks.scatter;
            wish = null;
        }
        if(wish != null && hope > score){
            for(ItemStack i : wish.requirements) if(!i.item.name.equals("copper") && !i.item.name.equals("lead")) keep.put(i.item, i.amount + 5);
            if(state.tick >= notBefore.get("told wish", -1e9)){
                notBefore.put("told wish", state.tick + 60 * 120);
                Auto.log(name, "saving for " + wish.name, "it is worth " + Math.round(hope) + " against " + Math.round(score) + (pick == null ? "" : " of " + pick.name));
            }
            if(strength(true) >= 1f && strength(false) >= 1f) return false;
        }
        liked = pick != null ? pick : wish;
        if(pick == null){
            if(established) supplyNote(core.tile,"hold starter purchases, no affordable upgrade with ammunition");
            return quiet("no gun" + air, "nothing that the core can pay" + (air ? " against what flies" : ""));
        }
        if(!air){
            int walls = wallsDue(core);
            if(walls < 0) quiet("no gun" + air, "the walls come first");
            if(walls != 0) return walls > 0;
        }
        //one by one as long as it is tight, several at once from a full core
        int many = 5;
        for(ItemStack i : pick.requirements) many = Math.min(many, (int)(core.items.get(i.item) / 3 / Math.max(1f, i.amount * state.rules.buildCostMultiplier)));
        many = Math.max(1, many);
        GunRow row = GunRow.room(pick, core, air);
        if(row != null && misses.get("turret " + pick.name, 0) < 3) return order("turret " + pick.name, "battery " + pick.name + " " + many + (air ? " air" : ""));
        if(!air && GunRow.unfed(GunRow.aim,null) && state.enemies==0)
            return GunRow.hungry()!=null && may("feed") && order("feed","battery feed");
        //one that stands by itself hangs on two hands, and they have enough to do already
        if(wallsFirst && GunRow.fed && !air && byHand() >= (GunRow.plenty && core.items.get(Items.copper) > Math.min(5000, core.storageCapacity * 0.6f) ? 36 : 16)) return quiet("no gun" + air, "no row has room for a " + pick.name + ", " + byHand() + " are fed by hand already");
        Seq<Tile> at = new Seq<>();
        Tile naval = air ? null : FrontSupport.intercept(core);
        for(int k = 0; k < many; k++){
            Tile t = naval == null ? null : bankSpot(pick,core,at,naval);
            if(t == null) t = spot(pick, core, at);
            if(t != null) at.add(t);
        }
        ItemTurret what = pick;
        if(at.any() && Neck.found().contains(q -> (q.kinds & 4) != 0)){
            if(!may("turret " + pick.name)) return false;
            if(!air && support.pair(pick,at.first(),core,naval)) return true;
            if(established){
                supplyNote(at.first(),"skip hand-fed "+pick.name+", no supplied position");
                return false;
            }
            Seq<BuildPlan> plans = FrontSupport.singles(pick,at,core,naval);
            if(plans.size > at.size){
                Cmd.handed = plans;
                return order("turret " + pick.name, "handed shore guns with cover");
            }
            for(int i = 0; i < at.size; i++) at.set(i,world.tile(plans.get(i).x,plans.get(i).y));
        }
        return !established && at.any() && order("turret " + pick.name, at.toString("\n", t -> "build " + what.name + " " + t.x + "," + t.y));
    }

    /** The gun that does most against what is coming, whatever it costs, of those this map has the material for: that material is worth digging. */
    @Nullable ItemTurret dream(){
        ObjectIntMap<UnitType> foes = AmmoWorth.foes(player.team(), ahead * 3);
        ItemTurret best = null;
        float top = 0;
        for(Block b : content.blocks()){
            if(!(b instanceof ItemTurret t) || t.size > 3 || Plan.available(t) != null) continue;
            boolean can = true;
            for(ItemStack i : t.requirements) can &= had(i.item);
            if(!can) continue;
            float most = 0;
            for(Item i : t.ammoTypes.keys()) if(had(i)){
                float v = 0;
                for(var e : foes) v += bite(t, t.ammoTypes.get(i), e.key) * e.value;
                most = Math.max(most, v);
            }
            if(most > top){
                top = most;
                best = t;
            }
        }
        return best;
    }

    /** the gun that did most for its price when one was looked for last */
    @Nullable Block liked;

    /** Whether there is so much in the core that nothing else could be bought from it. */
    boolean surplus(CoreBuild core){
        return core.items.get(Items.copper) > core.storageCapacity * 0.85f;
    }

    /** What to make of a full store while the best gun waits for the one thing that is short: the strongest that costs nothing we lack. */
    @Nullable ItemTurret plenty(CoreBuild core){
        boolean air = strength(true) < strength(false);
        ItemTurret best = null;
        float top = 0;
        for(Block b : content.blocks()){
            if(!(b instanceof ItemTurret t) || t.size > 3 || (air ? !t.targetAir : !t.targetGround) || Plan.available(t) != null) continue;
            Item a = ammo(t, core);
            if(a == null) continue;
            boolean lies = true;
            for(ItemStack i : t.requirements) lies &= core.items.get(i.item) > Math.max(core.storageCapacity * 0.5f, i.amount * 5f);
            if(!lies) continue;
            float v = 0;
            for(var e : coming()) if(e.key.flying == air) v += bite(t, t.ammoTypes.get(a), e.key) * e.value;
            if(v > top){
                top = v;
                best = t;
            }
        }
        return best;
    }

    /** what is being saved for a better gun */
    final ObjectIntMap<Item> keep = new ObjectIntMap<>();
    private final ObjectFloatMap<Item> incomes = new ObjectFloatMap<>();
    private double counted = -1e9;

    /** What nobody but the one it is saved for may touch: the better gun, and before that the first silicon. */
    private int kept(Item i, CoreBuild core){
        return keep.get(i, 0) + (i.name.equals("graphite") && siliconNext(core) && misses.get("smelter", 0) >= 4 ? 130 : 0);
    }

    /** How much of it is dug or made every minute, about. */
    float income(Item i){
        if(state.tick - counted > 600 || state.tick < counted){
            counted = state.tick;
            incomes.clear();
            for(Building b : player.team().data().buildings){
                if(b instanceof Drill.DrillBuild d && d.dominantItem != null) incomes.increment(d.dominantItem, 0, DrillFlow.capacity(d));
                else if(b.block instanceof GenericCrafter g && g.outputItem != null) incomes.increment(g.outputItem.item, 0, 3600f / g.craftTime * g.outputItem.amount * Math.max(0.2f, b.efficiency > 0 ? 0.8f : 0.2f));
            }
        }
        return incomes.get(i, 0);
    }

    /** Where the way of the enemy comes close to the core. */
    private static Tile gate(CoreBuild core){
        Tile from = null;
        for(Tile t : spawner.getSpawns()) if(from == null || t.dst2(core) < from.dst2(core)) from = t;
        CoreBuild foe = state.teams.closestEnemyCore(core.x, core.y, core.team);
        if(from == null && foe != null) from = foe.tile;
        if(from == null) return core.tile;
        float near = (core.block.size / 2f + 9) * tilesize;
        try{
            var field = pathfinder.getField(from.build == null ? state.rules.waveTeam : from.build.team, Pathfinder.costGround, Pathfinder.fieldCore);
            Tile t = from;
            for(int i = 0; i < 3000 && !t.within(core, near); i++){
                Tile n = pathfinder.getTargetTile(t, field);
                if(n == null || n == t) break;
                t = n;
            }
            if(t.within(core, near + 8)) return t;
        }catch(Throwable ignored){
        }
        float a = core.angleTo(from.worldx(), from.worldy());
        return world.tileWorld(core.x + Angles.trnsx(a, near), core.y + Angles.trnsy(a, near));
    }

    /**
     * Somebody got past the guns, or came another way than was reckoned: with none of them in reach of the core even a single
     * dagger brings it down. Two guns on his way, close to the core so that they can be loaded at once, before anything else.
     */
    private boolean rescue(CoreBuild core){
        if(state.enemies == 0 || state.tick < notBefore.get("rescue", -1e9)) return false;
        Unit foe = null;
        for(Unit u : Groups.unit) if(u.team != player.team() && u.type.weapons.any() && u.within(core, 55 * tilesize) && (foe == null || u.dst2(core) < foe.dst2(core))) foe = u;
        if(foe == null) return false;
        Unit f = foe;
        int cover = turrets().count(t -> t.hasAmmo() && (f.isFlying() ? ((ItemTurret)t.block).targetAir : ((ItemTurret)t.block).targetGround) && (t.within(core, ((ItemTurret)t.block).range + core.hitSize() / 2f) || t.within(f, ((ItemTurret)t.block).range)));
        if(cover >= 2) return false;
        //out of the way of what stands there, as far towards him as the guns still cover the core
        float a = core.angleTo(f), out = core.block.size / 2f + 4f;
        int gx = Math.round(core.tile.x + Angles.trnsx(a, out)), gy = Math.round(core.tile.y + Angles.trnsy(a, out));
        if(GunRow.established(core)){
            // This path is used only with the normal guard disabled. Rescue
            // is a live breach, so the first rounds may still arrive by hand.
            var choice=Guard.battery(core,f.type,core.tile,gx,gy,Math.max(1f,f.health/6f));
            if(choice==null) return false;
            var spots=choice.at();
            spots.truncate(2-cover);
            return order("rescue",spots.toString("\n",t->"build "+choice.gun().name+" "+t.x+","+t.y+" first"));
        }
        ItemTurret gun = (ItemTurret)Blocks.duo;
        if(Plan.available(gun) != null || ammo(gun, core) == null) return false;
        Seq<Tile> at = new Seq<>();
        for(int r = 0; r < 8 && at.size < 2 - cover; r++) for(int x = gx - r; x <= gx + r; x++) for(int y = gy - r; y <= gy + r; y++){
            if(Math.max(Math.abs(x - gx), Math.abs(y - gy)) != r || at.size >= 2 - cover) continue;
            Tile t = world.tile(x, y);
            if(t != null && t.build == null && !at.contains(o -> Math.abs(o.x - t.x) + Math.abs(o.y - t.y) < 2) && Plan.whyNot(gun, x, y, 0, null) == null) at.add(t);
        }
        if(at.isEmpty() || !core.items.has(gun.requirements, 1)) return false;
        Auto.log(name, "rescue", f.type.name + " at " + f.tileX() + "," + f.tileY() + " and " + cover + " guns that reach");
        return order("rescue", at.toString("\n", t -> "build " + gun.name + " " + t.x + "," + t.y + " first"));
    }

    static @Nullable Tile bankSpot(ItemTurret gun, CoreBuild core, Seq<Tile> taken, Tile target){
        return bankSpot(gun,core,taken,target,false,0);
    }

    static @Nullable Tile bankSpot(ItemTurret gun, CoreBuild core, Seq<Tile> taken, Tile target,boolean reinforce,int flank){
        int limit=reinforce?30:22;
        float reach = gun.range/tilesize - 1;
        float distance = core.dst(target.worldx(),target.worldy())/tilesize;
        if(distance > reach + limit || distance < 1) return null;
        float forward = Mathf.clamp(distance - reach*(reinforce?0.38f:0.7f),9,limit-3);
        float dx=target.x-core.tile.x,dy=target.y-core.tile.y;
        int gx = Math.round(core.tile.x + (dx*forward-dy*flank)/distance);
        int gy = Math.round(core.tile.y + (dy*forward+dx*flank)/distance);
        for(int r = 0; r <= 7; r++) for(int x = gx-r; x <= gx+r; x++) for(int y = gy-r; y <= gy+r; y++){
            if(Math.max(Math.abs(x-gx),Math.abs(y-gy)) != r || Mathf.dst(x,y,target.x,target.y) > reach) continue;
            Tile t = world.tile(x,y);
            if(t == null || t.build != null || t.within(core,(core.block.size/2f+2.5f+gun.size/2f)*tilesize)
                || !t.within(core,limit*tilesize) || taken.contains(o -> Math.max(Math.abs(o.x-t.x),Math.abs(o.y-t.y)) < gun.size)) continue;
            if(Plan.whyNot(gun,x,y,0,null) == null) return t;
        }
        return null;
    }

    private static @Nullable Tile spot(Block b, CoreBuild core, Seq<Tile> taken){
        Tile g = gate(core);
        if(g == null) g = core.tile;
        for(int r = 1; r < 14; r++){
            int start = Mathf.random(7);
            for(int k = 0; k < 8 * r; k++){
                float a = (k + start) * 360f / (8 * r);
                int x = Math.round(g.x + Angles.trnsx(a, r)), y = Math.round(g.y + Angles.trnsy(a, r));
                Tile t = world.tile(x, y);
                if(t == null || taken.contains(o -> Math.max(Math.abs(o.x - x), Math.abs(o.y - y)) < b.size) || t.within(core, (core.block.size / 2f + 2.5f + b.size / 2f) * tilesize)) continue;
                if(Plan.whyNot(b, x, y, 0, null) == null) return t;
            }
        }
        return null;
    }
}
