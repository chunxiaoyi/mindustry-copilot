package claudectl;

import arc.util.*;

import java.util.concurrent.locks.*;

/**
 * Work that takes longer than a frame, done a piece at a time. It runs on a thread of its own, but only ever while the
 * game's thread stands and waits for it, so both can read and change the same things without ever meeting. The work
 * calls check() wherever it goes round for long; that is where it stops when its time is up.
 */
final class Slice{
    /** milliseconds for one piece */
    static float piece = 10f;

    private static volatile @Nullable Slice now;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition turn = lock.newCondition();
    private final Runnable work;
    @Nullable Thread thread;
    private volatile boolean mine;
    private boolean over, dropped;
    private @Nullable Throwable thrown;
    private long until;
    /** nanoseconds of the longest piece and of all together */
    long longest, all;
    int pieces;

    private static final class Dropped extends Error{
        Dropped(){
            super("dropped", null, false, false);
        }
    }

    Slice(Runnable work){
        this.work = work;
    }

    /** Goes on for one piece. Whatever the work throws comes out here. @return whether it is finished */
    boolean step(){
        return step(piece);
    }

    boolean step(float ms){
        if(over) return true;
        long start = System.nanoTime();
        until = start + (long)(ms * 1000000f);
        Slice before = now;
        lock.lock();
        try{
            now = this;
            mine = true;
            if(thread == null){
                thread = new Thread(null, this::run, "claude-control planning", 16 << 20);
                thread.setDaemon(true);
                thread.start();
            }else turn.signalAll();
            while(mine) turn.awaitUninterruptibly();
        }finally{
            now = before;
            lock.unlock();
        }
        long took = System.nanoTime() - start;
        longest = Math.max(longest, took);
        all += took;
        pieces++;
        if(thrown instanceof RuntimeException e) throw e;
        if(thrown instanceof Error e && !(e instanceof Dropped)) throw e;
        return over;
    }

    /** Nobody wants the rest any more. */
    void drop(){
        if(over || thread == null){
            over = true;
            return;
        }
        dropped = true;
        step(1f);
    }

    private void run(){
        lock.lock();
        try{
            work.run();
        }catch(Throwable t){
            thrown = t;
        }finally{
            over = true;
            mine = false;
            turn.signalAll();
            lock.unlock();
        }
    }

    /** Call this from loops that can take long. Costs next to nothing, and outside of a slice it does nothing at all. */
    static void check(){
        Slice s = now;
        if(s != null && System.nanoTime() > s.until && Thread.currentThread() == s.thread) s.rest();
    }

    private static int turns;

    /** The same for loops whose rounds are so short that even looking at the clock would show. */
    static void tick(){
        if((++turns & 63) == 0) check();
    }

    /** Where the work is right now when its time is over already, to find the loops that never look at the clock. */
    static @Nullable StackTraceElement[] late(float ms){
        Slice s = now;
        Thread t = s == null ? null : s.thread;
        return t == null || !s.mine || System.nanoTime() < s.until + (long)(ms * 1000000f) ? null : t.getStackTrace();
    }

    private void rest(){
        mine = false;
        turn.signalAll();
        while(!mine) turn.awaitUninterruptibly();
        if(dropped) throw new Dropped();
    }
}
