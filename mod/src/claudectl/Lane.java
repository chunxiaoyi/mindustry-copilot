package claudectl;

import java.util.concurrent.*;

/**
 * One long search next to everything else, in small bites. It has a thread of its own, yet runs only while whoever gives it a
 * bite waits for it, so it never touches the game at the same time as the game itself. Unlike a thought in {@link Slice} it
 * doesn't keep the other algorithms from their rounds. {@link Slice#breathe()} works in it as anywhere else.
 */
class Lane{
    private static class Dropped extends Error{
        Dropped(){
            super(null, null, false, false);
        }
    }

    /** what a search may take of one tick */
    static long bite = 1_500_000;

    private static final Semaphore go = new Semaphore(0), back = new Semaphore(0);
    private static Thread worker;
    private static Runnable job;
    private static volatile boolean busy, drop;
    private static volatile long until;
    /** the longest time one bite took, and what all of them took together */
    static long worst, spent;
    /** where the last bite got stuck that took much too long */
    static String at;

    static boolean busy(){
        return busy;
    }

    /** whose search runs, or ran last */
    static Object owner;

    /** Begins something new; what was still going on is forgotten. */
    static void start(Object who, Runnable r){
        cancel();
        if(worker == null){
            worker = new Thread(Lane::loop, "claude-control searching");
            worker.setDaemon(true);
            worker.start();
        }
        job = r;
        owner = who;
        busy = true;
    }

    private static void loop(){
        for(;;){
            go.acquireUninterruptibly();
            try{
                job.run();
            }catch(Dropped ignored){
            }catch(Throwable t){
                arc.util.Log.err("[claude-control] search", t);
            }
            busy = false;
            back.release();
        }
    }

    /** Lets it go on for a moment and waits for it. */
    static void work(){
        if(!busy) return;
        long t = System.nanoTime();
        until = t + bite;
        go.release();
        try{
            if(!back.tryAcquire(6, TimeUnit.MILLISECONDS)){
                for(StackTraceElement e : worker.getStackTrace()) if(e.getClassName().startsWith("claudectl.")){
                    at = e.getClassName().substring(10) + "." + e.getMethodName() + ":" + e.getLineNumber();
                    break;
                }
                back.acquireUninterruptibly();
            }
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            back.acquireUninterruptibly();
        }
        t = System.nanoTime() - t;
        spent += t;
        worst = Math.max(worst, t);
    }

    static void cancel(){
        if(!busy) return;
        drop = true;
        while(busy){
            until = 0;
            go.release();
            back.acquireUninterruptibly();
        }
        drop = false;
    }

    static boolean inside(){
        return worker != null && Thread.currentThread() == worker;
    }

    static void breathe(){
        if(System.nanoTime() < until && !drop) return;
        back.release();
        go.acquireUninterruptibly();
        if(drop) throw new Dropped();
    }
}
