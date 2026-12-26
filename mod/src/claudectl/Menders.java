package claudectl;

import arc.*;
import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.ai.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.game.*;
import mindustry.game.Teams.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.units.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/**
 * Puts lost buildings back and repairs damaged ones, the important ones first and not under fire. The own unit leads
 * (through the board) and the builders copy it, because their own way takes the server's list as it comes and waits up
 * to two seconds between two buildings.
 */
public class Menders extends Algo{
    /** tiles between the first piece of a rebuilding job and the others; the own unit reaches that far without flying about */
    private static final int spread = 18;
    /** seconds that one rebuilding job takes at most, then the order is thought over again */
    private static final float portion = 20f;
    /** side of the squares that damaged buildings are gathered in, world units */
    private static final int cell = 96;

    private static class Ghost{
        BlockPlan plan;
        float worth;
    }

    private static class Wreck{
        final Seq<Building> l = new Seq<>();
        /** missing health in whole buildings */
        float work, worth, rate;
        Building worst;
        Board.Need need;
        final Seq<Unit> on = new Seq<>();
    }

    private static class Spot{
        final float x, y;
        double at;

        Spot(float x, float y, double at){
            this.x = x;
            this.y = y;
            this.at = at;
        }
    }

    /** needs of mine that are on the board */
    private final Seq<Board.Need> posted = new Seq<>();
    private final Seq<Spot> died = new Seq<>(), avoid = new Seq<>();
    /** places where somebody took something down, and ghosts that don't fit any more, until when */
    private final IntMap<Double> removed = new IntMap<>(), unfit = new IntMap<>();
    /** ghosts and own belts that bring something to a turret, and for which list that was looked up */
    private final IntSet feeds = new IntSet();
    private long feedsFor;
    private double feedsAt, led, asked, busyAt;
    /** which building each healer was sent to */
    private final IntMap<Building> aims = new IntMap<>();
    /** where they wait until the enemies are gone */
    private Vec2 refuge;
    /** who builds, and who was pulled back */
    private final IntSet builders = new IntSet(), away = new IntSet();
    /** importance of the most important damaged building */
    private float worst;
    private int round;
    private final ObjectFloatMap<UnitType> rates = new ObjectFloatMap<>();
    private final Threats threats = new Threats();
    private int waiting, left;
    /** the most important one of those that wait for the enemies to go */
    private Ghost guard;
    private String first, healing, lacking;
    private boolean working;

    Menders(){
        super("fix", 15, "puts lost buildings back and repairs damaged ones, turrets and their supply first, not under fire");
        Events.on(UnitDestroyEvent.class, e -> {
            if(!on || !Auto.on || e.unit.team != player.team() || !e.unit.isBuilding()) return;
            Unit u = e.unit;
            died.add(new Spot(u.x, u.y, state.tick));
            if(died.count(s -> u.within(s.x, s.y, 120f)) < 2 || avoid.contains(s -> u.within(s.x, s.y, 120f))) return;
            avoid.add(new Spot(u.x, u.y, state.tick + 3600 * 3));
            Auto.log(name, "two builders died around " + u.tileX() + "," + u.tileY(), "nobody builds there for three minutes or until the enemies are gone");
        });
        Events.on(BlockBuildEndEvent.class, e -> {
            if(e.breaking && e.team == player.team() && e.tile != null) removed.put(e.tile.pos(), state.tick + 3600 * 5);
        });
    }

    @Override
    public void reset(){
        posted.clear();
        died.clear();
        avoid.clear();
        removed.clear();
        unfit.clear();
        feeds.clear();
        aims.clear();
        refuge = null;
        builders.clear();
        away.clear();
        worst = round = 0;
        feedsFor = 0;
        feedsAt = led = asked = busyAt = 0;
        waiting = left = 0;
        guard = null;
        first = healing = lacking = null;
        working = false;
    }

    @Override
    public void stop(){
        for(Board.Need n : posted) drop(Auto.board, n);
        posted.clear();
        Herd.releaseAll(name);
        aims.clear();
        working = false;
    }

    @Override
    public String line(){
        Seq<String> s = new Seq<>();
        if(healing != null) s.add(healing);
        if(first != null) s.add("rebuilding " + first + " first" + (left > 0 ? ", " + left + " more" : ""));
        if(waiting > 0) s.add(waiting + " lost buildings lie under fire, waiting");
        if(lacking != null) s.add(lacking);
        return s.isEmpty() ? null : s.toString("; ");
    }

    /** Rebuilding and repairing take turns, so that a big base in ruins doesn't cost too much at once. */
    @Override
    public void run(Board board){
        threats.look();
        Seq<Unit> crew = player.team().data().units.select(u -> Herd.commandable(u) && (u.type.buildSpeed > 0 && u.type.commands.contains(UnitCommand.assistCommand) || repairs(u)));
        if(++round % 2 == 0) rebuild(board, crew);
        else repair(board, crew);
        if(posted.any() || waiting > 0 || worst > 0) busyAt = state.tick;
        else if(working && state.tick - busyAt > 300){
            working = false;
            aims.clear();
            Herd.releaseAll(name);
        }
    }

    private static boolean repairs(Unit u){
        return u.type.commands.contains(UnitCommand.repairCommand);
    }

    private void rebuild(Board board, Seq<Unit> crew){
        died.removeAll(s -> state.tick - s.at > 3600 * 3);
        //once nobody is around any more there is no reason to wait
        avoid.removeAll(s -> state.tick > s.at || s.at - state.tick < 3600 * 2.5f && !threats.near(s.x, s.y, 400f));
        float have = player.dead() ? 0 : player.unit().type.buildSpeed, speed = have, work = 0, top = 0;
        for(Unit u : crew) if(builders.contains(u.id)) speed += u.type.buildSpeed;
        Seq<Ghost> open = ghosts();
        for(Ghost g : open){
            Slice.breathe();
            work += seconds(g.plan.block);
            top = Math.max(top, g.worth);
        }
        ask(board, open, Math.max(0.5f, speed));
        if(guard != null && guard.worth >= 60) board.post(name, "guard", Board.Kind.GUARD, guard.plan.x, guard.plan.y, guard.worth, 120, "enemies keep " + guard.plan.block.name + " and " + (waiting - 1) + " more from being put back");

        builders.clear();
        away.clear();
        boolean any = open.any() || posted.any();
        if(!any && waiting == 0 && worst == 0) return;
        working = true;
        //the fast builders build, the others repair; no more than it takes, nobody is taken from the mines for a scratch
        crew.sort(u -> -u.type.buildSpeed);
        int healers = crew.count(Menders::repairs), spare = worst < 40 ? 0 : worst > top ? (healers + 1) / 2 : healers / 3;
        float goal = work / (top >= 60 ? 12f : 25f);
        Seq<Unit> build = new Seq<>();
        for(Unit u : crew){
            Slice.breathe();
            boolean can = repairs(u);
            if((can || Herd.holds(u, name)) && !threats.safe(u.x, u.y, u.health)){
                if(claim(u, 90, "pulled back from the fire")) home(u);
                away.add(u.id);
            }else if(any && u.type.buildSpeed > 0 && (have < goal || build.isEmpty()) && !(can && healers <= spare) && claim(u, top, "rebuild")){
                build.add(u);
                builders.add(u.id);
                have += u.type.buildSpeed;
                if(can) healers--;
            }else if(!can) rest(u);
        }
        if(waiting == 0 && away.isEmpty()) refuge = null;
        lead(build);
    }

    private void repair(Board board, Seq<Unit> crew){
        Seq<Wreck> wrecks = wrecks(board);
        worst = wrecks.isEmpty() ? 0 : wrecks.max(w -> w.worth).worth;
        healing = null;
        Seq<Unit> heal = crew.select(u -> repairs(u) && !builders.contains(u.id) && !away.contains(u.id));
        if(wrecks.any()){
            working = true;
            send(heal, wrecks);
        }else for(Unit u : heal) rest(u);
    }

    private void rest(Unit u){
        //left alone it would fly into the fire to rebuild
        if(waiting > 0 && Herd.free(u, name, Herd.MINE)){
            if(claim(u, 0, "waits until it is safe")) home(u);
        }else let(u);
    }

    private boolean claim(Unit u, float urgency, String job){
        boolean fighter = !u.type.flying;
        return Herd.claim(u, name, urgency >= 40 && !fighter ? Herd.FIX : Herd.MINE, job);
    }

    /** Back to what it does by default, for whoever wants it next. */
    private void let(Unit u){
        if(!Herd.holds(u, name)) return;
        if(u.type.defaultCommand != null) Herd.command(Seq.with(u), u.type.defaultCommand);
        Herd.release(u, name);
    }

    /** To the core, or when enemies are there, to the closest place around where they aren't. */
    private void home(Unit u){
        Building c = u.closestCore();
        if(c == null) return;
        if(refuge == null || threats.fire(refuge.x, refuge.y, true) > 0){
            refuge = new Vec2(c.x, c.y);
            float best = threats.fire(c.x, c.y, true) > 0 ? Float.MAX_VALUE : 0;
            for(int r = 160; r <= 640 && best > 0; r += 120) for(int a = 0; a < 16; a++){
                float x = c.x + Angles.trnsx(a * 22.5f, r), y = c.y + Angles.trnsy(a * 22.5f, r);
                if(x < 0 || y < 0 || x > world.unitWidth() || y > world.unitHeight() || threats.fire(x, y, true) > 0) continue;
                float far = u.dst(x, y) + r;
                if(far < best){
                    best = far;
                    refuge.set(x, y);
                }
            }
        }
        Vec2 to = u.type.flying ? refuge : new Vec2(c.x, c.y);
        Herd.move(Seq.with(u), to.x, to.y);
    }

    private static float seconds(Block b){
        return b.buildTime * state.rules.buildCostMultiplier / 60f / Math.max(0.01f, state.rules.buildSpeed(player.team()));
    }

    // ---- lost buildings ----

    /** 0 to 100, on the board's scale */
    static float worth(Block b){
        if(b instanceof CoreBlock) return 95;
        if(b instanceof BaseTurret) return 76;
        if(b instanceof PowerNode || b instanceof PowerGenerator || b instanceof Battery || b instanceof PowerDiode) return 72;
        if(b instanceof MendProjector || b instanceof ForceProjector || b instanceof OverdriveProjector || b instanceof RepairTurret) return 66;
        if(b.group == BlockGroup.liquids || b instanceof Pump) return 60;
        if(b instanceof Wall) return 15;
        if(b instanceof GenericCrafter || b instanceof Drill || b instanceof BeamDrill || b instanceof Unloader || b instanceof StorageBlock) return 50;
        if(b.group == BlockGroup.transportation) return 47;
        return 40;
    }

    /** What can be put back now, the most important first. */
    private Seq<Ghost> ghosts(){
        Seq<Ghost> open = new Seq<>();
        waiting = 0;
        guard = null;
        var plans = player.team().data().plans;
        if(plans.isEmpty()) return open;
        feeding(plans);
        boolean dark = false;
        for(Building b : indexer.getFlagged(player.team(), BlockFlag.turret)) if(b.block.consPower != null && !b.block.consPower.buffered && b.power != null && b.power.status < 0.1f) dark = true;
        ObjectMap<Point2, Boolean> safe = new ObjectMap<>();
        Seq<Board.Need> fires = Auto.board.all(Board.Kind.HOLD);
        for(int i = 0; i < Math.min(plans.size, 1500); i++){
            Slice.breathe();
            BlockPlan p = plans.get(i);
            int pos = Point2.pack(p.x, p.y);
            if(removed.get(pos, 0d) > state.tick || unfit.get(pos, 0d) > state.tick) continue;
            Tile t = world.tile(p.x, p.y);
            if(t == null || t.block() == p.block && t.team() == player.team()) continue;
            //not into a fire
            if(fires.contains(f -> Mathf.dst(f.x, f.y, p.x, p.y) < f.amount)) continue;
            if(Shelled.why(p.block, p.x, p.y) != null || !safe.get(new Point2(p.x / 6, p.y / 6), () -> threats.safe(p.x * 8f, p.y * 8f, 400f) && !avoid.contains(s -> Mathf.dst(s.x, s.y, p.x * 8f, p.y * 8f) < 120f))){
                waiting++;
                float w = worth(p.block);
                if(guard == null || w > guard.worth){
                    guard = new Ghost();
                    guard.plan = p;
                    guard.worth = w;
                }
                continue;
            }
            Ghost g = new Ghost();
            g.plan = p;
            g.worth = worth(p.block);
            if(feeds.contains(pos)) g.worth = 80;
            else if(p.block instanceof BaseTurret) g.worth += Math.min(3f, seconds(p.block) / 5f);
            else if(dark && g.worth == 72) g.worth = 82;
            open.add(g);
        }
        open.sort(g -> -g.worth);
        return open;
    }

    /** Follows the belts and pipes from the turrets backwards, over what stands and what is lost. */
    private void feeding(arc.struct.Queue<BlockPlan> plans){
        long sum = plans.size;
        for(BlockPlan p : plans) sum += Point2.pack(p.x, p.y) * 31L;
        if(sum == feedsFor && state.tick - feedsAt < 900) return;
        feedsFor = sum;
        feedsAt = state.tick;
        feeds.clear();
        IntMap<BlockPlan> gone = new IntMap<>();
        IntMap<IntSeq> into = new IntMap<>();
        for(BlockPlan p : plans){
            Slice.breathe();
            if(!carries(p.block)) continue;
            for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++) gone.put(Point2.pack(x, y), p);
            if(p.block instanceof ItemBridge && p.config instanceof Point2 q) into.get(Point2.pack(p.x + q.x, p.y + q.y), IntSeq::new).add(Point2.pack(p.x, p.y));
        }
        if(gone.isEmpty()) return;
        IntSeq todo = new IntSeq();
        IntSet seen = new IntSet();
        for(Building b : indexer.getFlagged(player.team(), BlockFlag.turret)) around(b.block, b.tile.x, b.tile.y, gone, seen, todo);
        for(BlockPlan p : plans) if(p.block instanceof BaseTurret) around(p.block, p.x, p.y, gone, seen, todo);
        for(int i = 0; i < todo.size && i < 4000; i++){
            Slice.breathe();
            int at = todo.get(i), x = Point2.x(at), y = Point2.y(at);
            BlockPlan p = gone.get(at);
            //the game may have gone on in between
            if(p == null && world.build(x, y) == null) continue;
            Block b = p != null ? p.block : world.tile(x, y).block();
            if(p != null) feeds.add(Point2.pack(p.x, p.y));
            if(b instanceof Unloader) continue;
            around(b, p != null ? p.x : world.build(x, y).tile.x, p != null ? p.y : world.build(x, y).tile.y, gone, seen, todo);
            if(!(b instanceof ItemBridge bridge)) continue;
            IntSeq from = into.get(at);
            if(from != null) for(int k = 0; k < from.size; k++) if(seen.add(from.get(k))) todo.add(from.get(k));
            for(int d = 0; d < 4; d++) for(int k = 1; k <= bridge.range; k++)
                if(world.build(x + Geometry.d4x(d) * k, y + Geometry.d4y(d) * k) instanceof ItemBridge.ItemBridgeBuild o && o.link == at && seen.add(o.pos())) todo.add(o.pos());
        }
    }

    private static boolean carries(Block b){
        return b.group == BlockGroup.transportation || b.group == BlockGroup.liquids || b instanceof Unloader;
    }

    /** Adds what gives something into the block at x,y. */
    private static void around(Block b, int x, int y, IntMap<BlockPlan> gone, IntSet seen, IntSeq todo){
        int x0 = Plan.lo(b, x), x1 = Plan.hi(b, x), y0 = Plan.lo(b, y), y1 = Plan.hi(b, y);
        for(int d = 0; d < 4; d++) for(int k = 0; k < b.size; k++){
            Slice.breathe();
            int nx = d == 0 ? x1 + 1 : d == 2 ? x0 - 1 : x0 + k, ny = d == 1 ? y1 + 1 : d == 3 ? y0 - 1 : y0 + k, pos = Point2.pack(nx, ny);
            BlockPlan p = gone.get(pos);
            Building o = p == null ? world.build(nx, ny) : null;
            if(p == null && (o == null || o.team != player.team() || !carries(o.block))) continue;
            Block n = p != null ? p.block : o.block;
            int r = p != null ? p.rotation : o.rotation;
            //a belt that runs past or away brings nothing
            if(n.rotate && n.size == 1 && r != (d + 2) % 4) continue;
            if(seen.add(pos)) todo.add(pos);
        }
    }

    /** Keeps up to three jobs on the board, so that the own unit goes from one to the next without a break. */
    private void ask(Board board, Seq<Ghost> open, float speed){
        IntSet ghosts = new IntSet(), covered = new IntSet();
        for(Ghost g : open) ghosts.add(Point2.pack(g.plan.x, g.plan.y));
        boolean taken = false, before = posted.any();
        for(Board.Need n : posted.copy()){
            Slice.breathe();
            boolean gone = board.get(n.key) != n;
            if(!gone && n.taken != null){
                //somebody cancelled it, or it lies under fire now
                n.plans.removeAll(p -> !ghosts.contains(Point2.pack(p.x, p.y)) && world.tile(p.x, p.y).block() != p.block && !(world.build(p.x, p.y) instanceof ConstructBuild && threats.safe(p.x * 8f, p.y * 8f, 400f)));
                if(n.plans.any() && threats.safe(n.x * 8f, n.y * 8f, 400f)){
                    n.until = state.tick + 120;
                    taken = true;
                    for(BuildPlan p : n.plans) covered.add(Point2.pack(p.x, p.y));
                    continue;
                }
                if(n.plans.any()){
                    Auto.log(name, n + " lies under fire", "stopped building there");
                    avoid.add(new Spot(n.x * 8f, n.y * 8f, state.tick + 300));
                }
            }
            if(!gone) drop(board, n);
            posted.remove(n);
        }
        if(taken) led = state.tick;
        first = null;
        lacking = null;
        boolean own = foreign(board);
        ItemSeq cost = new ItemSeq();
        ObjectSet<Ghost> used = new ObjectSet<>();
        int looked = 0;
        for(Ghost g : open){
            Slice.breathe();
            if(posted.size >= 3 || looked > 40) break;
            int pos = Point2.pack(g.plan.x, g.plan.y);
            //while a person's own plans wait only what is really missed goes first
            if(used.contains(g) || covered.contains(pos) || own && g.worth < 60) continue;
            Seq<Ghost> l = new Seq<>();
            float time = 0;
            for(Ghost o : open){
                Slice.breathe();
                if(used.contains(o) || covered.contains(Point2.pack(o.plan.x, o.plan.y)) || (g.worth >= 60 ? o.worth < 60 : o.worth < g.worth - 15)) continue;
                if(Math.abs(o.plan.x - g.plan.x) > spread || Math.abs(o.plan.y - g.plan.y) > spread) continue;
                if(l.any() && time + seconds(o.plan.block) / speed > portion) continue;
                looked++;
                if(Plan.whyNot(o.plan.block, o.plan.x, o.plan.y, o.plan.rotation, null) != null){
                    unfit.put(Point2.pack(o.plan.x, o.plan.y), state.tick + 3600);
                    used.add(o);
                    if(o == g) break;
                    continue;
                }
                if(!pay(cost, o.plan.block)){
                    used.add(o);
                    if(o == g) break;
                    continue;
                }
                l.add(o);
                time += seconds(o.plan.block) / speed;
                if(l.size >= 25) break;
            }
            if(l.isEmpty()) continue;
            for(Ghost o : l) used.add(o);
            Board.Need n = board.post(name, "rebuild:" + g.plan.x + "," + g.plan.y, Board.Kind.BUILD, g.plan.x, g.plan.y, g.worth, 120, "put back " + g.plan.block.name + (l.size > 1 ? " and " + (l.size - 1) + " more" : ""));
            n.plans.clear();
            for(Ghost o : l) n.plans.add(new BuildPlan(o.plan.x, o.plan.y, o.plan.rotation, o.plan.block, o.plan.config));
            if(!before) asked = state.tick;
            posted.add(n);
        }
        if(posted.any()){
            Board.Need n = posted.max(x -> x.taken != null ? 1000 : x.urgency);
            BuildPlan p = n.plans.find(x -> world.tile(x.x, x.y).block() != x.block);
            if(p != null) first = p.block.name + "@" + p.x + "," + p.y;
        }
        left = Math.max(0, open.size - 1);
    }

    private boolean pay(ItemSeq cost, Block b){
        if(state.rules.infiniteResources) return true;
        Building core = player.team().core();
        for(ItemStack s : b.requirements){
            int need = Math.round(s.amount * state.rules.buildCostMultiplier);
            if(core.items.get(s.item) - cost.get(s.item) >= need) continue;
            if(lacking == null) lacking = "too little " + s.item.name + " for " + b.name;
            return false;
        }
        for(ItemStack s : b.requirements) cost.add(s.item, Math.round(s.amount * state.rules.buildCostMultiplier));
        return true;
    }

    /** Takes a job off the board, and out of the own unit's hands. */
    private static void drop(Board board, Board.Need n){
        if(board.get(n.key) == n) board.drop(n.key);
        if(n.taken == null || player.dead()) return;
        var it = player.unit().plans.iterator();
        while(it.hasNext()){
            BuildPlan p = it.next();
            if(!p.breaking && n.plans.contains(q -> q.x == p.x && q.y == p.y && q.block == p.block)) it.remove();
        }
    }

    /** Whether the own unit has plans that come from a person. */
    private boolean foreign(Board board){
        if(player.dead() || player.unit().plans.isEmpty()) return false;
        IntSet known = new IntSet();
        for(Board.Need n : board.all(null)) for(BuildPlan p : n.plans) known.add(Point2.pack(p.x, p.y));
        for(BuildPlan p : player.unit().plans) if(!known.contains(Point2.pack(p.x, p.y))) return true;
        return false;
    }

    /** Builders copy the own unit while it is on such a job; without it they take the server's list as it comes. */
    private void lead(Seq<Unit> l){
        if(l.isEmpty()) return;
        boolean leading = !player.dead() && posted.any() && (state.tick - led < 60 || state.tick - asked < 180);
        Seq<Unit> assist = new Seq<>(), rebuild = new Seq<>();
        for(Unit u : l){
            Slice.breathe();
            if(!leading){
                if(waiting > 0) home(u);
                else rebuild.add(u);
                continue;
            }
            //the game lets it help whichever player is closest
            Player near = null;
            for(Player p : Groups.player) if(!p.dead() && p.team() == u.team && p.unit().canBuild() && (near == null || p.dst2(u) < near.dst2(u))) near = p;
            if(near == null || near == player || near.within(player, 100f) || u.within(player, 60f)) assist.add(u);
            else Herd.move(Seq.with(u), player.x, player.y);
        }
        if(assist.any()) Herd.command(assist, UnitCommand.assistCommand);
        if(rebuild.any()) Herd.command(rebuild, UnitCommand.rebuildCommand);
    }

    // ---- damaged buildings ----

    private Seq<Wreck> wrecks(Board board){
        IntMap<Wreck> by = new IntMap<>();
        for(Building b : indexer.getDamaged(player.team())){
            Slice.breathe();
            if(b instanceof ConstructBuild || !b.isValid()) continue;
            Wreck w = by.get(Point2.pack((int)b.x / cell, (int)b.y / cell), Wreck::new);
            float miss = 1f - b.healthf(), v = worth(b.block) * (0.6f + 0.4f * miss);
            w.l.add(b);
            w.work += miss;
            if(v > w.worth){
                w.worth = v;
                w.worst = b;
            }
        }
        Seq<Wreck> l = new Seq<>();
        for(Wreck w : by.values()) if(threats.safe(w.worst.x, w.worst.y, 400f)) l.add(w);
        for(Board.Need n : board.all(Board.Kind.REPAIR)){
            Slice.breathe();
            Wreck w = l.isEmpty() ? null : l.min(x -> x.l.min(b -> b.dst2(n.x * 8f, n.y * 8f)).dst2(n.x * 8f, n.y * 8f));
            Building b = w == null ? null : w.l.min(x -> x.dst2(n.x * 8f, n.y * 8f));
            n.taken = null;
            if(b == null || !b.within(n.x * 8f, n.y * 8f, 80f) || w.need != null) continue;
            w.need = n;
            w.worst = b;
            w.worth = Math.max(w.worth, board.urgency(n) + 15);
        }
        return l;
    }

    /** What share of a building's health a unit gives back per second. */
    private float rate(UnitType t){
        if(rates.containsKey(t)) return rates.get(t, 0);
        float r = 0;
        for(Weapon w : t.weapons) if(w.bullet.heals()) r += w.bullet.healPercent / 100f * w.shoot.shots * 60f / w.reload;
        rates.put(t, Math.max(0.01f, r));
        return Math.max(0.01f, r);
    }

    /** What is worth most for the way there and what no other one works on; the closest when that is hardly worse. */
    private Building pick(Wreck w, Unit u, Building next){
        Slice.breathe();
        if(w.need != null) return w.worst;
        ObjectSet<Building> others = new ObjectSet<>();
        for(Unit o : w.on) if(o != u && aims.containsKey(o.id)) others.add(aims.get(o.id));
        Seq<Building> l = w.l.select(b -> !others.contains(b));
        if(l.isEmpty()) l = w.l;
        Floatf<Building> value = b -> worth(b.block) * (1.4f - b.healthf()) / (b.dst(u) + 60f);
        Building best = l.max(value);
        return l.contains(next) && value.get(next) > value.get(best) * 0.3f ? next : best;
    }

    private void send(Seq<Unit> l, Seq<Wreck> wrecks){
        Seq<Unit> repair = new Seq<>();
        //asked for once, the game cleans the list each time
        Seq<Building> damaged = indexer.getDamaged(player.team());
        //what another job asked for gets the closest one before anything is shared out
        IntMap<Wreck> asked = new IntMap<>();
        for(Wreck w : wrecks.select(w -> w.need != null).sort(w -> -w.worth)){
            Slice.breathe();
            Unit u = l.min(x -> !asked.containsKey(x.id) && Herd.free(x, name, Herd.FIX), x -> w.l.contains(aims.get(x.id)) ? 0 : x.dst(w.worst));
            if(u != null) asked.put(u.id, w);
        }
        for(Unit u : l){
            Slice.breathe();
            Building aim = aims.get(u.id);
            Wreck best = asked.get(u.id);
            float top = 0;
            if(best == null) for(Wreck w : wrecks){
                Slice.breathe();
                float r = rate(u.type);
                //enough there to be done in some seconds
                if(w.rate * 3f > w.work && w.on.any()) continue;
                float p = w.worth / 50f, s = p * p * (w.work + 0.5f) / (w.rate / r + 0.3f) / (1f + u.dst(w.worst) / u.type.speed / 480f);
                if(aim != null && w.l.contains(aim)) s *= 2.5f;
                if(s > top){
                    top = s;
                    best = w;
                }
            }
            if(best == null || !claim(u, best.need != null ? 100 : best.worth, "repair")){
                let(u);
                aims.remove(u.id);
                continue;
            }
            best.on.add(u);
            best.rate += rate(u.type);
            Slice.breathe();
            Building next = damaged.min(b -> b.dst2(u));
            if(aim == null || !best.l.contains(aim)) aims.put(u.id, aim = pick(best, u, next));
            //the game sends it to the closest damaged building, so it has to be near the right one before it may start
            if(next == aim || u.within(aim, 40f) || best.need == null && best.l.contains(next) && (u.within(aim, 120f) || worth(next.block) > 40)) repair.add(u);
            else Herd.move(Seq.with(u), aim.x, aim.y);
        }
        if(repair.any()) Herd.command(repair, UnitCommand.repairCommand);
        Seq<String> s = new Seq<>();
        for(Wreck w : wrecks){
            Slice.breathe();
            if(w.on.isEmpty()) continue;
            ObjectIntMap<String> m = new ObjectIntMap<>();
            for(Unit u : w.on) m.increment(u.type.name);
            String who = Ctl.counts(m);
            if(w.need != null) w.need.taken = who;
            if(s.size < 4) s.add(who + " repair " + w.l.size + (w.l.size == 1 ? " building" : " buildings") + " at " + w.worst.tile.x + "," + w.worst.tile.y);
        }
        if(s.any()) healing = s.toString(", ");
    }

    // ---- fire ----

    /** Where enemies can hit something right now, looked up once per round. */
    static class Threats{
        private static class Gun{
            float x, y, range, now, dps, health;
            boolean air, ground, unit;
        }

        private final Seq<Gun> units = new Seq<>(), turrets = new Seq<>();
        private double turretsAt = -1;

        void look(){
            Team mine = player.team();
            units.clear();
            for(Unit u : Groups.unit){
                Slice.breathe();
                if(u.team == mine || u.team == Team.derelict || u.type.weapons.isEmpty() || !u.type.canAttack) continue;
                Gun g = new Gun();
                g.x = u.x;
                g.y = u.y;
                //what it can reach within two seconds counts as well
                g.now = u.range() + 16f;
                g.range = u.range() + Math.min(100f, u.type.speed * 120f);
                g.dps = u.type.estimateDps();
                g.health = u.health + u.shield;
                g.air = u.type.targetAir;
                g.ground = u.type.targetGround;
                g.unit = true;
                units.add(g);
            }
            if(turretsAt >= 0 && state.tick - turretsAt < 300 && state.tick >= turretsAt) return;
            turretsAt = state.tick;
            turrets.clear();
            for(TeamData d : state.teams.active) if(d.team != mine && d.team != Team.derelict) for(Building b : indexer.getFlagged(d.team, BlockFlag.turret)){
                Slice.breathe();
                if(!(b.block instanceof Turret t)) continue;
                Gun g = new Gun();
                g.x = b.x;
                g.y = b.y;
                g.range = g.now = t.range + 16f;
                g.dps = Fight.dps(b);
                g.air = t.targetAir;
                g.ground = t.targetGround;
                if(g.dps > 0) turrets.add(g);
            }
        }

        boolean near(float x, float y, float range){
            Slice.breathe();
            Boolf<Gun> in = g -> Mathf.dst(g.x, g.y, x, y) < range + g.range;
            return units.contains(in) || turrets.contains(in);
        }

        /** Whether somebody could hit it without moving. */
        boolean hit(float x, float y){
            Boolf<Gun> in = g -> Mathf.dst(g.x, g.y, x, y) < g.now;
            return units.contains(in) || turrets.contains(in);
        }

        float fire(float x, float y, boolean flying){
            Slice.breathe();
            float sum = 0;
            for(Gun g : units) if((flying ? g.air : g.ground) && Mathf.dst(g.x, g.y, x, y) < g.range) sum += g.dps;
            for(Gun g : turrets) if((flying ? g.air : g.ground) && Mathf.dst(g.x, g.y, x, y) < g.range) sum += g.dps;
            return sum;
        }

        /** No enemy reaches it, or our own turrets are done with them before they cost a third of such a unit. */
        boolean safe(float x, float y, float hp){
            Slice.breathe();
            float dps = 0, health = 0, ex = 0, ey = 0;
            for(Gun g : turrets) if(Mathf.dst(g.x, g.y, x, y) < g.range) return false;
            int n = 0;
            for(Gun g : units) if(Mathf.dst(g.x, g.y, x, y) < g.range){
                dps += g.dps;
                health += g.health;
                ex += g.x;
                ey += g.y;
                n++;
            }
            if(n == 0) return true;
            float ours = 0;
            for(Building b : indexer.getFlagged(player.team(), BlockFlag.turret)) if(b.block instanceof Turret t && b.within(ex / n, ey / n, t.range)) ours += Fight.dps(b);
            return ours > 0 && dps * health / ours / 2f < hp * 0.33f;
        }
    }
}
