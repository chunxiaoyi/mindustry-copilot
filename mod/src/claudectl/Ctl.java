package claudectl;

import arc.*;
import arc.func.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import java.util.concurrent.*;

import static mindustry.Vars.*;

/** Main-thread side: runs batches, owns the clock, collects what happened. */
public class Ctl{
    /** real milliseconds spent on simulation per rendered frame when running as fast as possible */
    static final long budgetMs = 45;

    static final ConcurrentLinkedQueue<Batch> incoming = new ConcurrentLinkedQueue<>();
    static Batch current;
    static volatile boolean stopRequested;

    // clock
    static boolean running;
    static int left, ranTicks;
    static Boolp until;
    static String stopReason;
    static boolean ignoreAlarms;
    static double tickSaved;
    /** waiting in real time because a server owns the clock */
    static boolean live;
    static long liveUntil, liveSince;
    /** 0 = as fast as possible, otherwise multiple of real time */
    static float pace = 0f;
    static long paceStart;
    static float credit;
    /**
     * Ground units find their way on a separate thread that works in real time. When ground units walk while walls and
     * buildings change, or units of yours are on their way, running flat out would leave them with old directions.
     */
    static final float carefulPace = 8f;
    static int seenChanges;
    static double changedAt;

    static boolean pathsMatter(){
        if(world.tileChanges != seenChanges){
            seenChanges = world.tileChanges;
            changedAt = state.tick;
        }
        boolean recent = state.tick - changedAt < 240 && state.tick >= changedAt;
        for(Unit u : Groups.unit){
            if(u.isFlying() || u.isPlayer()) continue;
            if(u.team != player.team()){
                if(recent) return true;
            }else if(u.controller() instanceof mindustry.ai.types.CommandAI ai && (ai.targetPos != null || ai.attackTarget != null)) return true;
        }
        return false;
    }

    // digest
    static final Digest digest = new Digest();
    static final Seq<String> log = new Seq<>();
    static long lastAlarm = -100000;
    static float coreHealthSeen = -1f;
    static boolean overAnnounced;

    static class Batch{
        final String[] lines;
        final StringBuilder out = new StringBuilder();
        final CountDownLatch done = new CountDownLatch(1);
        final long queuedAt = Time.millis();
        int index;
        boolean failed;
        boolean clearing;

        void waitForSite(){
            clearing=true;
            // A later command may assume that the previous building exists.
            // Stop this batch and ask the planner for a fresh, complete order.
            index=lines.length;
            print("waiting for site clearance, replan after removal");
        }
        /** ordered in this batch and not looked at yet for what it does to the belts around it */
        final Seq<BuildPlan> placed = new Seq<>();
        /** place it even when something would jam */
        boolean anyway;
        /** the program that sent this has ended */
        volatile boolean gone;
        /** non-null while the batch waits; returns true when it can go on */
        Boolp blocker;

        Batch(String text){
            Seq<String> l = new Seq<>();
            for(String line : text.split("\\n")){
                //a chat line is sent as it is
                if(line.trim().startsWith("say ")) l.add(line);
                else l.addAll(line.split(";"));
            }
            lines = l.toArray(String.class);
        }

        void print(String s){
            out.append(s);
            if(!s.endsWith("\n")) out.append('\n');
        }

        /** Looks once at everything that was ordered since the last time, before it gets built. */
        void look(){
            if(placed.isEmpty()) return;
            Seq<BuildPlan> l = placed.copy();
            placed.clear();
            if(state.isMenu()) return;
            String s = Flow.check(l, true);
            boolean go = anyway;
            anyway = false;
            if(s.isEmpty()) return;
            print(s);
            if(go || !s.contains(Flow.JAM)) return;
            //nothing of it has gone out yet: the whole batch runs within one frame
            int n = 0;
            for(Seq<BuildPlan> q : Seq.with(Pilot.waiting, Pilot.held)) for(int i = q.size - 1; i >= 0; i--){
                BuildPlan p = q.get(i);
                if(!"cmd".equals(Plan.owner(p)) || !l.contains(x -> Flow.same(x, p))) continue;
                q.remove(i);
                n++;
            }
            if(!player.dead()){
                Seq<BuildPlan> back = new Seq<>();
                for(BuildPlan p : player.unit().plans) if("cmd".equals(Plan.owner(p)) && l.contains(x -> Flow.same(x, p))) back.add(p);
                for(BuildPlan p : back) player.unit().plans.remove(p, true);
                n += back.size;
            }
            failed = true;
            print("✗ taken back, " + n + " pieces are not placed: something would jam. Change it, or add `anyway` to one of the lines to place it all the same");
        }
    }

    private static final ObjectMap<Integer, ApplicationListener> hidden = new ObjectMap<>();

    /** Leaves out the parts of the game that only draw. */
    static boolean blind(boolean on){
        try{
            var f = ApplicationCore.class.getDeclaredField("modules");
            f.setAccessible(true);
            for(ApplicationListener l : Core.app.getListeners()){
                if(!(l instanceof ApplicationCore)) continue;
                ApplicationListener[] m = (ApplicationListener[])f.get(l);
                for(int i = 0; i < m.length; i++){
                    if(on && (m[i] == renderer || m[i] == ui)){
                        hidden.put(i, m[i]);
                        boolean drawer = m[i] == renderer;
                        m[i] = new ApplicationListener(){
                            @Override
                            public void update(){
                                //menus and the landing of a core are run by the drawing parts
                                if(!drawer){
                                    if(Core.scene != null) Core.scene.act();
                                }else if(renderer.getLandTime() > 0f || renderer.isLaunching()) renderer.update();
                            }
                        };
                    }else if(!on && hidden.containsKey(i)) m[i] = hidden.remove(i);
                }
                return true;
            }
        }catch(Throwable t){
            Log.err("[claude-control] blind", t);
        }
        return false;
    }

    /** when the last command came in */
    static volatile long heardFrom;

    static void submit(Batch b){
        heardFrom = Time.millis();
        incoming.add(b);
    }

    /** how long a batch waits for the one before it until it is handed back */
    static final long patience = 10000;

    static String doing(Batch b){
        String l = b.lines[Math.max(0, Math.min(b.index, b.lines.length) - 1)].trim();
        if(l.length() > 60) l = l.substring(0, 60) + "…";
        long left = running && live ? Math.max(0, liveUntil - Time.millis()) / 1000 : -1;
        return "`" + l + "`" + (left >= 0 ? ", up to " + left + " s to go" : ", for " + (Time.timeSinceMillis(b.queuedAt) / 1000) + " s so far");
    }

    static volatile String busy;

    static String requestStop(){
        String b = busy;
        if(b == null) return "nothing is running\n";
        stopRequested = true;
        return "stopping " + b + "\n";
    }

    /** Nobody hangs behind a long wait: a bare one makes way, behind anything else the newcomer is told what is going on. */
    private static void traffic(){
        for(Batch b : incoming) if(b.gone) incoming.remove(b);
        busy = current == null ? null : doing(current);
        if(current == null) return;
        if(current.gone){
            if(running){
                finish("nobody waits for this any more");
                if(state.isGame() && !net.active()) state.set(State.paused);
            }
            current.index = current.lines.length;
        }
        if(incoming.isEmpty()) return;
        boolean last = current.index >= current.lines.length;
        if(running && live && last) finish("ended early, another command came in");
        else for(Batch b : incoming){
            if(Time.timeSinceMillis(b.queuedAt) < patience && !(running && live && liveUntil - Time.millis() > patience)) continue;
            if(!incoming.remove(b)) continue;
            b.print("✗ nothing of this was run, the game is busy with " + busy + (last ? "" : ", then " + (current.lines.length - current.index) + " more lines") + ". Send it again later, or end that with: mdt --stop");
            b.done.countDown();
        }
    }

    static void init(){
        Auto.init();
        Role.listen();
        Shelled.listen();
        Deed.init();
        Wire.init();
        Lessons.init();
        Auto.add(new Lifeline());
        Auto.add(new Douse());
        Auto.add(new Hold());
        Auto.add(new Firewatch());
        Auto.add(new Crew());
        Auto.add(new Hands());
        Steward st = new Steward();
        Steward.init(st);
        Auto.add(st);
        Auto.add(new Medic());
        Auto.add(new Menders());
        Auto.add(new Army());
        Auto.add(new HaulAuto());
        Auto.add(new Aim());
        Auto.add(new Ammo());
        Auto.add(new Miners());
        // Only one controller may shed or restore the same load.
        if(Boolean.getBoolean("claudectl.processorPower")) Auto.add(new Power());
        else Auto.add(new Shed());
        Auto.add(new Guard());
        if(Boolean.getBoolean("claudectl.localPlanning")){
            Auto.add(new Econ());
            Auto.add(new Aura());
        }
        Time.setDeltaProvider(() -> {
            if(running && !live) return 1f;
            float r = Core.graphics.getDeltaTime() * 60f;
            return Float.isNaN(r) || Float.isInfinite(r) ? 1f : Mathf.clamp(r, 0.0001f, maxDeltaClient);
        });

        Events.run(Trigger.beforeGameUpdate, () -> {
            tickSaved = state.tick;
            Pilot.tick();
        });
        Events.run(Trigger.afterGameUpdate, Ctl::afterTick);

        Events.on(WorldLoadEvent.class, e -> {
            digest.reset();
            log.clear();
            lastAlarm = -100000;
            coreHealthSeen = -1f;
            overAnnounced = false;
            Pilot.reset();
            Watch.reset();
            Plant.reset();
            Auto.reset();
            Herd.reset();
            Talk.reset();
            Gate.reset();
            People.reset();
            Role.reset();
            Chat.reset();
            Lessons.reset();
            View.resetGlyphs();
            Listen.event("another map was loaded", false);
            liveSince = Time.millis();
        });
        Events.on(BlockBuildEndEvent.class, e -> {
            if(e.team != player.team() || e.tile == null) return;
            Player by = e.unit == null ? null : e.unit.getPlayer();
            if(net.active() && !People.ours(by)){
                String who = by == null ? "others" : NetCtl.name(by);
                digest.others.get(who, ObjectIntMap::new).increment(e.breaking ? "(removed)" : e.tile.block().name);
                return;
            }
            if(e.breaking) digest.removed++;
            else digest.built.increment(e.tile.block().name);
        });
        Events.on(BlockDestroyEvent.class, e -> {
            var b = e.tile.build;
            if(b == null) return;
            String n = b instanceof ConstructBlock.ConstructBuild c ? c.current.name + "(unfinished)" : b.block.name;
            if(b.team == player.team()){
                String why = Watch.lost(b);
                digest.lost.add(n + "@" + b.tile.x + "," + b.tile.y);
                digest.causes.increment(why);
                note("lost " + n + "@" + b.tile.x + "," + b.tile.y + " (" + why + ")");
                alarm("building lost: " + n + "@" + b.tile.x + "," + b.tile.y + " (" + why + ")");
            }else if(b.team == state.rules.waveTeam){
                digest.razed.increment(b.block.name);
                note("destroyed enemy " + b.block.name + "@" + b.tile.x + "," + b.tile.y);
            }
        });
        Events.on(UnitDestroyEvent.class, e -> {
            if(e.unit.team == player.team()){
                digest.unitsLost.increment(e.unit.type.name);
                note("lost unit " + e.unit.type.name);
                if(e.unit == player.unit()) alarm("your own unit (" + e.unit.type.name + ") died, it respawns at the core in about a second");
            }else digest.killed.increment(e.unit.type.name);
        });
        Events.on(UnitCreateEvent.class, e -> {
            if(e.unit.team == player.team()) digest.unitsMade.increment(e.unit.type.name);
        });
        Events.on(WaveEvent.class, e -> {
            digest.waves++;
            note("wave counter now " + state.wave);
        });
        Events.on(UnlockEvent.class, e -> {
            digest.unlocked.add(e.content.name);
            note("unlocked " + e.content.name);
        });
        Events.on(GameOverEvent.class, e -> {
            boolean won = e.winner == player.team();
            note("GAME OVER, winner " + e.winner.name);
            Listen.event("GAME OVER: " + (won ? "won" : "lost"), false);
            finish((won ? "GAME OVER: YOU WON" : "GAME OVER: you lost") + " (winner " + e.winner.name + ", wave " + state.wave + ")" + Cheat.suffix());
        });
        Events.on(SectorCaptureEvent.class, e -> {
            note("sector captured: " + e.sector.name());
            finish("SECTOR CAPTURED: " + e.sector.name() + " at wave " + state.wave + Cheat.suffix());
        });

        Core.app.post(() -> Core.app.addListener(new ApplicationListener(){
            @Override
            public void dispose(){
                Http.stop();
            }

            @Override
            public void update(){
                try{
                    frame();
                }catch(Throwable t){
                    Log.err("[claude-control]", t);
                    running = false;
                    if(current != null){
                        current.print("✗ internal error: " + t);
                        current.done.countDown();
                        current = null;
                    }
                }
            }
        }));
        Shot.init();
        NetCtl.init();
    }

    static void note(String s){
        log.add("t" + (long)state.tick + " w" + state.wave + " " + s);
        if(log.size > 400) log.remove(0);
    }

    /** Interrupts a running step the first time something bad happens, then stays quiet for 15 s of game time. */
    static void alarm(String why){
        boolean fresh = state.tick - lastAlarm > 900;
        lastAlarm = (long)state.tick;
        if(fresh) Listen.event(why, true);
        if(running && fresh && !ignoreAlarms) finish("interrupted, " + why);
    }

    /** Somebody spoke: end a wait so that an answer doesn't take until its end. */
    static void alarmChat(String who){
        if(running && live) finish(who + " said something");
    }

    static void finish(String reason){
        if(!running) return;
        if(stopReason == null) stopReason = reason;
        running = false;
    }

    static void afterTick(){
        if(running && !live) state.tick = tickSaved + 1;
        digest.sample();
        Watch.tick();
        Plant.tick();
        Herd.tick();
        if(!headless || player.isAdded()) Auto.tick();

        CoreBuild core = player.team().core();
        if(core != null){
            if(coreHealthSeen >= 0 && core.health < coreHealthSeen - 0.5f) alarm("core is being hit, " + (int)(core.healthf() * 100) + "%");
            coreHealthSeen = core.health;
        }

        if(!running) return;
        ranTicks++;
        if(live) return;
        left--;
        if(until != null && until.get()) finish(stopReason);
        else if(left <= 0) finish(until != null ? "gave up waiting: time limit reached" : null);
        if(stopRequested){
            stopRequested = false;
            finish("stopped by request");
        }
    }

    static void frame(){
        NetCtl.frame();
        Listen.frame();
        Talk.frame();
        Gate.frame();
        Chat.frame();
        People.frame();
        traffic();
        if(running && live){
            if(!net.active() || state.isMenu()){
                if(!netClient.isConnecting() && NetCtl.endFrames < 0) finish("not connected any more: " + NetCtl.lastEnd);
                else if(Time.millis() > liveUntil + 30000) finish("the server didn't send a new map");
            }else if(until != null && !state.isMenu() && until.get()) finish(stopReason);
            else if(Time.millis() >= liveUntil) finish(until != null ? "gave up waiting: time limit reached" : null);
            if(stopRequested){
                stopRequested = false;
                finish("stopped by request");
            }
            if(running) return;
        }
        if(running){
            long now = Time.millis(), end = now + budgetMs;
            float cap = pace > 0 ? pace : pathsMatter() ? carefulPace : 0f;
            //never 30 ticks or more in one frame while units need paths: the game would take a fresh path for an unused one and throw it away
            credit = Math.min(credit + (now - paceStart) * 0.06f * cap, Math.min(20f, Math.max(2f, cap * 8f)));
            paceStart = now;
            //a window that lost the focus pauses itself in every frame
            if(state.isPaused()) state.set(State.playing);
            while(running && Time.millis() < end && state.isPlaying()){
                if(cap > 0){
                    if(credit < 1f) break;
                    credit--;
                }
                asyncCore.begin();
                logic.update();
                asyncCore.end();
            }
            if(running && !state.isPlaying()){
                //someone opened the menu or pressed pause in the window
                if(state.isMenu()) finish("the match was left");
                else state.set(State.playing);
            }
            if(!running && state.isGame() && !net.active()) state.set(State.paused);
            if(running) return;
        }

        if(current == null){
            current = incoming.poll();
            if(current == null) return;
            stopRequested = false;
            busy = doing(current);
        }
        Batch b = current;
        if(b.blocker != null){
            if(!b.blocker.get()) return;
            b.blocker = null;
        }
        while(b.index < b.lines.length && b.blocker == null){
            if(stopRequested){
                stopRequested = false;
                b.print("… stopped by request, " + (b.lines.length - b.index) + " lines not run");
                b.index = b.lines.length;
                break;
            }
            String line = b.lines[b.index++].trim();
            if(line.isEmpty() || line.startsWith("#")) continue;
            try{
                Slice.finish();
                Cmd.run(b, line);
            }catch(CmdError e){
                b.failed = true;
                b.print("✗ " + line + "\n   " + e.getMessage());
            }catch(Throwable t){
                b.failed = true;
                Log.err("[claude-control] " + line, t);
                b.print("✗ " + line + "\n   internal error: " + t);
            }
        }
        if(b.blocker == null && b.index >= b.lines.length){
            try{
                b.look();
            }catch(Throwable t){
                Log.err("[claude-control] looking at the belts", t);
            }
            current = null;
            busy = null;
            b.done.countDown();
        }
    }

    /** Lets the game run for up to n ticks, or until the condition holds. The batch waits for it. */
    static void step(Batch b, int n, Boolp cond, String reason, boolean quietAlarms){
        live = net.active();
        if(state.isMenu()) throw new CmdError("no match is running, use: start <map> <mode>");
        if(state.gameOver && !live) throw new CmdError("this match is over, start or load another");
        b.look();
        if(b.failed && !quietAlarms) Cmd.blockIfFailed(b, false);
        left = n;
        ranTicks = 0;
        until = cond;
        stopReason = null;
        ignoreAlarms = quietAlarms;
        //in multiplayer the world goes on between two calls, so what happened meanwhile belongs in the report
        if(!live) digest.begin();
        long t0 = (long)state.tick;
        paceStart = Time.millis();
        credit = 0f;
        boolean had = cond != null && cond.get();
        if(had){
            b.print("already true: " + reason);
            return;
        }
        running = true;
        long real = Time.millis();
        if(live) liveUntil = real + (long)(n * 1000L / 60f);
        else state.set(State.playing);
        b.blocker = () -> {
            if(running) return false;
            String why = stopReason;
            if(why == null && until != null) why = "reached: " + reason;
            if(b.gone){
                //its news stay unread for the next one who asks
                until = null;
                return true;
            }
            if(live){
                b.print(news());
                if(why != null && !why.startsWith("reached")) until = null;
            }else b.print(digest.text(t0, ranTicks));
            if(why != null) b.print("   ■ " + why);
            until = null;
            boolean bad = why != null && !why.startsWith("reached") && !why.startsWith("gave up waiting");
            if(bad && b.index < b.lines.length){
                int skipped = 0;
                for(int i = b.index; i < b.lines.length; i++) if(!b.lines[i].trim().isEmpty()) skipped++;
                //reading commands after an interruption are still useful, orders are not
                if(skipped > 0 && !ignoreAlarms && !live){
                    b.print("   … " + skipped + " later lines not run, the situation changed");
                    b.index = b.lines.length;
                }
            }
            lastRealMs = Time.millis() - real;
            lastRan = ranTicks;
            return true;
        };
    }

    /** Everything since the last look, for matches that don't wait. */
    static String news(){
        if(state.isMenu()) return "not in a match · " + NetCtl.line();
        float sec = liveSince == 0 ? 0 : Time.timeSinceMillis(liveSince) / 1000f;
        liveSince = Time.millis();
        String s = digest.text(-1, (int)(sec * 60)) + NetCtl.unread();
        digest.begin();
        return s;
    }

    static long lastRealMs;
    static int lastRan;

    /** What happened during a step. */
    static class Digest{
        final ObjectIntMap<String> built = new ObjectIntMap<>(), killed = new ObjectIntMap<>(), razed = new ObjectIntMap<>(),
            unitsLost = new ObjectIntMap<>(), unitsMade = new ObjectIntMap<>();
        final Seq<String> lost = new Seq<>(), unlocked = new Seq<>(), low = new Seq<>();
        final ObjectIntMap<String> causes = new ObjectIntMap<>();
        final ObjectMap<String, ObjectIntMap<String>> others = new OrderedMap<>();
        int removed, waves;
        int[] in, out, last;
        /** income per item over the last 60 one-second buckets */
        int[][] ring, spent;
        int ringPos, ringTicks, ringFilled;

        void begin(){
            built.clear();
            killed.clear();
            razed.clear();
            unitsLost.clear();
            unitsMade.clear();
            lost.clear();
            low.clear();
            causes.clear();
            unlocked.clear();
            others.clear();
            removed = waves = 0;
            if(in != null){
                java.util.Arrays.fill(in, 0);
                java.util.Arrays.fill(out, 0);
            }
            //items that changed while time stood still (cheats, research) are not income
            CoreBuild core = state.isMenu() ? null : player.team().core();
            if(core != null && last != null) for(int i = 0; i < last.length; i++) last[i] = core.items.get(i);
        }

        void reset(){
            begin();
            last = null;
            ring = spent = null;
            ringPos = ringTicks = ringFilled = 0;
        }

        void sample(){
            int n = content.items().size;
            if(in == null || in.length != n){
                in = new int[n];
                out = new int[n];
            }
            if(ring == null){
                ring = new int[60][n];
                spent = new int[60][n];
            }
            CoreBuild core = player.team().core();
            if(core == null) return;
            if(last == null){
                last = new int[n];
                for(int i = 0; i < n; i++) last[i] = core.items.get(i);
            }
            for(int i = 0; i < n; i++){
                int now = core.items.get(i), d = now - last[i];
                if(d > 0){
                    in[i] += d;
                    ring[ringPos][i] += d;
                }else if(d < 0){
                    out[i] -= d;
                    spent[ringPos][i] -= d;
                }
                last[i] = now;
            }
            if(++ringTicks >= 60){
                ringTicks = 0;
                ringPos = (ringPos + 1) % 60;
                ringFilled = Math.min(ringFilled + 1, 59);
                java.util.Arrays.fill(ring[ringPos], 0);
                java.util.Arrays.fill(spent[ringPos], 0);
            }
        }

        /** items per minute that arrived in the core lately */
        int perMinute(Item item){
            return rate(ring, item);
        }

        int spentPerMinute(Item item){
            return rate(spent, item);
        }

        /** whether it goes out all the time, not in one go for a building */
        boolean drains(Item item){
            if(spent == null || ringFilled < 40) return false;
            int n = 0;
            for(int[] r : spent) if(r[item.id] > 0) n++;
            return n > 25;
        }

        private int rate(int[][] ring, Item item){
            if(ring == null || ringFilled < 3) return 0;
            int sum = 0;
            for(int[] r : ring) sum += r[item.id];
            return Math.round(sum * 60f / (ringFilled + ringTicks / 60f));
        }

        String text(long t0, int ticks){
            StringBuilder s = new StringBuilder();
            if(t0 < 0) s.append("▶ last ");
            else s.append("▶ t").append(t0).append("→").append((long)state.tick).append(" (");
            s.append(Strings.autoFixed(ticks / 60f, 1)).append(t0 < 0 ? "s · " : "s) · ").append(View.waveLine());
            s.append('\n');
            CoreBuild core = player.team().core();
            if(core != null && in != null){
                StringBuilder c = new StringBuilder();
                for(Item it : content.items()){
                    if(in[it.id] == 0 && out[it.id] == 0) continue;
                    if(c.length() > 0) c.append(" · ");
                    c.append(it.name).append(' ').append(core.items.get(it));
                    if(in[it.id] > 0 || out[it.id] > 0){
                        c.append(" (");
                        if(in[it.id] > 0) c.append('+').append(in[it.id]);
                        if(out[it.id] > 0) c.append(in[it.id] > 0 ? " " : "").append('−').append(out[it.id]);
                        c.append(')');
                    }
                }
                s.append("   core ").append((int)(core.healthf() * 100)).append("%").append(c.length() > 0 ? " · " : "").append(c).append('\n');
            }
            Seq<String> ev = new Seq<>();
            if(built.size > 0) ev.add("built " + counts(built));
            if(removed > 0) ev.add("removed " + removed);
            for(var o : others) ev.add(o.key + " built " + counts(o.value));
            if(lost.size > 0) ev.add("LOST " + lost.size + ": " + (lost.size > 8 ? lost.toString(" ", x -> x).substring(0, Math.min(200, lost.toString(" ").length())) + "…" : lost.toString(" ")) + " (by " + counts(causes) + ")");
            if(low.size > 0) ev.add("AMMO LOW " + (low.size > 5 ? low.size + " turrets, " + low.first() + " …" : low.toString(" ")));
            if(killed.size > 0) ev.add("killed " + counts(killed));
            if(razed.size > 0) ev.add("razed " + counts(razed));
            if(unitsMade.size > 0) ev.add("made " + counts(unitsMade));
            if(unitsLost.size > 0) ev.add("units lost " + counts(unitsLost));
            if(unlocked.size > 0) ev.add("unlocked " + unlocked.toString(" "));
            String q = Pilot.queueLine();
            if(q != null) ev.add(q);
            if(ev.size > 0) s.append("   ").append(ev.toString(" · ")).append('\n');
            s.append(Plant.news());
            return s.toString();
        }
    }

    static String counts(ObjectIntMap<String> m){
        Seq<String> keys = new Seq<>();
        for(String k : m.keys()) keys.add(k);
        keys.sort((a, b) -> -Integer.compare(m.get(a), m.get(b)));
        return keys.toString(" ", k -> k + "×" + m.get(k));
    }
}
