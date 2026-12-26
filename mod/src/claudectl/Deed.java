package claudectl;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Proof that a building is ours and still the way we left it. Written down when the game says that something we started is
 * finished, or when an algorithm sees its own settings arrive. Whoever takes down, changes or rewrites something asks first;
 * no proof, no touching. A coordinate is no proof, and neither is the game's "last touched by": turning a belt changes that.
 * All proof is void after another map, a loaded save or a new connection.
 */
public class Deed{
    private Building of;
    private Block block;
    private int rotation, set;
    private String by;
    private double at;

    private static final IntMap<Deed> deeds = new IntMap<>();
    /** construction sites our own unit opened, and for whom */
    private static final IntMap<Object[]> sites = new IntMap<>();
    // A derelict repair changes the original building's team and then
    // immediately fires build-end, without a construction site or build-begin.
    private static @Nullable Building captured;
    private static double capturedAt;
    private static final Seq<Cut> cuts = new Seq<>();

    private static class Cut{
        BuildPlan plan;
        Building of;
        String by;
        boolean begun;
    }

    /** For the diary: what our own unit builds something for. */
    static String made(Building b){
        Deed d = b == null || b.tile == null ? null : deeds.get(b.tile.pos());
        return d == null || d.by == null || d.by.equals("cmd") ? "a command" : d.by;
    }

    static void reset(){
        deeds.clear();
        sites.clear();
        captured=null;
        cuts.clear();
    }

    static void clear(){
        reset();
    }

    /** Ours from now on, as it stands. Only once the game has shown it finished or the settings as we wanted them. */
    public static void take(Building b, String by){
        if(b == null || !b.isValid() || b instanceof ConstructBuild || b.team != player.team()) return;
        Deed d = new Deed();
        d.of = b;
        d.block = b.block;
        d.rotation = b.rotation;
        d.set = settings(b);
        d.by = by;
        d.at = state.tick;
        deeds.put(b.tile.pos(), d);
    }

    /** Whether it is the very building we made, not turned, not set differently. */
    public static boolean holds(Building b){
        return why(b) == null;
    }

    /** The same, and it was built for this algorithm. */
    public static boolean holds(Building b, String by){
        return holds(b) && by.equals(deeds.get(b.tile.pos()).by);
    }

    /** What speaks against touching it, null when it is ours. */
    public static @Nullable String why(Building b){
        if(b == null || !b.isValid()) return "it isn't there any more";
        Deed d = deeds.get(b.tile.pos());
        if(d == null) return "we didn't build it, or that was before this connection or save";
        if(d.of != b || d.block != b.block || b.team != player.team()) return "something else stands there now";
        if(b.block.rotate && d.rotation != b.rotation && !(b instanceof mindustry.world.blocks.defense.turrets.BaseTurret.BaseTurretBuild)) return "somebody turned it";
        if(d.set != settings(b)) return "somebody changed its settings or links";
        return null;
    }

    /** Whom we built it for, null when it isn't ours. */
    public static @Nullable String by(Building b){
        return holds(b) ? deeds.get(b.tile.pos()).by : null;
    }

    /** Not ours any more; nobody of us touches it from now on. */
    public static void giveBack(Building b){
        if(b != null && b.tile != null) deeds.remove(b.tile.pos());
    }

    /**
     * Has our own unit take it down, if it is ours. The proof is asked for again in every frame until the work begins: once
     * somebody puts something else there, turns it or sets it, the order is withdrawn.
     * @return null when it is queued, otherwise why not
     */
    public static @Nullable String remove(Building b, String by){
        return remove(b, by, null);
    }

    /** @param key the need it is for, so that {@link Plan#retract} finds it */
    static @Nullable String remove(Building b, String by, @Nullable String key){
        String no = why(b);
        if(no != null) return no;
        if(player.dead() || !player.unit().canBuild()) return "there is no unit to take it down";
        Unit u = player.unit();
        for(BuildPlan p : u.plans) if(p.breaking && p.x == b.tile.x && p.y == b.tile.y) return null;
        Cut c = new Cut();
        c.plan = new BuildPlan(b.tile.x, b.tile.y);
        c.of = b;
        c.by = by;
        Plan.own(c.plan, key == null ? by : by + "\t" + key);
        u.addBuild(c.plan, false);
        cuts.add(c);
        return null;
    }

    static void tick(){
        if(cuts.isEmpty() || player.dead()) return;
        Unit u = player.unit();
        for(int i = cuts.size - 1; i >= 0; i--){
            Cut c = cuts.get(i);
            if(!u.plans.contains(c.plan)){
                cuts.remove(i);
                continue;
            }
            Building now = world.build(c.plan.x, c.plan.y);
            //from the first blow on the building is a construction site that remembers what stood there
            if(now instanceof ConstructBuild s && s.prevBuild != null && s.prevBuild.contains(c.of) && !s.wasConstructing){
                c.begun = true;
                continue;
            }
            if(!c.begun && holds(c.of) && now == c.of) continue;
            u.plans.remove(c.plan, true);
            cuts.remove(i);
            if(now != null) Auto.log(c.by, "wanted to take down " + c.of.block.name + "@" + c.plan.x + "," + c.plan.y + ", but " + (now == c.of ? why(now) : "something else stands there now"), "left it alone");
        }
    }

    static void init(){
        Events.on(BuildTeamChangeEvent.class, e -> {
            Building b=e.build;
            captured=null;
            if(b==null || b.tile==null) return;
            giveBack(b);
            sites.remove(b.tile.pos());
            if(e.previous==Team.derelict && player!=null && b.team==player.team() && state.rules.derelictRepair){
                captured=b;
                capturedAt=state.tick;
            }
        });
        Events.on(BlockBuildBeginEvent.class, e -> {
            captured=null;
            if(e.tile == null || e.team != player.team()) return;
            int pos = spot(e.tile);
            if(e.breaking || !ours(e.unit)){
                sites.remove(pos);
                return;
            }
            BuildPlan p = null;
            for(BuildPlan q : e.unit.plans) if(!q.breaking && q.x == Point2.x(pos) && q.y == Point2.y(pos)) p = q;
            //what we only help with belongs to the one we help
            if(p != null && p != Pilot.assistPlan) sites.put(pos, new Object[]{p.block, Plan.owner(p)});
        });
        Events.on(BlockBuildEndEvent.class, e -> {
            Building old=captured;
            captured=null;
            if(e.tile == null || player==null || e.team != player.team()) return;
            int pos = spot(e.tile);
            Object[] s = sites.remove(pos);
            if(e.breaking){
                deeds.remove(pos);
                if(ours(e.unit)) for(Cut c:cuts) if(c.plan.x==e.tile.x && c.plan.y==e.tile.y &&
                    Plan.isFor(c.plan,"econ","retire")){
                    Auto.log("econ","retired "+c.of.block.name,"removed @ "+e.tile.x+","+e.tile.y);
                    break;
                }
            }
            else if(old!=null && old==e.tile.build && capturedAt==state.tick){
                if(!ours(e.unit) || e.unit.plans.isEmpty()) return;
                BuildPlan p=e.unit.plans.first();
                String by=Plan.owner(p);
                if(by!=null && p!=Pilot.assistPlan && !p.breaking && p.block==old.block &&
                    p.x==old.tile.x && p.y==old.tile.y) take(old,by);
            }else if(s != null && e.tile.build != null && e.tile.block() == s[0]) take(e.tile.build, (String)s[1]);
        });
        Events.on(ConfigEvent.class, e -> {
            Deed d = e.tile == null || e.tile.tile == null ? null : deeds.get(e.tile.tile.pos());
            if(d == null || d.of != e.tile) return;
            //the server links a new node by itself; everything a person does ends our claim, also when they put it back
            if(People.ours(e.player) || e.player == null && state.tick - d.at < 120) Core.app.post(() -> {
                if(deeds.get(d.of.tile.pos()) == d && d.of.isValid()) d.set = settings(d.of);
            });
            else if(e.player != null) giveBack(e.tile);
        });
        Events.on(BuildRotateEvent.class, e -> {
            Deed d = e.build == null || e.build.tile == null ? null : deeds.get(e.build.tile.pos());
            if(d == null || d.of != e.build) return;
            if(ours(e.unit)) d.rotation = e.build.rotation;
            else giveBack(e.build);
        });
    }

    private static boolean ours(@Nullable Unit u){
        return u != null && player != null && (u == player.unit() || People.ours(u.getPlayer()));
    }

    private static int spot(Tile t){
        return t.build == null || t.build.tile == null ? t.pos() : t.build.tile.pos();
    }

    private static int settings(Building b){
        if(b instanceof LogicBuild l){
            int h = l.code.hashCode();
            for(LogicLink k : l.links) h += Point2.pack(k.x, k.y) * 31;
            return h;
        }
        Object c = b.config();
        if(c == null) return 0;
        if(c instanceof Object[] a){
            //links of a node come in any order
            int h = 1;
            for(Object o : a) h += Objects.hashCode(o) * 31;
            return h;
        }
        return c instanceof byte[] a ? Arrays.hashCode(a) : c instanceof int[] a ? Arrays.hashCode(a) : c.hashCode();
    }
}
