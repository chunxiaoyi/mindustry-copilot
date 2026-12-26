package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.ForceProjector;
import mindustry.world.blocks.power.*;

import java.util.*;

import static mindustry.Vars.*;

/** Picks places one after the other that really work: the block fits, one grid can carry it, and what it needs gets there. */
class AuraPicker{
    final AuraSite site;
    /** by family, null for one that isn't asked for */
    final AuraHalo[] halo = new AuraHalo[3];
    /** everything planned so far */
    final Seq<BuildPlan> plans = new Seq<>();
    private final ObjectMap<BuildPlan, PowerGraph> grown = new ObjectMap<>();
    /** whether a new store may be planned that somebody fills by hand */
    boolean larder;
    /** nothing there has to be paid or fed */
    final boolean cheat = player.team().rules().cheat;
    /** why places were turned down, for the reports */
    final ObjectIntMap<String> refused = new ObjectIntMap<>();
    /** the last search ran out of time */
    boolean more;
    /** where it stopped among the places that get their items by themselves, for what, and what it had found there */
    private @Nullable Block of;
    private int at;
    private @Nullable AuraHalo.Spot held;
    /** whether the search has got to the open map, and which places it leaves out there */
    private boolean open, asked;
    private @Nullable boolean[] dark;
    /** also counts what faster machines draw, and leaves the grid some air */
    boolean careful;
    /** the best place that was turned down only because its grid has too little to spare, how much too little and how much there is, per tick */
    @Nullable AuraHalo.Spot dim;
    float dimLacks, dimHas;
    private final ObjectMap<Block, Seq<int[]>> served = new ObjectMap<>();
    /** places turned down for lack of power or links, which may be free again after something else moved */
    private final Seq<int[]> later = new Seq<>();

    AuraPicker(AuraSite site){
        this.site = site;
    }

    AuraHalo.Kind plain(Block b){
        AuraHalo.Kind k = new AuraHalo.Kind(b, false);
        return cheat && k.extra().any() ? new AuraHalo.Kind(b, true) : k;
    }

    /** Asks for the maps that {@link #find} reads. Before the halos are filled. */
    void prepare(Block b){
        AuraHalo h = halo[AuraHalo.family(b)];
        AuraHalo.Kind k = plain(b);
        h.map(k);
        if(!cheat && k.must().isEmpty() && k.extra().any()) h.map(new AuraHalo.Kind(b, true));
    }

    @Nullable AuraHalo.Spot find(Block b){
        return find(b, Long.MAX_VALUE);
    }

    /**
     * The best place for one more of these, not put in yet. Null when nothing is left that gives anything, or when the time was
     * over; then {@link #more} is set and the next call goes on, places that were turned down stay so.
     */
    @Nullable AuraHalo.Spot find(Block b, long until){
        if(!more || of != b){
            at = 0;
            held = null;
            open = asked = false;
            dark = null;
        }
        more = false;
        of = b;
        AuraHalo h = halo[AuraHalo.family(b)];
        AuraHalo.Kind k = plain(b);
        Seq<Item> must = cheat ? new Seq<>() : k.must(), extra = cheat ? new Seq<>() : k.extra();
        AuraHalo.Spot top = held;
        //where its items come by themselves there are few places, so each of them is looked at
        if(top == null && at >= 0 && (must.any() || extra.any())){
            AuraHalo.Kind f = must.any() ? k : new AuraHalo.Kind(b, true);
            int m = h.map(f);
            Seq<int[]> l = served.get(b);
            if(l == null) served.put(b, l = served(b, must.any() ? must : extra, must));
            l.sort(o -> -h.score(m, o[0]) * site.land(b.size, o[0] % h.w, o[0] / h.w));
            for(; at < l.size; at++){
                int[] o = l.get(at);
                Slice.breathe();
                float g = h.score(m, o[0]);
                if(g <= 1e-3f) break;
                if(site.taken[b.size][o[0]] != 0) continue;
                AuraHalo.Spot s = new AuraHalo.Spot(f, o[0] % h.w, o[0] / h.w, null);
                s.gain = g;
                s.land = site.land(b.size, s.x, s.y);
                if(o[1] == 1){
                    Seq<BuildPlan> t = site.beside(b, s.x, s.y, must, plans);
                    if(t == null) continue;
                    s.with.addAll(t);
                }
                if(works(s, false)){
                    top = held = s;
                    break;
                }
                if(System.nanoTime() > until){
                    at++;
                    more = true;
                    return null;
                }
            }
        }
        at = -1;
        if(must.any() && !larder) return top;
        int m = h.map(k);
        if(!open) h.scan(m, site, null);
        open = true;
        for(int guard = 0; guard < 4000; guard++){
            Slice.breathe();
            int at = h.best(), had = later.size;
            if(at < 0) break;
            AuraHalo.Spot s = new AuraHalo.Spot(k, at % h.w, at / h.w, null);
            s.gain = h.score(m, at);
            s.land = site.land(b.size, s.x, s.y);
            if(top != null && s.rank() <= top.rank()) break;
            Seq<BuildPlan> t = must.any() ? site.larder(b, s.x, s.y, must, plans) : null;
            if(t != null) s.with.addAll(t);
            if(must.any() && t == null) refuse(b, at, "no room for a store", false);
            else if(works(s, true)) return s;
            //the first one without power is remembered as what could be; the others for which that is plain needn't be looked at
            if(!asked && later.size > had){
                asked = true;
                dark = dark(k);
                if(dark != null) h.scan(m, site, dark);
            }
            h.row(at / h.w, site, dark);
            if(System.nanoTime() > until){
                more = true;
                return null;
            }
        }
        return top;
    }

    /** Where it would surely be turned down for lack of power. */
    @Nullable boolean[] dark(AuraHalo.Kind k){
        boolean[] dark = site.dark(k.block, k.draw, careful);
        AuraHalo h = halo[k.family];
        if(dark == null || !careful || h.family != AuraHalo.SPEED) return dark;
        //generators in reach may make up for what it draws
        boolean copied = false;
        for(int i = 0; i < h.n; i++) if(h.free(i)){
            if(!copied) dark = dark.clone();
            copied = true;
            Slice.breathe();
            int far = Mathf.ceil((k.range + h.half[i]) / tilesize) + 1, cx = h.who[i].tile.x, cy = h.who[i].tile.y;
            for(int y = Math.max(0, cy - far); y <= Math.min(h.h - 1, cy + far); y++) Arrays.fill(dark, Math.max(0, cx - far) + y * h.w, Math.min(h.w - 1, cx + far) + 1 + y * h.w, false);
        }
        return dark;
    }

    /** Places where a projector would get these items without anybody carrying them. The second number says whether unloaders have to go up for it. */
    Seq<int[]> served(Block b, Seq<Item> need, Seq<Item> must){
        Seq<int[]> l = new Seq<>();
        IntSet seen = new IntSet();
        Place look = (x, y) -> {
            long m = site.fed(b, x, y);
            if(!need.contains(i -> (m & Flow.bit(i)) == 0)) l.add(new int[]{x + y * site.w, 0});
        };
        IntMap<Long> old = site.known.get(b);
        if(old != null) for(var e : old) if(seen.add(e.key)) look.at(e.key % site.w, e.key / site.w);
        for(var e : site.feeds){
            Slice.breathe();
            around(b, e.key % site.w, e.key / site.w, 1, seen, look);
        }
        if(must.any()) for(Building s : site.stores) if(site.holds(s, must))
            around(b, s.tile.x, s.tile.y, s.block.size + 1, seen, (x, y) -> l.add(new int[]{x + y * site.w, 1}));
        return l;
    }

    private interface Place{
        void at(int x, int y);
    }

    /** every place where this block would lie over a tile, or within some tiles of it */
    private void around(Block b, int tx, int ty, int far, IntSet seen, Place then){
        int r = b.size + far - 1;
        for(int x = tx - r; x <= tx + r; x++) for(int y = ty - r; y <= ty + r; y++){
            //the edge of the map and what stands there won't move, a place taken by something planned may be free again later
            if(x < 0 || y < 0 || x >= site.w || y >= site.h) continue;
            if(seen.add(x + y * site.w)) then.at(x, y);
        }
    }

    private void refuse(Block b, int at, String why, boolean mayChange){
        refused.increment(why);
        site.taken[b.size][at]++;
        if(mayChange) later.add(new int[]{b.size, at});
    }

    boolean works(AuraHalo.Spot s, boolean remember){
        Block b = s.kind.block;
        int at = s.x + s.y * site.w;
        Seq<BuildPlan> others = new Seq<>(plans);
        others.addAll(s.with);
        //the game would mind the standing projectors that are thought away; the site knows about the ground and everything else
        String no = !site.through ? Plan.whyNot(b, s.x, s.y, 0, others) : others.contains(p -> Plan.overlap(b, s.x, s.y, p.block, p.x, p.y)) ? "taken" : null;
        if(no != null){
            if(remember) refuse(b, at, "the game says no", false);
            return false;
        }
        if(halo[s.kind.family].harms(s.kind, s.x, s.y)){
            if(remember) refuse(b, at, "would starve a reactor", false);
            return false;
        }
        if(b instanceof ForceProjector shield){
            Seq<BuildPlan> walls=AuraScreen.propose(site,shield,s.x,s.y,others);
            if(walls==null){
                if(remember) refuse(b,at,"no wall in front",false);
                return false;
            }
            others.addAll(walls);
            s.with.addAll(walls);
        }
        s.wire = cheat ? new AuraSite.Wire() : site.wire(b, s.x, s.y, others, grown, s.kind.draw);
        s.asks = s.needs = s.kind.draw;
        PowerGraph g = s.wire == null ? site.lean : s.wire.grid;
        float miss = 0f;
        if(careful && !cheat && g != null){
            AuraHalo h = halo[s.kind.family];
            float back = h.back(s.kind, s.x, s.y, g);
            //it lacks some for sure, and something better does as well
            if((s.wire == null && back <= 0f || s.kind.draw - back > site.margin(g)) && dim != null && s.rank() <= dim.rank()){
                if(remember) refuse(b, at, "no power", true);
                return false;
            }
            float thirst = h.thirst(s.kind, s.x, s.y, g);
            s.asks += thirst;
            s.needs = s.asks - back;
            //its own draw has to be there from the start, unless the generators in its reach pull the grid up by themselves
            if(site.spare(g) < s.kind.draw){
                if(!lifts(g, s.kind, thirst, back)) s.needs = Math.max(s.kind.draw, s.needs);
                else if(s.wire == null){
                    s.wire = site.wire(b, s.x, s.y, others, grown, Float.NEGATIVE_INFINITY);
                    if(s.wire != null && s.wire.grid != g) s.wire = null;
                }
            }
            miss = s.needs - site.margin(g);
            if(miss > 0f && (dim == null || s.rank() > dim.rank())){
                dim = s;
                dimLacks = miss;
                dimHas = site.margin(g);
            }
        }
        if(s.wire == null || miss > 0f){
            if(remember) refuse(b, at, "no power", true);
            return false;
        }
        if(s.wire.node != null) s.with.add(s.wire.node);
        return true;
    }

    /**
     * On a grid that is short an overdrive projector only gives as much as its share of the power (realBoost is multiplied by the
     * efficiency). The generators it reaches make a little more all the same, so the share grows, and so on: whether that ends
     * with everybody having enough.
     */
    private boolean lifts(PowerGraph g, AuraHalo.Kind k, float thirst, float back){
        if(back <= 0f) return false;
        float makes = site.makes(g), draws = makes - site.spare(g) + k.draw, share = makes / draws;
        for(int i = 0; i < 50; i++){
            float part = Math.max(0f, k.strength * Math.min(1f, share) - 1f) / (k.strength - 1f), now = (makes + back * part) / (draws + thirst * part);
            if(now >= 1f) return true;
            if(now <= share + 1e-4f) return false;
            share = now;
        }
        return false;
    }

    /** A second look at the places that had no power, after others have moved. */
    void again(){
        for(int[] l : later) site.taken[l[0]][l[1]]--;
        later.clear();
    }

    void put(AuraHalo.Spot s){
        halo[s.kind.family].place(s, true);
        BuildPlan p = new BuildPlan(s.x, s.y, 0, s.kind.block);
        plans.add(p);
        plans.addAll(s.with);
        site.block(s.kind.block, s.x, s.y, 1);
        for(BuildPlan q : s.with) site.block(q.block, q.x, q.y, 1);
        count(s, 1);
        if(s.wire != null && s.wire.node != null) grown.put(s.wire.node, s.wire.grid);
    }

    void take(AuraHalo.Spot s){
        halo[s.kind.family].place(s, false);
        plans.removeAll(p -> p.block == s.kind.block && p.x == s.x && p.y == s.y || s.with.contains(p, true));
        site.block(s.kind.block, s.x, s.y, -1);
        for(BuildPlan q : s.with) site.block(q.block, q.x, q.y, -1);
        count(s, -1);
        if(s.wire != null && s.wire.node != null) grown.remove(s.wire.node);
    }

    private void count(AuraHalo.Spot s, int by){
        if(s.wire == null || s.wire.grid == null) return;
        //what the generators it reaches will make on top doesn't count for the next one before they make it
        site.spare.put(s.wire.grid, site.spare(s.wire.grid) - by * (careful ? s.asks : s.kind.draw));
        for(Building n : s.wire.through) site.slots.put(n, site.slots.get(n, 0) + by);
    }

    /** Moves planned projectors one at a time to wherever they give more, until none of them wants to. @return moves made */
    int settle(int family, int rounds){
        int moves = 0;
        for(int r = 0; r < rounds; r++){
            int now = 0;
            again();
            for(AuraHalo.Spot s : halo[family].spots.copy()){
                if(s.build == null && nudge(s)) now++;
            }
            moves += now;
            if(now == 0) break;
        }
        return moves;
    }

    /**
     * Puts up this many of each, whichever gives the most next. All families go by the same measure, because they are after the
     * same few places where items arrive. Those that do nothing without items choose before those that only get better with them.
     * The maps have to be ready.
     */
    void all(ObjectIntMap<Block> count){
        Seq<Block> kinds = new Seq<>();
        for(var e : count) for(int i = halo[AuraHalo.family(e.key)].spots.count(s -> s.kind.block == e.key); i < e.value; i++) kinds.add(e.key);
        ObjectMap<Block, AuraHalo.Spot> next = new ObjectMap<>();
        while(kinds.any()){
            Block top = null;
            boolean needy = !cheat && kinds.contains(b -> plain(b).must().any());
            for(Block b : kinds.asSet()){
                if(needy && plain(b).must().isEmpty()) continue;
                AuraHalo.Spot s = next.get(b);
                if(s == null) next.put(b, s = find(b));
                if(s == null) kinds.removeAll(o -> o == b);
                else if(top == null || s.rank() > next.get(top).rank()) top = b;
            }
            if(top == null){
                if(needy) continue;
                break;
            }
            AuraHalo.Spot s = next.get(top);
            put(s);
            kinds.remove(top);
            //the others keep theirs unless this one is in the way, helps the same machines or hangs on the same grid
            for(Block b : next.keys().toSeq()){
                AuraHalo.Spot o = next.get(b);
                if(o == null || b == top || o.kind.family == s.kind.family || o.with.any() || site.taken[b.size][o.x + o.y * site.w] != 0 || o.wire.grid == s.wire.grid) next.remove(b);
            }
        }
    }

    /** Moves one of them to where it gives the most now. @return whether that is somewhere else */
    boolean nudge(AuraHalo.Spot s){
        AuraHalo h = halo[s.kind.family];
        take(s);
        float was = h.gain(s.kind, s.x, s.y) * site.land(s.kind.block.size, s.x, s.y);
        AuraHalo.Spot t = find(s.kind.block);
        boolean better = t != null && t.rank() > was * 1.0005f + 1e-3f;
        put(better ? t : s);
        return better;
    }

    double total(){
        double t = 0;
        for(AuraHalo h : halo) t += h.total();
        return t;
    }

    /** how much of the ground they take that others could use */
    private static float spoils(Seq<AuraHalo.Spot> l){
        return l.sumf(s -> 1f - s.land);
    }

    private Seq<AuraHalo.Spot> planned(){
        Seq<AuraHalo.Spot> l = new Seq<>();
        for(AuraHalo h : halo) l.addAll(h.spots.select(s -> s.build == null));
        return l;
    }

    /**
     * Lets one family after the other choose its places as if the other two weren't there yet, puts those up again around it, and
     * keeps that when all of it together is worth more and takes no more of the ground. For places that one family holds and another one needs more.
     */
    void trade(ObjectIntMap<Block> count, int rounds){
        for(int f = 0; f < 3; f++) settle(f, rounds);
        for(int f = 0; f < 3; f++){
            int family = f;
            double was = total();
            Seq<AuraHalo.Spot> before = planned();
            if(!before.contains(s -> s.kind.family == family) || !before.contains(s -> s.kind.family != family)) continue;
            again();
            for(AuraHalo.Spot s : before) if(s.kind.family != f) take(s);
            settle(f, rounds);
            all(count);
            for(int o = 0; o < 3; o++) settle(o, rounds);
            if(total() > was && planned().size >= before.size && spoils(planned()) <= spoils(before) + 1e-3f) continue;
            again();
            for(AuraHalo.Spot s : planned()) take(s);
            for(AuraHalo.Spot s : before) put(s);
        }
    }
}
