package claudectl.trial;

import claudectl.trial.Scenario.*;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * The caller's side of the sandbox: starts the child once, keeps it, asks it, and never waits longer than told. Every failure comes back as null, so that the caller
 * can go on with what it did before there was a sandbox. Not for the game's own thread when that must not wait: use ask() and look at the future now and then.
 */
public class Trial implements Closeable{
    private final List<String> classPath;
    private final int heapMb;
    private Process child;
    private DataOutputStream out;
    private DataInputStream in;
    private final ExecutorService line = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "claude-trial"); t.setDaemon(true); return t; });
    /** how long the last start took, inside the child and as seen from here, and the last answer's round trip */
    public volatile float bootMs, startMs, lastMs;
    public volatile String lastError;
    private int failures;
    private long resting;

    /** With the class path this class and the game were loaded from. */
    public Trial(){
        this(List.of(whence(mindustry.Vars.class), whence(Trial.class)), 256);
    }

    public Trial(List<String> classPath, int heapMb){
        this.classPath = new ArrayList<>(new LinkedHashSet<>(classPath));
        this.heapMb = heapMb;
        Runtime.getRuntime().addShutdownHook(new Thread(this::kill));
    }

    static String whence(Class<?> c){
        try{ return Path.of(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString(); }
        catch(URISyntaxException | RuntimeException e){ return System.getProperty("java.class.path"); }
    }

    /** Starts the child ahead of time, so that the first question doesn't pay for it. */
    public Future<?> warm(){ return line.submit(() -> { try{ up(20000); }catch(Exception e){ fail(e); } }); }

    /** The answer, or null when it didn't come within the scenario's budget and a second more (first question: plus the start). */
    public Future<Result> ask(Scenario s){
        return line.submit(() -> {
            long t = System.nanoTime();
            if(System.nanoTime() < resting) return null;
            try{
                up(20000);
                Sandbox.write(out, s);
                Result r = (Result)reply(s.budgetMs + 1000L);
                lastMs = (System.nanoTime() - t) / 1e6f;
                failures = 0;
                if(r.error != null) lastError = r.error;
                return r;
            }catch(Exception e){ fail(e); return null; }
        });
    }

    public Result run(Scenario s){
        try{ return ask(s).get(s.budgetMs + 22000L, TimeUnit.MILLISECONDS); }
        catch(Exception e){ lastError = Sandbox.trace(e); return null; }
    }

    /** A child that keeps failing is left alone for a while, longer each time. */
    private void fail(Exception e){
        lastError = Sandbox.trace(e);
        kill();
        resting = System.nanoTime() + (1L << Math.min(failures++, 6)) * 1000000000L;
    }

    private void up(long ms) throws Exception{
        if(child != null && child.isAlive()) return;
        long t = System.nanoTime();
        String java = Path.of(System.getProperty("java.home"), "bin", File.separatorChar == '\\' ? "java.exe" : "java").toString();
        child = new ProcessBuilder(java, "-Xmx" + heapMb + "m", "-Xss2m", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=4", "-Dfile.encoding=UTF-8", "-Djava.awt.headless=true",
            "-Djava.io.tmpdir=" + System.getProperty("java.io.tmpdir"), "-cp", String.join(File.pathSeparator, classPath), Sandbox.class.getName()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        out = new DataOutputStream(new BufferedOutputStream(child.getOutputStream()));
        in = new DataInputStream(new BufferedInputStream(child.getInputStream()));
        bootMs = Float.parseFloat(((String)reply(ms)).substring(6));
        startMs = (System.nanoTime() - t) / 1e6f;
    }

    /** Pipes have no read timeout, so look whether something is there before reading. */
    private Object reply(long ms) throws Exception{
        long end = System.nanoTime() + ms * 1000000L;
        int spins = 0;
        while(in.available() < 4){
            if(!child.isAlive() && in.available() < 4) throw new IOException("the sandbox ended");
            if(System.nanoTime() > end) throw new IOException("the sandbox took longer than " + ms + " ms");
            Thread.sleep(++spins > 200 ? 2 : 0, 200000);
        }
        return Sandbox.read(in);
    }

    private void kill(){
        Process c = child;
        child = null;
        if(c != null) c.destroyForcibly();
    }

    @Override public void close(){ line.shutdownNow(); kill(); }
}
