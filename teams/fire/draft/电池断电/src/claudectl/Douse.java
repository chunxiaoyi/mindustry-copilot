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

    /** One fire, from the first burning tile until everything stands again. */
    static class Site{
        IntSeq tiles = new IntSeq();
        int x, y, x0, y0, x1, y1, peak, round, lost;
        double first, last;
        boolean out, core, cutTried;
        final String key;
        final Seq<Hose.Spot> asked = new Seq<>();
        /** belts taken away, to be put back */
        final Seq<BuildPlan> cut = new Seq<>();
        Seq<Building> near = new Seq<>();
        String fuel = "";
        int fruitless;

        Site(String key){
            this.key = key;
        }
    }

    final Seq<Site> sites = new Seq<>();
    private int round, dry;

    public Douse(){
        super("fire", 20, "puts out fires: turrets with water where none reaches, nobody rebuilds into the flames, everything back afterwards");
    }

    @Override
    public void reset(){
        sites.clear();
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
        for(Site s : sites){
            if(s.round != round){
                s.tiles.clear();
                if(!s.out && state.tick - s.last >= QUIET) over(board, s);
            }else if(s.out){
                //it came back
                s.out = false;
                s.first = state.tick;
            }
            if(!s.out) fight(board, s);
            else putBack(board, s);
        }
        sites.removeAll(s -> s.out && state.tick - s.last > 60 * 90 || s.out && s.cut.isEmpty() && ghosts(s).isEmpty());
    }

    /** Files a group of burning tiles under the fire it belongs to. */
    private void note(IntSeq g){
        int w = world.width(), x0 = w, y0 = world.height(), x1 = 0, y1 = 0;
        long sx = 0, sy = 0;
        for(int i = 0; i < g.size; i++){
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
        return t.tile.build != world.build(x, y) && t.within(x * tilesize, y * tilesize, t.range() - 2f);
    }

    /** Buildings that the fire can still get to: over everything hot that is closer together than fire can jump. */
    private static Seq<Building> threatened(Site s){
        Seq<Building> hot = new Seq<>(), l = new Seq<>();
        for(Building b : player.team().data().buildings) if(Blaze.heat(b) >= Blaze.HOT && b.tile.x > s.x0 - 45 && b.tile.x < s.x1 + 45 && b.tile.y > s.y0 - 45 && b.tile.y < s.y1 + 45) hot.add(b);
        int w = world.width();
        for(int i = 0; i < s.tiles.size; i++){
            Building b = world.build(s.tiles.get(i) % w, s.tiles.get(i) / w);
            if(b != null && b.team == player.team()) l.addUnique(b);
        }
        for(Building b : hot) if(!l.contains(b, true)) for(int i = 0; i < s.tiles.size; i++) if(Blaze.gap(b, s.tiles.get(i) % w, s.tiles.get(i) / w) < Blaze.JUMP){
            l.add(b);
            break;
        }
        hot.removeAll(l);
        for(int i = 0; i < l.size && l.size < 400; i++){
            Building a = l.get(i);
            if(Blaze.heat(a) < Blaze.HOT) continue;
            for(int k = hot.size - 1; k >= 0; k--) if(Blaze.gap(a, hot.get(k)) < Blaze.JUMP) l.add(hot.remove(k));
        }
        return l;
    }

    private void fight(Board board, Site s){
        if(round % 3 == 0 || s.near.isEmpty()){
            s.near = threatened(s);
            s.fuel = Blaze.fuel(s.near);
            s.core = s.near.contains(Blaze::core);
        }
        Board.Need fire = board.post(name, s.key, Board.Kind.TELL, s.x, s.y, s.core ? 100 : 85, QUIET, "fire on " + s.tiles.size + " tiles, fed by " + s.fuel);
        Board.Need hold = board.post(name, s.key + ":hold", Board.Kind.HOLD, s.x, s.y, 80, QUIET, "nobody rebuilds here until the fire is out");
        hold.amount = Math.max(s.x1 - s.x0, s.y1 - s.y0) / 2 + 10;

        //what has to be in reach, and how much it counts
        int w = world.width();
        IntFloatMap weight = new IntFloatMap();
        for(Building b : s.near) if(b.isValid()){
            float v = Blaze.core(b) ? 3f : Blaze.carrier(b.block) ? 0.3f : 1f;
            for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x); x++) for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y); y++) weight.put(x + y * w, v);
        }
        for(int i = 0; i < s.tiles.size; i++) weight.increment(s.tiles.get(i), 0, 1f);

        Seq<LiquidTurretBuild> all = turrets().select(t -> fights(t));
        int least = s.tiles.size >= BIG || s.core ? 2 : 1;
        for(LiquidTurretBuild t : all){
            boolean near = false;
            for(int i = 0; i < s.tiles.size && !near; i++) near = reaches(t, s.tiles.get(i) % w, s.tiles.get(i) / w);
            if(!near) continue;
            if(!t.hasAmmo()) dry++;
            Lifeline.waiting.put(t.pos(), s.key);
        }
        standing(board, s);
        IntSeq open = new IntSeq();
        FloatSeq much = new FloatSeq();
        float sum = 0, left = 0;
        for(var e : weight.entries()){
            int x = e.key % w, y = e.key / w, n = 0;
            for(LiquidTurretBuild t : all) if((t.hasAmmo() || Lifeline.coming.contains(t.pos())) && reaches(t, x, y)) n++;
            for(Hose.Spot p : s.asked) if(Mathf.within(x * tilesize, y * tilesize, p.x * tilesize + p.block.offset, p.y * tilesize + p.block.offset, p.block.range - 2f)) n++;
            sum += e.value;
            if(n >= least) continue;
            float v = n == 0 ? e.value : e.value * 0.3f;
            left += v;
            open.add(e.key);
            much.add(v);
        }
        //one more turret as long as a part worth it is out of reach; where nothing can stand, look again only now and then
        if(left > sum * 0.04f && s.asked.size < 6 && (s.fruitless == 0 || round % 15 == 0)){
            Unit u = player.dead() ? null : player.unit();
            Seq<BuildPlan> planned = new Seq<>();
            for(Hose.Spot p : s.asked) planned.addAll(p.plans);
            Hose.Spot p = u == null || !u.canBuild() ? null : Hose.best(open, much, u, planned, 1f);
            if(p == null || p.covers * left < sum * 0.03f) s.fruitless++;
            else{
                s.fruitless = 0;
                s.asked.add(p);
                Auto.log(name, s.x + "," + s.y + " burns on " + s.tiles.size + " tiles, " + s.fuel + ", " + (int)(100 * left / sum) + "% out of reach", "asked for a " + p.block.name + " at " + p.x + "," + p.y + ", " + Strings.autoFixed(p.secs, 1) + " s");
            }
        }
        for(int i = 0; i < s.asked.size; i++){
            Hose.Spot p = s.asked.get(i);
            Board.Need n = board.post(name, s.key + ":" + p.x + "," + p.y, Board.Kind.BUILD, p.x, p.y, (s.core ? 99 : 84) - i, QUIET, p.block.name + " against the fire");
            if(n.plans.isEmpty()) n.plans.addAll(p.plans);
        }
        //without water in time the only thing left is to starve it
        if(!s.cutTried && (s.fruitless > 0 && s.asked.isEmpty() && !all.contains(t -> t.hasAmmo() && Lifeline.waiting.containsKey(t.pos())) || s.asked.any() && s.asked.first().secs > 10f)) starve(board, s);
        if(s.cut.any()){
            Board.Need n = board.post(name, s.key + ":cut", Board.Kind.REMOVE, s.cut.first().x, s.cut.first().y, 83, QUIET, "belt that feeds the fire");
            if(n.plans.isEmpty()) for(BuildPlan c : s.cut) n.plans.add(new BuildPlan(c.x, c.y));
        }
    }

    /** Strikes off what stands and what can't be built any more. */
    private void standing(Board board, Site s){
        s.asked.removeAll(p -> {
            Building b = world.build(p.x, p.y);
            boolean up = b instanceof LiquidTurretBuild t && t.block == p.block;
            boolean done = up && !p.plans.contains(q -> missing(q)), lost = !up && !(b instanceof ConstructBlock.ConstructBuild) && Plan.whyNot(p.block, p.x, p.y, 0, null) != null && !queued(p);
            if(done || lost) board.drop(s.key + ":" + p.x + "," + p.y);
            return done || lost;
        });
    }

    private static boolean queued(Hose.Spot p){
        return !player.dead() && player.unit().plans.indexOf(q -> q.x == p.x && q.y == p.y && q.block == p.block) >= 0;
    }

    private static boolean missing(BuildPlan q){
        Building b = world.build(q.x, q.y);
        return b == null || b.block != q.block;
    }

    // ---- fuel ----

    /** Belts that carry fuel into the fire: three tiles of them away, outside the flames. Only our own; others are told. */
    private void starve(Board board, Site s){
        s.cutTried = true;
        Seq<BuildPlan> mine = new Seq<>();
        int theirs = 0;
        ObjectSet<Building> seen = new ObjectSet<>();
        for(Building b : s.near){
            if(Blaze.carrier(b.block)) continue;
            for(Building p : b.proximity){
                Building c = p;
                Seq<Building> row = new Seq<>();
                for(int i = 0; i < 60 && c != null && seen.add(c) && feeds(c); i++){
                    if(gap(s, c) >= 3) row.add(c);
                    if(row.size == 3) break;
                    Building at = c;
                    c = c.proximity.find(o -> o.front() == at && feeds(o));
                }
                if(row.isEmpty()) continue;
                if(row.contains(o -> !player.coloredName().equals(o.lastAccessed))) theirs++;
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
        s.cut.removeAll(c -> world.build(c.x, c.y) != null && world.build(c.x, c.y).block == c.block);
        Seq<BuildPlan> l = s.cut.copy();
        for(BlockPlan p : ghosts(s)) if(l.size < 40 && Plan.available(p.block) == null && Build.validPlaceIgnoreUnits(p.block, player.team(), p.x, p.y, p.rotation, true, true)) l.add(new BuildPlan(p.x, p.y, p.rotation, p.block, p.config));
        String key = s.key + ":back";
        if(l.isEmpty()){
            board.drop(key);
            return;
        }
        //first what gives power and water to the rest
        l.sort(p -> (p.block.outputsPower || p.block.consumesPower && p.block.outputsPower ? 0 : p.block.outputsLiquid ? 1 : 2));
        Board.Need old = board.get(key);
        if(old == null || !old.plans.contains(p -> missing(p))){
            board.drop(key);
            old = board.post(name, key, Board.Kind.BUILD, s.x, s.y, 55, 180, "put back what the fire took");
            old.plans.addAll(l);
        }else board.post(name, key, Board.Kind.BUILD, s.x, s.y, 55, 180, "put back what the fire took");
    }
}
