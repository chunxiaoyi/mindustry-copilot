package claudectl.chief;

import arc.struct.Seq;
import claudectl.chief.Brief.*;
import claudectl.chief.Words.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;

import java.util.*;

import static claudectl.chief.Words.Idea.*;
import static mindustry.Vars.*;

/**
 * Reads the order, the notice and the remarks on the choices into a Brief. It looks for numbers first, then asks for each number what it counts (seconds, items, enemies) and which word
 * governs it (keep, need, carry, take…), because the numbers are what a sandbox can check. Sentences without numbers are only read for who owns what, what gets lost, what has to flow where.
 * A sentence it makes nothing of changes nothing.
 */
class Reader{
    /** a point or stretch of time in ticks */
    static class Time{ int tick, i; Idea role = at; }
    static class Amount{ double n; Item item; Block block; UnitType unit; int i, end; double rate; boolean more; }

    enum Src{ order, notice, info }

    final Sight s;
    final Words words;
    final Brief b = new Brief();
    private Src src;
    /** choice whose remark is read, and what the last part of the remark was about */
    private int choice;
    private Ref topic;
    private int base;
    private List<Word> w;
    private List<Time> times;
    private List<Amount> amounts;

    private Reader(Sight s){
        this.s = s;
        Seq<Block> near = new Seq<>();
        for(Sight.Choice c : s.choices){ Block k = content.block(c.object()); if(k != null) near.addUnique(k); }
        for(Sight.Spot c : s.spots){ Block k = content.block(c.block()); if(k != null && k.hasBuilding()) near.addUnique(k); }
        words = new Words(near);
    }

    private Reader(Sight s, Words words){ this.s = s; this.words = words; src = Src.info; }

    static Brief read(Sight s){
        Reader r = new Reader(s);
        r.text(s.order, Src.order, -1, 0);
        r.text(s.notice, Src.notice, -1, s.noticeSince);
        for(int i = 0; i < s.choices.size(); i++) r.text(s.choices.get(i).info(), Src.info, i, 0);
        r.settle();
        return r.b;
    }

    // ------------------------------------------------------------------ one text

    private void text(String t, Src src, int choice, int base){
        if(t == null || t.isBlank()) return;
        this.src = src; this.choice = choice; this.base = base;
        topic = null;
        for(List<Word> one : words.read(t)){
            if(src != Src.info){ sentence(one); continue; }
            //remarks are lists of short parts, each about what the part before was about unless it names something else
            List<Word> part = new ArrayList<>();
            for(Word x : one){ if(x.text.equals(",")){ if(!part.isEmpty()) remark(part); part = new ArrayList<>(); }else part.add(x); }
            if(!part.isEmpty()) remark(part);
        }
    }

    private void look(List<Word> one){
        w = one;
        times = times();
        amounts = amounts();
    }

    private boolean any(Idea... i){ return any(0, w.size(), i); }
    private boolean any(int from, int to, Idea... i){
        for(int k = Math.max(from, 0); k < Math.min(to, w.size()); k++) for(Idea x : i) if(w.get(k).is(x)) return true;
        return false;
    }
    private boolean said(String... t){
        for(Word x : w) for(String y : t) if(x.text.equals(y)) return true;
        return false;
    }

    /** A bare number is seconds when the whole question has that many, ticks when it would lie beyond the end otherwise. */
    private int ticks(double n, String unit, boolean calledTick){
        Idea u = null;
        for(String f : Words.forms(unit)) u = u != null ? u : f.matches("s|sec|second") ? sec : f.matches("tick|frame") ? tick : f.matches("min|minute") ? minute : null;
        if(u == sec) return (int)Math.round(n * 60);
        if(u == minute) return (int)Math.round(n * 3600);
        if(u == tick || calledTick) return (int)Math.round(n);
        return n <= s.until / 60.0 ? (int)Math.round(n * 60) : (int)Math.round(n);
    }

    private List<Time> times(){
        List<Time> all = new ArrayList<>();
        for(int i = 0; i < w.size(); i++){
            Word x = w.get(i);
            if(!x.isNum()) continue;
            Word next = i + 1 < w.size() ? w.get(i + 1) : null, prev = i > 0 ? w.get(i - 1) : null;
            boolean unit = next != null && next.text.matches("s|secs?|seconds?|ticks?|frames?|mins?|minutes?") && !next.thing();
            boolean called = prev != null && prev.text.matches("ticks?|frames?|t|tick_or_sec|time");
            boolean tickWord = prev != null && prev.text.matches("ticks?|frames?|t");
            boolean led = prev != null && (called || prev.text.matches("at|by|before|until|till|from|since|after|past|around|about|within|in|every|for|on|through|@|~|starting|to"));
            boolean counts = next != null && (next.thing() || next.is(more) || next.is(Idea.enemy) || next.text.matches("/|per|of|more|units?|pieces?|items?|x|percent|%|times?") || i + 2 < w.size() && w.get(i + 2).item != null && !next.is(by) && !next.is(from) && !next.text.matches("and|,|:|or"));
            //a bare number in front of an ordinary word counts that word: "from zero stock", "at two gates"
            if(!unit && !called && next != null && !next.isNum() && !next.text.matches("[,:&/]|and|or|then|to|until|till|by|inclusive|onwards?|exactly|sharp|for|with|at|on|when|so|before|after|from|if|but|while") && !next.is(plus)) counts = true;
            boolean chain = !all.isEmpty() && all.get(all.size() - 1).i >= i - 4 && prev != null && prev.text.matches("and|,|&|then|or|again") && !counts;
            if(prev != null && prev.text.equals("to") && !(i >= 2 && !all.isEmpty() && all.get(all.size() - 1).i >= i - 3)) led = false; //"from 100 to 300", but not "to 40,22"
            if(prev != null && prev.text.equals(",") && next != null && next.text.equals(",")) chain = false;
            if(!unit && !(led && !counts) && !chain) continue;
            if(unit && prev != null && prev.text.matches("/|per")) continue;
            Time t = new Time();
            t.i = i;
            t.tick = ticks(x.num, unit ? next.text : "", tickWord);
            //the preposition may stand a word or two ahead: "at tick 105", "by about 300"
            boolean found = false;
            for(int k = i - 1; k >= Math.max(0, i - 3) && !found; k--){
                Word p = w.get(k);
                if(p.isNum() || p.thing()) break;
                found = true;
                switch(p.text){
                    case "from", "since", "starting", "after", "past", "onwards" -> t.role = from;
                    case "by", "before", "prior" -> t.role = by;
                    case "within" -> { t.role = by; if(unit) t.tick += base; }
                    case "until", "till", "through", "to" -> t.role = until;
                    case "every", "each", "per" -> t.role = every;
                    case "for", "lasting", "during", "over", "takes", "take", "needs" -> t.role = during;
                    case "in" -> { t.role = at; t.tick += base; }
                    case "at", "@", "on", "around", "about" -> t.role = at;
                    default -> found = false;
                }
                if(p.text.matches("tick_or_sec|t|tick|time")) found = false;
            }
            if(!found && chain) t.role = all.get(all.size() - 1).role;
            else if(!found && unit && !called){ //"a 5 s pause", "lasts 5 s", "10 s later"
                if(i + 2 < w.size() && w.get(i + 2).text.matches("later|from|after")) t.tick += base;
                else t.role = during;
            }
            x.used = true;
            all.add(t);
        }
        return all;
    }

    private Integer time(Idea... roles){
        for(Time t : times) for(Idea r : roles) if(t.role == r) return t.tick;
        return null;
    }

    private int due(){
        Integer t = time(by, until);
        return t != null ? t : s.until;
    }

    private List<Amount> amounts(){
        List<Amount> all = new ArrayList<>();
        Set<Integer> taken = new HashSet<>();
        for(int i = 0; i < w.size(); i++){
            Word x = w.get(i);
            if(!x.isNum() || x.used) continue;
            //a pair of numbers is a place
            if(i + 2 < w.size() && w.get(i + 1).text.equals(",") && w.get(i + 2).isNum() && !w.get(i + 2).used && (i + 3 >= w.size() || !w.get(i + 3).thing() && !w.get(i + 3).is(Idea.stored)) && x.num == Math.rint(x.num)){ x.used = w.get(i + 2).used = true; continue; }
            Amount a = new Amount();
            a.n = x.num; a.i = i; a.end = i + 1;
            for(int k = i + 1; k < Math.min(w.size(), i + 6); k++){
                Word y = w.get(k);
                if(y.isNum() || y.text.matches("[,:/]|and|by|before|from|to|in|at|on|per|for|every|each")) break;
                if(y.is(more) && y.text.matches("more|further|additional|extra|another")) a.more = true;
                if(y.item != null){ a.item = y.item; a.end = k + 1; taken.add(k); break; }
                if(y.unit != null){ a.unit = y.unit; a.end = k + 1; break; }
                if(y.block != null && !y.is(Idea.enemy)){ a.block = y.block; a.end = k + 1; break; }
            }
            if(a.item == null && a.unit == null && a.block == null){ //"graphite: 4", "lead x6"
                for(int k = i - 1; k >= Math.max(0, i - 2); k--){
                    Word y = w.get(k);
                    if(y.item != null && !taken.contains(k)){ a.item = y.item; taken.add(k); break; }
                    if(!y.text.matches("[:x]|of|at|is|=")) break;
                }
            }
            //how often
            int e = a.end;
            if(e < w.size() && w.get(e).text.matches("/|per|each|every|a") && e + 1 < w.size()){
                Word y = w.get(e + 1);
                if(y.text.matches("s|secs?|seconds?")) a.rate = a.n / 60;
                else if(y.text.matches("ticks?|frames?")) a.rate = a.n;
                else if(y.text.matches("mins?|minutes?")) a.rate = a.n / 3600;
                if(a.rate > 0) a.end = e + 2;
            }
            if(a.rate == 0) for(Time t : times) if(t.role == every) a.rate = a.n / Math.max(1, t.tick);
            if(a.rate > 0 && a.item == null) for(int k = i - 1; k >= 0; k--) if(w.get(k).item != null){ a.item = w.get(k).item; break; }
            if(a.rate > 0 && a.item == null) for(int k = a.end; k < w.size(); k++) if(w.get(k).item != null){ a.item = w.get(k).item; break; }
            x.used = true;
            all.add(a);
        }
        //"one every 2 s" without a number: an item and an interval
        if(all.isEmpty()) for(Time t : times) if(t.role == every) for(Word y : w) if(y.item != null && all.isEmpty()){ Amount a = new Amount(); a.n = 1; a.item = y.item; a.rate = 1.0 / Math.max(1, t.tick); a.i = w.indexOf(y); a.end = a.i + 1; all.add(a); }
        return all;
    }

    // ------------------------------------------------------------------ names of things

    /** What the words between two places name. */
    private Ref ref(int from, int to){
        Ref r = new Ref();
        to = Math.min(to, w.size());
        for(int i = Math.max(0, from); i < to; i++){
            Word x = w.get(i);
            if(x.isNum() && i + 2 < w.size() && w.get(i + 1).text.equals(",") && w.get(i + 2).isNum() && r.x < 0 && amounts.stream().noneMatch(a -> a.i == w.indexOf(x))){ r.x = (int)x.num; r.y = (int)w.get(i + 2).num; }
            if(x.is(mark)) r.marked = true;
            if(x.is(person)) r.person = true;
            if(x.is(old) && !x.text.matches("standing")) r.old = true;
            if(x.is(fresh)) r.fresh = true;
            if(x.is(first)) r.first = true;
            if(x.is(second)) r.second = true;
            if(x.is(untouched)) r.untouched = true;
            if(x.is(left) && !x.text.equals("left") || x.text.equals("left") && i + 1 < to && (w.get(i + 1).is(lane) || w.get(i + 1).block != null || w.get(i + 1).is(gate) || w.get(i + 1).is(store))) r.side = 1;
            if(x.is(right)) r.side = 2;
            if(x.is(up) && !x.text.equals("up")) r.side = 3;
            if(x.is(down) && !x.text.equals("down")) r.side = 4;
            if(x.is(middle)) r.side = 5;
            if(x.is(core)) r.core = true;
            if(x.block != null && r.block == null && !(x.is(Idea.enemy) && any(Idea.enemy) && s.choices.stream().noneMatch(c -> c.object().equals(x.block.name)))) r.block = x.block;
            if(x.is(store)) r.store = true;
            if(x.is(lane)) r.lane = true;
            if(x.is(gate)) r.gate = true;
        }
        if(r.x >= 0 && !(r.x < 1000 && r.y < 1000)) r.x = r.y = -1;
        return r;
    }

    private static boolean machine(Block k){ return k instanceof GenericCrafter || k instanceof Separator || k instanceof Drill; }

    // ------------------------------------------------------------------ order and notice

    private void sentence(List<Word> one){
        look(one);
        int before = b.wants.size() + b.facts.size() + b.news.size() + b.claims.size() + b.hand.size() + (b.mute < Integer.MAX_VALUE ? 1 : 0);
        boolean done = muted() || powered() || enemies();
        if(!done){
            boolean gone = losses();
            boolean theirs = claimed();
            for(Amount a : amounts) amount(a);
            if(amounts.isEmpty() && !gone && !theirs | any(keep, restore)) loose();
        }
        if(b.wants.size() + b.facts.size() + b.news.size() + b.claims.size() + b.hand.size() + (b.mute < Integer.MAX_VALUE ? 1 : 0) == before) b.puzzling.add(text(w));
    }

    private static String text(List<Word> w){
        StringBuilder t = new StringBuilder();
        for(Word x : w) t.append(t.length() > 0 ? " " : "").append(x.text);
        return t.toString();
    }

    /** From when on nobody listens to us: the link goes, or requests are no longer taken. */
    private boolean muted(){
        boolean link = said("disconnect", "disconnects", "disconnected", "disconnection", "offline", "logoff", "logout", "unreachable", "drop_out", "drops", "sign_off", "timeout") || any(offline) && any(lose, end, none, out, leave);
        boolean orders = said("command", "commands", "request", "requests", "orders", "submission", "submissions", "controls", "control", "window") && amounts.isEmpty() && any(end, none, not, until, off, lose, by) && !any(core);
        if(!link && !orders || times.isEmpty()) return false;
        if(link && any(restore, arrive) && !any(lose) && !said("disconnect", "disconnects", "offline")) return false;
        int t = Integer.MAX_VALUE;
        for(Time x : times) if(x.role != during && x.role != every) t = Math.min(t, x.tick);
        if(t == Integer.MAX_VALUE) return false;
        b.mute = Math.min(b.mute, t);
        return true;
    }

    /** Supply that changes: by a factor, to a share, or away. Something the text ties to a generator that is lost counts as lost ground instead. */
    private boolean powered(){
        boolean about = any(Idea.power) || said("supply") && amounts.stream().noneMatch(a -> a.item != null);
        if(!about || src == Src.info) return false;
        double f = any(twice) ? 2 : any(thrice) ? 3 : any(half) ? 0.5 : any(out) || any(lose, none, off, end) && !any(restore, on) ? 0 : any(restore, on) ? 1e6 : Double.NaN;
        for(Amount a : amounts) if(a.item == null && a.end < w.size() && w.get(a.end).text.matches("%|percent")) f = a.n / 100;
        for(Word x : w) if(x.text.matches("\\d+%")) f = Double.parseDouble(x.text.replace("%", "")) / 100;
        if(Double.isNaN(f) || times.isEmpty()) return false;
        News n = new News();
        n.kind = "power"; n.n = f;
        for(Time t : times) if(t.role == at || t.role == from || t.role == by) n.at.add(t.tick);
        if(n.at.isEmpty()) return false;
        Integer u = time(until), d = time(during);
        n.until = u != null ? u : d != null ? n.at.get(0) + d : -1;
        b.news.add(n);
        return true;
    }

    /** Who comes, from where, when; and that they have to be beaten. */
    private boolean enemies(){
        boolean foe = false;
        for(Word x : w) if(x.unit != null || x.is(Idea.enemy) && (x.block == null || s.choices.stream().noneMatch(c -> c.object().equals(x.block.name)) && !any(build))) foe = true;
        boolean fight = said("contact", "contacts", "survive", "defend", "withstand", "repel") && !any(offline) | said("contacts", "contact", "survive", "defend", "repel");
        if(!foe && !fight) return false;
        if(foe && said("before") && !any(clear, survive) && amounts.stream().anyMatch(a -> a.item != null)) return false; //"before the next wave" is a time
        boolean told = false;
        List<Integer> at = new ArrayList<>();
        for(Time t : times) if(t.role == Idea.at || t.role == from) at.add(t.tick);
        if(src != Src.order || !at.isEmpty()){
            News n = null;
            //a second sentence often only adds the times
            for(News o : b.news) if(o.kind.equals("enemy") && (o.at.isEmpty() || at.isEmpty())) n = o;
            if(n == null){ n = new News(); n.kind = "enemy"; b.news.add(n); }
            n.at.addAll(at);
            for(Word x : w) if(x.unit != null) n.unit = x.unit;
            for(Amount a : amounts) if(a.item == null && a.block == null) n.n = a.n;
            if(said("air", "flying", "airborne", "aerial")) n.air = true;
            Ref r = ref(0, w.size());
            r.block = null;
            if(!r.blank() && (n.ref == null || r.marked)) n.ref = r;
            told = true;
        }
        if(src == Src.order){
            Want k = new Want();
            k.kind = Kind.kill; k.by = due(); k.words = text(w);
            if(b.wants.stream().noneMatch(o -> o.kind == Kind.kill)) b.wants.add(k);
            told = true;
            //"clear the raid and keep 10 graphite" holds an amount too
            for(Amount a : amounts) if(a.item != null) amount(a);
        }
        return told;
    }

    /** What will be destroyed, where and when. */
    private boolean losses(){
        if(!any(lose) && !said("incoming")) return false;
        if(any(restore) && times.isEmpty()) return false;
        if(amounts.stream().anyMatch(a -> a.item != null)) return false;
        Ref r = ref(0, w.size());
        r.person = false;
        if(r.blank() && src != Src.info && s.markX >= 0) r.marked = true;
        List<Integer> at = new ArrayList<>();
        for(Time t : times) if(t.role == Idea.at || t.role == by || t.role == from) at.add(t.tick);
        if(r.blank() && src != Src.info){ if(!at.isEmpty()) b.waiting = true; return false; }
        if(at.isEmpty() && src == Src.order) return false;
        News n = new News();
        n.kind = "lost"; n.ref = r;
        n.at.addAll(at);
        b.news.add(n);
        return true;
    }

    /** What is somebody else's to change. "Keep the player's container fed" names an owner too, but asks for a service, which giving is. */
    private boolean claimed(){
        boolean strict = said("hands_off", "off_limits", "do_not_touch", "leave_alone", "untouchable", "forbidden", "prohibited", "taboo", "restricted", "protected");
        boolean owned = false, owner = any(person);
        for(int i = 0; i < w.size(); i++){
            Word x = w.get(i);
            if(x.is(own) && !x.is(survive)) owned = true;
            if(x.is(own) && x.text.matches("(hold|control|run|operat|manag|handl).*") && owner) owned = true;
            if(x.is(own) && x.is(person)) owned = true;
            if(x.text.equals("mine") || x.text.equals("theirs")) owned = owner = true;
        }
        if(!strict && !(owned && (owner || said("claimed", "reserved", "owned", "occupied", "locked")))) return false;
        if(amounts.stream().anyMatch(a -> a.item != null)) return false;
        Ref r = ref(0, w.size());
        r.core = false;
        boolean service = any(keep, need) && (said("fed", "supplied", "stocked", "running", "full", "filled", "working", "alive") || any(flow) && !strict);
        Claim c = new Claim();
        c.ref = r; c.strict = strict; c.from = src == Src.notice ? s.noticeSince : 0;
        if(src != Src.info && s.markX < 0 && (r.marked || r.gate || r.blank() || said("claimed"))) b.waiting = true;
        //without a name for it the mark is the only thing that can be meant
        if(!r.marked && r.x < 0 && r.side == 0 && !r.store && r.block == null && s.markX >= 0){ r.marked = true; }
        b.claims.add(c);
        return !service;
    }

    /** What one amount in an order or a notice stands for, by the word that governs it. */
    private void amount(Amount a){
        int k = amounts.indexOf(a), start = k == 0 ? 0 : amounts.get(k - 1).end, stop = k + 1 < amounts.size() ? amounts.get(k + 1).i : w.size();
        if(a.unit != null || a.block != null && a.item == null && !machine(a.block)) return;
        Idea cue = cue(start, a.i);
        for(int p = k - 1; cue == null && p >= 0; p--) cue = cue(p == 0 ? 0 : amounts.get(p - 1).end, amounts.get(p).i);
        //behind the amount: "6 lead in hand", "4 left"
        int half = Math.min(stop, a.end + 5);
        boolean handAfter = false, keepAfter = false, storedAfter = false;
        for(int i = a.end; i < half; i++){
            Word x = w.get(i);
            if(x.isNum() || x.text.equals(",") || x.text.equals("and") && !x.aside) break;
            if(x.is(carry)) handAfter = true;
            if(x.text.matches("left|remaining|remain|remains|reserve|reserved|spare|untouched")) keepAfter = true;
            if(x.is(Idea.stored)) storedAfter = true;
        }
        boolean aside = false;
        for(int i = a.end; i < stop; i++) if(w.get(i).aside && w.get(i).is(carry)) aside = true;
        Item item = a.item;
        boolean someone = subject(a.i, person) || said("consumer", "consumers", "customer", "customers", "client");
        Integer when = time(at);

        if(a.rate > 0 && cue != make){
            if(item == null) item = askItem();
            if(item == null) return;
            News n = new News();
            n.kind = "drain"; n.item = item; n.n = a.rate * 60;
            Integer f = time(from), u = time(until), sp = time(during);
            n.at.add(f != null ? f : when != null ? when : base);
            n.until = u != null ? u : sp != null ? n.at.get(0) + sp : -1;
            b.news.add(n);
            Want p = want(Kind.paid, item, 0);
            p.by = s.until;
            return;
        }
        if(item == null && a.more) item = askItem();
        if(cue == carry && !handAfter || handAfter && !aside && cue != need && cue != get && cue != deliver && cue != keep){
            if(item != null && src == Src.order || item != null && src == Src.notice) b.hand.put(item, (int)a.n);
            return;
        }
        if(cue == keep || keepAfter && cue != make){
            if(item == null) item = askItem();
            if(item == null) return;
            Want n = want(Kind.keep, item, a.n);
            n.by = due();
            n.carried = aside || handAfter;
            n.always = !any(a.end, stop, end) && !said("close", "end", "finish") && time(by) == null;
            if(when != null && !any(end)) n.by = when;
            return;
        }
        Ref to = place(a.end, stop);
        if(someone && (cue == spend || cue == need || cue == own || cue == take || cue == get || cue == arrive)){
            if(item == null) item = askItem();
            if(item == null) return;
            Integer t = when != null ? when : time(from);
            if(to != null && (to.store || to.block != null || to.marked)){ //picks it up there
                Want n = want(Kind.got, item, a.n);
                n.ref = to; n.by = t != null ? t : due();
                return;
            }
            if(t == null){ Want n = want(Kind.keep, item, a.n); n.by = due(); n.always = time(by) == null; return; }
            News n = new News();
            n.kind = "taken"; n.item = item; n.n = a.n; n.at.add(t);
            b.news.add(n);
            Want p = want(Kind.paid, item, a.n);
            p.by = t;
            return;
        }
        if(any(arrive) && (src == Src.notice || cue == arrive) && !(cue == need || cue == deliver && src == Src.order)){
            if(item == null) return;
            if(src == Src.notice || when != null){
                News n = new News();
                n.kind = "arrive"; n.item = item; n.n = a.n; n.at.add(when != null ? when : time(by) != null ? time(by) : base + 60); n.ref = to;
                b.news.add(n);
                return;
            }
        }
        Ref who = ref(start, a.i);
        boolean its = who.block != null && machine(who.block) || (who.first || who.second) && !who.lane && !who.store;
        if(src == Src.notice && cue == null || storedAfter && cue == null && src != Src.order){
            Fact f = new Fact(); f.kind = "holds"; f.item = item; f.n = a.n; f.ref = its ? who : to != null ? to : who;
            b.facts.add(f);
            return;
        }
        if(src == Src.order && who.block != null && storedAfter && cue == null){ Fact f = new Fact(); f.kind = "holds"; f.item = item; f.n = a.n; f.ref = who; b.facts.add(f); return; }
        if(its && (to == null || !to.core) && (cue == null || cue == make || cue == get || cue == need || cue == deliver)){
            Want n = want(Kind.made, item != null ? item : product(who.block) != null ? product(who.block) : askItem(), a.n);
            n.ref = who; n.by = due(); n.more = a.more;
            Integer f = time(from);
            if(f != null) n.from = f;
            //"then seven more by 570": more than there were when the promise before it fell due
            else if(a.more) for(Want o : b.wants) if(o != n && o.kind == Kind.made && o.by < n.by) n.from = Math.max(n.from, o.by);
            return;
        }
        if(item == null) item = askItem();
        if(item == null) return;
        if(to != null && !to.core && (to.store || to.block != null || to.marked || to.x >= 0 || to.person)){
            Want n = want(Kind.got, item, a.n);
            n.ref = to; n.by = due(); if(when != null) n.by = when;
            return;
        }
        Want n = want(Kind.stock, item, a.n);
        n.by = when != null && time(by) == null ? when : due();
        n.carried = aside;
        n.more = a.more;
    }

    private Item askItem(){ return s.askItem == null ? null : content.item(s.askItem); }

    private static Item product(Block k){ return k instanceof GenericCrafter g && g.outputItems != null && g.outputItems.length > 0 ? g.outputItems[0].item : null; }

    private Want want(Kind k, Item item, double n){
        Want x = new Want();
        x.kind = k; x.item = item; x.n = n; x.words = text(w);
        if(k == Kind.paid) for(Want o : b.wants) if(o.kind == Kind.paid && o.item == item) return o;
        b.wants.add(x);
        return x;
    }

    /** The governing word nearest before an amount. */
    private Idea cue(int from, int to){
        for(int i = to - 1; i >= from; i--){
            Word x = w.get(i);
            if(x.aside || x.thing()) continue;
            String t = x.text;
            if(t.matches("carrying|carried|holding")) return carry;
            if(x.is(keep)) return keep;
            if(t.matches("consum.*|withdraw.*|take|takes|taking|tak(e|es)_?.*|collects?|picks?|spends?|uses?|pulls?|pay|pays|grabs?|fetch(es)?|draws?|burns?|eats?|buys?|costs?")) return spend;
            if(x.is(need)) return need;
            if(x.is(deliver)) return deliver;
            if(x.is(arrive)) return arrive;
            if(x.is(make)) return make;
            if(x.is(get)) return get;
            if(x.is(own)) return own;
        }
        return null;
    }

    /** Whether somebody of that kind is spoken of ahead of the amount as the one who does it. */
    private boolean subject(int to, Idea who){
        for(int i = 0; i < to; i++){
            Word x = w.get(i);
            if(!x.is(who) || x.text.matches("your?")) continue;
            if(i > 0 && w.get(i - 1).text.matches("to|for|with|from")) continue;
            return true;
        }
        return false;
    }

    /** Where to: the thing named behind "in", "to", "at" that follows an amount. */
    private Ref place(int from, int to){
        for(int i = from; i < to; i++){
            Word x = w.get(i);
            if(x.isNum() && !x.used) break;
            if(!x.is(Idea.to) && !x.text.matches("on|from")) continue;
            int e = i + 1;
            while(e < to && !w.get(e).text.matches("[,:]|by|before|and|until|at|from|to|in|for") && (e == i + 1 || !w.get(e).isNum())) e++;
            Ref r = ref(i + 1, Math.min(e + (e + 2 < w.size() && e < w.size() && w.get(e).text.equals(",") && w.get(e + 1).isNum() ? 2 : 0), w.size()));
            if(!r.blank() && !(r.old && r.block == null && !r.store && !r.marked)) return r;
            if(r.person) return r;
        }
        return null;
    }

    /** Sentences without an amount: something to build, to keep going, or to get flowing again. */
    private void loose(){
        Ref r = ref(0, w.size());
        boolean someone = false;
        int verb = -1;
        for(int i = 0; i < w.size(); i++) if(w.get(i).is(build) && !w.get(i).thing()){ verb = i; break; }
        if(verb >= 0 && r.block != null) someone = subject(verb, person);
        if(verb >= 0 && r.block != null && someone){ //"the friend places a wave at 300": it takes what that costs
            Integer t = time(at, from, by);
            for(ItemStack q : r.block.requirements){
                if(t != null){ News n = new News(); n.kind = "taken"; n.item = q.item; n.n = q.amount; n.at.add(t); b.news.add(n); Want p = want(Kind.paid, q.item, q.amount); p.by = t; }
                else{ Want p = want(Kind.keep, q.item, q.amount); p.by = s.until; p.always = true; }
            }
            return;
        }
        if(any(keep) && said("affordable", "payable", "enough", "cost", "price", "budget", "money") && r.block != null){
            for(ItemStack q : r.block.requirements){ Want p = want(Kind.keep, q.item, q.amount); p.by = due(); p.always = true; }
            return;
        }
        if(src != Src.order) return;
        boolean served = said("fed", "supplied", "stocked", "full", "filled", "loaded") || any(flow, restore, deliver);
        if(r.block != null && machine(r.block) && any(keep, need, survive, not) && (any(run) || any(off))){
            Want n = want(Kind.runs, null, 1); n.ref = r; n.by = due();
            return;
        }
        if(served){
            Want n = want(Kind.flow, null, 1);
            n.by = due();
            Ref where = r;
            if(r.store || r.block != null && !(r.block instanceof Conveyor)){ where.core = false; }
            else if(!r.core) where.core = true;
            n.ref = where;
            return;
        }
        if(verb >= 0 && r.block != null){ Want n = want(Kind.stand, null, 1); n.block = r.block; n.ref = r; n.by = due(); }
    }

    // ------------------------------------------------------------------ remarks on choices

    private void remark(List<Word> part){
        look(part);
        Sight.Choice c = s.choices.get(choice);
        Block object = content.block(c.object());
        Ref r = ref(0, w.size());
        boolean names = r.block != null && r.block != object || r.store && !(object != null && object.name.contains("container")) || r.marked;
        if(names || r.block == object && object != null) topic = r;
        Ref about = topic;
        boolean input = said("input", "inputs", "ingredient", "ingredients", "feedstock", "material", "materials", "feed", "fed", "supply", "supplies", "supplied", "resupply");
        boolean current = any(Idea.power) || said("powered", "unpowered");
        boolean none = any(Idea.none, not) || said("unpowered", "unfed", "ends", "ended");
        boolean always = any(steady);
        if(input && none) fact("unfed", about, null, 0);
        else if(input && (always || said("fed", "supplied"))) fact("fed", about, item(), -1);
        if(current && none) fact("unwired", about, null, 0);
        else if(current && !none) fact("wired", about, null, 0);
        if(always && !input && !current) fact("fed", about, item(), -1);
        for(Amount a : amounts){
            if(a.unit != null || a.block != null && a.item == null) continue;
            boolean carried = false;
            for(int i = 0; i < w.size(); i++) if(w.get(i).is(carry) && Math.abs(i - a.i) < 4) carried = true;
            if(a.rate > 0) continue;
            if(carried && a.item != null){ if(!b.hand.containsKey(a.item)) b.hand.put(a.item, (int)a.n); continue; }
            if(cue(0, a.i) == spend && said("cost", "costs", "price")) continue;
            if(input) fact("fed", about, a.item, a.n);
            else if(any(Idea.stored) || said("with") || a.item == null) fact("holds", about, a.item, a.n);
        }
        if(amounts.isEmpty() && !input && !current && said("empty")) fact("holds", about, null, 0);
        boolean theirs = false;
        for(int i = 0; i < w.size(); i++) if(w.get(i).is(own) && w.get(i).is(person)) theirs = true;
        if(any(own) && any(person) && !said("for") || said("claimed", "reserved", "hands_off", "off_limits", "do_not_touch", "leave_alone", "private") && !said("unclaimed", "unreserved")) theirs = true;
        if(theirs){
            Claim k = new Claim();
            k.ref = names ? r : new Ref(); k.choice = names ? -1 : choice;
            k.strict = said("hands_off", "off_limits", "do_not_touch", "leave_alone", "private");
            b.claims.add(k);
        }
        if(any(lose) && !times.isEmpty() && times.get(0).role != during){
            News n = new News();
            n.kind = "lost"; n.ref = names ? r : at(c); n.at.add(times.get(0).tick);
            b.news.add(n);
        }
    }

    /** What a remark says about the step itself: what it acts on, on or off, for how long, how much of what. */
    static class Glance{ Ref thing; boolean off, on; int span; Item item; double amount; }

    static Glance glance(Words words, String info, Item own){
        Sight none = new Sight();
        none.until = Integer.MAX_VALUE;
        Reader r = new Reader(none, words);
        Glance g = new Glance();
        for(List<Word> one : words.read(info)){
            r.look(one);
            if(r.any(Idea.off) && !r.any(Idea.none)) g.off = true;
            if(r.any(Idea.on)) g.on = true;
            Ref t = r.ref(0, one.size());
            t.core = false;
            if(g.thing == null && !t.blank()) g.thing = t;
            for(Time x : r.times) if(x.role == during && g.span == 0) g.span = x.tick;
            for(Word x : one) if(x.item != null && g.item == null) g.item = x.item;
            for(Amount a : r.amounts) if(g.amount == 0 && a.rate == 0 && (a.item != null ? a.item == own : own != null && (a.i == 0 || !one.get(a.i - 1).text.equals("with")) && !r.any(a.end, a.end + 1, Idea.stored))) g.amount = a.n;
        }
        return g;
    }

    private Item item(){ for(Word x : w) if(x.item != null) return x.item; return null; }

    private Ref at(Sight.Choice c){ Ref r = new Ref(); r.x = c.x(); r.y = c.y(); return r; }

    private void fact(String kind, Ref about, Item item, double n){
        Fact f = new Fact();
        f.kind = kind; f.ref = about; f.item = item; f.n = n; f.choice = choice;
        b.facts.add(f);
    }

    // ------------------------------------------------------------------ afterwards

    private void settle(){
        //the plain part of the request stands in when the words gave no goal
        if(b.wants.isEmpty() && askItem() != null && s.askAmount > 0){
            Want n = new Want();
            n.kind = Kind.stock; n.item = askItem(); n.n = s.askAmount; n.by = s.until; n.words = "asked";
            b.wants.add(n);
        }
        if(b.news.stream().anyMatch(n -> n.kind.equals("enemy")) && b.wants.stream().noneMatch(x -> x.kind == Kind.kill)){
            Want k = new Want(); k.kind = Kind.kill; k.by = s.until; k.words = "enemies come"; b.wants.add(k);
        }
        for(News n : b.news) if(n.ref != null && n.ref.marked && s.markX < 0) b.waiting = true;
        for(Want n : b.wants) if(n.ref != null && n.ref.marked && s.markX < 0) b.waiting = true;
    }
}
