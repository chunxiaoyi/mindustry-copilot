//选址走线
package claudectl;

import arc.util.*;

import java.util.concurrent.*;

import static mindustry.Vars.*;

/**
 * A long thought that gets a few milliseconds of every frame, so that the game goes on meanwhile. It has a thread of its
 * own, but it and the game take turns and never run at the same time: whatever may be read in a command may be read here.
 * It only stops where breath() is called, so that has to stand in the long loops, and never while a list of the world's
 * is being gone through.
 */
class Slow{
    /** milliseconds of a frame it may take */
    static int share = 5;
    private static Slow now;

    private final Semaphore mine = new Semaphore(0), game = new Semaphore(0);
    private final Thread thread;
    private long until, piece, rested;
    private boolean done, dropped;
    private Throwable error;
    /** milliseconds it has worked, and the longest it went without a breath */
    float took, longest;
    /** what the longest piece was doing, for finding loops without a breath */
    String where = "";
    private String step = "start";

    private static class Dropped extends Error{
        Dropped(){
            super("", null, false, false);
        }
    }

    private Slow(Runnable think){
        thread = new Thread(null, () -> {
            mine.acquireUninterruptibly();
            try{
                if(!dropped) think.run();
            }catch(Dropped d){
                //nobody waits for it
            }catch(Throwable t){
                error = t;
            }
            done = true;
            game.release();
        }, "claude-control thinking", 16 << 20);
        thread.setDaemon(true);
        thread.start();
    }

    /** For the long loops: lets the game go on when this turn is over. Costs nothing when the game itself is thinking. */
    static void breath(){
        breath(null);
    }

    static void breath(@Nullable String step){
        if(Lane.inside()){
            Lane.breathe();
            return;
        }
        Slow s = now;
        if(s == null || Thread.currentThread() != s.thread) return;
        long t = System.nanoTime();
        s.count(t, step);
        if(t < s.until) return;
        s.game.release();
        s.mine.acquireUninterruptibly();
        if(s.dropped) throw new Dropped();
        s.piece = System.nanoTime();
        s.rested += s.piece - t;
    }

    /** A clock that stands still while it isn't its turn. */
    static long nanos(){
        Slow s = now;
        return System.nanoTime() - (s == null || Thread.currentThread() != s.thread ? 0 : s.rested);
    }

    private void count(long t, @Nullable String next){
        float ms = (t - piece) / 1000000f;
        took += ms;
        if(ms > longest){
            longest = ms;
            where = step;
        }
        piece = t;
        if(next != null) step = next;
    }

    /** One turn. @return true when it is through */
    private boolean turn(){
        now = this;
        piece = System.nanoTime();
        until = piece + share * 1000000L;
        mine.release();
        game.acquireUninterruptibly();
        now = null;
        if(done) count(System.nanoTime(), null);
        return done;
    }

    private void drop(){
        if(done) return;
        dropped = true;
        mine.release();
    }

    /** Works on the answer to one line of a batch while the game goes on, the batch waits for it. */
    static void run(Ctl.Batch b, String line, Runnable think, Runnable then){
        Slow s = new Slow(think);
        long[] frame = {System.nanoTime(), 0, 0};
        var map = state.map;
        long born = System.nanoTime();
        int[] had = {world.width(), world.height()};
        b.blocker = () -> {
            long at = System.nanoTime();
            frame[1] = Math.max(frame[1], at - frame[0]);
            frame[0] = at;
            frame[2]++;
            try{
                if(b.gone || state.isMenu() || state.map != map || world.width() != had[0] || world.height() != had[1]){
                    s.drop();
                    throw new CmdError("the match ended while this was thinking");
                }
                if(!s.turn()) return false;
                Log.info("[claude-control] @: thought for @ ms in @ frames, @ ms at once (@), longest frame @ ms, on average @ ms", line, (int)s.took, frame[2], (int)s.longest, s.where, Math.max(frame[1], System.nanoTime() - at) / 1000000, (System.nanoTime() - born) / 1000000 / Math.max(1, frame[2]));
                if(s.error instanceof CmdError e) throw e;
                if(s.error != null) throw new RuntimeException(s.error);
                then.run();
            }catch(CmdError e){
                b.failed = true;
                b.print("✗ " + line + "\n   " + e.getMessage());
            }catch(Throwable t){
                b.failed = true;
                Throwable c = s.error != null ? s.error : t;
                Log.err("[claude-control] " + line, c);
                b.print("✗ " + line + "\n   internal error: " + c);
            }
            return true;
        };
    }
}
