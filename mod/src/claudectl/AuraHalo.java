package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.OverdriveProjector.*;
import mindustry.world.blocks.defense.MendProjector.*;
import mindustry.world.blocks.defense.ForceProjector.*;
import mindustry.world.consumers.*;

import java.util.*;

import static mindustry.Vars.*;

/**
 * Who stands in the reach of what, by the game's own test, and where one more would reach the most.
 * Three kinds of reach that stack differently:
 * SPEED only the strongest one counts (Building.applyBoost keeps the maximum),
 * MEND every pulse heals by itself, so they add up, but what is whole again can't be healed more,
 * SHIELD the next one only gets what the first one lets through while it is down.
 */
class AuraHalo{
    static final int SPEED = 0, MEND = 1, SHIELD = 2;

    /** One sort of projector, with or without its booster item. */
    static class Kind{
        final Block block;
        final int family;
        /** gets the item that makes it stronger */
        final boolean fed;
        /** world units; for a shield what its corners reach */
        final float range;
        /** SPEED: factor. MEND: share of the health per second. SHIELD: health against an unboosted one */
        final float strength;
        /** power per tick */
        final float draw;
        final int sides;

        Kind(Block b, boolean fed){
            block = b;
            this.fed = fed;
            draw = b.consPower == null ? 0f : b.consPower.usage;
            if(b instanceof OverdriveProjector o){
                family = SPEED;
                boolean up = fed && o.hasBoost;
                range = o.range + (up ? o.phaseRangeBoost : 0f);
                strength = o.speedBoost + (up ? o.speedBoostPhase : 0f);
                sides = 0;
            }else if(b instanceof MendProjector m){
                family = MEND;
                range = m.range + (fed ? m.phaseRangeBoost : 0f);
                strength = (m.healPercent + (fed ? m.phaseBoost : 0f)) / 100f / m.reload * 60f;
                sides = 0;
            }else{
                ForceProjector f = (ForceProjector)b;
                family = SHIELD;
                range = f.radius + (fed ? f.phaseRadiusBoost : 0f);
                strength = 1f + (fed ? f.phaseShieldBoost / f.shieldHealth : 0f);
                sides = f.sides == 6 && f.shieldRotation == 0f ? 6 : -Math.max(3, f.sides);
            }
        }

        /** items it can't work without */
        Seq<mindustry.type.Item> must(){
            Seq<mindustry.type.Item> l = new Seq<>();
            for(Consume c : block.consumers) if(!c.optional && !c.booster && c instanceof ConsumeItems i) for(var s : i.items) l.add(s.item);
            return l;
        }

        /** items that make it stronger */
        Seq<mindustry.type.Item> extra(){
            Seq<mindustry.type.Item> l = new Seq<>();
            for(Consume c : block.consumers) if((c.optional || c.booster) && c instanceof ConsumeItems i) for(var s : i.items) l.add(s.item);
            return l;
        }

        float cx(int x){
            return x * tilesize + block.offset;
        }

        /** The test the game makes: the middle of the building within range plus half its width, or for a shield the whole building inside. */
        boolean covers(float px, float py, float bx, float by, float half){
            float dx = px - bx, dy = py - by;
            if(sides == 0) return dx * dx + dy * dy < (range + half) * (range + half);
            return Math.abs(dx) <= wide(Math.abs(dy), half);
        }

        /** how far to the side it may stand at this distance up or down; negative when not at all */
        float wide(float dy, float half){
            if(sides == 0){
                float r = range + half, q = r * r - dy * dy;
                return q <= 0 ? -1f : (float)Math.sqrt(q);
            }
            if(sides == 6){
                //a hexagon with corners left and right; all four corners of the building have to be in it
                float d = dy + half;
                return d > range * 0.8660254f ? -1f : range - d * 0.57735026f - half;
            }
            //any other shape: the circle that fits into it
            float r = range * Mathf.cosDeg(180f / -sides), d = dy + half;
            return d >= r ? -1f : (float)Math.sqrt(r * r - d * d) - half;
        }

        @Override
        public String toString(){
            return block.name + (fed ? " with " + extra().toString("+", i -> i.name) : "");
        }
    }

    /** A projector that stands or is meant to. */
    static class Spot{
        final Kind kind;
        final int x, y;
        /** null for one that is only planned */
        final @Nullable Building build;
        /** what goes up with it: a node, a store, unloaders */
        final Seq<mindustry.entities.units.BuildPlan> with = new Seq<>();
        @Nullable AuraSite.Wire wire;
        float gain;
        /** what is left of that for choosing, see {@link AuraSite#land} */
        float land = 1f;
        /** power per tick that it takes once it runs, with what the machines it reaches draw on top; nothing made in return is counted */
        float asks;
        /** what the grid must have to spare for that before it goes up, generators that it reaches taken into account */
        float needs;

        Spot(Kind kind, int x, int y, @Nullable Building build){
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.build = build;
        }

        float rank(){
            return gain * land;
        }

        @Override
        public String toString(){
            return kind + "@" + x + "," + y;
        }
    }

    /** -1 for what is no projector */
    static int family(Block b){
        return b instanceof OverdriveProjector ? SPEED : b instanceof MendProjector ? MEND : b instanceof ForceProjector ? SHIELD : -1;
    }

    /** the kind a standing projector is right now */
    static Kind now(Building b){
        float phase = b instanceof OverdriveBuild o ? o.phaseHeat : b instanceof MendBuild m ? m.phaseHeat : b instanceof ForceBuild f ? f.phaseHeat : 0f;
        return new Kind(b.block, phase > 0.5f);
    }

    // ---- what there is to reach, all of one family ----

    final int family, w = world.width(), h = world.height();
    int n;
    float[] bx, by, half, weight, wait;
    Building[] who;
    /** strongest boost, summed healing or summed shields that reach each one now */
    float[] level;

    /** which of them must not run faster than now, see {@link AuraWorth#hot} */
    final IntSeq reactors = new IntSeq();

    final Seq<Spot> spots = new Seq<>();

    /** score of a projector per tile, one map for each kind somebody asked for */
    final Seq<Kind> kinds = new Seq<>();
    final Seq<float[]> maps = new Seq<>();

    AuraHalo(int family, int room){
        this.family = family;
        bx = new float[room];
        by = new float[room];
        half = new float[room];
        weight = new float[room];
        wait = new float[room];
        level = new float[room];
        who = new Building[room];
    }

    /** @param wait seconds between two times it gets hurt, only for MEND */
    void add(Building b, float weight, float wait){
        if(n == bx.length){
            int m = Math.max(16, n * 2);
            bx = Arrays.copyOf(bx, m);
            by = Arrays.copyOf(by, m);
            half = Arrays.copyOf(half, m);
            this.weight = Arrays.copyOf(this.weight, m);
            this.wait = Arrays.copyOf(this.wait, m);
            level = Arrays.copyOf(level, m);
            who = Arrays.copyOf(who, m);
        }
        bx[n] = b.x;
        by[n] = b.y;
        half[n] = b.hitSize() / 2f;
        this.weight[n] = weight;
        this.wait[n] = wait;
        who[n] = b;
        if(AuraWorth.hot(b.block)) reactors.add(n);
        n++;
    }

    /** what the weight of one of them is multiplied with at this level */
    float effect(int i, float level){
        if(family == SPEED) return Math.max(level, 1f) - 1f;
        if(level <= 0f) return 0f;
        if(family == MEND) return 1f - (float)Math.exp(-level * wait[i]);
        return 1f - (float)Math.pow(0.5, level);
    }

    private float plus(float level, Kind k){
        return family == SPEED ? Math.max(level, k.strength) : level + k.strength;
    }

    private float more(int i, Kind k){
        return weight[i] * (effect(i, plus(level[i], k)) - effect(i, level[i]));
    }

    /** what one of them gains from one more of this kind */
    float kindGain(int i, Kind k){
        return more(i, k);
    }

    /** all of it, with the spots there are */
    double total(){
        double s = 0;
        for(int i = 0; i < n; i++) s += weight[i] * effect(i, level[i]);
        return s;
    }

    /** what everything would give with the strongest of these kinds everywhere */
    double most(Kind k){
        double s = 0;
        for(int i = 0; i < n; i++) if(weight[i] > 0) s += weight[i] * effect(i, plus(0f, k));
        return s;
    }

    int reached(){
        int c = 0;
        for(int i = 0; i < n; i++) if(level[i] > (family == SPEED ? 1.001f : 0f)) c++;
        return c;
    }

    float gain(Kind k, int x, int y){
        float px = k.cx(x), py = k.cx(y), s = 0;
        for(int i = 0; i < n; i++) if(k.covers(px, py, bx[i], by[i], half[i])) s += more(i, k);
        return s;
    }

    /** Power per tick that the machines on this grid draw more once they run faster. */
    float thirst(Kind k, int x, int y, mindustry.world.blocks.power.PowerGraph g){
        if(family != SPEED) return 0f;
        float px = k.cx(x), py = k.cx(y), s = 0;
        for(int i = 0; i < n; i++){
            Block b = who[i].block;
            if(b.consPower == null || b.consPower.buffered || who[i].power == null || who[i].power.graph != g || !k.covers(px, py, bx[i], by[i], half[i])) continue;
            s += b.consPower.usage * Math.max(0f, k.strength - Math.max(level[i], 1f)) * AuraWorth.busy(who[i]);
        }
        return s;
    }

    /**
     * Whether it would speed up a reactor beyond what that one is used to. It would drink more coolant than the pipe was laid for,
     * and the others on the same pipe go dry with it: all of them stop, or blow up. No gain elsewhere is worth that.
     */
    boolean harms(Kind k, int x, int y){
        if(family != SPEED) return false;
        float px = k.cx(x), py = k.cx(y);
        for(int j = 0; j < reactors.size; j++){
            int i = reactors.get(j);
            if(who[i].enabled && k.strength > Math.max(level[i], who[i].timeScale()) + 0.01f && k.covers(px, py, bx[i], by[i], half[i])) return true;
        }
        return false;
    }

    /**
     * Power per tick that the generators on this grid make more once they run faster. Only those that burn nothing: whether the
     * fuel of the others keeps up shows only once they run faster.
     */
    float back(Kind k, int x, int y, mindustry.world.blocks.power.PowerGraph g){
        if(family != SPEED) return 0f;
        float px = k.cx(x), py = k.cx(y), s = 0;
        for(int i = 0; i < n; i++){
            if(!free(i) || who[i].power.graph != g || !k.covers(px, py, bx[i], by[i], half[i])) continue;
            s += who[i].getPowerProduction() * Math.max(0f, k.strength - Math.max(level[i], 1f));
        }
        return s;
    }

    /** a generator that burns nothing */
    boolean free(int i){
        if(!(who[i] instanceof mindustry.world.blocks.power.PowerGenerator.GeneratorBuild b) || b.power == null) return false;
        for(var c : b.block.consumers) if(!c.optional) return false;
        return true;
    }

    // ---- the maps ----

    /** maps of the last round, as big as the map of the game each; making them anew every time keeps the garbage collector busy */
    private static final Seq<float[]> old = new Seq<>();

    private float[] sheet(){
        old.removeAll(m -> m.length != (w + 1) * h);
        if(old.isEmpty()) return new float[(w + 1) * h];
        float[] m = old.pop();
        Arrays.fill(m, 0f);
        return m;
    }

    /** Hands the maps back; nothing may use this one any more. */
    void done(){
        old.addAll(maps);
        maps.clear();
        kinds.clear();
    }

    /** Starts a map for a kind; fill() has to run over all targets before it can be used. */
    int map(Kind k){
        for(int i = 0; i < kinds.size; i++) if(kinds.get(i).block == k.block && kinds.get(i).fed == k.fed) return i;
        kinds.add(k);
        maps.add(sheet());
        return kinds.size - 1;
    }

    /** Writes only where each row begins and ends, sum() turns that into scores. Far cheaper than painting every tile. */
    void fill(int from, int to){
        for(int m = 0; m < kinds.size; m++){
            Kind k = kinds.get(m);
            float[] g = maps.get(m);
            for(int i = from; i < Math.min(to, n); i++){
                float v = more(i, k);
                if(v != 0f) rows(k, i, v, g, true);
            }
        }
    }

    void sum(int fromRow, int toRow){
        for(float[] g : maps) for(int y = fromRow; y < Math.min(toRow, h); y++){
            double s = 0;
            for(int o = y * (w + 1), x = 0; x < w; x++){
                s += g[o + x];
                g[o + x] = (float)s;
            }
        }
    }

    private void rows(Kind k, int i, float v, float[] g, boolean ends){
        float off = k.block.offset, r = k.range + (k.sides == 0 ? half[i] : 0f);
        int y0 = Math.max(0, Mathf.ceil((by[i] - r - off) / tilesize)), y1 = Math.min(h - 1, Mathf.floor((by[i] + r - off) / tilesize));
        for(int y = y0; y <= y1; y++){
            float py = y * tilesize + off, wide = k.wide(Math.abs(py - by[i]), half[i]);
            if(wide < 0) continue;
            int x0 = Mathf.ceil((bx[i] - wide - off) / tilesize), x1 = Mathf.floor((bx[i] + wide - off) / tilesize);
            //the root was rounded, the test itself decides at the rim
            while(x0 <= x1 && !k.covers(x0 * tilesize + off, py, bx[i], by[i], half[i])) x0++;
            while(x1 >= x0 && !k.covers(x1 * tilesize + off, py, bx[i], by[i], half[i])) x1--;
            x0 = Math.max(0, x0);
            x1 = Math.min(w - 1, x1);
            if(x0 > x1) continue;
            int o = y * (w + 1);
            if(ends){
                g[o + x0] += v;
                g[o + x1 + 1] -= v;
            }else for(int x = x0; x <= x1; x++) g[o + x] += v;
        }
    }

    /** Puts a projector in or takes it out again, and keeps the maps right. */
    void place(Spot s, boolean in){
        if(in) spots.add(s);
        else spots.remove(s, true);
        Kind k = s.kind;
        float px = k.cx(s.x), py = k.cx(s.y);
        for(int i = 0; i < n; i++){
            if(!k.covers(px, py, bx[i], by[i], half[i])) continue;
            float was = level[i], is;
            if(in) is = plus(was, k);
            else{
                is = family == SPEED ? 1f : 0f;
                for(Spot o : spots) if(o.kind.covers(o.kind.cx(o.x), o.kind.cx(o.y), bx[i], by[i], half[i])) is = plus(is, o.kind);
            }
            if(is == was || weight[i] == 0f){
                level[i] = is;
                continue;
            }
            for(int m = 0; m < kinds.size; m++){
                Kind o = kinds.get(m);
                level[i] = was;
                float before = more(i, o);
                level[i] = is;
                float d = more(i, o) - before;
                if(d != 0f) rows(o, i, d, maps.get(m), false);
            }
            level[i] = is;
        }
    }

    /** the best tile of each row, -1 for none, so that one place that is turned down doesn't cost a look at the whole map */
    private int[] tops;
    private float[] high;
    private int asked;

    /** Looks for the best tiles for a kind where nothing is taken, the ground reckoned with. @param not tiles to leave out as well */
    void scan(int m, AuraSite s, @Nullable boolean[] not){
        if(tops == null){
            tops = new int[h];
            high = new float[h];
        }
        asked = m;
        for(int y = 0; y < h; y++){
            if(y % 32 == 0) Slice.breathe();
            row(y, s, not);
        }
    }

    void row(int y, AuraSite s, @Nullable boolean[] not){
        float[] g = maps.get(asked);
        int size = kinds.get(asked).block.size;
        short[] t = s.taken[size];
        float top = 0f;
        int at = -1;
        for(int x = 0, o = y * (w + 1), c = y * w; x < w; x++) if(g[o + x] > top && t[c + x] == 0 && (not == null || !not[c + x])){
            float v = g[o + x] * s.land(size, x, y);
            if(v <= top) continue;
            top = v;
            at = c + x;
        }
        tops[y] = at;
        high[y] = top;
    }

    /** The best tile of the last {@link #scan}, -1 when there is none that gives anything. */
    int best(){
        float top = 0f;
        int at = -1;
        for(int y = 0; y < h; y++) if(tops[y] >= 0 && high[y] > top){
            top = high[y];
            at = tops[y];
        }
        //rounding leaves crumbs where nothing is
        return top > 1e-3f ? at : -1;
    }

    float score(int m, int at){
        return maps.get(m)[at / w * (w + 1) + at % w];
    }
}
