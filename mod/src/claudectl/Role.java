package claudectl;

import arc.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** How far to go on our own account, and which places other people are working on right now. */
public enum Role{
    /** somebody plays: lend a hand, start nothing big */
    HELP,
    /** everybody else has been away for some minutes: hold and maintain, no attack, no growth */
    KEEP,
    /** it was handed over, or nobody else is here */
    ALONE;

    public static Role now = HELP;
    /** the boss said "it's yours" */
    static boolean handed;
    static final float away = 240;
    private static double setAt = -1e9;
    private static final LongMap<Double> touched = new LongMap<>();
    private static boolean listening;

    /** The steward decides; without a word from it for ten seconds it follows from who is there. */
    public static void set(Role r){
        now = r;
        setAt = state.tick;
    }

    static void tick(){
        if(state.tick - setAt < 600 && state.tick >= setAt) return;
        float q = People.quiet();
        now = handed || q == Float.POSITIVE_INFINITY ? ALONE : q > away ? KEEP : HELP;
    }

    static void reset(){
        touched.clear();
        handed = false;
        setAt = -1e9;
        now = HELP;
    }

    /** Notes where other people build, remove, set and turn things. Calling it again does nothing. */
    public static void listen(){
        if(listening) return;
        listening = true;
        Events.on(BlockBuildBeginEvent.class, e -> by(e.unit == null ? null : e.unit.getPlayer(), e.tile));
        Events.on(BlockBuildEndEvent.class, e -> by(e.unit == null ? null : e.unit.getPlayer(), e.tile));
        Events.on(ConfigEvent.class, e -> by(e.player, e.tile.tile));
        Events.on(BuildRotateEvent.class, e -> by(e.unit == null ? null : e.unit.getPlayer(), e.build.tile));
    }

    private static void by(@Nullable Player p, @Nullable Tile t){
        if(p == null || People.ours(p) || t == null || p.team() != player.team()) return;
        People.acted(p);
        int r = t.block() == null ? 0 : t.block().size / 2;
        for(int x = -r; x <= r; x++) for(int y = -r; y <= r; y++) touched.put(key(t.x + x, t.y + y), state.tick);
        if(touched.size > 4000){
            LongSeq old = new LongSeq();
            for(var e : touched) if(state.tick - e.value > 3600) old.add(e.key);
            for(int i = 0; i < old.size; i++) touched.remove(old.get(i));
        }
    }

    private static long key(int x, int y){
        return (long)x << 32 | y & 0xffffffffL;
    }

    /** Whether another person builds there or within two tiles of it, or changed something there in the last minute. */
    public static boolean busy(Block block, int x, int y){
        int x0 = Plan.lo(block, x) - 2, x1 = Plan.hi(block, x) + 2, y0 = Plan.lo(block, y) - 2, y1 = Plan.hi(block, y) + 2;
        if(touched.size > 0) for(int i = x0; i <= x1; i++) for(int j = y0; j <= y1; j++){
            Double t = touched.get(key(i, j));
            if(t != null && state.tick - t < 3600 && state.tick >= t) return true;
        }
        if(net.active()) for(Player p : Groups.player){
            if(People.ours(p) || p.dead() || p.team() != player.team()) continue;
            var q = p.unit().buildPlan();
            if(q != null && q.x >= x0 && q.x <= x1 && q.y >= y0 && q.y <= y1) return true;
        }
        return false;
    }
}
