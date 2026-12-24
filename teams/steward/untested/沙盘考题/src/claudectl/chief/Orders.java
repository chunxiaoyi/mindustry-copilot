package claudectl.chief;

import arc.math.*;
import arc.struct.Seq;
import claudectl.trial.*;
import claudectl.trial.Scenario.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.consumers.*;
import mindustry.world.meta.*;

import java.util.*;
import java.util.concurrent.*;

import static mindustry.Vars.*;

/**
 * "Have this standing there by then", with offers of what could be built besides. Cuts the running world out, plays it on with every set of offers in front of the thing asked for,
 * and takes the smallest set that makes it in time. When none does, it goes for the one that is done soonest and says at once what is short, by how much, and how long it would take by waiting.
 * Everything the thing costs is paid in the sandbox as in the game, so nothing has to be set aside by hand: an offer that eats what the thing needs simply ends too late.
 */
public class Orders{
    /** what is asked for; the item and its amount are what the asker thinks is short, and only used to say so */
    public record Wish(Block block, Item item, int amount, int x, int y, int rot, int deadline){}
    /** something that may be built in addition */
    public record Offer(Block block, int x, int y, int rot){
        /** "block,x,y,rotation;…" */
        public static List<Offer> read(String s){
            List<Offer> all = new ArrayList<>();
            for(String o : s.split(";")){
                String[] p = o.trim().split(",");
                Block b = p.length < 3 ? null : content.block(p[0].trim());
                if(b != null) all.add(new Offer(b, Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim()), p.length > 3 ? Integer.parseInt(p[3].trim()) : 0));
            }
            return all;
        }
    }
    /** The world's side: what is asked, and hands to do it with. */
    public interface Site{ int tick(); Wish wish(); Unit hands(); String offers(); void build(Block b, int x, int y, int rot); void cannot(Item item, int by, int later); }

    /** ticks to watch the machines before the first decision, and between later looks */
    public int watch = 30, again = 600;
    /** false lets the game go on while the sandbox works; the answer is then taken up at a later tick */
    public boolean patient = true;
    public String thoughts = "";

    private final Trial trial;
    private final Site site;
    private List<Offer> open;
    private int next = -1;
    private boolean ordered, warned;
    /** machine -> what it held a tick ago, and what came into it without anything visible giving it */
    private final Map<Building, int[]> held = new HashMap<>();
    private final Map<Building, Set<Item>> unseen = new HashMap<>();
    private Future<Result> running;
    private List<Set<Integer>> sets;
    private Scenario scene;
    private int asked;

    public Orders(Trial trial, Site site){ this.trial = trial; this.site = site; }

    public void tick(){
        Wish w = site.wish();
        if(w == null || w.block() == null) return;
        if(open == null){ open = new ArrayList<>(Offer.read(site.offers())); next = site.tick() + watch; }
        observe();
        Building there = world.build(w.x(), w.y());
        if(there != null && there.block == w.block() && there.team == site.hands().team) return;
        if(running != null){
            if(!patient && !running.isDone()) return;
            Result r = null;
            try{ r = running.get(scene.budgetMs + 25000L, TimeUnit.MILLISECONDS); }catch(Exception e){ thoughts = "" + e; }
            running = null;
            decide(r);
        }else if(site.tick() >= next && site.tick() < w.deadline()){
            ask();
            if(patient) tick();
        }
    }

    // ------------------------------------------------------------------ what the machines live on

    /** Notes inputs that turn up in a machine although nothing next to it could have brought them: somebody or something out of sight supplies it. */
    private void observe(){
        for(Building b : site.hands().team.data().buildings){
            if(!(b.block instanceof GenericCrafter) || b.items == null) continue;
            int[] now = new int[content.items().size], was = held.put(b, now);
            for(Item i : content.items()){
                now[i.id] = b.items.get(i);
                if(was != null && now[i.id] > was[i.id] && b.block.consumesItem(i) && !given(b)) unseen.computeIfAbsent(b, k -> new LinkedHashSet<>()).add(i);
            }
        }
    }

    /** Whether a neighbour could hand items over: anything that moves items and isn't pointed away from it. */
    private static boolean given(Building b){
        for(Building o : b.proximity) if(o.block.hasItems && (o.block.unloadable && o.block.group == BlockGroup.transportation || o.block.instantTransfer || o.block instanceof mindustry.world.blocks.storage.Unloader) && (!o.block.rotate || o.front() == b)) return true;
        return false;
    }

    // ------------------------------------------------------------------ the question

    private void ask(){
        Wish w = site.wish();
        Unit hands = site.hands();
        Team team = hands.team;
        CoreBuild core = team.core();
        if(core == null) return;
        //the whole map when it is small, else what matters and some room around it
        int x0 = Math.min(core.tileX(), w.x()), y0 = Math.min(core.tileY(), w.y()), x1 = Math.max(core.tileX(), w.x()), y1 = Math.max(core.tileY(), w.y());
        for(Offer o : open){ x0 = Math.min(x0, o.x); y0 = Math.min(y0, o.y); x1 = Math.max(x1, o.x); y1 = Math.max(y1, o.y); }
        boolean small = world.width() <= 160 && world.height() <= 160;
        int room = 40;
        scene = small ? Cutout.of(0, 0, world.width() - 1, world.height() - 1, team, hands) : Cutout.of(x0 - room, y0 - room, x1 + room, y1 + room, team, hands);
        int fx = scene.fromX, fy = scene.fromY, left = w.deadline() - site.tick();
        scene.horizon = Math.min(left + Math.max(left, 3600), 4 * 3600);
        scene.budgetMs = 12000;
        scene.every = 2;
        for(var e : unseen.entrySet()){
            Building b = e.getKey();
            if(!b.isValid()) continue;
            for(Item i : e.getValue()) scene.events.add(Act.of(0, "feed", i.name, b.tileX() - fx, b.tileY() - fy, 0, -1));
        }
        for(Offer o : open){
            Building twin = twin(o.block, team);
            //a second machine of a kind is offered where the first one's supply reaches it too; that is what makes it an offer
            if(twin == null || unseen.containsKey(twin)) for(Consume c : o.block.consumers) if(c instanceof ConsumeItems q) for(ItemStack s : q.items) if(twin == null || unseen.get(twin).contains(s.item)) scene.events.add(Act.of(0, "feed", s.item.name, o.x - fx, o.y - fy, 0, -1));
            if(o.block.consPower != null && (twin == null || twin.power != null && twin.power.status > 0.5f)) scene.events.add(Act.of(0, "wire", o.x - fx, o.y - fy).key("grid"));
        }
        scene.probes.add(new Probe("stands", w.block().name, w.x() - fx, w.y() - fy));
        for(ItemStack s : w.block().requirements) scene.probes.add(new Probe("missing", s.item.name, 0, 0));
        sets = new ArrayList<>();
        int n = Math.min(open.size(), 3);
        for(int m = 0; m < 1 << n; m++){ Set<Integer> s = new LinkedHashSet<>(); for(int i = 0; i < n; i++) if((m >> i & 1) != 0) s.add(i); sets.add(s); }
        sets.sort(Comparator.comparingInt(Set::size));
        for(int gift = 0; gift < 2; gift++) for(Set<Integer> s : sets) scene.options.add(new Option((gift == 1 ? "gift " : "") + s, acts(s, gift == 1, fx, fy), false));
        asked = site.tick();
        running = trial.ask(scene);
    }

    private static Building twin(Block k, Team team){
        Seq<Building> all = team.data().getBuildings(k);
        return all == null || all.isEmpty() ? null : all.first();
    }

    /** What is already in the hands' queue, then the offers, then the thing itself. A gift fills the core with all that these cost, to see whether stock is what stands in the way. */
    private List<Act> acts(Set<Integer> set, boolean gift, int fx, int fy){
        Wish w = site.wish();
        List<Act> a = new ArrayList<>();
        if(gift) for(var e : bill(set).entrySet()){ if(!made(e.getKey())) a.add(Act.of(0, "core", e.getKey().name, 0, 0, 0, e.getValue())); }
        for(int i : set){ Offer o = open.get(i); a.add(Act.of(0, "build", o.block.name, o.x - fx, o.y - fy, o.rot, 0)); }
        for(BuildPlan p : site.hands().plans) if(!p.breaking && !(p.x == w.x() && p.y == w.y())) a.add(Act.of(0, "build", p.block.name, p.x - fx, p.y - fy, p.rotation, 0).config(Cutout.pack(p.config)));
        a.add(Act.of(0, "build", w.block().name, w.x() - fx, w.y() - fy, w.rot(), 0));
        return a;
    }

    /** Whether a machine here or on offer turns this item out, so that its stock grows by itself. */
    private boolean made(Item i){
        for(Building b : held.keySet()) if(b.isValid() && makes(b.block, i)) return true;
        for(Offer o : open) if(makes(o.block, i)) return true;
        return false;
    }

    private static boolean makes(Block k, Item i){
        if(k instanceof GenericCrafter g && g.outputItems != null) for(ItemStack s : g.outputItems) if(s.item == i) return true;
        return false;
    }

    private Map<Item, Integer> bill(Set<Integer> set){
        Map<Item, Integer> m = new LinkedHashMap<>();
        for(ItemStack s : site.wish().block().requirements) m.merge(s.item, cost(s), Integer::sum);
        for(int i : set) for(ItemStack s : open.get(i).block.requirements) m.merge(s.item, cost(s), Integer::sum);
        return m;
    }

    private static int cost(ItemStack s){ return Mathf.round(s.amount * state.rules.buildCostMultiplier); }

    // ------------------------------------------------------------------ the answer

    private void decide(Result r){
        next = site.tick() + again;
        Wish w = site.wish();
        int left = w.deadline() - asked;
        if(r == null || r.error != null){
            thoughts = "no sandbox: " + (r == null ? trial.lastError : r.error);
            order(Set.of()); //the thing itself was asked for in any case
            return;
        }
        StringBuilder log = new StringBuilder("t=" + asked + " left " + left + ":");
        int n = sets.size(), pick = -1, soon = 0;
        int[] ready = new int[2 * n];
        for(int i = 0; i < 2 * n; i++){
            Run q = r.runs.get(i);
            ready[i] = q.error != null || q.series == null ? -1 : q.first(0, 1);
            log.append(' ').append(q.name).append(q.cut ? " cut " : " ").append(ready[i]);
        }
        for(int i = 0; i < n; i++){
            if(ready[i] >= 0 && ready[i] <= left && (pick < 0 || sets.get(i).size() == sets.get(pick).size() && worth(sets.get(i)) < worth(sets.get(pick)))) pick = i;
            if(ready[i] >= 0 && (ready[soon] < 0 || ready[i] < ready[soon])) soon = i;
        }
        log.append(" -> ").append(pick < 0 ? "too late, " + sets.get(soon) : sets.get(pick));
        thoughts = log.toString();
        if(pick < 0 && !warned) warn(r, ready, soon, left, n);
        order(sets.get(pick < 0 ? soon : pick));
    }

    private double worth(Set<Integer> s){ double v = 0; for(int i : s) for(ItemStack q : open.get(i).block.requirements) v += q.amount * q.item.cost; return v; }

    /** Which item keeps it from being in time: the one that is short for the cheapest set that would work with a full core; where stock is not the trouble, the thing's own missing part at the deadline. */
    private void warn(Result r, int[] ready, int soon, int left, int n){
        warned = true;
        int later = ready[soon] < 0 ? -1 : ready[soon] - left;
        CoreBuild core = site.hands().team.core();
        for(int i = 0; i < n; i++){
            if(ready[n + i] < 0 || ready[n + i] > left) continue;
            Item most = null; int by = 0; double share = 0;
            for(var e : bill(sets.get(i)).entrySet()){
                int lack = made(e.getKey()) ? 0 : e.getValue() - core.items.get(e.getKey());
                if(lack > 0 && lack / (double)e.getValue() > share){ share = lack / (double)e.getValue(); most = e.getKey(); by = lack; }
            }
            if(most != null){ site.cannot(most, by, later); return; }
        }
        ItemStack[] need = site.wish().block().requirements;
        int worst = 0;
        for(int i = 1; i < need.length; i++) if(r.runs.get(soon).at(1 + i, left) > r.runs.get(soon).at(1 + worst, left)) worst = i;
        site.cannot(need[worst].item, Math.max(1, r.runs.get(soon).at(1 + worst, left)), later);
    }

    private void order(Set<Integer> set){
        Wish w = site.wish();
        List<Offer> take = new ArrayList<>();
        for(int i : set) take.add(open.get(i));
        for(Offer o : take) site.build(o.block, o.x, o.y, o.rot);
        open.removeAll(take);
        if(!ordered || !take.isEmpty()){ ordered = true; site.build(w.block(), w.x(), w.y(), w.rot()); }
    }
}
