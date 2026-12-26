package claudectl;

import arc.func.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.environment.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.production.*;

import java.util.*;

import static mindustry.Vars.*;

/** Checks placements, explains refusals, routes belts, lays out drills. Produces ordinary build plans. */
public class Plan{
    static final String[] arrows = {">", "^", "<", "v"};

    /** whose order a queued plan is; one that isn't in here was put there by hand */
    private static final Map<BuildPlan, String> owners = new WeakHashMap<>();
    /** counts up with every match and connection: what was worked out before says nothing about the world after */
    private static int session;
    private static final Map<BuildPlan, Integer> routed = new WeakHashMap<>();

    static void reset(){
        session++;
    }

    /** What a plan would replace that isn't ours, null when nothing. */
    private static @Nullable Building foreign(BuildPlan p, String by){
        for(int cx = lo(p.block, p.x); cx <= hi(p.block, p.x); cx++) for(int cy = lo(p.block, p.y); cy <= hi(p.block, p.y); cy++){
            Building o = world.build(cx, cy);
            if(o != null && !(o instanceof ConstructBuild c && c.current == p.block) && !(o.block == p.block && o.tile.x == p.x && o.tile.y == p.y && o.rotation == p.rotation) && !ours(o, by)) return o;
        }
        return null;
    }

    /** Asked in every frame until the work begins: a plan of ours waits in the queue while the world goes on. */
    static void guard(Unit u){
        Seq<BuildPlan> off = null;
        for(BuildPlan p : u.plans){
            if(p.breaking){
                Building original = debris.get(p);
                if(original == null) continue;
                BuildPlan root = sharedSalvage.get(p);
                if(root == null ? u.team == player.team() && validSalvage(p, original) :
                    helper(u) && p.x == root.x && p.y == root.y && canShareSalvage(root)) continue;
                if(off == null) off = new Seq<>();
                off.add(p);
                continue;
            }
            String by = owner(p);
            if(p.breaking || p.initialized || by == null || p.block == null || swaps.get(p) != Boolean.TRUE) continue;
            Building o = foreign(p, by);
            if(o == null) continue;
            if(off == null) off = new Seq<>();
            off.add(p);
            Auto.log(by, "wanted " + p.block.name + "@" + p.x + "," + p.y + " in place of a " + o.block.name + " of ours, but somebody else's stands there now", "left it alone");
        }
        if(off != null) for(BuildPlan p : off) u.plans.remove(p, true);
    }

    /** plans that were to replace something of ours */
    private static final Map<BuildPlan, Boolean> swaps = new WeakHashMap<>();

    /** A salvage permit names the original ruin, never a location that a player may reclaim. */
    private static final Map<BuildPlan, Building> debris = new WeakHashMap<>();
    /** Copies never acquire an independent right to demolish or to delegate. */
    private static final Map<BuildPlan, BuildPlan> sharedSalvage = new WeakHashMap<>();

    private static boolean validSalvage(BuildPlan p, Building original){
        if(p.x != original.tile.x || p.y != original.tile.y) return false;
        Building here = world.build(p.x, p.y);
        if(here == original) return Auto.board.clearance.removable(original);
        // A helper can start a later queued job while the lead is still on
        // the first one. The lead's own BuildPlan.initialized is then false.
        return here instanceof ConstructBuild c && Auto.board.clearance.continuing(original,c);
    }

    static boolean canShareSalvage(BuildPlan root){
        if(root == null || !root.breaking || sharedSalvage.containsKey(root) || player == null || player.dead()) return false;
        Building original = debris.get(root);
        return original != null && player.unit().plans.indexOf(root,true) >= 0 && validSalvage(root,original);
    }

    private static boolean helper(Unit u){
        if(u == null || !u.isValid() || u.team != player.team() || !u.canBuild()) return false;
        Player p = u.getPlayer();
        return p != null && p.isAdded() && p.unit() == u && People.crew.contains(p,true);
    }

    /** Keep the root queued. A retiring or diverted pilot leaves progress
     * in the one engine-owned ConstructBuild, including the refund ledger. */
    static @Nullable BuildPlan shareSalvage(Unit u, BuildPlan root){
        if(!helper(u) || !u.plans.isEmpty() || !canShareSalvage(root)) return null;
        BuildPlan copy = new BuildPlan(root.x,root.y);
        own(copy,"salvage");
        debris.put(copy,debris.get(root));
        sharedSalvage.put(copy,root);
        u.addBuild(copy,true);
        return u.plans.indexOf(copy,true) >= 0 ? copy : null;
    }

    static void releaseSalvage(Unit u, BuildPlan copy){
        if(u != null && copy != null && sharedSalvage.containsKey(copy)) u.plans.remove(copy,true);
    }

    static boolean clearing(BuildPlan p,Building b){
        return p.breaking && debris.get(p)==b;
    }

    static boolean clearing(Building b){
        if(!player.dead()) for(BuildPlan q:player.unit().plans) if(clearing(q,b)) return true;
        for(Player p:Groups.player) if(p!=player && !p.dead() && p.team()==player.team())
            for(BuildPlan q:p.unit().plans) if(clearing(q,b)) return true;
        return false;
    }

    static boolean clearRuin(Building ruin){
        return !player.dead() && salvage(player.unit(),ruin)!=null;
    }

    static @Nullable BuildPlan salvage(Unit u, Building ruin){
        if(u==null || u.dead || u.team!=player.team() || !u.canBuild() ||
            !Auto.board.clearance.removable(ruin) || clearing(ruin)) return null;
        int x = ruin.tile.x, y = ruin.tile.y;
        if(!Build.validBreak(player.team(), x, y) || world.build(x, y) != ruin) return null;
        for(BuildPlan q : u.plans) if(q.x == x && q.y == y) return null;
        BuildPlan p = new BuildPlan(x, y);
        own(p, "salvage");
        debris.put(p, ruin);
        u.addBuild(p, true);
        return p;
    }

    /** the command said `over`: also touch what isn't known to be ours */
    static boolean over;

    static void own(BuildPlan p, String by){
        owners.put(p, by);
    }

    /** The algorithm, or "cmd", or null for one that a person at the keyboard queued. */
    static @Nullable String owner(BuildPlan p){
        String s = owners.get(p);
        return s == null ? null : s.split("\t")[0];
    }

    static boolean isFor(BuildPlan p, String by, @Nullable String key){
        String s = owners.get(p);
        return s != null && (key == null ? s.split("\t")[0].equals(by) : s.equals(by + "\t" + key));
    }

    /** Who is asking: what runs on the thinking thread is an algorithm, everything else a command. */
    private static String asking(){
        String s = as.get();
        return s != null ? s : Slice.inside() ? Auto.who() : "cmd";
    }

    /** For a long search on a thread of its own, which must not pass for a command: on whose behalf it runs. */
    static final ThreadLocal<String> as = new ThreadLocal<>();

    /** Whether this may be replaced or built into: only what is known to be ours, unless the command says otherwise. Alone in a match everything is. */
    static boolean ours(Building b, String by){
        if(b.team != player.team()) return b.team == Team.derelict;
        if(!by.equals("cmd")) return Deed.holds(b, by);
        return over || Deed.holds(b) || !net.active() && (b.lastAccessed == null || player != null && b.lastAccessed.equals(player.coloredName()));
    }

    /**
     * Withdraws what an algorithm queued and what hasn't been finished yet, and nothing else.
     * @param key the need it was queued for, null for everything of this algorithm
     * @return how many plans were withdrawn
     */
    public static int retract(String by, @Nullable String key){
        Boolf<BuildPlan> mine = p -> isFor(p, by, key);
        Pilot.last.removeAll(l -> l.by.equals(by) && (key == null || key.equals(l.key)));
        int n = Pilot.waiting.size + Pilot.held.size;
        Pilot.waiting.removeAll(mine);
        Pilot.held.removeAll(mine);
        n -= Pilot.waiting.size + Pilot.held.size;
        var queue = player.dead() ? null : player.unit().plans;
        if(queue != null){
            Seq<BuildPlan> gone = new Seq<>();
            for(BuildPlan p : queue) if(mine.get(p)) gone.add(p);
            for(BuildPlan p : gone) queue.remove(p, true);
            n += gone.size;
        }else{
            int k = control.input.lastPlans.size;
            var it = control.input.lastPlans.iterator();
            while(it.hasNext()) if(mine.get(it.next())) it.remove();
            n += k - control.input.lastPlans.size;
        }
        return n;
    }

    static int lo(Block b, int c){
        return c - (b.size - 1) / 2;
    }

    static int hi(Block b, int c){
        return c + b.size / 2;
    }

    static boolean overlap(Block a, int ax, int ay, Block b, int bx, int by){
        return lo(a, ax) <= hi(b, bx) && lo(b, bx) <= hi(a, ax) && lo(a, ay) <= hi(b, by) && lo(b, by) <= hi(a, ay);
    }

    static String available(Block b){
        if(!b.environmentBuildable()) return b.name + " can't be built on this planet";
        if(state.rules.isBanned(b)) return b.name + " is banned by this map's rules";
        if(!b.unlockedNowHost()) return b.name + " isn't researched yet";
        if(!b.isPlaceable()) return b.name + " isn't something a player can place";
        return null;
    }

    /** Whether the core holds what so many of these cost: a queue that waits for something nobody digs blocks everything behind it. */
    static boolean pays(Block b, int n){
        if(state.rules.infiniteResources || player.team().rules().infiniteResources) return true;
        var core = player.team().core();
        if(core == null) return true;
        for(var q : b.requirements) if(core.items.get(q.item) < q.amount * n * state.rules.buildCostMultiplier) return false;
        return true;
    }

    /** @return null when the block can go there, otherwise the reason it can't */
    static String whyNot(Block b, int x, int y, int rot, Seq<BuildPlan> others){
        return whyNot(b, x, y, rot, others, asking());
    }

    static String survey(Block b,int x,int y,int rot,Seq<BuildPlan> others){
        if(Auto.board.managed && (b.size>1 || world.build(x,y)!=null))
            return whyNot(b,x,y,rot,others,asking(),new Seq<>());
        return whyNot(b,x,y,rot,others);
    }

    /** @param by who wants it: may replace only what it queued or built itself */
    static String whyNot(Block b, int x, int y, int rot, Seq<BuildPlan> others, String by){
        return whyNot(b,x,y,rot,others,by,null);
    }

    /** Only a dry run supplies a list of ruins. All commit paths use the
     * ordinary engine checks above, even for the very same plan. */
    static String whyNot(Block b,int x,int y,int rot,Seq<BuildPlan> others,String by,@Nullable Seq<Building> ruins){
        return whyNot(b,x,y,rot,others,by,ruins,false);
    }

    static String whyNot(Block b,int x,int y,int rot,Seq<BuildPlan> others,String by,@Nullable Seq<Building> ruins,boolean urgent){
        Team team = player.team();
        String av = available(b);
        if(av != null) return av;
        Tile tile = world.tile(x, y);
        if(tile == null) return "outside the map (" + world.width() + "x" + world.height() + ")";
        var hold=Auto.board.works.claim(b,x,y,by);
        if(hold!=null && !urgent) return "reserved by "+hold.key+" at "+x+","+y;
        BuildPlan outlet=Auto.board.discharge;
        if(outlet!=null && (b.solid || b.acceptsPayload || b.outputsPayload) &&
            overlap(b,x,y,outlet.block,outlet.x,outlet.y)) return "reserved unit discharge";

        if(others != null) for(BuildPlan p : others){
            if(p.breaking || p.block == null) continue;
            if(overlap(b, x, y, p.block, p.x, p.y)) return "overlaps " + p.block.name + "@" + p.x + "," + p.y + " from the same order";
        }
        if(!player.dead()) for(BuildPlan p : player.unit().plans){
            if(p.breaking || p.block == null) continue;
            if(!overlap(b, x, y, p.block, p.x, p.y)) continue;
            if(!(p.x == x && p.y == y && p.block.size == b.size && (p.block != b || p.rotation != rot))) return "overlaps the queued " + p.block.name + "@" + p.x + "," + p.y;
            if(!by.equals(owner(p)) && !(by.equals("cmd") && (over || owner(p) != null))) return "the queued " + p.block.name + "@" + p.x + "," + p.y + " was put there by " + (owner(p) == null ? "hand" : owner(p));
        }
        boolean projected=false;
        if(ruins!=null && Auto.board.managed){
            for(int cx=lo(b,x);cx<=hi(b,x);cx++) for(int cy=lo(b,y);cy<=hi(b,y);cy++){
                Building here=world.build(cx,cy);
                if(here==null) continue;
                Building old=Auto.board.clearance.blocker(here);
                // A conveyor may replace another conveyor according to the
                // engine, even where a player already claimed the ruin.
                if(old==null && (here.team!=team || here instanceof ConstructBuild))
                    return "occupied by "+here.block.name+" at "+cx+","+cy;
                if(old!=null){
                    ruins.addUnique(old);
                    projected=true;
                }
            }
        }
        if(!projected && Build.validPlaceIgnoreUnits(b, team, x, y, rot, true, true)){
            for(int cx = lo(b, x); cx <= hi(b, x); cx++) for(int cy = lo(b, y); cy <= hi(b, y); cy++){
                Building o = world.build(cx, cy);
                if(o == null || o instanceof ConstructBuild c && c.current == b || ours(o, by)) continue;
                return "would replace a " + (o instanceof ConstructBuild c ? "unfinished " + c.current.name : o.block.name) + " that isn't known to be ours at " + cx + "," + cy;
            }
            if(over) return null;
            String kept = GunRow.why(b, x, y);
            return kept != null ? kept : Shelled.why(b, x, y);
        }

        for(int cx = lo(b, x); cx <= hi(b, x); cx++){
            for(int cy = lo(b, y); cy <= hi(b, y); cy++){
                Tile t = world.tile(cx, cy);
                String at = " at " + cx + "," + cy;
                if(t == null) return "sticks out of the map" + at;
                if(projected){
                    if(t.build!=null && Auto.board.clearance.blocker(t.build)==null) return "occupied by "+t.block().name+at;
                    if(t.build==null && t.block()!=Blocks.air && !t.block().alwaysReplace) return t.block().name+at;
                }else{
                if(t.build != null && t.team() != team && t.team() != Team.derelict) return "enemy " + t.block().name + at;
                if(t.build instanceof ConstructBuild c && c.current != b) return "unfinished " + c.current.name + at;
                if(t.block() == b && t.build != null && t.team() == team && (!b.rotate || t.build.rotation == rot)) return "there is already a " + b.name + at + (b.rotate ? " facing that way" : "");
                if(t.block() != Blocks.air && !t.block().alwaysReplace && !b.canReplace(t.block()) && !(t.block() == b)) return (t.build == null ? "" : t.team() == Team.derelict ? "derelict " : "your ") + t.block().name + " in the way" + at;
                }
                if(t.floor().isDeep() && !b.floating && !b.requiresWater && !b.placeableLiquid) return "deep " + t.floor().name + at;
                if(!t.floor().placeableOn) return t.floor().name + " can't be built on" + at;
                if(b.requiresWater && t.floor().liquidDrop != Liquids.water) return "needs water" + at;
                if(state.rules.fog && state.rules.staticFog && !fogControl.isDiscovered(team, cx, cy)) return "not explored yet" + at;
            }
        }
        if(state.teams.anyEnemyCoresWithinBuildRadius(team, x * tilesize + b.offset, y * tilesize + b.offset)) return "too close to an enemy core (radius " + (int)(state.rules.enemyCoreBuildRadius / 8) + " tiles)";
        if(b.isOverPlacementLimit(team)) return "placement limit for " + b.name + " reached";
        if(b instanceof Drill d && (!projected || Flow.digs(d,x,y)==null)) return "no ore under it that " + b.name + " can drill (tier " + d.tier + ")";
        if(!b.canPlaceOn(tile, team, rot)) return b.name + " needs a special spot (vent, core, water, …)";
        if(world.getDarkness(x, y) >= 3) return "too close to the dark map edge";
        if(!Build.contactsShallows(x, y, b) && !(projected && (b.floating || b.requiresWater || b.placeableLiquid))) return "surrounded by deep water";
        if(projected){
            String kept=GunRow.why(b,x,y);
            return kept!=null ? kept : Shelled.why(b,x,y);
        }
        return "the game refuses this spot";
    }

    /** Buildings of ours that stand on the removal list. */
    static ObjectSet<Building> going(){
        ObjectSet<Building> l = new ObjectSet<>();
        if(!player.dead()) for(BuildPlan p : player.unit().plans) if(p.breaking && p.build() != null) l.add(p.build());
        return l;
    }

    static boolean beingRemoved(Block b, int x, int y){
        return beingRemoved(b, x, y, going());
    }

    static boolean beingRemoved(Block b, int x, int y, ObjectSet<Building> going){
        if(going.isEmpty()) return false;
        for(int cx = lo(b, x); cx <= hi(b, x); cx++) for(int cy = lo(b, y); cy <= hi(b, y); cy++){
            Building o = world.build(cx, cy);
            if(o != null && going.contains(o)) return true;
        }
        return false;
    }

    /** Whether this fits once everything on the removal list is gone. */
    static boolean fitsLater(Block b, int x, int y, ObjectSet<Building> going, Seq<BuildPlan> others){
        if(available(b) != null || !beingRemoved(b, x, y, going)) return false;
        for(BuildPlan p : others) if(overlap(b, x, y, p.block, p.x, p.y)) return false;
        for(int cx = lo(b, x); cx <= hi(b, x); cx++) for(int cy = lo(b, y); cy <= hi(b, y); cy++){
            Tile t = world.tile(cx, cy);
            if(t == null || t.build == null && t.block() != Blocks.air && !t.block().alwaysReplace) return false;
            if(t.build != null && !going.contains(t.build)) return false;
            if(t.floor().isDeep() && !b.floating && !b.requiresWater && !b.placeableLiquid || !t.floor().placeableOn) return false;
        }
        return !(b instanceof Drill d) || Flow.digs(d, x, y) != null;
    }

    static String unitsInWay(Block b, int x, int y){
        return Build.checkNoUnitOverlap(b, x, y) ? null : "a unit stands there, the builder will wait for it to move";
    }

    static ItemSeq cost(Seq<BuildPlan> plans){
        ItemSeq s = new ItemSeq();
        for(BuildPlan p : plans){
            if(p.breaking || p.block == null || p.isRotation(player.team()) || p.isDerelictRepair()) continue;
            for(ItemStack i : p.block.requirements) s.add(i.item, Math.round(i.amount * state.rules.buildCostMultiplier));
        }
        return s;
    }

    static String costText(Seq<BuildPlan> plans){
        if(state.rules.infiniteResources) return "free (infinite resources)";
        ItemSeq s = cost(plans);
        Building core = player.team().core();
        Seq<String> parts = new Seq<>();
        for(ItemStack i : s.toSeq()){
            int have = core == null ? 0 : core.items.get(i.item);
            parts.add(i.item.name + " " + i.amount + (have < i.amount ? " (have " + have + ")" : ""));
        }
        return parts.isEmpty() ? "nothing" : parts.toString(", ");
    }

    /**
     * The way algorithms build. All pieces have to fit when items flow through them, nothing may jam, and the pieces that take
     * items over from what stands already are laid last, once the rest is up. Otherwise nothing is placed.
     * @return why not, null when it is queued
     */
    static @Nullable String order(Seq<BuildPlan> plans, boolean front, String by, @Nullable String key){
        return order(plans,front,by,key,false);
    }

    static @Nullable String order(Seq<BuildPlan> plans, boolean front, String by, @Nullable String key, boolean urgent){
        // A rejected competing quote cannot trigger removal at our site.
        if(!urgent) try{Auto.board.works.check(plans,by);}catch(CmdError e){return e.getMessage();}
        if(Auto.board.clearance.defer(plans)) return "waiting for site clearance, replan after removal";
        Seq<BuildPlan> ok = new Seq<>();
        String no = null;
        boolean flows = false;
        for(BuildPlan p : plans){
            Slice.breathe();
            flows |= Flow.carrier(p.block);
            String w = whyNot(p.block, p.x, p.y, p.rotation, ok, by,null,urgent);
            if(w == null) ok.add(p);
            else if(no == null) no = p.block.name + "@" + p.x + "," + p.y + ": " + w;
        }
        if(ok.isEmpty()) return no == null ? "nothing to build" : no;
        Seq<BuildPlan> join = new Seq<>();
        if(flows){
            if(no != null) return "without all pieces it would spill, " + no;
            String jam = Flow.jam(ok, join);
            if(jam != null) return jam;
        }
        if(urgent) Auto.board.works.preempt(ok,by);
        else try{Auto.board.works.check(ok,by);}catch(CmdError e){return e.getMessage();}
        if(join.any() && join.size < ok.size){
            ok.removeAll(join);
            Pilot.last.add(new Pilot.Last(ok.copy(), join, by, key));
        }
        commit(ok, front, by, key);
        return null;
    }

    static void commit(Seq<BuildPlan> plans, boolean front){
        commit(plans, front, asking(), null);
    }

    /** @param key what it is for, so that {@link #retract} can take back just this */
    static void commit(Seq<BuildPlan> plans, boolean front, String by, @Nullable String key){
        String tag = key == null ? by : by + "\t" + key;
        if(player.dead()){
            for(BuildPlan p : plans){
                BuildPlan c = p.copy();
                own(c, tag);
                Pilot.waiting.add(c);
            }
            return;
        }
        Unit u = player.unit();
        if(!u.canBuild()) throw new CmdError("the unit you control (" + u.type.name + ") can't build");
        if(front) for(int i = plans.size - 1; i >= 0; i--) add(u, plans.get(i), false, tag);
        else for(BuildPlan p : plans) add(u, p, true, tag);
    }

    private static void add(Unit u, BuildPlan p, boolean tail, String tag){
        if(routed.getOrDefault(p, session) != session) return;
        BuildPlan c = p.copy();
        own(c, tag);
        if(!c.breaking && c.block != null){
            if(foreign(c, tag.split("\t")[0]) != null) return;
            if(!over && world.build(c.x, c.y) != null) swaps.put(c, true);
            //what a person queued stays
            if(!over) for(BuildPlan q : u.plans) if(!q.breaking && q.block != null && owner(q) == null && overlap(c.block, c.x, c.y, q.block, q.x, q.y)) return;
            //same as the game does when a plan is dropped on top of another one it can replace
            var it = u.plans.iterator();
            while(it.hasNext()){
                BuildPlan q = it.next();
                if(!q.breaking && q.block != null && overlap(c.block, c.x, c.y, q.block, q.x, q.y)) it.remove();
            }
            c.block.onNewPlan(c);
        }
        u.addBuild(c, tail);
    }

    // ---- belts and pipes ----

    static @Nullable BuildPlan queuedBelt(int x, int y){
        if(player.dead()) return null;
        for(BuildPlan p : player.unit().plans) if(!p.breaking && p.x == x && p.y == y && isBelt(p.block)) return p;
        return null;
    }

    static Block bridgeOf(Block b){
        if(b instanceof Conveyor c) return c.bridgeReplacement;
        if(b instanceof Conduit c) return c.bridgeReplacement;
        if(b instanceof Duct d) return d.bridgeReplacement;
        return null;
    }

    static Block junctionOf(Block b){
        if(b instanceof Conveyor c) return c.junctionReplacement;
        if(b instanceof Conduit c) return c.junctionReplacement;
        return null;
    }

    static boolean isBelt(Block b){
        return b instanceof Conveyor || b instanceof Conduit || b instanceof Duct;
    }

    static class Route{
        Seq<BuildPlan> plans = new Seq<>();
        int length, bridges, junctions;
        float cost;
    }

    static final int CONV = 0, BRIDGE_OUT = 1, JUNC = 2;

    /** Lines gather beside each other. Only what a belt faces gets its goods, so different goods may lie side by side. */
    static final boolean bundles = !Boolean.getBoolean("claudectl.loose");

    /** A ruin under deconstruction temporarily has our team. It is neither
     * an endpoint nor a source of goods for the line we are planning. */
    private static @Nullable Building allied(Building b){
        return b != null && b.team == player.team() ? SiteClearance.standing(b) : null;
    }

    /**
     * Cheapest way for a belt from one place to another. Goes around obstacles, crosses other belts with junctions and
     * jumps with bridges when those are available. from/to may be a free tile or a building.
     */
    static Route route(Block belt, int fx, int fy, int tx, int ty, Seq<BuildPlan> blocked, @Nullable Item carry){
        return route(belt, fx, fy, tx, ty, blocked, carry, Float.MAX_VALUE);
    }

    /** What a search for a way writes down, kept for the next one: clearing it anew costs more than most searches. */
    private static class Marks{
        float[] best = {};
        int[] parent = {};
        final IntSeq used = new IntSeq();

        void need(int n){
            if(best.length < n){
                best = new float[n];
                parent = new int[n];
                Arrays.fill(best, Float.MAX_VALUE);
            }else for(int i = 0; i < used.size; i++) best[used.items[i]] = Float.MAX_VALUE;
            used.clear();
        }
    }

    private static final ThreadLocal<Marks> marks = ThreadLocal.withInitial(Marks::new);

    /** @param most give up beyond this cost, instead of looking all over the map */
    static Route route(Block belt, int fx, int fy, int tx, int ty, Seq<BuildPlan> blocked, @Nullable Item carry, float most){
        return search(belt, fx, fy, tx, ty, blocked, carry, most, null);
    }

    /** how far beside the first line the tidying up looks */
    static final int aside = 5;

    /**
     * The same line tucked in: the first search says where it goes, this one looks only right beside it and prices the open
     * ground so high that the line follows every wall into its dents, unless ore lies there. A dent that is deeper than wide
     * is left alone, going in and out again would take more ground than it saves.
     */
    static Route neat(Block belt, int fx, int fy, int tx, int ty, Seq<BuildPlan> blocked, @Nullable Item carry, Route rough){
        if(!tuck || rough.plans.size < 4) return rough;
        int w = world.width(), h = world.height();
        boolean[] near = new boolean[w * h];
        for(BuildPlan p : rough.plans) for(int x = Math.max(0, p.x - aside); x <= Math.min(w - 1, p.x + aside); x++) for(int y = Math.max(0, p.y - aside); y <= Math.min(h - 1, p.y + aside); y++) near[x + y * w] = true;
        try{
            Route r = search(belt, fx, fy, tx, ty, blocked, carry, Float.MAX_VALUE, near);
            return r.bridges <= rough.bridges && r.length <= rough.length * 1.35f + 6 ? r : rough;
        }catch(CmdError e){
            return rough;
        }
    }

    static boolean tuck = !Boolean.getBoolean("claudectl.notuck"), pure = !Boolean.getBoolean("claudectl.mixes");

    /** @param strip only these tiles, and then tight along what stands there; null for the whole map */
    private static Route search(Block belt, int fx, int fy, int tx, int ty, Seq<BuildPlan> blocked, @Nullable Item carry, float most, @Nullable boolean[] strip){
        final boolean snug = strip != null;
        String av = available(belt);
        if(av != null) throw new CmdError(av);
        if(!isBelt(belt) || belt.size != 1) throw new CmdError(belt.name + " isn't a belt or pipe that can be routed");
        int w = world.width(), h = world.height();
        Building src = allied(world.build(fx, fy)), dst = allied(world.build(tx, ty));
        if(world.tile(fx, fy) == null || world.tile(tx, ty) == null) throw new CmdError("outside the map");

        Block bridge = bridgeOf(belt), junction = junctionOf(belt);
        if(bridge != null && (available(bridge) != null || !pays(bridge, 2))) bridge = null;
        if(junction != null && available(junction) != null) junction = null;
        int range = bridge instanceof ItemBridge ib ? ib.range : bridge instanceof DirectionBridge db ? db.range : 0;

        //0 unknown, 1 free, 2 blocked
        byte[] free = new byte[w * h];
        IntSet blockedTiles = new IntSet();
        if(blocked != null) for(BuildPlan p : blocked) if(p.block != null)
            for(int x = lo(p.block, p.x); x <= hi(p.block, p.x); x++) for(int y = lo(p.block, p.y); y <= hi(p.block, p.y); y++) blockedTiles.add(x + y * w);
        if(!player.dead()) for(BuildPlan p : player.unit().plans) if(!p.breaking && p.block != null)
            for(int x = lo(p.block, p.x); x <= hi(p.block, p.x); x++) for(int y = lo(p.block, p.y); y <= hi(p.block, p.y); y++) blockedTiles.add(x + y * w);

        final IntIntMap waiting = new IntIntMap();
        if(bundles && !player.dead()) for(BuildPlan p : player.unit().plans) if(!p.breaking && p.block != null && isBelt(p.block)) waiting.put(p.x + p.y * w, p.rotation);

        Marks mk = marks.get();
        mk.need(w * h * 4 * 3);
        float[] best = mk.best;
        int[] parent = mk.parent;
        PriorityQueue<long[]> open = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));

        Seq<int[]> starts = new Seq<>();
        if(src != null){
            if(isBelt(src.block)) starts.add(new int[]{src.tile.x + Geometry.d4x(src.rotation), src.tile.y + Geometry.d4y(src.rotation)});
            else for(Point2 e : Edges.getEdges(src.block.size)){
                int x = src.tile.x + e.x, y = src.tile.y + e.y;
                starts.add(new int[]{x, y});
            }
        }else starts.add(new int[]{fx, fy});

        final Block fb = bridge, fj = junction;
        final String me = asking();
        final Building fdst = dst, fsrc = src;
        //which goods, when nobody said it: what the source holds
        final long bits = carry != null ? Flow.bit(carry) : !belt.hasItems || !pure || src == null ? 0 : Gives.now().carries(src);
        final Gives gives = pure && belt.hasItems && bits != 0 ? Gives.now() : null;
        final int near = dst == null ? 0 : Math.abs(dst.tile.x - tx) + Math.abs(dst.tile.y - ty) + dst.block.size + 1;
        class S{
            boolean free(int x, int y){
                if(x < 0 || y < 0 || x >= w || y >= h) return false;
                int i = x + y * w;
                if(snug && !strip[i]) return false;
                if(free[i] == 0){
                    Tile t = world.rawTile(x, y);
                    boolean ok = !blockedTiles.contains(i) && SiteClearance.space(t) &&
                        !Auto.board.works.occupied(x,y) && (over || !DefenseSafety.blocked(DefenseSafety.Use.supply,x,y)) &&
                        (t.build == null ? Build.validPlaceIgnoreUnits(belt, player.team(), x, y, 0, true, true) :
                            survey(belt, x, y, 0, null) == null);
                    free[i] = (byte)(ok ? 1 : 2);
                }
                return free[i] == 1;
            }

            /** What has no business on this line but would run into it here. */
            boolean dirty(int x, int y, int d){
                return gives != null && gives.into(x, y, d, bits) != 0;
            }

            /** The end of a bridge gives to every side but the one it comes from, so to a belt that passes there too. */
            float leak(int x, int y, int d){
                if(gives != null) return gives.leaks(fb, x, y, d, bits, fdst) ? Float.POSITIVE_INFINITY : 0f;
                float c = 0;
                for(int o = 0; o < 4; o++){
                    if(o == (d + 2) % 4) continue;
                    Building n = allied(world.build(x + Geometry.d4x(o), y + Geometry.d4y(o)));
                    if(n != null && n != fdst && isBelt(n.block) && n.rotation != (o + 2) % 4) c += 40f;
                }
                return c;
            }

            float extra(int x, int y){
                // Prefer another ordinary way in. Even the last lane remains
                // usable if all alternatives are blocked or much longer.
                float c = IntakeReserve.enabled && carry!=null && fdst instanceof mindustry.world.blocks.storage.StorageBlock.StorageBuild &&
                    Auto.board.supply.approach.avoids(carry,x,y) ? 6f : 0;
                Tile t = world.rawTile(x, y);
                if(t.overlay().itemDrop != null) c += snug ? 2.5f : 0.4f;
                for(int d = 0; d < 4; d++){
                    Building n = allied(world.build(x + Geometry.d4x(d), y + Geometry.d4y(d)));
                    if(n == null || n == fsrc || n == fdst) continue;
                    //something else would spill into this belt
                    if(isBelt(n.block) && n.rotation == (d + 2) % 4) c += gives != null ? 0f : 15f;
                    //belts side by side are hard to change later and easy to get wrong
                    else if(isBelt(n.block)) c += 1.2f;
                    else if(gives != null) continue;
                    else if(n.block instanceof Drill dr && (carry == null || ((Drill.DrillBuild)n).dominantItem != carry)) c += carry == null ? 6f : 120f; //it puts its ore into everything beside it
                    //it pushes what it holds into everything beside it
                    else if(n.block instanceof Router) c += 40f;
                    else if(n.block instanceof GenericCrafter g) c += carry != null && g.outputItem != null && g.outputItem.item != carry ? 120f : 6f;
                    else if(n.block instanceof ItemBridge) c += 6f;
                }
                return c;
            }

            /**
             * What it costs to run in this direction there: beside a line of ours that goes the same way nothing, along a wall a
             * little, across the open most. So lines gather into bundles by themselves and leave the ground between them whole.
             */
            float loose(int x, int y, int d){
                if(!bundles) return 0f;
                int tied = 0;
                boolean edge = false;
                for(int o = 1; o <= 3; o += 2){
                    int nx = x + Geometry.d4x((d + o) % 4), ny = y + Geometry.d4y((d + o) % 4);
                    Tile t = world.tile(nx, ny);
                    // An abandoned factory is not an edge to hug. Its
                    // solid flag also disappears when the crew removes it.
                    Building n = t == null ? null : SiteClearance.standing(t.build);
                    if(t == null || t.build == null && t.solid() || snug && n != null && n != fsrc && n != fdst && !isBelt(n.block)){
                        edge = true;
                        continue;
                    }
                    if(n != null && n != fsrc && n != fdst && n.team == player.team() && n.rotation == d && isBelt(n.block)) tied++;
                    else if(n == null){
                        if(waiting.get(nx + ny * w, -1) == d) return 0f;
                    }
                }
                //extra() counts every belt beside it as a nuisance
                return tied > 0 ? -1.2f * tied : snug ? edge ? 0f : 1.5f : edge ? 0.25f : 0.6f;
            }

            boolean crossable(int x, int y, int d){
                Building b = SiteClearance.standing(world.build(x, y));
                BuildPlan q = b == null && x >= 0 && y >= 0 && x < w && y < h && blockedTiles.contains(x + y * w) ? queuedBelt(x, y) : null;
                if(q != null && (me.equals(owner(q)) || me.equals("cmd") && over) && junctionOf(q.block) == fj && (q.rotation - d) % 2 != 0){
                    //a queued belt that runs straight on through this tile
                    BuildPlan back = queuedBelt(x - Geometry.d4x(q.rotation), y - Geometry.d4y(q.rotation)), front = queuedBelt(x + Geometry.d4x(q.rotation), y + Geometry.d4y(q.rotation));
                    return back != null && front != null && back.rotation == q.rotation && front.rotation != (q.rotation + 2) % 4;
                }
                if(b == null || b == fdst || b == fsrc || b.team != player.team() || blockedTiles.contains(x + y * w)) return false;
                //somebody else's belt is a wall: a crossing changes what can be joined to it
                if(!ours(b, me)) return false;
                if(b.block == fj) return true;
                if(!isBelt(b.block) || junctionOf(b.block) != fj || (b.rotation - d) % 2 == 0) return false;
                Building back = allied(b.nearby((b.rotation + 2) % 4)), front = allied(b.nearby(b.rotation));
                return back != null && front != null && (isBelt(back.block) ? back.rotation == b.rotation : back.block == fj) && (!isBelt(front.block) || front.rotation != (b.rotation + 2) % 4);
            }

            int id(int x, int y, int d, int k){
                return ((x + y * w) * 4 + d) * 3 + k;
            }

            /** no way is shorter than this, so what lies on the way there is looked at first */
            float ahead(int pos){
                return Math.max(0, Math.abs(pos % w - tx) + Math.abs(pos / w - ty) - near);
            }

            void push(int id, float c, int par){
                if(c < best[id] && c < Float.POSITIVE_INFINITY){
                    if(best[id] == Float.MAX_VALUE) mk.used.add(id);
                    best[id] = c;
                    parent[id] = par;
                    open.add(new long[]{(long)((c + ahead(id / 12)) * 1000), id});
                }
            }
        }
        S s = new S();

        for(int[] st : starts){
            if(!s.free(st[0], st[1])) continue;
            for(int d = 0; d < 4; d++) if(!s.dirty(st[0], st[1], d)) s.push(s.id(st[0], st[1], d, CONV), 1f + s.extra(st[0], st[1]) + s.loose(st[0], st[1], d), -1);
            float beside = s.extra(st[0], st[1]);
            if(bridge != null) for(int d = 0; d < 4; d++) if(!s.dirty(st[0], st[1], d)) for(int k = 2; k <= range; k++){
                int bx = st[0] + Geometry.d4x(d) * k, by = st[1] + Geometry.d4y(d) * k;
                if(s.free(bx, by)) s.push(s.id(bx, by, d, BRIDGE_OUT), 8f + k * 0.5f + beside + s.leak(bx, by, d), -2 - (st[0] + st[1] * w));
            }
        }
        if(open.isEmpty()) throw new CmdError("the start " + fx + "," + fy + " has no free tile to lay a " + belt.name + (src == null ? ": " + survey(belt, fx, fy, 0, blocked) : " next to it"));

        int goal = -1, turns = 0;
        while(!open.isEmpty()){
            long[] top = open.poll();
            int id = (int)top[1];
            float c = best[id];
            if((long)((c + s.ahead(id / 12)) * 1000) < top[0]) continue;
            if((++turns & 63) == 0) Slice.breathe();
            if(top[0] > most * 1000.0) break;
            int k = id % 3, d = (id / 3) % 4, pos = id / 12, x = pos % w, y = pos / w;
            int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d);

                if(dst == null ? (x == tx && y == ty && k != JUNC) : world.build(nx, ny) == dst && enters(dst, nx, ny, d) && CoreHub.permitted(dst,carry,x,y,d)){
                goal = id;
                break;
            }
            if(s.free(nx, ny)){
                float e = s.extra(nx, ny);
                if(k == JUNC || k == BRIDGE_OUT){
                    //straight on after a jump keeps the output clean
                    for(int nd = 0; nd < 4; nd++) if(nd != (d + 2) % 4 && !s.dirty(nx, ny, nd)) s.push(s.id(nx, ny, nd, CONV), c + 1f + e + s.loose(nx, ny, nd) + (nd == d ? 0 : 0.3f), id);
                }else{
                    for(int nd = 0; nd < 4; nd++) if(nd != (d + 2) % 4 && !s.dirty(nx, ny, nd)) s.push(s.id(nx, ny, nd, CONV), c + 1f + e + s.loose(nx, ny, nd) + (nd == d ? 0 : 0.3f), id);
                }
                if(fb != null && k != JUNC){
                    //its first end stands here and takes in what the neighbours give away
                    c += e;
                    for(int bd = 0; bd < 4; bd++){
                        if(bd == (d + 2) % 4 || s.dirty(nx, ny, bd)) continue;
                        for(int r = 2; r <= range; r++){
                            int bx = nx + Geometry.d4x(bd) * r, by = ny + Geometry.d4y(bd) * r;
                            if(s.free(bx, by)) s.push(s.id(bx, by, bd, BRIDGE_OUT), c + 8f + r * 0.5f + s.extra(bx, by) + s.leak(bx, by, bd), id);
                        }
                    }
                }
            }else if(fj != null && s.crossable(nx, ny, d)){
                s.push(s.id(nx, ny, d, JUNC), c + 2.5f, id);
            }
        }
        if(goal < 0) throw new CmdError("no way to lay " + belt.name + " from " + fx + "," + fy + " to " + tx + "," + ty + (fb == null ? " (no bridge researched)" : ""));

        //walk back
        IntSeq chain = new IntSeq();
        int cur = goal, startBridge = -1;
        while(true){
            chain.add(cur);
            int p = parent[cur];
            if(p <= -2){
                startBridge = -2 - p;
                break;
            }
            if(p == -1) break;
            cur = p;
        }
        chain.reverse();
        Route r = new Route();
        r.cost = best[goal];
        for(int i = 0; i < chain.size; i++){
            int id = chain.get(i), k = id % 3, d = (id / 3) % 4, pos = id / 12, x = pos % w, y = pos / w;
            if(k == CONV) r.plans.add(new BuildPlan(x, y, d, belt));
            else if(k == JUNC){
                Building existing = allied(world.build(x, y));
                if(existing == null || existing.block != fj) r.plans.add(new BuildPlan(x, y, 0, fj));
                r.junctions++;
            }else{
                int bx, by;
                if(i == 0){
                    bx = startBridge % w;
                    by = startBridge / w;
                }else{
                    int pid = chain.get(i - 1), pd = (pid / 3) % 4, pp = pid / 12;
                    bx = pp % w + Geometry.d4x(pd);
                    by = pp / w + Geometry.d4y(pd);
                }
                r.plans.add(new BuildPlan(bx, by, d, fb, new Point2(x - bx, y - by)));
                r.plans.add(new BuildPlan(x, y, d, fb));
                r.bridges++;
            }
        }
        r.length = r.plans.size;
        for(BuildPlan p : r.plans) routed.put(p, session);
        return r;
    }

    /** Whether something moving in direction d into tile x,y can enter that building. */
    static boolean enters(Building b, int x, int y, int d){
        if(isBelt(b.block)) return b.rotation != (d + 2) % 4;
        return true;
    }

    // ---- mining ----

    static class Mine{
        Seq<BuildPlan> drills = new Seq<>(), belt = new Seq<>();
        int ore, bx1, by1, bx2, by2, ex, ey;
        Route route;
        float score;
        boolean vertical;
    }

    static int oreCount(Drill d, int x, int y, Item item){
        ObjectIntMap<Item> m = new ObjectIntMap<>();
        for(int cx = lo(d, x); cx <= hi(d, x); cx++) for(int cy = lo(d, y); cy <= hi(d, y); cy++){
            Tile t = world.tile(cx, cy);
            if(t != null && d.canMine(t)) m.increment(d.getDrop(t));
        }
        int mine = m.get(item, 0);
        if(mine == 0) return 0;
        for(Item o : m.keys()){
            if(o == item) continue;
            //the game prefers normal items over low priority ones (sand), then the larger count
            if(item.lowPriority && !o.lowPriority) return 0;
            if(!o.lowPriority && m.get(o) >= mine) return 0;
        }
        return mine;
    }

    /** Whether a drill there would put its ore into something that is meant for something else. */
    static boolean spills(Drill drill, int x, int y, Item item){
        if(pure) return Gives.now().spoils(drill, x, y, Flow.bit(item), null);
        for(Point2 e : Edges.getEdges(drill.size)){
            Building b = allied(world.build(x + e.x, y + e.y));
            if(b == null) continue;
            //a bridge takes in what lies beside its first end, a junction hands it across to somebody else
            if(b.block instanceof Junction || b instanceof ItemBridge.ItemBridgeBuild i && i.link >= 0 && world.tile(i.link) != null){
                if(b.block instanceof Junction || !b.items.has(item)) return true;
                continue;
            }
            if(!(isBelt(b.block) && b.block.hasItems || b.block instanceof Router)) continue;
            //what lies on it tells, and what the drills beside it dig; one that is still empty belongs to somebody too
            if(b.items.has(item)) continue;
            boolean same = false;
            if(!b.items.any()) for(Building o : b.proximity) same |= allied(o) instanceof Drill.DrillBuild d && d.dominantItem == item;
            if(!same) return true;
        }
        return false;
    }

    /** Whether a machine there would push its product into something that stands beside it already: machines give to whatever takes it, belts, bridge ends and junctions alike. */
    static boolean pushes(Block machine, int x, int y){
        if(pure) return Gives.now().spoils(machine, x, y, machine instanceof GenericCrafter g && g.outputItem != null ? Flow.bit(g.outputItem.item) : -1L, null);
        for(Point2 e : Edges.getEdges(machine.size)){
            Building b = allied(world.build(x + e.x, y + e.y));
            if(b == null) continue;
            if(b.block instanceof Junction || b.block instanceof Router || b instanceof ItemBridge.ItemBridgeBuild i && i.link >= 0 && world.tile(i.link) != null) return true;
            //a belt that runs straight at the machine takes nothing from it
            if(isBelt(b.block) && b.block.hasItems){
                Building front = SiteClearance.standing(b.nearby(b.rotation));
                Tile f = world.tile(b.tile.x + Geometry.d4x(b.rotation), b.tile.y + Geometry.d4y(b.rotation));
                if(front != null || f == null || f.x < lo(machine, x) || f.x > hi(machine, x) || f.y < lo(machine, y) || f.y > hi(machine, y)) return true;
            }
        }
        return false;
    }

    /** Whether something beside that tile would put other goods onto a belt there: another ore's drill, a router. */
    private static boolean taints(int x, int y, Item item){
        if(pure) return Gives.now().into(x, y, -1, Flow.bit(item)) != 0;
        for(int d = 0; d < 4; d++){
            Building b = allied(world.build(x + Geometry.d4x(d), y + Geometry.d4y(d)));
            if(b == null) continue;
            if(b instanceof Drill.DrillBuild o ? o.dominantItem != item : b.block instanceof Router || b.block instanceof GenericCrafter || isBelt(b.block) && b.rotation == (d + 2) % 4) return true;
        }
        return false;
    }

    /** Rows of drills on both sides of a belt, then a route from the belt to the destination. */
    static Mine mine(Item item, Drill drill, Block belt, int count, int nearX, int nearY, int radius, int tx, int ty){
        return mine(item, drill, belt, count, nearX, nearY, radius, tx, ty, null);
    }

    /** @param not planned already, to be kept clear of */
    static Mine mine(Item item, Drill drill, Block belt, int count, int nearX, int nearY, int radius, int tx, int ty, @Nullable Seq<BuildPlan> not){
        IntSet shut = new IntSet();
        if(not != null) for(BuildPlan p : not) if(p.block != null) for(int x = lo(p.block, p.x); x <= hi(p.block, p.x); x++) for(int y = lo(p.block, p.y); y <= hi(p.block, p.y); y++) shut.add(x + y * world.width());
        String av = available(drill);
        if(av != null) throw new CmdError(av);
        if(item.hardness > drill.tier) throw new CmdError(drill.name + " is too weak for " + item.name + " (hardness " + item.hardness + ", tier " + drill.tier + ")");
        int s = drill.size, w = world.width(), h = world.height();
        int x0 = Math.max(0, nearX - radius), x1 = Math.min(w - 1, nearX + radius), y0 = Math.max(0, nearY - radius), y1 = Math.min(h - 1, nearY + radius);

        //ore count per anchor, -1 = can't stand there
        int W = x1 - x0 + 1, H = y1 - y0 + 1;
        int[] val = new int[W * H];
        boolean[] beltOk = new boolean[W * H];
        for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++){
            int i = (x - x0) + (y - y0) * W;
            Tile t = world.rawTile(x, y);
            if((i & 31) == 0) Slice.breathe();
            beltOk[i] = !shut.contains(x + y * w) && SiteClearance.space(t) && survey(belt, x, y, 0, null) == null && !taints(x, y, item);
            int o = oreCount(drill, x, y, item);
            boolean clear = true;
            if(shut.size > 0 && o > 0) for(int cx = lo(drill, x); cx <= hi(drill, x); cx++) for(int cy = lo(drill, y); cy <= hi(drill, y); cy++) clear &= !shut.contains(cx + cy * w);
            if(clear && o > 0) clear = !spills(drill, x, y, item);
            val[i] = clear && o >= Math.max(1, s * s / 2) && survey(drill, x, y, 0, null) == null ? o : 0;
        }

        int maxRows = Math.max(1, (count + 1) / 2 + 2);
        Seq<Mine> found = new Seq<>();
        for(int o = 0; o < 2; o++){
            boolean vert = o == 0;
            int A = vert ? W : H, L = vert ? H : W; // A across the belt, L along it
            for(int a = 0; a < A; a++){
                int right = a + 1 + (s - 1) / 2, left = a - 1 - s / 2;
                Mine bestHere = null;
                Slice.breathe();
                for(int st = 0; st < L; st++){
                    int ore = 0, n = 0;
                    Seq<int[]> picks = new Seq<>();
                    int end = st;
                    for(int row = 0; row < maxRows && n < count; row++){
                        int along = st + row * s + (s - 1) / 2; //anchor of this row
                        int last = st + row * s + s - 1;
                        if(last >= L) break;
                        boolean ok = true;
                        for(int b = st + row * s; b <= last; b++) if(!beltOk[vert ? a + b * W : b + a * W]) ok = false;
                        if(!ok) break;
                        boolean any = false;
                        for(int side : new int[]{right, left}){
                            if(side < 0 || side >= A || n >= count) continue;
                            int v = val[vert ? side + along * W : along + side * W];
                            if(v > 0){
                                ore += v;
                                n++;
                                any = true;
                                picks.add(vert ? new int[]{x0 + side, y0 + along} : new int[]{x0 + along, y0 + side});
                            }
                        }
                        if(any) end = last;
                        else if(row == 0) break;
                    }
                    if(n == 0) continue;
                    float score = ore - (end - st + 1) * 0.25f;
                    float cx = x0 + (vert ? a : (st + end) / 2f), cy = y0 + (vert ? (st + end) / 2f : a);
                    score -= (Math.abs(cx - tx) + Math.abs(cy - ty)) * 0.12f;
                    if(bestHere == null || score > bestHere.score){
                        Mine m = new Mine();
                        m.score = score;
                        m.ore = ore;
                        m.vertical = vert;
                        if(vert){
                            m.bx1 = m.bx2 = x0 + a;
                            m.by1 = y0 + st;
                            m.by2 = y0 + end;
                        }else{
                            m.by1 = m.by2 = y0 + a;
                            m.bx1 = x0 + st;
                            m.bx2 = x0 + end;
                        }
                        for(int[] p : picks) m.drills.add(new BuildPlan(p[0], p[1], 0, drill));
                        bestHere = m;
                    }
                }
                if(bestHere != null) found.add(bestHere);
            }
        }
        if(found.isEmpty()) throw new CmdError("no spot within " + radius + " tiles of " + nearX + "," + nearY + " where " + drill.name + " could dig " + item.name + " beside a belt");
        found.sort(m -> -m.score);

        Mine best = null;
        float bestValue = Float.NEGATIVE_INFINITY;
        String lastErr = null;
        for(int i = 0; i < Math.min(8, found.size); i++){
            Mine m = found.get(i);
            for(int flip = 0; flip < 2; flip++){
                Slow.breath();
                //flow towards the end the route starts from
                int ex = flip == 0 ? m.bx2 : m.bx1, ey = flip == 0 ? m.by2 : m.by1, dir = m.vertical ? (flip == 0 ? 1 : 3) : (flip == 0 ? 0 : 2);
                Seq<BuildPlan> line = new Seq<>();
                for(int x = m.bx1; x <= m.bx2; x++) for(int y = m.by1; y <= m.by2; y++) if(x != ex || y != ey) line.add(new BuildPlan(x, y, dir, belt));
                Seq<BuildPlan> avoid = new Seq<>(m.drills);
                avoid.addAll(line);
                if(not != null) avoid.addAll(not);
                int straight = Math.abs(ex - tx) + Math.abs(ey - ty);
                if(m.ore - straight * 0.15f - line.size * 0.05f <= bestValue) continue;
                try{
                    Route r = route(belt, ex, ey, tx, ty, avoid, item, straight * 2f + 60f);
                    float value = m.ore - r.cost * 0.15f - line.size * 0.05f;
                    if(value > bestValue){
                        bestValue = value;
                        best = m;
                        m.route = r;
                        m.ex = ex;
                        m.ey = ey;
                        m.belt = line;
                    }
                }catch(CmdError e){
                    lastErr = e.getMessage();
                }
            }
        }
        if(best == null) throw new CmdError("found ore, but " + lastErr);
        int ex = best.ex, ey = best.ey;
        Seq<BuildPlan> avoid = new Seq<>(best.drills);
        avoid.addAll(best.belt);
        if(not != null) avoid.addAll(not);
        best.route = neat(belt, ex, ey, tx, ty, avoid, item, best.route);
        return best;
    }
}
