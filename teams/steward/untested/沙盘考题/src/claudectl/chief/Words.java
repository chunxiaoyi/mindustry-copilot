package claudectl.chief;

import arc.struct.Seq;
import mindustry.ctype.*;
import mindustry.type.*;
import mindustry.world.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Turns an English sentence into words with a meaning: numbers, things of the game (names come from `content`, never from a list here) and ideas from a small dictionary.
 * The dictionary holds everyday words for what can be told about a base; a word that isn't in it stays a plain word and nothing depends on it.
 */
class Words{
    /** ideas a word can stand for; one word may carry several and the reader decides by its neighbours */
    enum Idea{
        need, get, make, keep, spend, carry, own, person, lose, offline, power, twice, half, thrice, out, enemy, clear, survive, end, steady, none, more, stored, input, per, every, mark, core, store, lane, gate,
        flow, restore, off, on, from, by, until, at, during, within, now, old, fresh, first, second, both, only, left, right, up, down, middle, untouched, deliver, build, remove, turn, set, hold, mine, take, attack, free, blocked, least, most,
        arrive, leave, sec, tick, minute, available, plus, to, off_limits, later, not, stand, run, ready, away, cost, half_way
    }

    private static final Map<String, EnumSet<Idea>> book = new HashMap<>();

    private static void say(Idea i, String words){
        for(String w : words.split(" ")) book.computeIfAbsent(w, k -> EnumSet.noneOf(Idea.class)).add(i);
    }

    static{
        say(Idea.need, "need require want order must demand target goal owe expect request necessary await should due quota ask wish call");
        say(Idea.get, "receive get collect gather obtain have hold see bring total accumulate stock bank own land reach hit amount");
        say(Idea.deliver, "deliver send ship bring transfer hand give pass drop deposit supply feed load fill insert refuel refill put move carry transport haul forward dispatch top provide unload dump");
        say(Idea.arrive, "arrive come incoming reach land enter inbound appear show return due shipment delivery");
        say(Idea.make, "make produce craft finish complete manufacture output yield smelt press create generate cook turn_out");
        say(Idea.keep, "keep leave reserve spare retain maintain preserve remain remaining save minimum floor buffer stay withhold set_aside hold_back earmark");
        say(Idea.spend, "consume consumer request draw use take withdraw spend burn eat pull drain pay bill charge drink require need demand want call collect remove fetch grab claim consumption usage buy cost order");
        say(Idea.carry, "carry carrying carried hand hands inventory aboard onboard pocket holding cargo haul stack");
        say(Idea.own, "claim own belong owner property reserve private occupy borrow steer operate control manage run handle hold lock");
        say(Idea.person, "player friend mate teammate ally partner human colleague buddy neighbour neighbor operator someone somebody person user crew owner companion comrade fellow teamer builder engineer they he she them his her their");
        say(Idea.lose, "hit destroy lose lost remove vanish explode blast bomb strike shell break broken fail collapse demolish kill gone disappear wreck damage expire deconstruct dismantle raze flatten impact detonate scrap shatter ruin erase fall crush missile bombardment shot die clear");
        say(Idea.offline, "disconnect offline logoff logout unreachable timeout drop_out sign_off connection client session link uplink signal contact comms commands_end remote");
        say(Idea.power, "power electricity energy grid current voltage supply generator battery solar generation satisfaction electric watt");
        say(Idea.twice, "double doubled twice twofold 2x x2");
        say(Idea.thrice, "triple threefold 3x x3");
        say(Idea.half, "halve half halves halved 0.5x");
        say(Idea.out, "outage blackout brownout");
        say(Idea.enemy, "enemy raid raider attack attacker hostile invader assault foe intruder wave aggressor opponent hostiles invasion threat ambush");
        say(Idea.clear, "clear kill repel defeat destroy eliminate beat stop wipe neutralise neutralize");
        say(Idea.survive, "survive defend protect withstand alive hold guard endure");
        say(Idea.end, "deadline close closing end finish limit finally final last bell cutoff expiry");
        say(Idea.steady, "continuous continuously endless unlimited steady steadily constant constantly infinite infinitely nonstop permanent permanently always ample plentiful abundant uninterrupted sustained ongoing automatic automatically full-time limitless self-supplied self-sufficient");
        say(Idea.none, "no none without never empty dry exhausted lack zero nothing unfed idle starve starved spent neither nor cease ceased out");
        say(Idea.not, "not don't dont never no cannot can't cant nor neither won't wont");
        say(Idea.more, "more further additional extra another again fresh");
        say(Idea.stored, "store stored inside contain hold buffer buffered load loaded fill filled full stock stocked queue queued bank banked in_stock finished waiting sitting on_hand ready content inventory has with");
        say(Idea.input, "input ingredient feedstock raw material feed supply");
        say(Idea.per, "per / each a an");
        say(Idea.every, "every each");
        say(Idea.mark, "marked mark marker highlight highlighted indicated pinged ping flagged flag pointed designated shown");
        say(Idea.core, "core base headquarters hq home nucleus");
        say(Idea.store, "container vault storage chest crate depot stash box storehouse warehouse bin");
        say(Idea.lane, "lane belt line row conveyor path route track feed_line approach duct channel branch");
        say(Idea.gate, "gate valve piece tile segment spot place square position site pad emplacement cell block point location structure building");
        say(Idea.flow, "flow traffic throughput delivery connection feed supply stream service link transport");
        say(Idea.restore, "restore resume reconnect reopen repair recover fix re-establish reestablish renew mend rejoin bridge close_gap unblock return continue");
        say(Idea.off, "shed pause disable stop suspend idle throttle halt shut switch_off turn_off deactivate cut shedding freeze unplug standby");
        say(Idea.on, "enable start restart activate resume switch_on turn_on unpause wake reactivate");
        say(Idea.from, "from starting since after beginning start onward onwards past following");
        say(Idea.by, "by before until till within ahead prior under");
        say(Idea.until, "until till through");
        say(Idea.at, "at on t tick @ around about in time");
        say(Idea.during, "for during over throughout while lasting");
        say(Idea.now, "now initially currently present already begin start present presently today");
        say(Idea.old, "old existing current original previous present first-built present standing existing");
        say(Idea.fresh, "new additional extra another replacement second-hand planned proposed future");
        say(Idea.first, "main primary first principal chief critical key vital priority essential");
        say(Idea.second, "secondary second flexible flex other spare auxiliary optional backup side minor non-critical lesser");
        say(Idea.both, "both all every each either pair");
        say(Idea.only, "only just single sole");
        say(Idea.left, "left west western leftmost");
        say(Idea.right, "right east eastern rightmost");
        say(Idea.up, "upper top north northern above up uppermost upward");
        say(Idea.down, "lower bottom south southern below down lowest downward");
        say(Idea.middle, "middle center centre central");
        say(Idea.untouched, "untouched unattended unclaimed free unowned ours unused shared spare abandoned neutral other");
        say(Idea.off_limits, "hands_off off_limits forbidden untouchable taboo no-go restricted untouched prohibited leave_alone do_not_touch protected");
        say(Idea.build, "build place construct put lay erect install add rebuild replace expand assemble bridge patch upgrade create set_up");
        say(Idea.remove, "remove deconstruct demolish dismantle scrap tear delete raze unbuild");
        say(Idea.turn, "rotate turn redirect flip reorient divert steer spin reverse face point swivel");
        say(Idea.set, "configure set program assign select tune config write upload adjust filter setting");
        say(Idea.hold, "hold wait keep idle nothing none skip defer stay stand pass observe abstain retain noop no-op remain continue delay leave");
        say(Idea.mine, "mine dig drill excavate mining");
        say(Idea.take, "take withdraw pick collect pull request fetch grab retrieve extract unload borrow reclaim");
        say(Idea.attack, "command move attack guard rally scout");
        say(Idea.blocked, "blocked jammed clogged unpowered disconnected dead dead-end closed obstructed stuck unreachable severed");
        say(Idea.least, "least minimum min exceed");
        say(Idea.most, "most maximum max");
        say(Idea.leave, "leave quit exit depart go away");
        say(Idea.sec, "s sec secs second seconds");
        say(Idea.tick, "tick ticks frame frames t");
        say(Idea.minute, "min mins minute minutes");
        say(Idea.available, "available usable accessible spendable disposable free");
        say(Idea.plus, "plus and + including incl counting");
        say(Idea.to, "to into in at onto inside toward towards for");
        say(Idea.stand, "stand standing up built placed operational");
        say(Idea.run, "run running working operate operating active producing powered alive online fed supplied going busy");
        say(Idea.ready, "ready open connected clear intact working live");
        say(Idea.cost, "cost price worth");
    }

    /** One word. Exactly one of num, item, block, unit may be set besides the ideas. */
    static class Word{
        String text;
        double num = Double.NaN;
        Item item;
        Block block;
        UnitType unit;
        Liquid liquid;
        EnumSet<Idea> ideas = EnumSet.noneOf(Idea.class);
        /** inside brackets, which say more about what stands before them */
        boolean aside;
        /** set once a rule has used the number, so that no other rule takes it for something else */
        boolean used;

        boolean is(Idea i){ return ideas.contains(i); }
        boolean isNum(){ return !Double.isNaN(num); }
        boolean thing(){ return item != null || block != null || unit != null; }
        @Override public String toString(){ return text; }
    }

    private static final String[] units = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" ");
    private static final String[] tens = "- - twenty thirty forty fifty sixty seventy eighty ninety".split(" ");

    private final Map<String, Item> items = new HashMap<>();
    private final Map<String, Block> blocks = new HashMap<>();
    private final Map<String, UnitType> crafts = new HashMap<>();
    private final Map<String, Liquid> liquids = new HashMap<>();
    /** blocks that are on the table in this question: a short name means one of them first */
    private final Seq<Block> near;

    Words(Seq<Block> near){
        this.near = near;
        for(Item i : content.items()) names(items, i.name, i);
        for(Liquid l : content.liquids()) names(liquids, l.name, l);
        for(UnitType u : content.units()) if(!u.internal && !u.hidden && !book.containsKey(u.name)) names(crafts, u.name, u);
        for(Block b : content.blocks()) if(b.hasBuilding() && b.requirements.length > 0) names(blocks, b.name, b);
    }

    /** The full name, with and without hyphens. */
    private static <T extends UnlockableContent> void names(Map<String, T> m, String name, T c){
        m.put(name, c);
        m.put(name.replace("-", ""), c);
    }

    /** Sentences, each a list of words. A number keeps its decimals, a hyphenated name stays whole. */
    List<List<Word>> read(String text){
        List<List<Word>> all = new ArrayList<>();
        String t = " " + text.toLowerCase(Locale.ROOT).replace('–', '-').replace('—', ';').replace("’", "'") + " ";
        t = t.replaceAll("(?<=\\d)\\s*(?=(s|sec|secs|seconds?|ticks?|min|mins|minutes?)\\b)", " ").replaceAll("(\\d)\\s*x\\b", "$1x").replaceAll("\\bx\\s*(\\d)", "x$1");
        t = t.replaceAll("\\bt\\s*[=+]\\s*", " at tick_or_sec ").replaceAll("[=≥]", " ").replace("/", " / ").replace(">", " least ");
        t = t.replaceAll("\\bhands[ -]off\\b", " hands_off ").replaceAll("\\boff[ -]limits\\b", " off_limits ").replaceAll("\\b(leave|left)( \\w+){0,4}? alone\\b", " $0 leave_alone ").replaceAll("\\b(do not|don't|dont|never|not to|no) (touch|change|alter|modify|edit|rotate|move|reconfigure|interfere|override|use|spend|remove|disturb)\\w*\\b", " do_not_touch ");
        t = t.replaceAll("\\bnot? (changes?|edits?|modifications?|interference|touching|alterations?)\\b", " do_not_touch ");
        t = t.replaceAll("\\b(switch|turn|shut)(e?s|ed|ing)? off\\b", " switch_off ").replaceAll("\\b(switch|turn)(e?s|ed|ing)? on\\b", " switch_on ").replaceAll("\\bset aside\\b", " set_aside ").replaceAll("\\bhold back\\b", " hold_back ").replaceAll("\\bdrops? out\\b", " drop_out ").replaceAll("\\b(logs?|signs?|goes|go) off\\b", " sign_off ").replaceAll("\\bgoes (offline|dark)\\b", " offline ");
        for(String part : t.split("(?<!\\d)[.;!?\\n]+|[.;!?\\n]+(?!\\d)")){
            List<Word> s = sentence(part);
            if(!s.isEmpty()) all.add(s);
        }
        return all;
    }

    private List<Word> sentence(String part){
        List<Word> s = new ArrayList<>();
        boolean aside = false;
        for(String raw : part.replaceAll("([,:()\\[\\]+])", " $1 ").trim().split("\\s+")){
            if(raw.isEmpty()) continue;
            if(raw.equals("(") || raw.equals("[")){ aside = true; continue; }
            if(raw.equals(")") || raw.equals("]")){ aside = false; continue; }
            Word w = word(raw);
            w.aside = aside;
            s.add(w);
        }
        join(s);
        return s;
    }

    private Word word(String raw){
        Word w = new Word();
        w.text = raw;
        Double n = number(raw);
        if(n != null){ w.num = n; return w; }
        String plain = raw.replaceAll("'s$|'$|[\"']", "");
        w.text = plain;
        for(String f : forms(plain)){
            if(w.item == null) w.item = items.get(f);
            if(w.block == null && w.item == null) w.block = blocks.get(f);
            if(w.unit == null && w.item == null && w.block == null) w.unit = crafts.get(f);
            if(w.liquid == null && w.item == null) w.liquid = liquids.get(f);
        }
        if(!w.thing()) w.block = shortName(plain);
        for(String f : forms(plain)){
            EnumSet<Idea> i = book.get(f);
            if(i != null){ w.ideas.addAll(i); break; }
        }
        if(!w.thing() && w.ideas.isEmpty()) w.item = shortItem(plain);
        if(!raw.equals(plain) && raw.endsWith("s") && w.is(Idea.person)) w.ideas.add(Idea.own);
        return w;
    }

    /** "press" for a graphite-press: the last (or first) part of a name on the table, else of the cheapest block that has it, when it is no everyday word. */
    private Block shortName(String w){
        for(String f : forms(w)){
            if(f.length() < 4) continue;
            for(Block b : near) for(String p : b.name.split("-")) if(p.equals(f)) return b;
            if(f.equals("processor")) return blocks.get("micro-processor");
            if(book.containsKey(f)) continue;
            Block best = null;
            for(Block b : content.blocks()) if(b.hasBuilding() && b.requirements.length > 0 && b.name.endsWith("-" + f) && (best == null || b.buildTime < best.buildTime)) best = b;
            if(best != null) return best;
        }
        return null;
    }

    /** "glass" for metaglass: an ending or beginning of at least four letters that only one item has. */
    private Item shortItem(String w){
        for(String f : forms(w)){
            if(f.length() < 4) continue;
            Item hit = null; int n = 0;
            for(Item i : content.items()) if(i.name.endsWith(f) || i.name.startsWith(f)){ hit = i; n++; }
            if(n == 1) return hit;
        }
        return null;
    }

    /** The word and what is left without its ending, the likeliest first. */
    static List<String> forms(String w){
        List<String> f = new ArrayList<>();
        f.add(w);
        if(w.length() > 3){
            if(w.endsWith("ies")) f.add(w.substring(0, w.length() - 3) + "y");
            if(w.endsWith("s") && !w.endsWith("ss")) f.add(w.substring(0, w.length() - 1));
            if(w.endsWith("es")) f.add(w.substring(0, w.length() - 2));
            for(String e : new String[]{"ed", "ing", "er", "ers"}) if(w.endsWith(e) && w.length() - e.length() > 2){
                String r = w.substring(0, w.length() - e.length());
                f.add(r); f.add(r + "e");
                if(r.length() > 3 && r.charAt(r.length() - 1) == r.charAt(r.length() - 2)) f.add(r.substring(0, r.length() - 1));
            }
            if(w.endsWith("d")) f.add(w.substring(0, w.length() - 1));
        }
        return f;
    }

    static Double number(String w){
        if(w.matches("#?-?\\d+(\\.\\d+)?")) return Double.parseDouble(w.replace("#", ""));
        for(int i = 1; i < units.length; i++) if(units[i].equals(w)) return (double)i;
        for(int i = 2; i < tens.length; i++){
            if(tens[i].equals(w)) return i * 10.0;
            if(w.startsWith(tens[i] + "-")) for(int k = 1; k < 10; k++) if(w.equals(tens[i] + "-" + units[k])) return i * 10.0 + k;
        }
        if(w.equals("dozen")) return 12.0;
        if(w.equals("zero")) return 0.0;
        return null;
    }

    /** Names of two words: "graphite press", "phase fabric", "micro processor". */
    private void join(List<Word> s){
        for(int i = 0; i + 1 < s.size(); i++){
            for(int len = Math.min(3, s.size() - i); len >= 2; len--){
                StringBuilder b = new StringBuilder();
                boolean ok = true;
                for(int k = 0; k < len; k++){ Word w = s.get(i + k); if(w.isNum() || w.text.length() < 2) ok = false; b.append(k > 0 ? "-" : "").append(w.text); }
                if(!ok) continue;
                Word j = new Word();
                for(String f : forms(b.toString())){ if(j.item == null) j.item = items.get(f); if(j.block == null) j.block = blocks.get(f); }
                if(!j.thing()) continue;
                j.text = b.toString();
                j.aside = s.get(i).aside;
                for(int k = 0; k < len; k++) s.remove(i);
                s.add(i, j);
                break;
            }
        }
    }
}
