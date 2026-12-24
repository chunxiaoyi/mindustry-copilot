package claudectl;

import arc.*;
import arc.files.*;
import arc.func.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import arc.util.io.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Sits above all other algorithms. Takes wishes ("too little glass"), finds out what is wrong, repairs or picks a
 * blueprint and a place for it, has it built and watches until the stuff really comes in. Also gives everybody on the
 * board the answer whether to go ahead. When it is off, all the others work by themselves as before.
 */
public class Steward extends Algo{
    /** how many wishes deep it goes after what a wish needs */
    static final int depth = 2;

    enum State{ LOOK, REPAIR, UPSTREAM, PICK, SITE, ASK, BUILD, WATCH }

    /** One wish with where it stands. */
    class Job{
        final Goal goal;
        final Item item;
        int level;
        @Nullable Job parent, child;
        State state = State.LOOK;
        double since = now();
        float want;
        int before, rounds, moves;
        Seq<Shelf.Print> prints = new Seq<>();
        int next;
        @Nullable Spot spot;
        @Nullable Spot.Site site;
        Seq<BuildPlan> fix = new Seq<>();
        String what = "", last = "";
        /** the part it is building, for the board */
        @Nullable String part;
        boolean edgeOk;
        /** tiles left to build, and when that last changed */
        int left;
        double moved;

        Job(Goal goal, Item item){
            this.goal = goal;
            this.item = item;
        }

        void to(State s){
            state = s;
            since = now();
        }

        float age(){
            return (float)(now() - since) / 60f;
        }
    }

    private static double now(){
        return mindustry.Vars.state.tick;
    }

    final Seq<Job> jobs = new Seq<>();
    /** where it speaks; the chat of the match */
    static Cons<String> mouth = s -> {
        if(net.active()) Chat.add(s, null);
        else Ctl.note("steward: " + s);
    };
    /** whether core edge may be used without asking each time */
    static boolean edgeFree;
    /** calm again since */
    private double storm = -10000;
    private boolean halted;
    @Nullable Job asked;

    Steward(){
        super("steward", 30, "takes wishes, picks and builds what is missing, and says who goes first");
        //until it has been through a match with everything else switched on
        ready = false;
    }

    static void init(Steward s){
        edgeFree = Core.settings.getBool("claudectl-edge", false);
        Talk.steward = (who, words, chief) -> Auto.runs("steward") && s.hear(who, words, chief) != null;
        Events.on(mindustry.game.EventType.ClientLoadEvent.class, e -> {
            //both read files, which must not happen in the middle of a match
            Ask.load();
            shelf();
            zh(content.items().first());
        });
    }

    /** The sheets lie beside the blueprints they describe. */
    static void shelf(){
        Shelf.load(schematicDirectory.child("blueprints.json"), n -> schematics.all().find(s -> s.name().equals(n)));
        if(!Shelf.trouble.isEmpty()) Auto.log("steward", "blueprints: " + Shelf.trouble, Shelf.prints.size + " can be used");
    }

    @Override
    public void reset(){
        jobs.clear();
        parked.clear();
        Goal.open.clear();
        Book.reset();
        Shelf.reset();
        asked = null;
        halted = false;
        storm = -10000;
    }

    @Override
    public void stop(){
        Auto.board.dropAll(name);
        Auto.board.unlead();
        for(Job j : jobs){
            Goal.open.remove(j.goal.key);
            if(j.spot != null) j.spot.drop();
        }
        if(jobs.any()) parked.set(jobs);
        parkedAt = now();
        jobs.clear();
        asked = null;
    }

    /** Wishes from before somebody said stop; they go on when it is let go again soon after. */
    private final Seq<Job> parked = new Seq<>();
    private double parkedAt;

    private void unpark(){
        if(parked.isEmpty()) return;
        if(now() - parkedAt < 60 * 600 && now() >= parkedAt) for(Job j : parked){
            if(jobs.contains(q -> q.item == j.item)) continue;
            Goal.open.put(j.goal.key, j.goal);
            j.goal.paused = false;
            j.moved = now();
            //the place may be taken by now, and a question from before is forgotten
            if(j.state != State.BUILD && j.state != State.WATCH) j.to(State.LOOK);
            jobs.add(j);
        }
        halted = false;
        parked.clear();
    }

    @Override
    public @Nullable String set(String words){
        String[] a = words.trim().split("\\s+", 2);
        switch(a[0]){
            case "shelf" -> {
                shelf();
                return Shelf.prints.size + " blueprints with a sheet" + (Shelf.trouble.isEmpty() ? "" : ", " + Shelf.trouble);
            }
            case "edge" -> {
                edgeFree = a.length > 1 && a[1].equals("free");
                Core.settings.put("claudectl-edge", edgeFree);
                return edgeFree ? "uses core edge without asking" : "asks before it uses core edge";
            }
            case "wish" -> {
                return a.length < 2 ? null : hear(null, a[1], true);
            }
            case "book" -> {
                return Book.text();
            }
        }
        return null;
    }

    @Override
    public @Nullable String line(){
        if(jobs.isEmpty()) return halted ? "told to stop building" : null;
        return jobs.toString("; ", j -> "  ".repeat(j.level) + j.item.name + ": " + j.state.name().toLowerCase() + (j.what.isEmpty() ? "" : ", " + j.what));
    }

    // ---- wishes ----

    /**
     * One line of chat.
     * @param who the player's name, null when it is this client's own command
     * @param own whether this one's word counts
     * @return what it did, null when the line is none of its business
     */
    @Nullable String hear(@Nullable String who, String text, boolean own){
        Seq<Ask> l = Ask.parseAll(text);
        String did = null;
        for(Ask a : l){
            boolean answer = a.kind == Ask.Kind.YES || a.kind == Ask.Kind.NO;
            if(answer && asked == null) continue;
            if(!own){
                if(answer || l.first() != a) continue;
                say(Talk.boss().isEmpty() ? "我还不知道该听谁的，先不接喊话" : "这个我听" + Talk.boss() + "的，让" + Talk.boss() + "说一声就行");
                did = "not from " + who;
                continue;
            }
            did = obey(a, who, text);
        }
        return did;
    }

    private String obey(Ask a, @Nullable String who, String text){
        switch(a.kind){
            case MORE -> {
                if(a.item == null){
                    if(a.maybe.any()) say("是说" + a.maybe.toString("还是", Steward::zh) + "？");
                    else say("这个我还不会自己造，先记下了");
                    return "asked back";
                }
                return wish(a.item, a, who == null ? "" : who, text);
            }
            case ENOUGH -> {
                Seq<Job> gone = jobs.select(j -> j.item == a.item);
                for(Job j : gone) end(j);
                say(gone.isEmpty() ? zh(a.item) + "本来就没在造" : "好，" + zh(a.item) + "不再加了");
                return "stopped " + gone.size;
            }
            case STOP -> {
                halted = true;
                for(Job j : jobs) j.goal.paused = true;
                say(jobs.isEmpty() ? "好，我不造东西" : "停手了，说「继续」我再接着来");
                return "stopped";
            }
            case RESUME -> {
                halted = false;
                for(Job j : jobs) j.goal.paused = false;
                say(jobs.isEmpty() ? "好，有活叫我" : "接着造" + zh(jobs.first().item));
                return "goes on";
            }
            case STATUS -> {
                say(jobs.isEmpty() ? a.item == null ? "手上没有要造的" : tell(a.item) : jobs.toString("；", this::where));
                return "told";
            }
            case YES, NO -> {
                Job j = asked;
                asked = null;
                if(a.kind == Ask.Kind.YES){
                    j.edgeOk = true;
                    begin(j);
                    return "goes ahead";
                }
                say("好，不占核心边，" + zh(j.item) + "先不造了");
                end(j);
                return "left it";
            }
            case OPEN, CLOSE -> {
                if(who != null && !who.equalsIgnoreCase(Talk.boss())) return "not from " + who;
                boolean all = a.kind == Ask.Kind.OPEN;
                Core.settings.put("claudectl-boss-all", all);
                say(all ? "好，谁喊缺东西我都接" : "好，只听" + (Talk.boss().isEmpty() ? "你" : Talk.boss()) + "的");
                return all ? "anybody" : "one only";
            }
            default -> {
                say("这个我还不会，先记下了");
                return "not known yet";
            }
        }
    }

    private String wish(Item i, @Nullable Ask a, String who, String text){
        if(Shelf.prints.isEmpty()) shelf();
        CoreBuild core = player.team().core();
        if(core == null) return "no core";
        Job j = jobs.find(q -> q.item == i);
        if(j == null){
            Goal g = new Goal("want:" + i.name);
            g.item = i;
            g.words = text;
            g.by = who;
            Goal.open.put(g.key, g);
            j = new Job(g, i);
            jobs.add(j);
        }else{
            j.goal.version++;
            say(where(j));
        }
        //a quarter of the core within the horizon, unless a number was said
        float usual = core.storageCapacity * 0.25f / Book.horizon;
        j.want = a == null || a.amount <= 0 ? Math.max(j.want, usual) : a.perMinute ? a.amount : Math.max(usual * 0.5f, a.amount / Book.horizon);
        if(a != null && a.amount > 0 && !a.perMinute) j.goal.amount = core.items.get(i) + (int)a.amount;
        else if(a != null && a.perMinute) j.goal.perMinute = a.amount;
        j.goal.paused = halted = false;
        return "wants " + (int)j.want + " " + i.name + " a minute";
    }

    // ---- every half second ----

    @Override
    public void run(Board board){
        unpark();
        prices();
        weather(board);
        for(Job j : jobs.copy()){
            if(!jobs.contains(j, true) || j.goal.paused) continue;
            if(j.child != null){
                if(jobs.contains(j.child, true)) continue;
                j.child = null;
                j.to(State.LOOK);
            }
            tend(board, j);
        }
        Judge.round(board);
    }

    /** What is wished for, and what it is made of, gets dearer, so that everybody else works for it too. */
    private void prices(){
        int n = content.items().size;
        if(Book.push.length != n) Book.push = new float[n];
        java.util.Arrays.fill(Book.push, 0f);
        for(Job j : jobs){
            Book.push[j.item.id] = Math.max(Book.push[j.item.id], j.goal.urgency);
            if(j.site != null) for(ItemStack s : j.goal.reserve) Book.push[s.item.id] = Math.max(Book.push[s.item.id], j.goal.urgency * 0.6f);
        }
    }

    /** While buildings are being lost or the core is hit, new things wait. */
    private void weather(Board board){
        boolean bad = false;
        for(Board.Need n : board.all(null)) if(!n.by.equals(name) && board.urgency(n) >= 80f) bad = true;
        CoreBuild c = player.team().core();
        if(c != null && c.health < seen - 1f) bad = true;
        if(c != null) seen = c.health;
        if(bad) storm = now();
        boolean wait = halted || now() - storm < 60 * 6 && now() >= storm;
        for(Job j : jobs){
            if(wait && !j.goal.paused && !halted) Auto.log(name, "something is being lost", j.item.name + " waits");
            if(!wait && j.goal.paused) Auto.log(name, "calm again", j.item.name + " goes on");
            j.goal.paused = wait;
        }
    }

    private float seen;

    private void tend(Board board, Job j){
        switch(j.state){
            case LOOK -> look(j);
            case REPAIR -> repair(board, j);
            case UPSTREAM -> j.to(State.LOOK);
            case PICK -> pick(j);
            case SITE -> site(j);
            case ASK -> {
                if(asked != j) j.to(State.LOOK);
                else if(j.age() > 180){
                    //a "yes" to something else must not start this half an hour later
                    Auto.log(name, "no answer about the core edge for " + j.item.name, "left it");
                    end(j);
                }
            }
            case BUILD -> build(board, j);
            case WATCH -> watch(board, j);
        }
    }

    // ---- is it true, and why ----

    private void look(Job j){
        CoreBuild core = player.team().core();
        Doctor.Case c = Doctor.look(j.item);
        float has = Math.max(c.arrives, Ctl.digest.perMinute(j.item));
        float extra = j.want - has;
        j.what = (int)has + " a minute, " + (int)j.want + " wanted";
        if(j.rounds > 0 && extra < j.want * 0.4f){
            finish(j, has);
            return;
        }
        if(j.rounds == 0 && extra <= 0 && core.items.get(j.item) > core.storageCapacity * 0.5f){
            say(zh(j.item) + "现在不缺：核心 " + core.items.get(j.item) + "，每分钟 +" + (int)has);
            end(j);
            return;
        }
        if(++j.rounds > 6){
            say(zh(j.item) + "没弄好：" + zhWhy(j.last) + "。要人看一眼");
            Auto.log(name, j.item.name + " after six rounds: " + j.last, "gave up");
            end(j);
            return;
        }
        Doctor.Verdict v = c.verdict(Math.max(extra, j.want * 0.5f));
        Auto.log(name, j.item.name + ": " + (int)has + " a minute of " + (int)j.want + ", could make " + (int)c.can + (c.troubles.any() ? ", " + c.troubles.first().text() : ""), v.name().toLowerCase());
        Seq<BuildPlan> fix = new Seq<>();
        for(Doctor.Trouble t : c.troubles) for(BuildPlan p : t.fix) if(!fix.contains(q -> q.x == p.x && q.y == p.y) && Plan.whyNot(p.block, p.x, p.y, p.rotation, fix) == null) fix.add(p);
        if(v == Doctor.Verdict.REPAIR && fix.any()){
            j.fix = fix;
            Doctor.Trouble t = c.troubles.first();
            say(zh(j.item) + "不是产能不够，是" + zhWhy(t.root()) + "，先修 " + t.root().x + "," + t.root().y);
            j.to(State.REPAIR);
            return;
        }
        if(v == Doctor.Verdict.UPSTREAM && c.troubles.any()){
            Item up = c.troubles.first().root().item;
            if(up != null && up != j.item && j.level < depth && Spot.fromCore(up)){
                say(zh(j.item) + "的厂在等" + zh(up) + "，先补" + zh(up));
                sub(j, up);
                return;
            }
        }
        if(v == Doctor.Verdict.NOTHING) j.last = "enough of it is made, it doesn't get here";
        j.next = 0;
        j.prints.clear();
        j.to(State.PICK);
    }

    private void sub(Job j, Item up){
        Goal g = new Goal("want:" + up.name + ":" + j.item.name);
        g.item = up;
        g.words = j.goal.words;
        g.by = j.goal.by;
        g.urgency = j.goal.urgency;
        Job k = jobs.find(q -> q.item == up);
        if(k == null){
            Goal.open.put(g.key, g);
            k = new Job(g, up);
            k.level = j.level + 1;
            k.parent = j;
            k.want = player.team().core().storageCapacity * 0.25f / Book.horizon;
            jobs.insert(jobs.indexOf(j), k);
        }
        j.child = k;
        j.to(State.UPSTREAM);
    }

    private void repair(Board board, Job j){
        if(j.fix.contains(p -> !stands(p)) && j.age() < 90){
            BuildPlan p = j.fix.find(q -> !stands(q));
            Board.Need n = board.post(name, name + ":fix:" + j.item.name, Board.Kind.BUILD, p.x, p.y, 65, every * 4, "repairs the " + j.item.name + " line").step(j.goal.key);
            n.plans.set(j.fix);
            return;
        }
        board.drop(name + ":fix:" + j.item.name);
        //the machines need a moment before the next look means anything
        if(j.age() > 25 && !j.fix.contains(p -> !stands(p)) || j.age() > 90) j.to(State.LOOK);
    }

    private static boolean stands(BuildPlan p){
        Building b = world.build(p.x, p.y);
        return b != null && b.block == p.block && b.team == player.team() && (!p.block.rotate || b.rotation == p.rotation);
    }

    // ---- which blueprint, and where ----

    private int purse(Item i){
        CoreBuild c = player.team().core();
        if(state.rules.infiniteResources) return Integer.MAX_VALUE / 4;
        return (int)(Math.max(0, c.items.get(i) - Book.floor(i) - Book.promised.get(i)) * Book.share + Math.max(0, Ctl.digest.perMinute(i)) * 2);
    }

    private void pick(Job j){
        if(j.prints.isEmpty()){
            for(Shelf.Print p : Shelf.prints) if(p.makes == j.item && !p.core && usable(p) == null) j.prints.add(p);
            //enough of it first, then the smallest; one that is far too big is no better than one a little too small
            j.prints.sort((a, b) -> Float.compare(fit(b, j.want), fit(a, j.want)));
            Auto.log(name, j.prints.size + " blueprints for " + j.item.name + " can be paid", j.prints.isEmpty() ? "none" : j.prints.toString(", ", p -> p.name + " " + (int)p.rate() + "/min"));
        }
        if(j.next >= j.prints.size || j.next >= 6){
            String no = j.prints.isEmpty() ? lack(j.item) : j.last;
            say(zh(j.item) + "没造成：" + zhWhy(no));
            Auto.log(name, "no blueprint for " + j.item.name + " fits: " + no, "gave up");
            end(j);
            return;
        }
        Shelf.Print p = j.prints.get(j.next++);
        j.spot = new Spot(p, Math.max(j.want, 1f), this::purse);
        j.what = "looks for a place for " + p.name;
        j.to(State.SITE);
    }

    private static float fit(Shelf.Print p, float want){
        float enough = Math.min(1f, p.rate() / Math.max(1f, want));
        return enough * 100f - p.plan.width * p.plan.height * 0.15f - Book.value(Shelf.cost(p)) * 0.002f;
    }

    /** @return why this blueprint is out of the question, null when it isn't */
    private @Nullable String usable(Shelf.Print p){
        for(var t : p.plan.tiles) if(Plan.available(t.block) != null) return Plan.available(t.block);
        for(ItemStack s : Shelf.cost(p)) if(purse(s.item) < s.amount) return "too dear: " + s.amount + " " + s.item.name + ", only " + purse(s.item) + " to spare";
        for(Shelf.Port q : p.ports) if(q.how.isEmpty()) return "its sheet has gaps";
        return Spot.cant(p);
    }

    private String lack(Item i){
        Seq<Shelf.Print> l = Shelf.prints.select(p -> p.makes == i && !p.core);
        if(l.isEmpty()) return "no blueprint makes it";
        return usable(l.min(p -> Book.value(Shelf.cost(p))));
    }

    private void site(Job j){
        if(!j.spot.step()) return;
        if(j.spot.found == null){
            j.last = j.spot.why;
            Auto.log(name, j.spot.print.name + ", " + j.spot.tried + " places tried: " + j.spot.why, "next one");
            j.to(State.PICK);
            return;
        }
        j.site = j.spot.found;
        Spot.Site s = j.site;
        String line = "造" + zh(j.item) + "：" + j.spot.print.plan.width + "x" + j.spot.print.plan.height + "，在 " + s.laid.x + "," + s.laid.y + "，约 " + (int)s.rate + "/分，花 " + costZh(s.cost);
        if(s.edge.any() && !edgeFree && !j.edgeOk){
            say(line + "。要占核心边 " + s.edge.size + " 格，行吗？");
            asked = j;
            j.to(State.ASK);
            return;
        }
        say(line);
        begin(j);
    }

    private void begin(Job j){
        j.before = player.team().core().items.get(j.item);
        j.moved = now();
        j.left = Integer.MAX_VALUE;
        j.goal.reserve.clear();
        j.goal.reserve.add(j.site.cost);
        Auto.log(name, j.item.name + " with " + j.spot.print.name + " @ " + j.site.laid.x + "," + j.site.laid.y, j.site.parts.toString(", ", p -> p.name + " " + p.plans.size));
        j.to(State.BUILD);
    }

    // ---- building ----

    private void build(Board board, Job j){
        Spot.Site s = j.site;
        Spot.Part part = null;
        int left = 0;
        for(Spot.Part p : s.parts){
            int n = p.plans.count(q -> !stands(q));
            left += n;
            if(n > 0 && part == null) part = p;
        }
        j.goal.reserve.clear();
        j.goal.reserve.add(Plan.cost(s.all().select(q -> !stands(q))));
        String key = name + ":build:" + j.item.name + (part == null ? "" : ":" + part.name);
        j.part = part == null ? null : key;
        if(part == null){
            wires(s);
            j.to(State.WATCH);
            return;
        }
        if(left < j.left){
            j.left = left;
            j.moved = now();
        }
        j.what = part.name + ", " + left + " pieces left";
        //somebody else built there meanwhile: look for another place
        Seq<BuildPlan> open = part.plans.select(q -> !stands(q));
        BuildPlan stuck = open.find(q -> {
            Building b = world.build(q.x, q.y);
            return b != null && !(b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild) && b.team == player.team() && !q.block.canReplace(b.block) && !(b.block == q.block);
        });
        if(stuck != null || now() - j.moved > 60 * 100){
            j.last = stuck != null ? "the place at " + stuck.x + "," + stuck.y + " is taken" : "nothing moved for 100 s";
            board.drop(key);
            if(++j.moves > 3){
                say(zh(j.item) + "没造成：" + zhWhy(j.last));
                end(j);
                return;
            }
            Auto.log(name, j.item.name + ": " + j.last, "looks for another place");
            j.site = null;
            j.next = Math.max(0, j.next - 1);
            j.to(State.PICK);
            return;
        }
        Board.Need n = board.post(name, key, Board.Kind.BUILD, open.first().x, open.first().y, j.goal.urgency, every * 4, part.name + " for " + j.item.name).step(j.goal.key);
        n.plans.set(part.plans);
        n.seconds = Mathf.clamp(left * 0.5f, 10, 240);
    }

    /** Links that didn't take because the other end wasn't there yet. */
    private void wires(Spot.Site s){
        for(BuildPlan p : s.all()){
            if(!(p.config instanceof arc.math.geom.Point2[] l) || !(world.build(p.x, p.y) instanceof PowerNode.PowerNodeBuild b)) continue;
            for(var q : l){
                Building o = world.build(p.x + q.x, p.y + q.y);
                if(o != null && o.power != null && o != b && !b.power.links.contains(o.pos()) && !(o.power.links.contains(b.pos())) && o.power.graph != b.power.graph) Call.tileConfig(player, b, o.pos());
            }
        }
    }

    // ---- does it come in ----

    private void watch(Board board, Job j){
        float in = Ctl.digest.perMinute(j.item);
        int got = player.team().core().items.get(j.item) - j.before;
        j.what = (int)in + " a minute so far";
        j.goal.reserve.clear();
        if(j.age() > 20 && in >= j.site.rate * 0.6f || j.age() > 60 && in >= j.site.rate * 0.4f){
            finish(j, in);
            return;
        }
        if(j.age() < 110) return;
        j.last = got > 0 ? "only " + (int)in + " a minute" : "nothing arrives";
        if(in >= j.site.rate * 0.25f){
            finish(j, in);
            return;
        }
        j.to(State.LOOK);
    }

    private void finish(Job j, float rate){
        say(zh(j.item) + "好了：每分钟约 " + (int)rate + " 进核心" + (j.site == null ? "" : "，在 " + j.site.laid.x + "," + j.site.laid.y));
        Auto.log(name, j.item.name + " comes in at " + (int)rate + " a minute", "done");
        end(j);
    }

    private void end(Job j){
        if(asked == j) asked = null;
        if(j.spot != null) j.spot.drop();
        if(j.child != null) end(j.child);
        jobs.remove(j, true);
        Goal.open.remove(j.goal.key);
        if(j.part != null) Auto.board.drop(j.part);
        Auto.board.drop(name + ":fix:" + j.item.name);
    }

    // ---- words ----

    private String where(Job j){
        String s = switch(j.state){
            case LOOK, UPSTREAM -> "在看原因";
            case REPAIR -> "在修";
            case PICK, SITE -> "在挑图和地方";
            case ASK -> "等你答应占核心边";
            case BUILD -> "在盖，还剩 " + j.left + " 件";
            case WATCH -> "盖完了，在等货";
        };
        return zh(j.item) + s + (j.goal.paused ? "（先停着）" : "");
    }

    private String tell(Item i){
        CoreBuild c = player.team().core();
        return zh(i) + "：核心 " + c.items.get(i) + "，每分钟 +" + Ctl.digest.perMinute(i) + " −" + Ctl.digest.spentPerMinute(i);
    }

    static String costZh(ItemSeq cost){
        Seq<ItemStack> l = cost.toSeq();
        l.sort(s -> -s.amount * Book.base(s.item));
        StringBuilder s = new StringBuilder();
        for(int i = 0; i < Math.min(4, l.size); i++) s.append(i > 0 ? " " : "").append(zh(l.get(i).item)).append(l.get(i).amount);
        return s + (l.size > 4 ? " 等" : "");
    }

    private static String zhWhy(Doctor.Trouble t){
        return switch(t.why){
            case NO_INPUT -> "断料" + (t.item == null ? "" : "（" + zh(t.item) + "）");
            case NO_LIQUID -> "缺" + (t.liquid == null ? "水" : zh(t.liquid));
            case NO_POWER -> "电不够";
            case CLOGGED -> "带子堵了";
            case FULL -> "出料口堵了";
            case OFF -> "被关掉了";
            case BROKEN -> "有东西被打掉了";
            case UNFINISHED -> "没盖完";
            case NO_ORE -> "底下没矿";
        };
    }

    /** The reason in the words of a player, the exact one stays in the diary. */
    private static String zhWhy(String why){
        if(why == null || why.isEmpty()) return "原因在日记里";
        if(why.startsWith("too dear")){
            String[] a = why.replace(",", "").split(" ");
            Item i = content.item(a[3]);
            return "料不够，要" + (i == null ? a[3] : zh(i)) + a[2] + "，能动用的只有" + a[5];
        }
        if(why.startsWith("no blueprint")) return "蓝图库里还没有能用的图";
        if(why.contains("power")) return "没有够用的电";
        if(why.contains("free ground") || why.contains("no room") || why.contains("in the way")) return "附近没有合适的空地";
        if(why.contains(" to dig on")){
            Item i = content.item(why.split(" ")[1]);
            return "这张图挖不到" + (i == null ? "要的矿" : zh(i));
        }
        if(why.contains("to be had") || why.contains("no spot")) return "附近没有够用的矿";
        if(why.contains("jam") || why.contains("mixes")) return "怎么接都会混料";
        if(why.contains("is taken")) return "地方被占了";
        if(why.contains("arrives") || why.contains("a minute")) return "盖好了但货没进来";
        if(why.contains("no way")) return "带子接不过去";
        return "没找到能接上的地方";
    }

    private static @Nullable ObjectMap<String, String> names;

    /** The name a Chinese player knows it by, whatever language this client runs in. */
    static String zh(UnlockableContent c){
        if(names == null){
            names = new ObjectMap<>();
            try{
                Fi f = Core.files.internal("bundles/bundle_zh_CN.properties");
                if(f.exists()) PropertiesUtils.load(names, f.reader("UTF-8"));
            }catch(Throwable ignored){
            }
        }
        return names.get(c.getContentType().name() + "." + c.name + ".name", c.localizedName);
    }

    static void say(String s){
        if(s.length() > maxTextLength - 10) s = s.substring(0, maxTextLength - 11) + "…";
        Auto.log("steward", "says", s);
        mouth.get(s);
    }
}
