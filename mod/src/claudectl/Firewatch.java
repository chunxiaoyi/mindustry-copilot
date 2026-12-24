package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.LiquidTurret.*;

import static mindustry.Vars.*;

/**
 * Looks for places that would burn down before anybody could help: buildings full of fuel that stand closer together than
 * fire can jump, without a turret with water in reach. Asks for the turrets while nothing burns yet.
 */
public class Firewatch extends Algo{
    /** hot tiles that make a place worth a look, and from which one turret alone is too little */
    static final int SMALL = 8, LARGE = 60;
    /** a factory longer than this many tiles is looked after in parts */
    static final int PART = 40;
    /** buildings read per round, there can be tens of thousands, and ticks between two passes over all of them */
    static final int SLICE = 3000, PASS = 240;
    /** at most this share of anything the core has goes into precautions within some minutes, and at most this many turrets at a time */
    static float share = 0.25f;
    static int atOnce = 2;
    /** ticks after which half of what was spent is forgotten */
    static final float FORGET = 60 * 60 * 5;
    /** builds by itself, or only says what is missing */
    boolean builds = true;

    static class Place{
        Seq<Building> hot;
        int x, y, tiles, open;
        boolean core, small;
        /** what it would cost to build everything again that burns or stands right beside it, twice, because it makes nothing until then */
        float worth;
        String fuel;

        @Override
        public String toString(){
            return Blaze.kinds(hot) + " with " + fuel;
        }

        int key(){
            return x / 10 + y / 10 * 1000;
        }
    }

    /** how hot each building was lately; stocks go up and down, the danger stays */
    private IntFloatMap warm = new IntFloatMap(), now = new IntFloatMap();
    Seq<Place> places = new Seq<>();
    private final Seq<Hose.Spot> asked = new Seq<>();
    /** turrets that stand, but get no water */
    private final Seq<Hose.Spot> dry = new Seq<>();
    /** turrets that were put up for this; when one of them is dry that is for the water line to mend, not for a second turret */
    private final IntSet mine = new IntSet();
    /** places where nothing can stand, and when to look again */
    private final IntMap<Double> hopeless = new IntMap<>();
    /** places that are not worth a turret */
    private final IntSet small = new IntSet();
    /** how far the pass over all buildings has come, and which place is next; -1 while the buildings are read */
    private int read, next = -1;
    private double began = -1e9, paid;
    private float[] spent = {};

    public Firewatch(){
        super("fireguard", 60, "finds places full of fuel without a water turret in reach and asks for one before they burn");
        ready = false;
    }

    @Override
    public void reset(){
        warm.clear();
        now.clear();
        places.clear();
        asked.clear();
        dry.clear();
        mine.clear();
        hopeless.clear();
        small.clear();
        spent = new float[content.items().size];
        paid = state.tick;
        read = 0;
        next = -1;
        began = -1e9;
    }

    @Override
    public void stop(){
        asked.clear();
    }

    @Override
    public @Nullable String set(String words){
        if(words.equals("build")) builds = true;
        else if(words.equals("tell")) builds = false;
        else if(words.startsWith("share ") && Strings.canParsePositiveInt(words.substring(6))) share = Mathf.clamp(Strings.parseInt(words.substring(6)) / 100f, 0.01f, 1f);
        else return null;
        return "fireguard " + (builds ? "asks for turrets itself, for at most " + (int)(share * 100) + "% of anything in the core" : "only says what is missing");
    }

    @Override
    public String line(){
        int bare = places.count(p -> p.open > 0 && !p.small);
        if(places.isEmpty()) return "nothing here would burn";
        Place p = places.find(o -> o.open > 0 && !o.small);
        return places.size + " places full of fuel, " + (bare == 0 ? "all in reach of water or not worth a turret" : bare + " not in reach of water, first " + p + " @ " + p.x + "," + p.y) + (asked.isEmpty() ? "" : "; " + asked.size + " turrets asked for");
    }

    @Override
    public void run(Board board){
        if(!Blaze.possible() || player.team().core() == null) return;
        keep(board);
        if(!board.all(Board.Kind.HOLD).isEmpty()){
            //it burns somewhere: the builder must not be off at the other end of the map
            for(Hose.Spot s : asked) board.drop(key(s));
            return;
        }
        if(next < 0) scan();
        else check(board);
        for(Hose.Spot s : asked){
            Board.Need n = board.post(name, key(s), Board.Kind.BUILD, s.x, s.y, 35, every * 4, s.block.name + " with water, before anything burns");
            Seq<BuildPlan> open = s.open();
            if(n.plans.size != open.size) n.plans = open;
        }
    }

    /** Goes through the places until one needs a turret: one search a round. */
    private void check(Board board){
        Seq<LiquidTurretBuild> all = Douse.turrets().select(t -> Douse.fights(t) && (t.liquids.currentAmount() > 0.5f || mine.contains(t.pos()) || Lifeline.coming.contains(t.pos())));
        int w = world.width();
        while(next < places.size){
            Slice.breathe();
            Place p = places.get(next++);
            int least = p.tiles >= LARGE || p.core ? 2 : 1, x0 = w, y0 = world.height(), x1 = 0, y1 = 0;
            for(Building b : p.hot){
                Slice.breathe();
                x0 = Math.min(x0, b.tile.x);
                y0 = Math.min(y0, b.tile.y);
                x1 = Math.max(x1, b.tile.x);
                y1 = Math.max(y1, b.tile.y);
            }
            Seq<LiquidTurretBuild> near = Douse.near(all, x0, y0, x1, y1);
            IntSeq open = new IntSeq();
            FloatSeq much = new FloatSeq();
            float left = 0, sum = 0;
            p.open = 0;
            for(Building b : p.hot) for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x); x++) for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y); y++){
                Slice.breathe();
                int n = 0;
                for(int i = 0; i < near.size && n < least; i++) if(Douse.reaches(near.get(i), x, y)) n++;
                for(Hose.Spot s : asked) if(Mathf.within(x * tilesize, y * tilesize, s.x * tilesize + s.block.offset, s.y * tilesize + s.block.offset, s.block.range - 2f)) n++;
                sum++;
                if(n == 0) p.open++;
                if(n >= least) continue;
                float v = n == 0 ? 1f : 0.4f;
                left += v;
                open.add(x + y * w);
                much.add(v);
            }
            if(left <= sum * 0.05f || asked.size >= atOnce || state.tick < hopeless.get(p.key(), -1d)) continue;
            Seq<BuildPlan> planned = new Seq<>();
            for(Hose.Spot s : asked) planned.addAll(s.plans);
            float keep = Mathf.pow(0.5f, (float)Math.max(0, state.tick - paid) / FORGET);
            for(int i = 0; i < spent.length; i++) spent[i] *= keep;
            paid = state.tick;
            Hose.spent = spent;
            Hose.Spot s = Hose.best(open, much, null, planned, share, p.worth * left / sum, left / sum);
            Hose.spent = new float[0];
            if(s == null || !builds){
                hopeless.put(p.key(), state.tick + 60 * 60 * 2);
                //somewhere for one, but it would cost more than what it protects
                p.small = s == null && Hose.fits;
                if(p.small) small.add(p.key());
                else small.remove(p.key());
                if(p.open > sum * 0.2f && !p.small){
                    String what = s == null ? " would burn down: no turret with water reaches it, and none can be put up: " + Hose.why : " would burn down; a " + s.block.name + " at " + s.x + "," + s.y + " would cover " + (int)(100 * s.covers) + "% of it";
                    if(board.get(name + ":bare:" + p.key()) == null) Auto.log(name, p + " @ " + p.x + "," + p.y + " is out of reach of any water turret", "told" + (s == null ? ": " + Hose.why : ""));
                    board.post(name, name + ":bare:" + p.key(), Board.Kind.TELL, p.x, p.y, 15, 60 * 60 * 3, p + what);
                }
            }else{
                asked.add(s);
                for(ItemStack i : Plan.cost(s.plans).toSeq()) spent[i.item.id] += i.amount;
                Auto.log(name, p + " @ " + p.x + "," + p.y + ": " + p.open + " of " + p.tiles + " tiles out of reach of water", "asked for a " + s.block.name + " at " + s.x + "," + s.y + ", " + s.plans.size + " pieces");
            }
            return;
        }
        next = -1;
    }

    private String key(Hose.Spot s){
        return name + ":" + s.x + "," + s.y;
    }

    /** Strikes off what shoots water by now and what can't be built any more. Standing is not enough: a pipe may be turned or dry. */
    private void keep(Board board){
        asked.removeAll(s -> {
            Building b = world.build(s.x, s.y);
            boolean up = b != null && b.block == s.block;
            if(up) mine.add(b.pos());
            String fault = s.fault();
            boolean done = s.complete() && s.wet();
            boolean lost = !up && !(b instanceof ConstructBlock.ConstructBuild) && b != null || !up && b == null && !Build.validPlaceIgnoreUnits(s.block, player.team(), s.x, s.y, 0, true, true) || state.tick - s.since > 60 * 60 * 4;
            if(!done && fault != null){
                dry.add(s);
                Auto.log(name, s.block.name + " at " + s.x + "," + s.y + " stands", fault);
            }
            if(done || lost || fault != null) board.drop(key(s));
            return done || lost || fault != null;
        });
        dry.removeAll(s -> {
            boolean over = s.wet() || !(world.build(s.x, s.y) instanceof LiquidTurretBuild);
            if(over) board.drop(key(s) + ":dry");
            else board.post(name, key(s) + ":dry", Board.Kind.TELL, s.x, s.y, 30, every * 4, "the " + s.block.name + " here can't put out a fire: " + s.fault());
            return over;
        });
    }

    /** Reads how hot the buildings are, a slice each round, and sorts them into places once it has seen all. */
    private void scan(){
        if(read == 0){
            if(state.tick - began < PASS && state.tick >= began) return;
            began = state.tick;
        }
        Seq<Building> all = player.team().data().buildings;
        for(int end = Math.min(read + SLICE, all.size); read < end; read++){
            Building b = all.get(read);
            if(b.items == null && b.liquids == null || Blaze.carrier(b.block)) continue;
            float h = Math.max(Blaze.heat(b), warm.get(b.pos(), 0f) * 0.97f);
            if(h > 0.3f) now.put(b.pos(), h);
        }
        if(read < all.size) return;
        read = 0;
        IntFloatMap old = warm;
        warm = now;
        now = old;
        now.clear();
        places = survey();
        next = 0;
    }

    /** Groups of hot buildings, the most valuable first. */
    private Seq<Place> survey(){
        int w = world.width();
        IntSeq at = new IntSeq();
        IntMap<Building> of = new IntMap<>();
        for(var e : warm.entries()){
            Building b = e.value < Blaze.HOT ? null : world.build(e.key);
            if(b == null || b.team != player.team() || b.pos() != e.key) continue;
            for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x); x++) for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y); y++){
                at.add(x + y * w);
                of.put(x + y * w, b);
            }
        }
        Seq<Place> l = new Seq<>();
        for(IntSeq g : Blaze.groups(at, Blaze.JUMP)){
            int x0 = w, y0 = world.height(), x1 = 0, y1 = 0;
            ObjectSet<Building> in = new ObjectSet<>();
            for(int i = 0; i < g.size; i++){
                Slice.breathe();
                in.add(of.get(g.get(i)));
                x0 = Math.min(x0, g.get(i) % w);
                y0 = Math.min(y0, g.get(i) / w);
                x1 = Math.max(x1, g.get(i) % w);
                y1 = Math.max(y1, g.get(i) / w);
            }
            if(g.size < SMALL && !in.toSeq().contains(Blaze::core)) continue;
            int nx = (x1 - x0) / PART + 1, ny = (y1 - y0) / PART + 1;
            IntMap<Seq<Building>> parts = new IntMap<>();
            for(Building b : in) parts.get((b.tile.x - x0) * nx / (x1 - x0 + 1) + (b.tile.y - y0) * ny / (y1 - y0 + 1) * nx, Seq::new).add(b);
            for(Seq<Building> hot : parts.values()) l.add(place(hot));
        }
        return l.sort(p -> -p.worth);
    }

    private Place place(Seq<Building> hot){
        Place p = new Place();
        p.hot = hot;
        ObjectSet<Building> risk = new ObjectSet<>();
        long sx = 0, sy = 0;
        for(Building b : hot){
            Slice.breathe();
            p.tiles += b.block.size * b.block.size;
            sx += b.tile.x;
            sy += b.tile.y;
            if(risk.add(b)) p.worth += b.block.buildTime * 2f;
            for(Building o : b.proximity) if(o.team == b.team && risk.add(o)) p.worth += o.block.buildTime * 2f;
        }
        p.core = hot.contains(Blaze::core);
        p.x = (int)(sx / hot.size);
        p.y = (int)(sy / hot.size);
        p.fuel = Blaze.fuel(hot);
        p.small = small.contains(p.key());
        return p;
    }
}
