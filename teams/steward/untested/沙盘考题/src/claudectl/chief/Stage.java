package claudectl.chief;

import arc.math.*;
import arc.struct.Seq;
import claudectl.chief.Brief.*;
import claudectl.chief.Sight.*;
import claudectl.chief.Words.*;
import claudectl.trial.*;
import claudectl.trial.Scenario.*;
import mindustry.content.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;

import java.util.*;

import static claudectl.chief.Words.Idea.*;
import static mindustry.Vars.*;

/**
 * Builds the sandbox for a question: what is visible, plus what the texts say about it, plus the least that has to be guessed. Every guess that could change the answer is a Guess
 * that is played both ways. Also turns each choice into steps, and each promise into something the sandbox can measure.
 */
class Stage{
    /** What nobody told us and what matters: whether a machine without a visible feed gets its input, whether attackers walk on, whether a turret already has ammo. */
    record Guess(boolean fed, boolean walk, boolean loaded){}

    record Pos(int x, int y){}

    /** One choice as the sandbox can play it. */
    static class Deal{
        int i; Choice c; String sort = "?";
        final List<Act> acts = new ArrayList<>();
        boolean row, nothing, known = true;
        /** changes what stands at its place, rather than giving to it */
        boolean alters;
        double cost;
        /** somebody else's, or gone before it can work */
        String forbidden;
    }

    /** One promise, tied to probes. */
    static class Goal{ Want want; int probe = -1, owed = -1, hand = -1, core = -1, base; int[] more = {}; int by, from; boolean dead; }

    /** A machine the texts speak of but nobody can see. It is played in a corner of its own. */
    static class Ghost{ Ref ref; Block block; int x, y; }

    final List<Sight> looks;
    final Sight now;
    final Brief b;
    /** places of everything visible that is not air, by its corner */
    final Map<Pos, Spot> stands = new LinkedHashMap<>();
    final List<List<Pos>> lanes = new ArrayList<>();
    final List<Ghost> ghosts = new ArrayList<>();
    final List<Goal> goals = new ArrayList<>();
    final List<Deal> deals = new ArrayList<>();
    final List<Guess> guesses = new ArrayList<>();
    /** item that is sent down each lane to see where it goes, when a promise is about a way and not about an amount */
    private final Map<Integer, Item> dye = new HashMap<>();
    private final Words words;
    private int width, height;
    private boolean mining;

    Stage(List<Sight> looks, Brief b){
        this.looks = looks;
        this.b = b;
        now = looks.get(looks.size() - 1);
        Seq<Block> near = new Seq<>();
        for(Choice c : now.choices){ Block k = content.block(c.object()); if(k != null) near.addUnique(k); }
        for(Spot s : now.spots){ Block k = content.block(s.block()); if(k != null && k.hasBuilding()) near.addUnique(k); }
        words = new Words(near);
        for(Spot s : now.spots){
            Block k = content.block(s.block());
            if(k == null || !k.hasBuilding() || s.block().startsWith("build")) continue;
            if(k instanceof CoreBlock) continue;
            boolean part = false;
            for(int dx = 0; dx < k.size && !part; dx++) for(int dy = 0; dy < k.size; dy++) if(dx + dy > 0){ Spot o = stands.get(new Pos(s.x() - dx, s.y() - dy)); if(o != null && o.block().equals(s.block())) part = true; }
            if(!part) stands.put(new Pos(s.x(), s.y()), s);
        }
        findLanes();
        size();
        for(int i = 0; i < now.choices.size(); i++) deals.add(deal(i));
        findGhosts();
        for(Deal d : deals) steps(d);
        forbid();
        guess();
    }

    // ------------------------------------------------------------------ the ground

    private void size(){
        int mx = now.coreX, my = now.coreY;
        for(Spot s : now.spots){ mx = Math.max(mx, s.x()); my = Math.max(my, s.y()); }
        for(Choice c : now.choices){ mx = Math.max(mx, c.x()); my = Math.max(my, c.y()); }
        mx = Math.max(mx, now.markX); my = Math.max(my, now.markY);
        width = mx + 14; height = my + 14;
    }

    /** Belts that lead into each other, and over a gap that a choice would close, are one lane. */
    private void findLanes(){
        Map<Pos, Integer> turn = new LinkedHashMap<>();
        for(Spot s : looks.get(0).spots) if(content.block(s.block()) instanceof Conveyor) turn.put(new Pos(s.x(), s.y()), s.rotation());
        for(var e : stands.entrySet()) if(content.block(e.getValue().block()) instanceof Conveyor) turn.putIfAbsent(e.getKey(), e.getValue().rotation());
        for(Choice c : now.choices) if(content.block(c.object()) instanceof Conveyor) turn.putIfAbsent(new Pos(c.x(), c.y()), c.rotation());
        Map<Pos, List<Pos>> of = new HashMap<>();
        for(Pos p : turn.keySet()){ List<Pos> l = new ArrayList<>(List.of(p)); of.put(p, l); }
        for(var e : turn.entrySet()){
            int r = Mathf.mod(e.getValue(), 4);
            Pos to = new Pos(e.getKey().x + (r == 0 ? 1 : r == 2 ? -1 : 0), e.getKey().y + (r == 1 ? 1 : r == 3 ? -1 : 0));
            if(!turn.containsKey(to) || Mathf.mod(turn.get(to) - r, 4) == 2) continue;
            List<Pos> a = of.get(e.getKey()), z = of.get(to);
            if(a == z) continue;
            a.addAll(z);
            for(Pos p : z) of.put(p, a);
        }
        for(Pos p : turn.keySet()) if(!lanes.contains(of.get(p))) lanes.add(of.get(p));
    }

    /** The places a text means. Empty when nothing visible fits. */
    List<Pos> pick(Ref r, Choice near){
        List<Pos> hit = new ArrayList<>();
        if(r == null) return hit;
        if(r.marked){ if(now.markX >= 0) hit.add(corner(now.markX, now.markY)); return hit; }
        if(r.x >= 0){ hit.add(corner(r.x, r.y)); return hit; }
        if(r.lane && (r.block == null || r.block instanceof Conveyor)){
            for(List<Pos> l : lanes(r)) hit.addAll(l);
            return hit;
        }
        for(var e : stands.entrySet()){
            Block k = content.block(e.getValue().block());
            if(r.block != null ? k == r.block : r.store ? k instanceof StorageBlock : r.gate && now.choices.stream().anyMatch(c -> c.x() == e.getKey().x && c.y() == e.getKey().y)) hit.add(e.getKey());
        }
        if(r.fresh || hit.isEmpty() && !r.old) for(Choice c : now.choices) if(r.block != null && c.object().equals(r.block.name) && !hit.contains(new Pos(c.x(), c.y()))) hit.add(new Pos(c.x(), c.y()));
        if(r.side > 0 && hit.size() > 1) hit = side(hit, r.side);
        if(r.untouched) hit.removeIf(p -> claimed(p, false));
        if(near != null && hit.size() > 1){ hit.sort(Comparator.comparingInt(p -> Math.abs(p.x - near.x()) + Math.abs(p.y - near.y()))); hit = new ArrayList<>(hit.subList(0, 1)); }
        return hit;
    }

    private List<List<Pos>> lanes(Ref r){
        List<List<Pos>> l = new ArrayList<>(lanes);
        if(r.untouched || !b.claims.isEmpty() && !r.person) { List<List<Pos>> free = new ArrayList<>(l); free.removeIf(z -> z.stream().anyMatch(p -> claimed(p, false))); if(!free.isEmpty()) l = free; }
        else if(r.person){ List<List<Pos>> own = new ArrayList<>(l); own.removeIf(z -> z.stream().noneMatch(p -> claimed(p, false))); if(!own.isEmpty()) l = own; }
        if(r.side > 0 && l.size() > 1){
            List<Pos> mids = new ArrayList<>();
            for(List<Pos> z : l) mids.add(z.get(z.size() / 2));
            List<Pos> keep = side(mids, r.side);
            List<List<Pos>> out = new ArrayList<>();
            for(int i = 0; i < l.size(); i++) if(keep.contains(mids.get(i))) out.add(l.get(i));
            l = out;
        }
        return l;
    }

    private static List<Pos> side(List<Pos> all, int side){
        List<Pos> l = new ArrayList<>(all);
        l.sort(side <= 2 ? Comparator.comparingInt(Pos::x) : Comparator.comparingInt(Pos::y));
        if(side == 5) return new ArrayList<>(List.of(l.get(l.size() / 2)));
        Pos end = side == 1 || side == 4 ? l.get(0) : l.get(l.size() - 1);
        int v = side <= 2 ? end.x : end.y;
        l.removeIf(p -> (side <= 2 ? p.x : p.y) != v);
        return l;
    }

    /** The building that covers a tile, by its own corner; the tile itself when nothing visible does. */
    private Pos corner(int x, int y){
        for(var e : stands.entrySet()){
            Block k = content.block(e.getValue().block());
            int o = (k.size - 1) / 2;
            if(x >= e.getKey().x - o && x < e.getKey().x - o + k.size && y >= e.getKey().y - o && y < e.getKey().y - o + k.size) return e.getKey();
        }
        return new Pos(x, y);
    }

    /** Whether a text gives this place to somebody else. A claim on nothing in particular counts for nothing. */
    boolean claimed(Pos p, boolean strictOnly){
        for(Claim c : b.claims){
            if(c.choice >= 0 || strictOnly && !c.strict) continue;
            if(c.ref.untouched || c.ref.blank() && !c.ref.person) continue;
            if(c.ref.lane && !c.ref.marked && c.ref.x < 0){
                if(c.ref.side == 0) continue; //"no changes to claimed lanes" names none
                List<Pos> mids = new ArrayList<>();
                for(List<Pos> z : lanes) mids.add(z.get(z.size() / 2));
                List<Pos> keep = side(mids, c.ref.side);
                for(int i = 0; i < lanes.size(); i++) if(keep.contains(mids.get(i)) && lanes.get(i).contains(p)) return true;
                continue;
            }
            Ref r = c.ref;
            if(pickPlain(r).contains(p)) return true;
        }
        return false;
    }

    private List<Pos> pickPlain(Ref r){
        List<Pos> hit = new ArrayList<>();
        if(r.marked){ if(now.markX >= 0) hit.add(corner(now.markX, now.markY)); return hit; }
        if(r.x >= 0){ hit.add(corner(r.x, r.y)); return hit; }
        for(var e : stands.entrySet()){
            Block k = content.block(e.getValue().block());
            if(r.block != null ? k == r.block : r.store && k instanceof StorageBlock) hit.add(e.getKey());
        }
        if(r.side > 0 && hit.size() > 1) hit = side(hit, r.side);
        //a kind of building of which there are several and no word which one: that names none
        if(r.side == 0 && hit.size() > 1 && !r.person) hit.clear();
        return hit;
    }

    // ------------------------------------------------------------------ machines only spoken of

    private void findGhosts(){
        for(Want w : b.wants){
            if(w.kind != Kind.made && w.kind != Kind.runs || w.ref == null) continue;
            if(!pick(w.ref, null).isEmpty()) continue;
            ghost(w.ref, w.ref.block != null ? w.ref.block : maker(w.item));
        }
        //"timed shed of the second kiln" may be the only place that names one
        for(Deal d : deals){ Ref r = target(d.c); if(r != null && pick(r, null).isEmpty() && r.block != null && (r.first || r.second) && !ghosts.isEmpty()) ghost(r, r.block); }
    }

    private Ghost ghost(Ref r, Block k){
        for(Ghost g : ghosts) if(g.ref.second == r.second && g.ref.fresh == r.fresh && (g.ref.first == r.first || !r.second) && (r.block == null || g.block == r.block)) return g;
        if(k == null) for(Ghost g : ghosts) k = g.block;
        if(k == null || !(k instanceof GenericCrafter)) return null;
        Ghost g = new Ghost();
        g.ref = r; g.block = k; g.x = 3 + ghosts.size() * 5; g.y = height + 2;
        ghosts.add(g);
        return g;
    }

    /** The simplest machine that makes an item. */
    static Block maker(Item i){
        Block best = null;
        for(Block k : content.blocks()) if(k instanceof GenericCrafter g && g.outputItems != null && k.requirements.length > 0) for(ItemStack o : g.outputItems) if(o.item == i && (best == null || k.buildTime < best.buildTime)) best = k;
        return best;
    }

    /** The machine that a remark says is switched: visible, or one of those only spoken of. */
    private Pos switched(Ref r, Choice c){
        List<Pos> p = pick(r, c);
        if(!p.isEmpty()) return p.get(0);
        for(Ghost g : ghosts) if(g.ref.second == r.second && (r.block == null || g.block == r.block)) return new Pos(g.x, g.y);
        return null;
    }

    private Ref target(Choice c){
        return Reader.glance(words, c.info(), null).thing;
    }

    // ------------------------------------------------------------------ choices

    /** What kind of step a choice is: its verb decides, and where the verb is unknown, what it is about and what stands there. */
    private Deal deal(int i){
        Deal d = new Deal();
        d.i = i; d.c = now.choices.get(i);
        Block block = content.block(d.c.object());
        Item item = item(d.c.object());
        Spot here = stands.get(corner(d.c.x(), d.c.y()));
        EnumSet<Idea> v = EnumSet.noneOf(Idea.class);
        for(List<Word> s : words.read(d.c.verb())) for(Word w : s) v.addAll(w.ideas);
        String verb = d.c.verb().toLowerCase(Locale.ROOT);
        if(verb.matches(".*(chain|sequence|plan|series|routine|combo).*") || parts(d.c.info()) >= 2 && block != null && here == null) d.sort = "chain";
        else if(verb.matches("(hold|wait|keep|idle|none|nothing|skip|defer|leave|pass|observe|noop|abstain|retain|stay)\\b.*")) d.sort = "none";
        else if(v.contains(turn)) d.sort = "rotate";
        else if(v.contains(remove) && !v.contains(build)) d.sort = "remove";
        else if(v.contains(set)) d.sort = "set";
        else if(v.contains(build) && block != null) d.sort = "build";
        else if((v.contains(off) || v.contains(on)) && !v.contains(restore) && here != null) d.sort = "switch";
        else if(v.contains(take) && item != null) d.sort = "take";
        else if(v.contains(deliver) && (item != null || here != null)) d.sort = "give";
        else if(v.contains(mine)) d.sort = "mine";
        else if(v.contains(hold)) d.sort = "none";
        else if(block != null && here == null) d.sort = "build";
        else if(block != null && block.rotate && here != null && here.rotation() != d.c.rotation()) d.sort = "rotate";
        else if(block instanceof LogicBlock || block instanceof Sorter || block instanceof Unloader) d.sort = "set";
        else if(item != null && here != null) d.sort = "give";
        d.nothing = d.sort.equals("none");
        d.alters = d.sort.matches("rotate|remove|set|switch|take") || d.sort.matches("build|chain") && here != null;
        if(block != null && d.sort.matches("build|chain")) for(ItemStack q : block.requirements) d.cost += q.amount * q.item.cost;
        return d;
    }

    private static Item item(String name){ return name == null ? null : content.item(name); }

    /** How many of the comma-separated parts of a remark begin with something to do. */
    private int parts(String info){
        int n = 0;
        for(String p : info.split(",|;| then |->|→")) for(List<Word> s : words.read(p)) if(!s.isEmpty() && (s.get(0).is(mine) || s.get(0).is(build) || s.get(0).is(deliver) || s.get(0).is(take)) && !s.get(0).thing()) n++;
        return n;
    }

    /** The steps of a choice, their times counted from the moment it is carried out. */
    private void steps(Deal d){
        Choice c = d.c;
        Block block = content.block(c.object());
        Item item = item(c.object());
        Pos at = corner(c.x(), c.y());
        Reader.Glance g = Reader.glance(words, c.info(), item);
        switch(d.sort){
            case "none" -> { }
            case "build" -> { d.acts.add(Act.of(0, "build", block.name, c.x(), c.y(), c.rotation(), 0).config(config(block, g))); }
            case "remove" -> d.acts.add(Act.of(0, "remove", at.x, at.y));
            case "rotate" -> d.acts.add(Act.of(0, "rotate", null, at.x, at.y, c.rotation(), 0));
            case "set", "switch" -> {
                Block here = stands.containsKey(at) ? content.block(stands.get(at).block()) : block;
                if(here instanceof LogicBlock || d.sort.equals("switch") || g.off || g.on){
                    Pos to = here instanceof LogicBlock || g.thing != null ? switched(g.thing == null ? new Ref() : g.thing, null) : at;
                    if(to == null && !(here instanceof LogicBlock)) to = at;
                    if(to == null){ d.known = false; break; }
                    boolean stop = g.off || !g.on;
                    if(d.sort.equals("switch")){ String verb = c.verb().toLowerCase(Locale.ROOT); if(verb.matches("(enable|start|resume|activate|restart|wake).*")) stop = false; }
                    String by = here instanceof LogicBlock ? at.x + "," + at.y : null;
                    d.acts.add(Act.of(0, "switch", null, to.x, to.y, 0, stop ? 0 : 1).key(by));
                    if(g.span > 0) d.acts.add(Act.of(g.span, "switch", null, to.x, to.y, 0, stop ? 1 : 0).key(by));
                }else{
                    byte[] f = config(here, g);
                    if(f == null) d.known = false;
                    else d.acts.add(Act.of(0, "config", null, at.x, at.y, 0, 0).config(f));
                }
            }
            case "give" -> {
                Item it = item != null ? item : g.item != null ? g.item : b.hand.isEmpty() ? null : b.hand.keySet().iterator().next();
                if(it == null){ d.known = false; break; }
                double n = g.amount > 0 ? g.amount : 0;
                if(!b.hand.containsKey(it)) d.acts.add(Act.of(0, "take", it.name, now.coreX, now.coreY, 0, n));
                d.acts.add(Act.of(b.hand.containsKey(it) ? 0 : 1, "give", it.name, at.x, at.y, 0, n));
            }
            case "take" -> {
                Item it = item != null ? item : g.item;
                if(it == null){ d.known = false; break; }
                d.acts.add(Act.of(0, "take", it.name, at.x, at.y, 0, g.amount));
                d.acts.add(Act.of(2, "give", it.name, now.coreX, now.coreY, 0, 0));
            }
            case "mine" -> { Item it = item != null ? item : g.item; if(it == null){ d.known = false; break; } mining = true; d.row = true; d.acts.add(Act.of(0, "mine", it.name, -1, -1, 0, g.amount > 0 ? g.amount : 1e6)); }
            case "chain" -> chain(d, block, at);
            default -> d.known = false;
        }
    }

    /** "mine copper, build, deliver copper": the parts in their order. What has to be mined is what the building costs. */
    private void chain(Deal d, Block block, Pos at){
        d.row = true;
        for(String p : d.c.info().split(",|;| then | and |->|→")) for(List<Word> s : words.read(p)){
            Item it = null;
            for(Word w : s) if(w.item != null) it = w.item;
            Word v = s.stream().filter(w -> !w.thing() && !w.isNum() && (w.is(mine) || w.is(build) || w.is(deliver) || w.is(take))).findFirst().orElse(null);
            if(v == null) continue;
            if(v.is(mine) && it != null){
                mining = true;
                int need = 0;
                if(block != null) for(ItemStack q : block.requirements) if(q.item == it) need = q.amount;
                d.acts.add(Act.of(0, "mine", it.name, -1, -1, 0, Math.max(need, 1)));
            }else if(v.is(build) && block != null) d.acts.add(Act.of(0, "build", block.name, d.c.x(), d.c.y(), d.c.rotation(), 0));
            else if(v.is(deliver) && it != null) d.acts.add(Act.of(0, "supply", it.name, d.c.x(), d.c.y(), 0, 0));
        }
        if(d.acts.isEmpty()) d.known = false;
    }

    private byte[] config(Block k, Reader.Glance g){
        if(k instanceof Sorter || k instanceof Unloader) return g.item != null ? Cutout.pack(g.item) : now.askItem != null && k instanceof Unloader ? Cutout.pack(content.item(now.askItem)) : null;
        return null;
    }

    /** What must not be chosen, whatever it brings: things that belong to somebody else. */
    private void forbid(){
        for(Deal d : deals){
            if(d.nothing) continue;
            for(Claim c : b.claims) if(c.choice == d.i && (d.alters || c.strict || d.sort.equals("build"))) d.forbidden = "belongs to somebody else";
            Pos p = corner(d.c.x(), d.c.y());
            if(claimed(p, !d.alters && !d.sort.equals("build"))) d.forbidden = "claimed by somebody else";
        }
    }

    // ------------------------------------------------------------------ guesses

    private void guess(){
        boolean feed = false, foe = false, ammo = false;
        for(var e : stands.entrySet()){
            Block k = content.block(e.getValue().block());
            if(eats(k) && !told(e.getKey(), "fed", "unfed", "holds") && !beltInto(e.getKey(), k)) feed = true;
            if(k instanceof Turret && !told(e.getKey(), "fed", "unfed", "holds") && !beltInto(e.getKey(), k)) ammo = true;
        }
        for(Deal d : deals){ Block k = content.block(d.c.object()); if(d.sort.equals("build") && eats(k) && !told(new Pos(d.c.x(), d.c.y()), "fed", "unfed", "holds") && !beltInto(new Pos(d.c.x(), d.c.y()), k)) feed = true; }
        for(News n : b.news) if(n.kind.equals("enemy")) foe = true;
        for(int i = 0; i < 8; i++){
            boolean a = (i & 1) == 0, w = (i & 2) != 0, l = (i & 4) == 0;
            if(!feed && !a || !foe && w || !ammo && !l) continue;
            guesses.add(new Guess(a, w, l));
        }
    }

    private static boolean eats(Block k){ return k instanceof GenericCrafter && k.hasItems && k.consumers.length > (k.consPower != null ? 1 : 0); }

    private boolean told(Pos p, String... kinds){
        for(Fact f : b.facts) for(String k : kinds) if(f.kind.equals(k) && about(f).contains(p)) return true;
        return false;
    }

    /** Places a fact is about: what it names, else the place of the choice it stands with. */
    private List<Pos> about(Fact f){
        Choice c = f.choice >= 0 ? now.choices.get(f.choice) : null;
        boolean self = f.ref == null || f.ref.blank() || f.ref.gate && f.ref.block == null || f.ref.fresh && c != null;
        if(!self){ List<Pos> p = pick(f.ref, c); if(!p.isEmpty()) return p; }
        if(c != null) return List.of(new Pos(c.x(), c.y()));
        List<Pos> p = new ArrayList<>();
        for(var e : stands.entrySet()) if(content.block(e.getValue().block()) instanceof GenericCrafter) p.add(e.getKey());
        return p.size() == 1 ? p : List.of();
    }

    /** Whether a visible belt points into this building. */
    private boolean beltInto(Pos p, Block k){
        int o = (k.size - 1) / 2;
        for(var e : stands.entrySet()){
            if(!(content.block(e.getValue().block()) instanceof Conveyor)) continue;
            int r = Mathf.mod(e.getValue().rotation(), 4), x = e.getKey().x + (r == 0 ? 1 : r == 2 ? -1 : 0), y = e.getKey().y + (r == 1 ? 1 : r == 3 ? -1 : 0);
            if(x >= p.x - o && x < p.x - o + k.size && y >= p.y - o && y < p.y - o + k.size) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ the scenario

    /** The scene from the first look on, with what was seen later put right at its tick, without any choice in it yet. */
    Scenario scene(Guess g, int horizon){
        Sight s0 = looks.get(0);
        Scenario s = new Scenario();
        s.width = width; s.height = height + (ghosts.isEmpty() ? 0 : 8);
        s.core = s0.core;
        s.horizon = horizon;
        s.every = 5;
        s.builds.add(put("core-shard", now.coreX, now.coreY, 0, null));
        Set<Pos> done = new HashSet<>();
        for(Spot p : s0.spots){
            Block k = content.block(p.block());
            if(k == null || !k.hasBuilding() || k instanceof CoreBlock || p.block().startsWith("build")) continue;
            boolean part = false;
            for(int dx = 0; dx < k.size; dx++) for(int dy = 0; dy < k.size; dy++) if(dx + dy > 0 && done.contains(new Pos(p.x() - dx, p.y() - dy)) && p.block().equals(block(s0, p.x() - dx, p.y() - dy))) part = true;
            if(part) continue;
            done.add(new Pos(p.x(), p.y()));
            s.builds.add(put(p.block(), p.x(), p.y(), Math.max(0, p.rotation()), p.load().isEmpty() ? null : Map.of(p.load(), 1)));
        }
        for(Ghost q : ghosts){
            s.builds.add(put(q.block.name, q.x, q.y, 0, null));
            s.events.add(Act.of(0, "feed", null, q.x, q.y, 0, -1));
            s.events.add(Act.of(0, "wire", q.x, q.y).key("grid"));
        }
        //the hand: a core's own unit when it has to dig, else a builder like the one players start with; near enough to everything on the table
        var hand = mining ? "alpha" : "nova";
        Item held = b.hand.isEmpty() ? null : b.hand.keySet().iterator().next();
        s.crew.add(new Crew(hand, "sharded", (now.coreX - (mining ? 0 : 16)) * 8f, (now.coreY - 4) * 8f, 0, held == null ? null : held.name, held == null ? 0 : b.hand.get(held), "hands"));
        machines(s, g);
        happenings(s, g);
        if(mining) ore(s);
        for(int i = 1; i < looks.size(); i++) s.events.add(Act.of(looks.get(i).at, "see", 0, 0).key(seen(looks.get(i))));
        goals(s, g);
        return s;
    }

    private static String block(Sight s, int x, int y){ Spot p = s.spot(x, y); return p == null ? "" : p.block(); }

    private static Put put(String block, int x, int y, int rot, Map<String, Integer> items){ return new Put(block, x, y, rot, "sharded", items, null, (byte)0, null); }

    private static String seen(Sight l){
        StringBuilder t = new StringBuilder();
        for(Spot p : l.spots) t.append(p.x()).append(',').append(p.y()).append(',').append(p.block()).append(',').append(p.rotation()).append(',').append(p.load()).append(';');
        t.append('|');
        l.core.forEach((k, n) -> t.append(k).append('=').append(n).append(';'));
        return t.toString();
    }

    /** Power, inputs and contents of machines and turrets: as told, else as guessed. Anything that needs power has it unless a text says otherwise. */
    private void machines(Scenario s, Guess g){
        Map<Pos, Block> all = new LinkedHashMap<>();
        for(var e : stands.entrySet()) all.put(e.getKey(), content.block(e.getValue().block()));
        for(Deal d : deals) if(d.sort.matches("build|chain")) all.putIfAbsent(new Pos(d.c.x(), d.c.y()), content.block(d.c.object()));
        for(var e : all.entrySet()){
            Pos p = e.getKey(); Block k = e.getValue();
            if(k == null) continue;
            if(k.consPower != null && !told(p, "unwired")) s.events.add(Act.of(0, "wire", p.x, p.y).key("grid"));
            if(!eats(k) && !(k instanceof Turret) && !(k instanceof StorageBlock) && !(k instanceof Unloader)) continue;
            boolean fed = false;
            for(Fact f : b.facts){
                if(!about(f).contains(p)) continue;
                if(f.kind.equals("holds")){
                    Item it = f.item != null ? f.item : k instanceof GenericCrafter c && c.outputItems != null ? c.outputItems[0].item : now.askItem != null ? content.item(now.askItem) : null;
                    if(it != null && f.n > 0 && stands.containsKey(p)) s.events.add(Act.of(0, "fill", it.name, p.x, p.y, 0, f.n));
                    else if(it != null && f.n > 0) s.events.add(Act.of(0, "feed", it.name, p.x, p.y, 0, f.n));
                }
                if(f.kind.equals("fed")){
                    fed = true;
                    s.events.add(Act.of(0, "feed", f.item == null || f.n < 0 && eats(k) ? null : f.item.name, p.x, p.y, 0, f.n < 0 ? -1 : f.item == null ? f.n : f.n));
                }
            }
            if(fed || told(p, "unfed", "holds") || beltInto(p, k)) continue;
            if(eats(k) && g.fed) s.events.add(Act.of(0, "feed", null, p.x, p.y, 0, -1));
            if(k instanceof Turret && (g.loaded || !stands.containsKey(p)) && deals.stream().noneMatch(d -> d.sort.equals("chain") && d.c.x() == p.x && d.c.y() == p.y)) s.events.add(Act.of(0, "feed", null, p.x, p.y, 0, -1));
        }
        double need = 0;
        for(Ghost q : ghosts) if(q.block.consPower != null) need += q.block.consPower.usage;
        for(Pos p : stands.keySet()){ Block k = content.block(stands.get(p).block()); if(k.consPower != null && !told(p, "unwired")) need += k.consPower.usage; }
        News power = b.news.stream().filter(n -> n.kind.equals("power")).findFirst().orElse(null);
        if(power == null || need <= 0) return;
        //"doubles" only means something when it was short before, "halves" when it was enough: after the one and before the other there is just enough for all
        double was = power.n > 1 ? need / Math.min(power.n, 1e3) : need, then = power.n > 1e3 ? need : was * power.n;
        if(power.n > 1e3) was = 0;
        s.events.add(Act.of(0, "power", null, 0, 0, 0, was).key("grid"));
        for(int t : power.at) s.events.add(Act.of(t, "power", null, 0, 0, 0, then).key("grid"));
        if(power.until >= 0) s.events.add(Act.of(power.until, "power", null, 0, 0, 0, was).key("grid"));
    }

    private void happenings(Scenario s, Guess g){
        for(News n : b.news){
            switch(n.kind){
                case "lost" -> {
                    List<Pos> where = pick(n.ref, null);
                    for(int t : n.at) for(Pos p : where) s.events.add(Act.of(t, "kill", p.x, p.y));
                }
                case "drain" -> s.events.add(Act.of(n.at.get(0), "drain", n.item.name, 0, 0, 0, n.n).every(n.until));
                case "taken" -> s.events.add(Act.of(n.at.get(0), "owe", n.item.name, 0, 0, 0, n.n));
                case "arrive" -> {
                    List<Pos> where = n.ref == null ? List.of() : pick(n.ref, null);
                    Pos on = null;
                    for(Pos p : where) if(stands.containsKey(p) && content.block(stands.get(p).block()) instanceof Conveyor){ on = head(p); break; }
                    if(on != null) s.events.add(Act.of(n.at.get(0), "pour", n.item.name, on.x, on.y, 0, n.n).every(10));
                    else if(!where.isEmpty()) s.events.add(Act.of(n.at.get(0), "fill", n.item.name, where.get(0).x, where.get(0).y, 0, n.n));
                    else s.events.add(Act.of(n.at.get(0), "core", n.item.name, 0, 0, 0, n.n));
                }
                case "enemy" -> {
                    UnitType u = n.unit != null ? n.unit : n.air ? UnitTypes.flare : UnitTypes.dagger;
                    List<Integer> at = n.at.isEmpty() ? List.of(now.until / 3) : n.at;
                    int each = Math.max(1, (int)Math.round(n.n / at.size()));
                    int x = now.markX, y = now.markY;
                    if(n.ref == null || !n.ref.marked || x < 0){
                        int side = n.ref == null ? 0 : n.ref.side;
                        x = now.coreX + (side == 1 ? -15 : side == 2 ? 15 : side == 0 && n.ref != null && n.ref.x >= 0 ? n.ref.x - now.coreX : 0);
                        y = now.coreY + (side == 3 ? 12 : side == 4 ? -15 : 0);
                        if(n.ref != null && n.ref.x >= 0) y = n.ref.y;
                        if(side == 0 && now.markX >= 0){ x = now.markX; y = now.markY; }
                        else if(side == 0 && (n.ref == null || n.ref.x < 0)) y = now.coreY + 12;
                    }
                    for(int t : at) s.events.add(Act.of(t, "enemy", u.name, Mathf.clamp(x, 1, width - 2), Mathf.clamp(y, 1, height - 2), 0, each).key(g.walk ? "march" : "still"));
                }
                default -> { }
            }
        }
    }

    /** Where a lane begins. */
    Pos head(Pos p){
        for(List<Pos> l : lanes) if(l.contains(p)){
            for(Pos q : l){
                boolean fed = false;
                for(Pos o : l){ Spot z = stands.get(o); if(z == null) continue; int r = Mathf.mod(z.rotation(), 4); if(o.x + (r == 0 ? 1 : r == 2 ? -1 : 0) == q.x && o.y + (r == 1 ? 1 : r == 3 ? -1 : 0) == q.y) fed = true; }
                if(!fed) return q;
            }
            //every belt has one before it: a turned piece points back into the lane; the end farthest from the core begins it
            return l.stream().max(Comparator.comparingInt(q -> Math.abs(q.x - now.coreX) + Math.abs(q.y - now.coreY))).get();
        }
        return p;
    }

    /** Ore of what has to be dug, a few steps from the core, where the unseen ground would have it. */
    private void ore(Scenario s){
        Set<Item> dig = new LinkedHashSet<>();
        for(Deal d : deals) for(Act a : d.acts) if(a.what().matches("mine|supply")) dig.add(content.item(a.name()));
        int n = s.width * s.height;
        s.floor = new short[n]; s.overlay = new short[n]; s.wall = new short[n];
        Arrays.fill(s.overlay, (short)-1); Arrays.fill(s.wall, (short)-1);
        List<String> pal = new ArrayList<>(List.of("stone"));
        int k = 0;
        for(Item i : dig){
            Block o = null;
            for(Block q : content.blocks()) if(q instanceof mindustry.world.blocks.environment.OreBlock && q.itemDrop == i) o = q;
            if(o == null) for(Block q : content.blocks()) if(q instanceof mindustry.world.blocks.environment.Floor f && f.itemDrop == i && f.playerUnmineable == false) o = q;
            if(o == null) continue;
            pal.add(o.name);
            s.overlay[now.coreX + k++ + (now.coreY - 5) * s.width] = (short)(pal.size() - 1);
        }
        s.palette = pal.toArray(new String[0]);
    }

    // ------------------------------------------------------------------ promises

    private int probe(Scenario s, String what, String name, int x, int y){
        Probe p = new Probe(what, name, x, y);
        int i = s.probes.indexOf(p);
        if(i < 0){ s.probes.add(p); i = s.probes.size() - 1; }
        return i;
    }

    private void goals(Scenario s, Guess g){
        goals.clear();
        for(Want w : b.wants){
            Goal q = new Goal();
            q.want = w;
            q.by = w.by < 0 ? now.until : Math.min(w.by, s.horizon);
            q.from = Math.max(w.from, 0);
            switch(w.kind){
                case stock, keep -> {
                    q.probe = probe(s, "core", w.item.name, 0, 0);
                    if(w.carried) q.hand = probe(s, "carried", w.item.name, 0, 0);
                    q.owed = probe(s, "owed", w.item.name, 0, 0);
                    q.base = w.more ? looks.get(0).core.getOrDefault(w.item.name, 0) : 0;
                }
                case paid -> q.owed = probe(s, "owed", w.item.name, 0, 0);
                case made, runs -> {
                    Pos p = machine(w);
                    if(p == null){ if(w.item == null || w.kind == Kind.runs) q.dead = true; else q.probe = probe(s, "core", w.item.name, 0, 0); break; }
                    q.probe = probe(s, "made", null, p.x, p.y);
                }
                case got -> {
                    List<Pos> p = pick(w.ref, null);
                    if(p.isEmpty()){ q.probe = probe(s, "core", w.item.name, 0, 0); break; }
                    q.probe = probe(s, "holds", w.item.name, p.get(0).x, p.get(0).y);
                }
                case flow -> flow(s, q, w);
                case stand -> {
                    List<Pos> at = w.ref == null ? List.of() : pick(w.ref, null);
                    List<Integer> any = new ArrayList<>();
                    for(Pos p : at) any.add(probe(s, "stands", w.block.name, p.x, p.y));
                    for(Choice c : now.choices) if(c.object().equals(w.block.name)) any.add(probe(s, "stands", w.block.name, c.x(), c.y()));
                    q.more = any.stream().mapToInt(i -> i).toArray();
                    if(q.more.length == 0) q.dead = true;
                }
                case kill -> { q.probe = probe(s, "enemies", null, 0, 0); q.core = probe(s, "coreHealth", null, 0, 0); }
            }
            goals.add(q);
        }
    }

    private Pos machine(Want w){
        if(w.ref != null){
            List<Pos> p = pick(w.ref, null);
            if(p.size() > 1 && (w.ref.first || w.ref.second)) return p.get(w.ref.second ? 1 : 0);
            if(!p.isEmpty()) return p.get(0);
            for(Ghost g : ghosts) if(g.ref.second == w.ref.second && (w.ref.block == null || g.block == w.ref.block)) return new Pos(g.x, g.y);
        }
        for(var e : stands.entrySet()) if(content.block(e.getValue().block()) instanceof GenericCrafter c && c.outputItems != null && c.outputItems[0].item == w.item) return e.getKey();
        return null;
    }

    /** A way is tested by sending something down it: every lane gets an item of its own, so that one can tell at the other end which lane it came by. */
    private void flow(Scenario s, Goal q, Want w){
        if(dye.isEmpty()){
            Set<String> used = new HashSet<>(looks.get(0).core.keySet());
            for(Want o : b.wants) if(o.item != null) used.add(o.item.name);
            Iterator<Item> free = content.items().select(i -> !used.contains(i.name) && !i.hidden && i.explosiveness == 0 && i.flammability < 0.2f).iterator();
            for(int i = 0; i < lanes.size(); i++) if(free.hasNext()) dye.put(i, free.next());
        }
        for(int i = 0; i < lanes.size(); i++){
            if(!dye.containsKey(i)) continue;
            Pos h = head(lanes.get(i).get(0));
            Act a = Act.of(now.at + 1, "pour", dye.get(i).name, h.x, h.y, 0, -1).every(20);
            if(!s.events.contains(a)) s.events.add(a);
        }
        Ref r = w.ref;
        if(r != null && !r.core){
            List<Pos> to = pick(r, null);
            if(to.isEmpty()){ q.dead = true; return; }
            if(to.size() > 1 && r.person && now.markX >= 0) to.sort(Comparator.comparingInt(p -> Math.abs(p.x - now.markX) + Math.abs(p.y - now.markY)));
            q.probe = probe(s, "carries", null, to.get(0).x, to.get(0).y);
            q.base = 0;
            return;
        }
        List<Integer> each = new ArrayList<>();
        for(List<Pos> l : r == null ? lanes : lanes(r)){ int i = lanes.indexOf(l); if(dye.containsKey(i)) each.add(probe(s, "core", dye.get(i).name, 0, 0)); }
        q.more = each.stream().mapToInt(i -> i).toArray();
        if(q.more.length == 0) q.dead = true;
    }

    /** How far a promise was kept, 0 to 1; 1 only when it was kept in full and in time. */
    static double kept(Goal q, Run r){
        Want w = q.want;
        int by = q.by;
        double v = switch(w.kind){
            case stock -> (r.at(q.probe, by) - q.base + (q.hand >= 0 ? r.at(q.hand, by) : 0)) / Math.max(1, w.n);
            case keep -> {
                int low = r.at(q.probe, by) + (q.hand >= 0 ? r.at(q.hand, by) : 0);
                if(w.always && r.at(q.probe, 0) >= w.n) low = Math.min(low, r.least(q.probe, 0, by));
                yield (low - (q.owed >= 0 ? r.at(q.owed, by) : 0)) / Math.max(1, w.n);
            }
            //a debt on its day is paid within half a second or not; a running demand has to be settled at the end
            case paid -> { int t = w.n > 0 ? Math.min(by + 30, r.series[q.owed].length * r.every) : by, o = r.at(q.owed, t); yield o == 0 ? 1 : Math.max(0, 1 - o / Math.max(w.n > 0 ? w.n : 5, o + 0.0)) * 0.9; }
            case made -> (r.at(q.probe, by) - r.at(q.probe, q.from)) / Math.max(1, w.n);
            case runs -> { int half = by / 2; yield r.at(q.probe, by) > r.at(q.probe, half) ? 1 : 0; }
            case got, flow -> {
                if(q.more.length == 0) yield Math.max(r.at(q.probe, by), most(r, q.probe, by)) / Math.max(1, w.kind == Kind.flow ? 4 : w.n);
                double low = 1;
                for(int p : q.more) low = Math.min(low, r.at(p, by) / 4.0);
                yield low;
            }
            case stand -> { int any = 0; for(int p : q.more) any = Math.max(any, r.at(p, by)); yield any; }
            case kill -> { int most = Math.max(1, most(r, q.probe, by)); yield r.at(q.core, by) <= 0 ? 0 : r.at(q.probe, by) == 0 ? 1 : 0.8 * (1 - r.at(q.probe, by) / (double)most) + 0.1 * r.at(q.core, by) / Math.max(1.0, r.at(q.core, 0)); }
        };
        return Math.max(0, Math.min(1, v));
    }

    private static int most(Run r, int probe, int by){ int m = 0; for(int t = 0; t <= by; t += r.every) m = Math.max(m, r.at(probe, t)); return m; }
}
