package claudectl;

import java.util.concurrent.*;

/**
 * Long thinking in small bites: it runs on a thread of its own, but only while the game waits for it, so nothing ever
 * happens at the same time. Whoever thinks calls {@link #breathe()} in the inner loops.
 */
public class Slice{
    static class Dropped extends Error{
        Dropped(){
            super(null, null, false, false);
        }
    }

    private static final Semaphore go = new Semaphore(0), back = new Semaphore(0);
    private static Thread worker;
    private static Runnable job;
    private static volatile boolean busy, drop;
    private static volatile long until;

    static boolean busy(){
        return busy;
    }

    /** Whether the caller is an algorithm's round. */
    static boolean inside(){
        return worker != null && Thread.currentThread() == worker;
    }

    static void start(Runnable r){
        finish();
        if(worker == null){
            worker = new Thread(Slice::loop, "claude-control thinking");
            worker.setDaemon(true);
            worker.start();
        }
        job = r;
        busy = true;
    }

    private static void loop(){
        for(;;){
            go.acquireUninterruptibly();
            try{
                job.run();
            }catch(Dropped ignored){
            }
            busy = false;
            back.release();
        }
    }

    /** Lets it think for about this long. */
    static void work(long nanos){
        if(!busy) return;
        until = System.nanoTime() + nanos;
        at = null;
        long cpu = used();
        go.release();
        try{
            if(nanos < 50_000_000 && !back.tryAcquire(6, TimeUnit.MILLISECONDS)){
                StackTraceElement[] st = worker.getStackTrace();
                back.acquireUninterruptibly();
                //what the machine or Java itself took meanwhile is not ours
                if(used() - cpu > 6_000_000){
                    String in = null;
                    for(StackTraceElement e : st) if(e.getClassName().startsWith("claudectl.")){
                        in = (in == null ? "" : in + " < ") + e.getClassName().substring(10) + "." + e.getMethodName() + ":" + e.getLineNumber();
                        if(in.length() > 90) break;
                    }
                    at = in;
                }
            }else if(nanos >= 50_000_000) back.acquireUninterruptibly();
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            back.acquireUninterruptibly();
        }
        took = cpu < 0 ? System.nanoTime() - until + nanos : used() - cpu;
    }

    /** where the last bite got stuck, when it took much too long */
    static String at;
    /** what the last bite cost, in time of its own thread */
    static long took;
    private static final java.lang.management.ThreadMXBean clock = java.lang.management.ManagementFactory.getThreadMXBean();

    private static long used(){
        return worker == null || !clock.isThreadCpuTimeSupported() ? -1 : clock.getThreadCpuTime(worker.getId());
    }

    static void finish(){
        if(Thread.currentThread() == worker) return;
        while(busy) work(Long.MAX_VALUE / 4);
    }

    /** The world is another one, or somebody switched it off: forget the thought. */
    static void cancel(){
        if(!busy || Thread.currentThread() == worker) return;
        drop = true;
        while(busy) work(0);
        drop = false;
    }

    public static void breathe(){
        if(Lane.inside()){
            Lane.breathe();
            return;
        }
        if(Thread.currentThread() != worker){
            Slow.breath();
            return;
        }
        if(System.nanoTime() < until && !drop) return;
        back.release();
        go.acquireUninterruptibly();
        if(drop) throw new Dropped();
    }
}
