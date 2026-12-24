package claudectl;

import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.LiquidTurret.*;

import static mindustry.Vars.*;

/**
 * Looks for places that would burn down before anybody could help: buildings full of fuel that stand closer together than
 * fire can jump, without a turret with water in reach. Asks for the turrets while nothing burns yet.
 */
public class Firewatch extends Algo{
    /** hot tiles that make a place worth a turret, and from which one turret alone is too little */
    static final int SMALL = 8, LARGE = 60;
    /** at most this share of what the core has goes into precautions, and at most this many turrets at a time */
    static float share = 0.15f;
    static int atOnce = 2;
    /** builds by itself, or only says what is missing */
    boolean builds = true;

    static class Place{
        Seq<Building> hot;
        int x, y, tiles, open;
        boolean core;
        float worth;
        String fuel;

        @Override
        public String toString(){
            return Blaze.kinds(hot) + " with " + fuel;
        }
    }

    /** how hot each building was lately; stocks go up and down, the danger stays */
    private final IntFloatMap warm = new IntFloatMap();
    Seq<Place> places = new Seq<>();
    private final Seq<Hose.Spot> asked = new Seq<>();
    /** places where nothing can stand, by position, and when to look again */
    private final IntMap<Double> hopeless = new IntMap<>();
    private int next;

    public Firewatch(){
        super("fireguard", 240, "finds places full of fuel without a water turret in reach and asks for one before they burn");
    }

    @Override
    public void reset(){
        warm.clear();
        places.clear();
        asked.clear();
        hopeless.clear();
        next = 0;
    }

    @Override
    public void stop(){
        asked.clear();
    }

    @Override
    public @Nullable String set(String words){
        if(words.equals("build")) builds = true;
        else if(words.equals("tell")) builds = false;
        else return null;
        return "fireguard " + (builds ? "asks for turrets itself" : "only says what is missing");
    }

    @Override
    public String line(){
        int bare = places.count(p -> p.open > 0);
        if(places.isEmpty()) return "nothing here would burn";
        Place p = places.find(o -> o.open > 0);
        return places.size + " places full of fuel, " + (bare == 0 ? "all in reach of water" : bare + " not in reach of water, first " + p + " @ " + p.x + "," + p.y) + (asked.isEmpty() ? "" : "; " + asked.size + " turrets asked for");
    }

    @Override
    public void run(Board board){
        if(!Blaze.possible() || player.team().core() == null) return;
        places = survey();
        keep(board);
        Seq<LiquidTurretBuild> all = Douse.turrets().select(t -> Douse.fights(t) && (t.liquids.currentAmount() > 0.5f || Lifeline.coming.contains(t.pos())));
        int w = world.width();
        boolean searched = false;
        for(int k = 0; k < places.size; k++){
            //one search a round, and every place gets its turn
            Place p = places.get((k + next) % places.size);
            int least = p.tiles >= LARGE || p.core ? 2 : 1;
            IntSeq open = new IntSeq();
            FloatSeq much = new FloatSeq();
            float left = 0, sum = 0;
            for(Building b : p.hot) for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x); x++) for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y); y++){
                int n = 0;
                for(LiquidTurretBuild t : all) if(Douse.reaches(t, x, y)) n++;
                for(Hose.Spot s : asked) if(Mathf.within(x * tilesize, y * tilesize, s.x * tilesize + s.block.offset, s.y * tilesize + s.block.offset, s.block.range - 2f)) n++;
                sum++;
                if(n == 0) p.open++;
                if(n >= least) continue;
                float v = n == 0 ? 1f : 0.4f;
                left += v;
                open.add(x + y * w);
                much.add(v);
            }
            if(left <= sum * 0.05f || searched || asked.size >= atOnce || state.tick < hopeless.get(p.hot.first().pos(), -1d)) continue;
            searched = true;
            next = (k + next + 1) % places.size;
            Hose.Spot s = Hose.best(open, much, null, asked.isEmpty() ? null : asked.first().plans, share);
            if(s == null || s.covers * left < Math.min(sum * 0.05f, 6f)){
                hopeless.put(p.hot.first().pos(), state.tick + 60 * 60 * 2);
                if(p.open > sum * 0.2f){
                    board.post(name, name + ":bare:" + p.x + "," + p.y, Board.Kind.TELL, p.x, p.y, 15, 60 * 60 * 2, p + " would burn down: no turret with water in reach, and no place for one with water near by");
                    Auto.log(name, p + " @ " + p.x + "," + p.y + " is out of reach of any water turret", "nothing fits there, told");
                }
                continue;
            }
            if(!builds){
                board.post(name, name + ":bare:" + p.x + "," + p.y, Board.Kind.TELL, p.x, p.y, 15, 60 * 60 * 2, p + " would burn down; a " + s.block.name + " at " + s.x + "," + s.y + " would cover " + (int)(100 * s.covers) + "% of it");
                hopeless.put(p.hot.first().pos(), state.tick + 60 * 60 * 2);
                continue;
            }
            asked.add(s);
            Auto.log(name, p + " @ " + p.x + "," + p.y + ": " + p.open + " of " + p.tiles + " tiles out of reach of water", "asked for a " + s.block.name + " at " + s.x + "," + s.y + ", " + s.plans.size + " pieces");
        }
        for(Hose.Spot s : asked){
            Board.Need n = board.post(name, key(s), Board.Kind.BUILD, s.x, s.y, 35, every * 2, s.block.name + " with water, before anything burns");
            if(n.plans.isEmpty()) n.plans.addAll(s.plans);
        }
    }

    private String key(Hose.Spot s){
        return name + ":" + s.x + "," + s.y;
    }

    /** Strikes off what stands and what can't be built any more. */
    private void keep(Board board){
        asked.removeAll(s -> {
            Building b = world.build(s.x, s.y);
            boolean up = b != null && b.block == s.block, done = up && !s.plans.contains(q -> world.build(q.x, q.y) == null || world.build(q.x, q.y).block != q.block);
            boolean lost = !up && !(b instanceof ConstructBlock.ConstructBuild) && b != null || !up && b == null && !Build.validPlaceIgnoreUnits(s.block, player.team(), s.x, s.y, 0, true, true);
            if(done || lost) board.drop(key(s));
            return done || lost;
        });
    }

    /** Groups of hot buildings, the most valuable first. */
    private Seq<Place> survey(){
        int w = world.width();
        IntSeq at = new IntSeq();
        IntMap<Building> of = new IntMap<>();
        IntFloatMap now = new IntFloatMap();
        for(Building b : player.team().data().buildings){
            if(Blaze.carrier(b.block)) continue;
            float h = Math.max(Blaze.heat(b), warm.get(b.pos(), 0f) * 0.97f);
            if(h > 0.3f) now.put(b.pos(), h);
            if(h < Blaze.HOT) continue;
            for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x); x++) for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y); y++){
                at.add(x + y * w);
                of.put(x + y * w, b);
            }
        }
        warm.clear();
        warm.putAll(now);
        Seq<Place> l = new Seq<>();
        for(IntSeq g : Blaze.groups(at, Blaze.JUMP)){
            Place p = new Place();
            ObjectSet<Building> in = new ObjectSet<>();
            long sx = 0, sy = 0;
            for(int i = 0; i < g.size; i++){
                in.add(of.get(g.get(i)));
                sx += g.get(i) % w;
                sy += g.get(i) / w;
            }
            p.hot = in.toSeq();
            p.tiles = g.size;
            p.core = p.hot.contains(Blaze::core);
            if(g.size < SMALL && !p.core) continue;
            p.hot.sort(b -> b.pos());
            p.x = (int)(sx / g.size);
            p.y = (int)(sy / g.size);
            for(Building b : p.hot) p.worth += b.block.buildTime;
            if(p.core) p.worth *= 10f;
            p.fuel = Blaze.fuel(p.hot);
            l.add(p);
        }
        return l.sort(p -> -p.worth);
    }
}
