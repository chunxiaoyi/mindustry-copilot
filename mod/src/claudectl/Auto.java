package claudectl;

import arc.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;

import java.text.*;
import java.util.*;

import static mindustry.Vars.*;

/** The switchboard: runs the algorithms, keeps the board and the diary. Off until somebody switches it on. */
public class Auto{
    public static final Board board = new Board();
    static final Seq<Algo> algos = new Seq<>();
    static boolean on;
    /** who stopped everything from the chat; it stays stopped until somebody says go on */
    static @Nullable String halted;
    private static final Seq<String> diary = new Seq<>();
    static int entries, seen;
    private static Fi file;

    static void init(){
        on = Core.settings.getBool("claudectl-auto", false);
        halted = Core.settings.getString("claudectl-auto-halted", null);
        Talk.init();
        Events.on(mindustry.game.EventType.GameOverEvent.class,e->{
            if(board.works.enabled()) log("works","final",board.works.ledger.summary());
        });
    }

    public static void add(Algo a){
        a.on = Core.settings.getBool("claudectl-auto-" + a.name, a.ready);
        algos.add(a);
    }

    static void reset(){
        Slice.cancel();
        Lane.cancel();
        //whatever we knew about this world is void: another map, a loaded save or a new connection
        Deed.reset();
        Wire.reset();
        Plan.reset();
        Goal.open.clear();
        Book.reset();
        board.clear();

        for(Algo a : algos){
            a.errors = 0;
            a.next = 0;
            safely(a, a::reset);
        }
    }

    private static final StringBuilder unwritten = new StringBuilder();
    private static boolean writing;

    /** what all of them together may take of one tick */
    private static final long bite = 1_500_000;
    private static @Nullable Algo thinking;
    private static final Seq<String> slow = new Seq<>();

    static void tick(){
        if(!on || halted != null || player.team().core() == null) return;
        board.tidy();
        if(board.managed){
            board.works.tick(player.team().core());
            SupplyMeter.tick(player.team());
            board.supply.observe(player.team().core());
            board.recovery.observe(player.team().core());
        }
        Role.tick();
        Lane.work();
        long end = System.nanoTime() + bite;
        if(Slice.busy()) think(end);
        while(!Slice.busy() && System.nanoTime() < end){
            Algo a = null;
            for(Algo x : algos) if(x.on && (state.tick >= x.next || x.next - state.tick > x.every) && (a == null || x.next < a.next)) a = x;
            if(a == null) return;
            a.next = (long)state.tick + a.every;
            a.rounds++;
            Algo now = thinking = a;
            Slice.start(() -> safely(now, () -> now.run(board)));
            think(end);
        }
    }

    /** The one whose round it is. */
    static String who(){
        return thinking == null ? "auto" : thinking.name;
    }

    private static void think(long end){
        Slice.work(Math.max(200_000, end - System.nanoTime()));
        long t = Slice.took;
        thinking.spent += t;
        thinking.worst = Math.max(thinking.worst, t);
        if(t > 8_000_000) thinking.halts++;
        if(Slice.at != null && slow.size < 30) slow.add(thinking.name + " " + Strings.autoFixed(t / 1e6f, 1) + " ms " + Slice.at);
    }

    private static void safely(Algo a, Runnable r){
        try{
            r.run();
            if(a.errors > 0) a.errors--;
        }catch(Slice.Dropped d){
            throw d;
        }catch(Throwable t){
            Log.err("[claude-control] auto " + a.name, t);
            a.errors += 2;
            a.failures++;
            if(a.errors > 5 && a.on){
                a.on = false;
                quit(a);
                log(a.name, "failed three times: " + t, "switched off and tidied up");
            }
        }
    }

    /**
     * The one way out for an algorithm, whoever ends it: switched off, "stop" in the chat, failing, leaving the server. It gives
     * back what it holds, and what it forgets is taken back here: its needs, its queued plans, its units. Each step once, and
     * one that fails doesn't keep the others from running.
     */
    static void quit(Algo a){
        tidy(a, a::stop);
        tidy(a, () -> Plan.retract(a.name, null));
        tidy(a, () -> Herd.releaseAll(a.name));
        board.dropAll(a.name);
    }

    private static void tidy(Algo a, Runnable r){
        try{
            r.run();
        }catch(Slice.Dropped d){
            throw d;
        }catch(Throwable t){
            Log.err("[claude-control] stopping " + a.name, t);
            log(a.name, "failed while tidying up: " + t, "look after what it did by hand");
        }
    }

    /** Before we leave a server: nothing of ours goes on without us, except what is made to (see {@link Algo#leave}). */
    static void leaving(){
        Slice.finish();
        if(!on || halted != null) return;
        for(Algo a : algos) if(a.on){
            tidy(a, a::leave);
            tidy(a, () -> Plan.retract(a.name, null));
            tidy(a, () -> Herd.releaseAll(a.name));
        }
        board.clear();
    }

    static void halt(String who){
        Slice.finish();
        if(halted == null && on) for(Algo x : algos) if(x.on) quit(x);
        halted = who;
        board.clear();
        Core.settings.put("claudectl-auto-halted", who);
        log("auto", who + " said stop", "everything automatic stands still");
    }

    static void resume(String who){
        halted = null;
        Core.settings.remove("claudectl-auto-halted");
        log("auto", who + " said go on", "everything automatic goes on");
    }

    static boolean runs(String name){
        return on && halted == null && algos.contains(a -> a.on && a.name.equals(name));
    }

    static void set(@Nullable Algo a, boolean to){
        if(a == null){
            if(halted != null) resume("cmd");
            if(on && !to) for(Algo x : algos) if(x.on) quit(x);
            on = to;
            Core.settings.put("claudectl-auto", to);
            if(!to) board.clear();
        }else{
            if(a.on && !to && on) quit(a);
            a.on = to;
            a.errors = 0;
            Core.settings.put("claudectl-auto-" + a.name, to);
            if(!to) board.dropAll(a.name);
        }
    }

    /** made once at the start: the first one takes the machine some milliseconds */
    private static final SimpleDateFormat stamp = new SimpleDateFormat("MM-dd HH:mm:ss");
    static{ stamp.format(new Date()); }

    /** One line in the diary for a decision that was carried out: what was seen, what was done. Not for every round. */
    public static void log(String by, String saw, String did){
        String l = "t" + (long)state.tick + " " + by + ": " + saw + " → " + did;
        diary.add(l);
        entries++;
        if(diary.size > 400) diary.remove(0);
        synchronized(unwritten){
            unwritten.append(stamp.format(new Date())).append(' ').append(l).append('\n');
            if(writing) return;
            writing = true;
        }
        //a slow disk must not halt the game
        Threads.daemon("claude-control diary", () -> {
            Threads.sleep(1000);
            String s;
            synchronized(unwritten){
                s = unwritten.toString();
                unwritten.setLength(0);
                writing = false;
            }
            try{
                synchronized(diary){
                    if(file == null){
                        file = Core.settings.getDataDirectory().child("claude-control").child("auto.log");
                        if(file.exists() && file.length() > 2_000_000) file.delete();
                    }
                    file.writeString(s, true);
                }
            }catch(Throwable ignored){
            }
        });
    }

    /** What each one costs. */
    static String times(){
        StringBuilder s = new StringBuilder("milliseconds a round and the longest single halt of the game since the last look:\n");
        for(Algo a : algos){
            s.append("  ").append(a.name).append(": ").append(a.rounds == 0 ? "not run" : Strings.autoFixed(a.spent / 1e6f / a.rounds, 2) + ", " + Strings.autoFixed(a.worst / 1e6f, 1) + ", every " + a.every + " ticks, " + a.rounds + " rounds" + (a.halts > 0 ? ", " + a.halts + " over 8 ms" : "") + (a.failures > 0 ? ", " + a.failures + " ERRORS" : "")).append('\n');
            a.rounds = a.failures = a.halts = 0;
            a.spent = a.worst = 0;
        }
        s.append("  units: ").append(Herd.orders).append(" orders, ").append(Herd.handed).append(" went to another job, ").append(Herd.tugged).append(" straight back within 10 s\n");
        Herd.orders = Herd.handed = Herd.tugged = 0;
        if(!Herd.pulls.isEmpty()) s.append("  tugged: ").append(Herd.pulls.toString()).append('\n');
        Herd.pulls.clear();
        if(slow.any()) s.append("  over 6 ms: ").append(slow.toString("; ")).append('\n');
        slow.clear();
        return s.toString();
    }

    /** Another match begins: what was decided in the last one is not told as if it belonged to this one. */
    static void forget(){
        diary.clear();
        seen = entries;
    }

    static String diary(int n){
        StringBuilder s = new StringBuilder();
        for(int i = Math.max(0, diary.size - n); i < diary.size; i++) s.append("  ").append(diary.get(i)).append('\n');
        seen = entries;
        return s.toString();
    }

    static String status(){
        StringBuilder s = new StringBuilder("automatic: ").append(halted != null ? "stopped in the chat by " + halted + " (auto on goes on)" : on ? "on" : "off (auto on)").append(Talk.boss().isEmpty() ? ", listens to nobody in the chat yet: auto boss <name>" : ", listens to " + (Talk.open() ? "everybody" : Talk.boss()) + " in the chat").append('\n');
        if(on && net.active()) s.append("  role: ").append(Role.now.name().toLowerCase()).append(People.text().isEmpty() ? ", nobody else is here" : " (" + People.text() + ")").append('\n');
        for(Algo a : algos){
            String l = null;
            try{
                l = on && a.on ? a.line() : null;
            }catch(Throwable t){
                l = "error: " + t;
            }
            s.append("  ").append(a.name).append(a.on ? "" : " off").append(": ").append(l == null ? a.what : l).append('\n');
        }
        if(on){
            String u = Herd.text();
            if(!u.isEmpty()) s.append("units:\n").append(u);
        }
        String b = board.text(12);
        if(!b.isEmpty()) s.append("board, most urgent first:\n").append(b);
        if(entries > seen) s.append(entries - seen).append(" new lines in the diary: auto log\n");
        return s.toString();
    }
}
