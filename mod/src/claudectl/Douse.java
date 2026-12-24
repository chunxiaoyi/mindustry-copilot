package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.Teams.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.LiquidTurret.*;
import mindustry.world.blocks.distribution.*;

import static mindustry.Vars.*;

/**
 * Fights fires. Sees what burns and what would burn next, asks for a turret with water where none reaches, keeps the
 * rebuilding units away until it is out, passes the hurry on to a cut water line, and has the place put back afterwards.
 */
public class Douse extends Algo{
    /** ticks without any fire before a place counts as out; longer only delays the rebuilding */
    static final int QUIET = 120;
    /** burning tiles from which one jet is too little */
    static final int BIG = 25;
    /** nanoseconds a round may take before the rest waits for the next one */
    static final long BUDGET = 2_000_000L;

    /** One fire, from the first burning tile until everything stands again. */
    static class Site{
        IntSeq tiles = new IntSeq();
        int x, y, x0, y0, x1, y1, peak, round, lost, fought, seen, failed;
        double first, last;
        boolean out, core, cutTried;
        final String key;
        final Seq<Hose.Spot> asked = new Seq<>();
        /** where a turret burnt down while it was being built */
        final Seq<BuildPlan> bad = new Seq<>();
        /** belts taken away, to be put back */
        final Seq<BuildPlan> cut = new Seq<>();
        Seq<Building> near = new Seq<>();
        /** turrets that reach it */
        final IntSeq shooting = new IntSeq();
        String fuel = "", why;
        int fruitless;

        Site(String key){
            this.key = key;
        }
    }

    final Seq<Site> sites = new Seq<>();
    /** this round's turrets that could shoot at a fire */
    private Seq<LiquidTurretBuild> able = new Seq<>();
    /** the job that the builder waits for in vain, for how many rounds, the one just taken off, and the last one before it */
    private String waited, given, again;
    private int idle;
    /** until when broken water lines are not as pressing as the fire itself */
    private double patience = -1;
    private int round, dry;

    public Douse(){
        super("fire", 20, "puts out fires: turrets with water where none reaches, nobody rebuilds into the flames, everything back afterwards");
    }

    @Override
    public void reset(){
        sites.clear();
        patience = -1;
        Lifeline.waiting.clear();
    }

    @Override
    public void stop(){
        reset();
    }

    @Override
    public String line(){
        int n = sites.count(s -> !s.out);
        if(n == 0) return sites.isEmpty() ? null : "fire is out, " + sites.size + " places are being put back";
        Site s = sites.find(o -> !o.out);
        return n + (n == 1 ? " fire, " : " fires, ") + s.tiles.size + " tiles at " + s.x + "," + s.y + ", fed by " + s.fuel + (dry > 0 ? ", " + dry + " turrets without water" : "") + (s.asked.isEmpty() ? "" : ", " + s.asked.size + " more turrets asked for");
    }

    @Override
    public void run(Board board){
        if(!Blaze.possible() || player.team().core() == null) return;
        round++;
        IntSeq burning = Blaze.tiles();
        if(burning.isEmpty() && sites.isEmpty()) return;
        if(!burning.isEmpty()) for(IntSeq g : Blaze.groups(burning, Blaze.JUMP + 1)) note(g);

        Lifeline.waiting.clear();
        dry = 0;
        able = turrets().select(t -> fights(t));
        if(!burning.isEmpty()) unstick(board);
        for(Site s : sites){
            if(s.round != round){
                s.tiles.clear();
                if(!s.out && state.tick - s.last >= QUIET) over(board, s);
            }else if(s.out){
                //it came back
                s.out = false;
                s.seen = 0;
                s.why = null;
                s.first = state.tick;
            }
            if(s.out) putBack(board, s);
        }
        //many fires at once: whichever waits longest first, the others keep what they have asked for until the next round
        Seq<Site> burnt = sites.select(s -> !s.out).sort(s -> s.fought);
        long t = System.nanoTime();
        for(Site s : burnt){
            if(s == burnt.first() || System.nanoTime() - t < BUDGET) fight(board, s);
            else{
                for(Board.Need n : board.needs.values()) if(n.key.equals(s.key) || n.key.startsWith(s.key + ":")) n.until = state.tick + QUIET;
                if(state.tick >= patience) for(int i = 0; i < s.shooting.size; i++) Lifeline.waiting.put(s.shooting.get(i), s.key);
            }
        }
        sites.removeAll(s -> s.out && state.tick - s.last > 60 * 90 || s.out && s.cut.isEmpty() && ghosts(s).isEmpty());
    }

    /** Files a group of burning tiles under the fire it belongs to. */
    private void note(IntSeq g){
        int w = world.width(), x0 = w, y0 = world.height(), x1 = 0, y1 = 0;
        long sx = 0, sy = 0;
        for(int i = 0; i < g.size; i++){
            Slice.breathe();
            int x = g.get(i) % w, y = g.get(i) / w;
            sx += x;
            sy += y;
            x0 = Math.min(x0, x);
            y0 = Math.min(y0, y);
            x1 = Math.max(x1, x);
            y1 = Math.max(y1, y);
        }
        final int fx0 = x0, fy0 = y0, fx1 = x1, fy1 = y1;
        Site s = sites.find(o -> o.x0 - Blaze.JUMP <= fx1 && fx0 <= o.x1 + Blaze.JUMP && o.y0 - Blaze.JUMP <= fy1 && fy0 <= o.y1 + Blaze.JUMP);
        if(s == null){
            //out in the wild or among the enemy it is none of our business
            if(!ours(g)) return;
            s = new Site(name + ":" + g.first() % w + "," + g.first() / w);
            s.first = state.tick;
            s.x0 = x0; s.y0 = y0; s.x1 = x1; s.y1 = y1;
            sites.add(s);
        }
        if(s.round == round) s.tiles.addAll(g);
        else s.tiles = g;
        s.round = round;
        s.last = state.tick;
        s.x = (int)(sx / g.size);
        s.y = (int)(sy / g.size);
        s.x0 = Math.min(s.x0, x0); s.y0 = Math.min(s.y0, y0); s.x1 = Math.max(s.x1, x1); s.y1 = Math.max(s.y1, y1);
        s.peak = Math.max(s.peak, s.tiles.size);
    }

    private static boolean ours(IntSeq g){
        int w = world.width();
        for(int i = 0; i < g.size; i++) for(int dx = -1; dx <= 1; dx++) for(int dy = -1; dy <= 1; dy++){
            Slice.breathe();
            Building b = world.build(g.get(i) % w + dx, g.get(i) / w + dy);
            if(b != null && b.team == player.team()) return true;
        }
        return false;
    }

    static Seq<LiquidTurretBuild> turrets(){
        Seq<LiquidTurretBuild> l = new Seq<>();
        for(Block k : content.blocks()) if(k instanceof LiquidTurret t && t.extinguish) for(Building b : player.team().data().getBuildings(k)) l.add((LiquidTurretBuild)b);
        return l;
    }

    /** Nobody loads it with something else, and no person or processor aims it. */
    static boolean fights(LiquidTurretBuild t){
        return t.enabled && !t.isControlled() && !t.logicControlled() && (t.liquids.currentAmount() < 0.5f || Hose.good(t.liquids.current()));
    }

    static boolean reaches(LiquidTurretBuild t, int x, int y){
        return t.within(x * tilesize, y * tilesize, t.range() - 2f) && t.tile.build != world.build(x, y);
    }

    /** Those that reach into a rectangle of tiles, or nearly. */
    static Seq<LiquidTurretBuild> near(Seq<LiquidTurretBuild> l, int x0, int y0, int x1, int y1){
        return l.select(t -> Mathf.within(t.x, t.y, Mathf.clamp(t.x, (x0 - 3) * tilesize, (x1 + 3) * tilesize), Mathf.clamp(t.y, (y0 - 3) * tilesize, (y1 + 3) * tilesize), t.range()));
    }

    /** Buildings that the fire can still get to: over everything hot that is closer together than fire can jump. */
    private static Seq<Building> threatened(Site s){
        Seq<Building> l = new Seq<>();
        IntSet seen = new IntSet(), cells = new IntSet();
        int w = world.width();
        for(int i = 0; i < s.tiles.size; i++){
            Slice.breathe();
            Building b = world.build(s.tiles.get(i) % w, s.tiles.get(i) / w);
            if(b != null && b.team == player.team() && seen.add(b.pos())) l.add(b);
        }
        //burning tiles in squares of four, that is exact enough
        for(int i = 0; i < s.tiles.size; i++){
            Slice.breathe();
            int x = s.tiles.get(i) % w / 4 * 4, y = s.tiles.get(i) / w / 4 * 4;
            if(cells.add(x + y * w)) spread(x, y, x + 3, y + 3, seen, l);
        }
        for(int i = 0; i < l.size && l.size < 300; i++){
            Slice.breathe();
            Building a = l.get(i);
            if(Blaze.heat(a) >= Blaze.HOT) spread(Plan.lo(a.block, a.tile.x), Plan.lo(a.block, a.tile.y), Plan.hi(a.block, a.tile.x), Plan.hi(a.block, a.tile.y), seen, l);
        }
        return l;
    }

    private static final Seq<Building> found = new Seq<>();

    /** Adds everything hot that fire on these tiles can jump to. */
    private static void spread(int x0, int y0, int x1, int y1, IntSet seen, Seq<Building> l){
        QuadTree<Building> all = player.team().data().buildingTree;
        if(all == null) return;
        found.clear();
        float far = Blaze.JUMP - 1.4f;
        all.intersect((x0 - far) * tilesize, (y0 - far) * tilesize, (x1 - x0 + far * 2) * tilesize, (y1 - y0 + far * 2) * tilesize, found);
        for(Building b : found) if(seen.add(b.pos()) && Blaze.heat(b) >= Blaze.HOT) l.add(b);
    }

    private void fight(Board board, Site s){
        s.fought = round;
        if(s.seen == 0 || round - s.seen >= 3){
            s.seen = round;
            s.near = threatened(s);
            s.fuel = Blaze.fuel(s.near);
            s.core = s.near.contains(Blaze::core);
        }
        Board.Need fire = board.post(name, s.key, Board.Kind.TELL, s.x, s.y, s.core ? 100 : 85, QUIET, "fire on " + s.tiles.size + " tiles, fed by " + s.fuel + (s.why == null || s.asked.any() ? "" : "; no turret can be put up: " + s.why));
        Board.Need hold = board.post(name, s.key + ":hold", Board.Kind.HOLD, s.x, s.y, 80, QUIET, "nobody rebuilds here until the fire is out");
        hold.amount = Math.max(s.x1 - s.x0, s.y1 - s.y0) / 2 + 10;

        //what has to be in reach, and how much it counts
        int w = world.width();
        IntFloatMap weight = new IntFloatMap();
        for(Building b : s.near) if(b.isValid()){
            Slice.breathe();
            float v = Blaze.core(b) ? 3f : Blaze.carrier(b.block) ? 0.3f : 1f;
            for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x); x++) for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y); y++) weight.put(x + y * w, v);
        }
        //what burns counts at least as much as everything it could still get to, or the first turret may stand out of reach of a small fire
        float rest = 0;
        for(var e : weight.entries()) rest += e.value;
        for(int i = 0; i < s.tiles.size; i++) weight.increment(s.tiles.get(i), 0, Math.max(1f, rest / s.tiles.size));

        int x0 = s.x0, y0 = s.y0, x1 = s.x1, y1 = s.y1;
        for(Building b : s.near){
            Slice.breathe();
            x0 = Math.min(x0, b.tile.x);
            y0 = Math.min(y0, b.tile.y);
            x1 = Math.max(x1, b.tile.x);
            y1 = Math.max(y1, b.tile.y);
        }
        Seq<LiquidTurretBuild> all = near(able, x0, y0, x1, y1);
        int least = s.tiles.size >= BIG || s.core ? 2 : 1;
        s.shooting.clear();
        for(LiquidTurretBuild t : all){
            boolean near = false;
            for(int i = 0; i < s.tiles.size && !near; i++) near = reaches(t, s.tiles.get(i) % w, s.tiles.get(i) / w);
            if(!near) continue;
            if(!t.hasAmmo()) dry++;
            if(state.tick >= patience) Lifeline.waiting.put(t.pos(), s.key);
            s.shooting.add(t.pos());
        }
        standing(board, s);
        Seq<LiquidTurretBuild> wet = all.select(t -> t.hasAmmo() || Lifeline.coming.contains(t.pos()));
        IntSeq open = new IntSeq();
        FloatSeq much = new FloatSeq();
        float sum = 0, left = 0;
        for(var e : weight.entries()){
            int x = e.key % w, y = e.key / w, n = 0;
            for(int i = 0; i < wet.size && n < least; i++) if(reaches(wet.get(i), x, y)) n++;
            for(Hose.Spot p : s.asked) if(Mathf.within(x * tilesize, y * tilesize, p.x * tilesize + p.block.offset, p.y * tilesize + p.block.offset, p.block.range - 2f)) n++;
            sum += e.value;
            if(n >= least) continue;
            float v = n == 0 ? e.value : e.value * 0.3f;
            left += v;
            open.add(e.key);
            much.add(v);
        }
        //one more turret as long as a part worth it is out of reach; where nothing can stand, look again only now and then
        if(left > sum * 0.04f && s.asked.size < 6 && (s.fruitless == 0 || round - s.failed >= 8)){
            Unit u = player.dead() ? null : player.unit();
            Seq<BuildPlan> planned = s.bad.copy();
            for(Hose.Spot p : s.asked) planned.addAll(p.plans);
            Hose.Spot p = u == null || !u.canBuild() ? null : Hose.best(open, much, u, planned, 1f, 0f, 1f);
            if(p == null || p.covers * left < sum * 0.03f){
                if(p == null && u != null && s.why == null) Auto.log(name, s.x + "," + s.y + " burns on " + s.tiles.size + " tiles, " + s.fuel, "no turret: " + Hose.why);
                if(p == null) s.why = Hose.why;
                s.fruitless++;
                s.failed = round;
            }
            else{
                s.fruitless = 0;
                s.asked.add(p);
                s.why = null;
                Auto.log(name, s.x + "," + s.y + " burns on " + s.tiles.size + " tiles, " + s.fuel + ", " + (int)(100 * left / sum) + "% out of reach", "asked for a " + p.block.name + " at " + p.x + "," + p.y + ", " + Strings.autoFixed(p.secs, 1) + " s");
            }
        }
        rank(board, s, weight);
        for(int i = 0; i < s.asked.size; i++){
            Slice.breathe();
            Hose.Spot p = s.asked.get(i);
            //so far behind the first one that the builder turns to that one at once
            Board.Need n = board.post(name, key(s, p), Board.Kind.BUILD, p.x, p.y, (s.core ? 99 : 84) - (i == 0 ? 0 : 16 + i), QUIET, p.block.name + " against the fire");
            Seq<BuildPlan> todo = p.open();
            if(n.plans.size != todo.size) n.plans = todo;
        }
        //without water in time the only thing left is to starve it
        if(!s.cutTried && (s.fruitless > 0 && s.asked.isEmpty() && !all.contains(t -> t.hasAmmo() && Lifeline.waiting.containsKey(t.pos())) || s.asked.any() && s.asked.first().secs > 10f)) starve(board, s);
        if(s.cut.any()){
            Board.Need n = board.post(name, s.key + ":cut", Board.Kind.REMOVE, s.cut.first().x, s.cut.first().y, 83, QUIET, "belt that feeds the fire");
            if(n.plans.isEmpty()) for(BuildPlan c : s.cut) n.plans.add(new BuildPlan(c.x, c.y));
        }
    }

    private static String key(Site s, Hose.Spot p){
        return s.key + ":" + p.x + "," + p.y;
    }

    /**
     * The builder waits up to a minute for pieces that burnt down again and are in nobody's queue any more. While it burns
     * that is too long: such a job is taken off, and whoever still wants it asks anew.
     */
    private void unstick(Board board){
        given = null;
        Board.Need n = player.dead() ? null : board.all(Board.Kind.BUILD).find(o -> "my own unit".equals(o.taken));
        Unit u = n == null ? null : player.unit();
        if(n == null || n.plans.contains(q -> u.plans.indexOf(o -> o.x == q.x && o.y == q.y && o.block == q.block) >= 0)){
            idle = 0;
            return;
        }
        if(!n.key.equals(waited)) idle = 0;
        waited = n.key;
        if(++idle < 4) return;
        idle = 0;
        given = n.key;
        board.drop(n.key);
        //a pipe or a generator right in the flames: turrets first for a while
        if(!n.by.equals(name) && n.key.equals(again)) patience = state.tick + 60 * 15;
        again = n.key;
    }

    /** The fire moves on while the turrets are being built: first what covers most of it soonest, and off with what comes too late. */
    private void rank(Board board, Site s, IntFloatMap weight){
        Unit u = player.dead() ? null : player.unit();
        if(u == null || s.asked.isEmpty()) return;
        int w = world.width();
        for(Hose.Spot p : s.asked){
            float cover = 0, sum = 0, x = p.x * tilesize + p.block.offset, y = p.y * tilesize + p.block.offset;
            for(var e : weight.entries()){
                sum += e.value;
                if(Mathf.within(e.key % w * tilesize, e.key / w * tilesize, x, y, p.block.range - 4f)) cover += e.value;
            }
            p.secs = Hose.left(p, u);
            p.covers = cover / Math.max(sum, 0.01f);
            Board.Need n = board.get(key(s, p));
            boolean taken = n != null && n.taken != null;
            //turning round costs time too
            p.value = p.covers / (1f + p.secs / Hose.haste) * (taken ? 1.5f : 1f);
            if(key(s, p).equals(given)) p.failed++;
        }
        //twice burnt down before it was finished: not there
        s.asked.removeAll(p -> {
            if(p.failed < 2) return false;
            s.bad.add(new BuildPlan(p.x, p.y, 0, p.block));
            return true;
        });
        if(s.asked.isEmpty()) return;
        s.asked.sort(p -> -p.value);
        float best = s.asked.first().value;
        s.asked.removeAll(p -> {
            Board.Need n = board.get(key(s, p));
            boolean late = p.value < best * 0.25f && (n == null || n.taken == null);
            if(late){
                board.drop(key(s, p));
                //and don't ask for the same thing again at once
                s.fruitless++;
                s.failed = round;
            }
            return late;
        });
    }

    /** Strikes off what shoots water by now, what stands without getting any, and what can't be built any more. */
    private void standing(Board board, Site s){
        s.asked.removeAll(p -> {
            Building b = world.build(p.x, p.y);
            boolean up = b instanceof LiquidTurretBuild t && t.block == p.block;
            String fault = p.fault();
            boolean done = p.complete() && p.wet(), lost = !up && !(b instanceof ConstructBlock.ConstructBuild) && Plan.whyNot(p.block, p.x, p.y, 0, null) != null && !queued(p);
            if(!done && fault != null) Auto.log(name, p.block.name + " at " + p.x + "," + p.y + " stands", fault);
            if(done || lost || fault != null) board.drop(key(s, p));
            return done || lost || fault != null;
        });
    }

    private static boolean queued(Hose.Spot p){
        return !player.dead() && player.unit().plans.indexOf(q -> q.x == p.x && q.y == p.y && q.block == p.block) >= 0;
    }

    /** Nothing at all stands where it would be, so it takes nobody's place. */
    private static boolean vacant(Block b, int x, int y){
        for(int i = Plan.lo(b, x); i <= Plan.hi(b, x); i++) for(int j = Plan.lo(b, y); j <= Plan.hi(b, y); j++) if(world.build(i, j) != null) return false;
        return true;
    }

    // ---- fuel ----

    /** Belts that carry fuel into the fire: three tiles of them away, outside the flames. Only our own; others are told. */
    private void starve(Board board, Site s){
        s.cutTried = true;
        Seq<BuildPlan> mine = new Seq<>();
        int theirs = 0;
        ObjectSet<Building> seen = new ObjectSet<>();
        for(Building b : s.near){
            Slice.breathe();
            if(Blaze.carrier(b.block)) continue;
            for(Building p : b.proximity){
                Slice.breathe();
                Building c = p;
                Seq<Building> row = new Seq<>();
                for(int i = 0; i < 60 && c != null && seen.add(c) && feeds(c); i++){
                    if(gap(s, c) >= 3) row.add(c);
                    if(row.size == 3) break;
                    Building at = c;
                    c = c.proximity.find(o -> o.front() == at && feeds(o));
                }
                if(row.isEmpty()) continue;
                if(row.contains(o -> !Deed.holds(o))) theirs++;
                else for(Building o : row) mine.add(new BuildPlan(o.tile.x, o.tile.y, o.rotation, o.block, o.config()));
            }
        }
        if(mine.any()){
            s.cut.addAll(mine);
            Auto.log(name, s.x + "," + s.y + " burns and no water can be there soon", "takes " + mine.size + " belt tiles away until it is out");
        }else if(theirs > 0) board.post(name, s.key + ":feed", Board.Kind.TELL, s.x, s.y, 60, 60 * 30, theirs + " belts still bring " + s.fuel + " into the fire; taking three tiles out of each would slow it down");
    }

    private static boolean feeds(Building b){
        if(!(b.block instanceof Conveyor || b.block instanceof Duct) || b.team != player.team() || b.items == null) return false;
        for(Item i : content.items()) if(i.flammability > 0.2f && b.items.get(i) > 0) return true;
        return false;
    }

    private static int gap(Site s, Building b){
        int g = 99, w = world.width();
        for(int i = 0; i < s.tiles.size; i++) g = Math.min(g, Blaze.gap(b, s.tiles.get(i) % w, s.tiles.get(i) / w));
        return g;
    }

    // ---- afterwards ----

    private void over(Board board, Site s){
        s.out = true;
        s.lost = ghosts(s).size;
        s.cutTried = false;
        for(Hose.Spot p : s.asked) board.drop(s.key + ":" + p.x + "," + p.y);
        s.asked.clear();
        s.near.clear();
        board.drop(s.key);
        board.drop(s.key + ":hold");
        board.drop(s.key + ":feed");
        board.drop(s.key + ":cut");
        Auto.log(name, "fire at " + s.x + "," + s.y + " is out after " + (int)((s.last - s.first) / 60) + " s, at most " + s.peak + " tiles", s.lost + " buildings to put back");
    }

    /** Destroyed buildings around the fire that wait for being rebuilt. */
    private static Seq<BlockPlan> ghosts(Site s){
        Seq<BlockPlan> l = new Seq<>();
        for(BlockPlan p : player.team().data().plans) if(p.x >= s.x0 - 4 && p.x <= s.x1 + 4 && p.y >= s.y0 - 4 && p.y <= s.y1 + 4) l.add(p);
        return l;
    }

    private void putBack(Board board, Site s){
        //whatever stands there now, ours or not, stays
        s.cut.removeAll(c -> !vacant(c.block, c.x, c.y));
        Seq<BuildPlan> l = s.cut.copy();
        for(BlockPlan p : ghosts(s)) if(l.size < 40 && vacant(p.block, p.x, p.y) && Plan.available(p.block) == null && Build.validPlaceIgnoreUnits(p.block, player.team(), p.x, p.y, p.rotation, true, true)) l.add(new BuildPlan(p.x, p.y, p.rotation, p.block, p.config));
        String key = s.key + ":back";
        if(l.isEmpty()){
            board.drop(key);
            return;
        }
        //first what gives power and water to the rest
        l.sort(p -> (p.block.outputsPower || p.block.consumesPower && p.block.outputsPower ? 0 : p.block.outputsLiquid ? 1 : 2));
        Board.Need old = board.get(key);
        if(old == null || !old.plans.contains(p -> Hose.missing(p))){
            board.drop(key);
            old = board.post(name, key, Board.Kind.BUILD, s.x, s.y, 55, 180, "put back what the fire took");
            old.plans.addAll(l);
        }else board.post(name, key, Board.Kind.BUILD, s.x, s.y, 55, 180, "put back what the fire took");
    }
}
