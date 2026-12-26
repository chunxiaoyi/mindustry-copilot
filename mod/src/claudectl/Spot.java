package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * The plain way to find a place for a blueprint and to tie it up: rock or grass near the ore it needs, a mine of its own
 * for what may not lie in the core, an unloader for the rest, a belt home, power from the next grid. One small part of
 * the search per call, so that no frame pays for all of it.
 */
class Spot{
    /** One thing to be put up, in this order: what receives comes before what sends. */
    static class Part{
        final String name;
        final Seq<BuildPlan> plans;

        Part(String name, Seq<BuildPlan> plans){
            this.name = name;
            this.plans = plans;
        }
    }

    /** Everything about one place. */
    static class Site{
        Shelf.Laid laid;
        final Seq<Part> parts = new Seq<>();
        /** core edge tiles that would be used, and by what */
        final Seq<String> edge = new Seq<>();
        ItemSeq cost;
        float power, rate;
        String text = "";

        Seq<BuildPlan> all(){
            Seq<BuildPlan> l = new Seq<>();
            for(Part p : parts) l.addAll(p.plans);
            return l;
        }
    }

    final Shelf.Print print;
    /** per minute of the product */
    final float want;
    /** what may be used up, at most */
    final Func<Item, Integer> purse;
    /** whether core edge may be used at all */
    boolean edge = true;

    interface Func<A, B>{ B get(A a); }

    @Nullable Site found;
    String why = "nothing tried yet";
    boolean over;
    int tried;
    private int way;

    private Seq<int[]> places;
    private final int w = world.width(), h = world.height();
    private final CoreBuild core = player.team().core();

    Spot(Shelf.Print print, float want, Func<Item, Integer> purse){
        this.print = print;
        this.want = want;
        this.purse = purse;
    }

    private boolean begun;

    void drop(){
        if(begun && !over && Lane.owner == this) Lane.cancel();
        over = true;
    }

    /** Goes on with the search, in the lane for long things. @return true when it is over, with {@link #found} or a reason */
    boolean step(){
        if(!begun){
            //one after the other, two wishes don't chase each other out
            if(Lane.busy()) return false;
            begun = true;
            Lane.start(this, () -> {
                Plan.as.set("steward");
                while(!next()) Slice.breathe();
            });
        }
        if(Lane.busy() && Lane.owner == this) return false;
        if(found == null) return true;
        // The steward issues the parts separately. Do not hand it a site
        // while even one part still depends on a projected demolition.
        String no = null;
        for(BuildPlan p : found.all()) if(no == null) no = Plan.whyNot(p.block, p.x, p.y, p.rotation, null);
        if(no == null) return true;
        why = no;
        found = null;
        over = begun = false;
        return false;
    }

    private boolean next(){
        if(over) return true;
        if(places == null){
            places = places();
            if(places.isEmpty()) why = "no free ground for " + print.name + " within reach of " + (print.in.isEmpty() ? "the core" : "its ore and the core");
            return over = places.isEmpty();
        }
        if(tried >= Math.min(24, places.size)) return over = true;
        int[] p = places.get(tried);
        try{
            Shelf.Laid at = Shelf.at(print, p[2], p[0], p[1]);
            Shelf.swap(at, way);
            if(++way >= print.swaps){
                way = 0;
                tried++;
            }
            found = tie(at);
            return over = true;
        }catch(CmdError e){
            why = e.getMessage();
        }catch(Throwable t){
            //the map changed under it
            why = "the map changed: " + t;
        }
        return false;
    }

    // ---- where ----

    private static boolean raw(Item i){
        return Book.rawItem(i);
    }

    /** Sand and whatever else has no use in the core doesn't go through it. */
    static boolean fromCore(Item i){
        return !i.lowPriority;
    }

    /** Free lower left corners with their turn, the best first. */
    private Seq<int[]> places(){
        //0 where a building could stand
        int[] sum = new int[(w + 1) * (h + 1)];
        for(int y = 0; y < h; y++) for(int x = 0; x < w; x++){
            if((x & 63) == 0) Slice.breathe();
            sum[x + 1 + (y + 1) * (w + 1)] = (solid(x, y) ? 1 : 0) + sum[x + (y + 1) * (w + 1)] + sum[x + 1 + y * (w + 1)] - sum[x + y * (w + 1)];
        }
        Seq<Vec2> pull = new Seq<>();
        FloatSeq much = new FloatSeq();
        for(var e : print.in){
            if(fromCore(e.key) && core.items.get(e.key) > 0 && edge) continue;
            Vec2 v = patch(e.key, core.tile.x, core.tile.y);
            if(v == null) continue;
            pull.add(v);
            much.add(1f);
        }
        boolean digs = print.plan.tiles.contains(t -> t.block instanceof Drill);
        Seq<int[]> l = new Seq<>();
        FloatSeq score = new FloatSeq();
        int reach = 90;
        for(int turn = 0; turn < (print.turns ? 4 : 1); turn++){
            Shelf.Laid o = Shelf.turned(print, turn);
            int pw = o.x1 + 1, ph = o.y1 + 1;
            for(int x = Math.max(3, core.tile.x - reach); x + pw < Math.min(w - 3, core.tile.x + reach); x++) for(int y = Math.max(3, core.tile.y - reach); y + ph < Math.min(h - 3, core.tile.y + reach); y++){
                if((y & 63) == 0) Slice.breathe();
                //a free ring around it for the belts
                int a = x - 2, b = y - 2, c = x + pw + 2, d = y + ph + 2;
                if(sum[c + d * (w + 1)] - sum[a + d * (w + 1)] - sum[c + b * (w + 1)] + sum[a + b * (w + 1)] != 0) continue;
                float mx = x + pw / 2f, my = y + ph / 2f;
                float s = Mathf.dst(mx, my, core.tile.x, core.tile.y);
                if(s < core.block.size / 2f + Math.max(pw, ph) / 2f + 5) continue;
                for(int i = 0; i < pull.size; i++) s += much.get(i) * pull.get(i).dst(mx, my);
                if(digs && !ground(o, x, y)) continue;
                l.add(new int[]{x, y, turn, (int)(s * 10)});
            }
        }
        l.sort(q -> q[3]);
        //a good spread instead of twenty times nearly the same place
        Seq<int[]> r = new Seq<>();
        for(int[] q : l){
            if(r.contains(k -> Math.abs(k[0] - q[0]) + Math.abs(k[1] - q[1]) < 5 && (k[2] == q[2] || r.size > 12))) continue;
            r.add(q);
            if(r.size >= 24) break;
        }
        return r;
    }

    private boolean solid(int x, int y){
        return !usableGround(world.rawTile(x, y));
    }

    /** Demolishing a ruin cannot change its floor or reveal unseen ore. */
    static boolean usableGround(Tile t){
        return SiteClearance.space(t) && t.floor().placeableOn && !t.floor().isDeep() &&
            !(t.floor().isLiquid && t.floor().damageTaken > 0) && world.getDarkness(t.x,t.y)<3 &&
            (!state.rules.fog || !state.rules.staticFog || fogControl.isDiscovered(player.team(),t.x,t.y));
    }

    /** Whether its drills would dig what they dug where the sheet was made. */
    private boolean ground(Shelf.Laid o, int x, int y){
        Item first = null;
        for(BuildPlan p : o.plans) if(p.block instanceof Drill d){
            Item i = Flow.digs(d, p.x + x, p.y + y);
            if(i == null || print.in.containsKey(i) || !needs(i) || Flow.ores(d, p.x + x, p.y + y).get(i) < d.size * d.size * 0.8f) return false;
            if(first != null && first != i) return false;
            first = i;
        }
        return true;
    }

    private boolean needs(Item i){
        for(BuildPlan p : Shelf.turned(print, 0).plans) if(!(p.block instanceof Drill) && p.block.consumesItem(i)) return true;
        return false;
    }

    /** The best patch of an ore: many tiles close together, not far from here. */
    static @Nullable Vec2 patch(Item i, int nx, int ny){
        Seq<Vec2> l = patches(i, nx, ny, 1);
        return l.isEmpty() ? null : l.first();
    }

    static Seq<Vec2> patches(Item i, int nx, int ny, int max){
        int w = world.width(), h = world.height(), k = 6;
        int[] n = new int[(w / k + 1) * (h / k + 1)];
        for(int x = 0; x < w; x++) for(int y = 0; y < h; y++){
            if((y & 63) == 0) Slice.breathe();
            Tile t = world.rawTile(x, y);
            if(t.drop() == i && usableGround(t)) n[x / k + y / k * (w / k + 1)]++;
        }
        Seq<float[]> all = new Seq<>();
        for(int x = 0; x <= w / k; x++) for(int y = 0; y <= h / k; y++){
            //with its neighbours, a mine is longer than one field
            int c = 0;
            for(int a = Math.max(0, x - 1); a <= Math.min(w / k, x + 1); a++) for(int b = Math.max(0, y - 1); b <= Math.min(h / k, y + 1); b++) c += n[a + b * (w / k + 1)];
            if(n[x + y * (w / k + 1)] < 9) continue;
            float d = Mathf.dst(x * k + k / 2f, y * k + k / 2f, nx, ny);
            all.add(new float[]{x * k + k / 2f, y * k + k / 2f, c / (d + 20f)});
        }
        all.sort(q -> -q[2]);
        Seq<Vec2> r = new Seq<>();
        for(float[] q : all){
            if(r.contains(v -> v.dst(q[0], q[1]) < 25)) continue;
            r.add(new Vec2(q[0], q[1]));
            if(r.size >= max) break;
        }
        return r;
    }

    // ---- tie it up ----

    private final Seq<BuildPlan> laid = new Seq<>(), shut = new Seq<>();
    /** share of what it wants to eat that has to be found at least, and what was found of the scarcest thing */
    float least = 0.4f, poorest = 1f;

    private Site tie(Shelf.Laid at){
        Site s = new Site();
        s.laid = at;
        poorest = 1f;
        laid.clear();
        shut.clear();
        for(BuildPlan p : at.plans){
            String no = Plan.survey(p.block, p.x, p.y, p.rotation, null);
            if(no != null) throw new CmdError(no);
        }
        take(at.plans);
        //nothing else may pass right beside its machines
        for(int x = at.x0 - 1; x <= at.x1 + 1; x++) for(int y = at.y0 - 1; y <= at.y1 + 1; y++){
            if(x >= at.x0 && x <= at.x1 && y >= at.y0 && y <= at.y1) continue;
            shut.add(new BuildPlan(x, y, 0, Blocks.copperWall));
        }
        String cant = cant(print);
        if(cant != null) throw new CmdError(cant);
        Seq<Shelf.Port> outs = at.ports.select(p -> p.out.size > 0), ins = at.ports.select(p -> p.in.size > 0);
        float share = print.rate() <= 0 ? 1f : Math.min(1f, want / print.rate());
        s.rate = print.rate() * share;

        Seq<Part> feed = new Seq<>();
        Shelf.Port o = outs.first();
        Seq<BuildPlan> home = lead(belt(s.rate), o, true, core.tile.x, core.tile.y, print.makes);
        s.edge.add(print.makes.name + " in");
        for(Shelf.Port p : ins){
            Item i = p.in.iterator().next().key;
            float rate = p.in.get(i, 0) * share;
            if(fromCore(i) && edge && core.items.get(i) > 200 && Plan.available(Blocks.unloader) == null){
                feed.add(new Part(i.name + " from the core", unload(p, i, rate)));
                s.edge.add(i.name + " out");
            }else feed.add(new Part(i.name + " mine", mine(p, i, rate)));
        }
        s.parts.add(new Part("belt home", home));
        s.parts.add(new Part("plant", at.plans));
        s.power = print.draws * share;
        if(s.power > 0) s.parts.add(new Part("power", power(at, s.power)));
        s.parts.addAll(feed);

        Seq<BuildPlan> all = s.all();
        mixes(all, at);
        s.rate *= poorest;
        s.cost = Plan.cost(all);
        for(ItemStack c : s.cost) if(purse.get(c.item) < c.amount) throw new CmdError("too dear: " + c.amount + " " + c.item.name + ", only " + purse.get(c.item) + " to spare");
        return s;
    }

    /** What this blueprint asks for that can't be tied up here yet, wherever it stands. */
    static @Nullable String cant(Shelf.Print p){
        Shelf.Port q = p.ports.find(o -> o.liquid != null);
        if(q != null) return p.name + " needs " + q.liquid.name + ", that isn't solved here yet";
        q = p.ports.find(o -> !o.how.equals("belt") && !o.how.equals("bridge") && !o.how.equals("direct") && !o.how.equals("power"));
        if(q != null) return p.name + " wants to be tied up by " + q.how + ", that isn't solved here yet";
        if(p.ports.contains(o -> o.inside || o.sheet)) return p.name + " has an outlet inside or on a plastanium belt, that isn't solved here yet";
        int n = p.ports.count(o -> o.out.size > 0);
        if(n != 1) return p.name + " gives out in " + n + " places, that isn't solved here yet";
        if(p.ports.contains(o -> o.in.size > 1)) return p.name + " wants two things on one belt, that isn't solved here yet";
        return null;
    }

    /** Two kinds on one belt, unless it is inside the blueprint and all of it is taken at the end, as it was when it was tried. */
    private static void mixes(Seq<BuildPlan> all, Shelf.Laid at){
        Flow f = new Flow(all, null);
        for(Flow.Meeting m : f.meetings()){
            if(!m.at.fresh && !m.by.fresh) continue;
            Flow.Jam end = f.blockedBelow(m);
            if(end != null) throw new CmdError("will jam: " + m + ". " + end);
            if(m.at.x < at.x0 || m.at.x > at.x1 || m.at.y < at.y0 || m.at.y > at.y1) throw new CmdError("mixes: " + m);
        }
        //a sheet says what goes into a port, the belts say whether it gets to every machine
        for(Flow.Node n : f.nodes) if(n.fresh && n.x >= at.x0 && n.x <= at.x1 && n.y >= at.y0 && n.y <= at.y1 && Flow.lacks(n) != 0) throw new CmdError("no way in for something at " + n);
        for(Flow.Jam j : f.jams()) if(j.at.fresh || j.machine.fresh) throw new CmdError("will jam: " + j);
    }

    private void take(Seq<BuildPlan> l){
        laid.addAll(l);
    }

    /** Everything a new line may not touch, but for the lane of this port. */
    private Seq<BuildPlan> avoid(@Nullable Shelf.Port open){
        Seq<BuildPlan> l = new Seq<>(laid);
        for(BuildPlan p : shut){
            if(open != null && p.x == open.x && p.y == open.y) continue;
            l.add(p);
        }
        //a belt planned before must keep clear water on both sides
        for(BuildPlan p : laid) if(p.block instanceof ItemBridge) for(Point2 d : Geometry.d4) l.add(new BuildPlan(p.x + d.x, p.y + d.y, 0, Blocks.copperWall));
        return l;
    }

    static Block belt(float perMinute){
        Block best = null;
        for(Block b : content.blocks()){
            if(!(b instanceof Conveyor c) || b instanceof ArmoredConveyor || Plan.available(b) != null) continue;
            if(player.team().core() != null && !state.rules.infiniteResources) if(!player.team().core().items.has(b.requirements, 40)) continue;
            boolean enough = c.displayedSpeed * 60f >= perMinute * 1.05f, had = best != null && ((Conveyor)best).displayedSpeed * 60f >= perMinute * 1.05f;
            if(best == null || enough && !had || enough == had && (enough ? c.displayedSpeed < ((Conveyor)best).displayedSpeed : c.displayedSpeed > ((Conveyor)best).displayedSpeed)) best = b;
        }
        if(best == null) throw new CmdError("no belt can be built here");
        return best;
    }

    /** A line from an outlet to some place, or from there to an inlet. The tile at the port always points straight in or out. */
    private Seq<BuildPlan> lead(Block belt, Shelf.Port p, boolean out, int x, int y, Item carry){
        int dir = p.side, ox = p.x + Geometry.d4x(dir), oy = p.y + Geometry.d4y(dir);
        Seq<BuildPlan> l = new Seq<>();
        BuildPlan mouth = new BuildPlan(p.x, p.y, out ? dir : (dir + 2) % 4, belt);
        String no = Plan.survey(belt, p.x, p.y, mouth.rotation, laid);
        if(no != null) throw new CmdError(no);
        Seq<BuildPlan> not = avoid(p);
        not.add(mouth);
        Plan.Route r = out ? Plan.route(belt, ox, oy, x, y, not, carry) : Plan.route(belt, x, y, ox, oy, not, carry);
        if(out){
            l.add(mouth);
            l.addAll(r.plans);
        }else{
            BuildPlan last = r.plans.peek();
            if(last.x == ox && last.y == oy && last.block == belt) last.rotation = mouth.rotation;
            l.addAll(r.plans);
            l.add(mouth);
        }
        take(l);
        return l;
    }

    /** An unloader at the free core edge nearest to the port, and the belt from there. */
    private Seq<BuildPlan> unload(Shelf.Port p, Item i, float rate){
        Block belt = belt(rate);
        Seq<Point2> edge = new Seq<>();
        for(Point2 e : Edges.getEdges(core.block.size)) edge.add(new Point2(core.tile.x + e.x, core.tile.y + e.y));
        edge.sort(e -> e.dst2(p.x, p.y));
        String last = "the core has no free edge";
        int n = 0;
        for(Point2 e : edge){
            if(n >= 4) break;
            if(Plan.survey(Blocks.unloader, e.x, e.y, 0, laid) != null) continue;
            //away from other lines: it gives to everything it touches
            boolean lonely = true;
            int dir = -1;
            for(int d = 0; d < 4; d++){
                int x = e.x + Geometry.d4x(d), y = e.y + Geometry.d4y(d);
                Building b = SiteClearance.standing(world.build(x, y));
                if(b == core) dir = (d + 2) % 4;
                else if(b != null || laid.contains(q -> q.x == x && q.y == y)) lonely = false;
            }
            if(!lonely || dir < 0) continue;
            n++;
            int sx = e.x + Geometry.d4x(dir), sy = e.y + Geometry.d4y(dir);
            BuildPlan u = new BuildPlan(e.x, e.y, 0, Blocks.unloader, i), first = new BuildPlan(sx, sy, dir, belt);
            if(Plan.survey(belt, sx, sy, dir, laid) != null) continue;
            int keep = laid.size;
            try{
                laid.add(u);
                laid.add(first);
                Seq<BuildPlan> l = lead(belt, p, false, sx + Geometry.d4x(dir), sy + Geometry.d4y(dir), i);
                Seq<BuildPlan> r = new Seq<>(l);
                r.insert(0, first);
                r.add(u); //last, so that nothing flows before the belt is there
                return r;
            }catch(CmdError x){
                last = x.getMessage();
                laid.truncate(keep);
            }
        }
        throw new CmdError("no way to bring " + i.name + " from the core: " + last);
    }

    private Seq<BuildPlan> mine(Shelf.Port p, Item i, float rate){
        Seq<Vec2> where = patches(i, p.x, p.y, 4);
        if(where.isEmpty()) throw new CmdError("no " + i.name + " to dig on this map");
        Drill d = drill(i, rate);
        if(d == null) throw new CmdError("no drill that can be paid digs " + i.name);
        int n = Mathf.clamp(Mathf.ceil(rate / perMinute(d, i)), 1, 30);
        int dir = p.side, ox = p.x + Geometry.d4x(dir), oy = p.y + Geometry.d4y(dir);
        Block belt = belt(rate);
        BuildPlan mouth = new BuildPlan(p.x, p.y, (dir + 2) % 4, belt);
        String no = Plan.survey(belt, p.x, p.y, mouth.rotation, laid);
        if(no != null) throw new CmdError(no);
        Seq<BuildPlan> not = avoid(p);
        not.add(mouth);
        Plan.Mine m = null;
        float got = 0;
        CmdError last1 = null;
        for(Vec2 v : where){
            try{
                Plan.Mine q = Plan.mine(i, d, belt, n, (int)v.x, (int)v.y, 22, ox, oy, not);
                float g = 0;
                for(BuildPlan k : q.drills) g += perMinute(d, i) * Plan.oreCount(d, k.x, k.y, i) / (d.size * d.size);
                if(m == null || g > got * 1.3f){
                    got = g;
                    m = q;
                }
                if(got >= rate * 0.8f) break;
            }catch(CmdError e){
                last1 = e;
            }
        }
        if(m == null) throw last1;
        // Credit a boost only after reserving the entire clean water feed. The
        // limiting reagent still caps the factory and the chosen belt caps its port.
        Seq<BuildPlan> wet=new Seq<>();
        if(got<rate && purse.get(Items.metaglass)>60){
            Seq<BuildPlan> locked=not.copy();
            locked.addAll(m.route.plans).addAll(m.belt).addAll(m.drills);
            for(BuildPlan q:m.drills){
                Seq<BuildPlan> pipe=DrillFlow.water(d,q.x,q.y,locked);
                if(pipe==null) continue;
                int ore=Plan.oreCount(d,q.x,q.y,i);
                got+=DrillFlow.capacity(d,i,ore,1,1)-DrillFlow.capacity(d,i,ore,0,1);
                wet.addAll(pipe);
                locked.addAll(pipe);
                if(got>=rate) break;
            }
        }
        if(belt instanceof Conveyor c) got=Math.min(got,c.displayedSpeed*60f);
        if(got < rate * least) throw new CmdError("only " + (int)got + " " + i.name + " a minute to be had there, " + (int)rate + " needed");
        poorest = Math.min(poorest, got / rate);
        Seq<BuildPlan> l = new Seq<>();
        BuildPlan last = m.route.plans.peek();
        if(last.x == ox && last.y == oy && last.block == belt) last.rotation = mouth.rotation;
        l.add(mouth);
        for(int k = m.route.plans.size - 1; k >= 0; k--) l.add(m.route.plans.get(k));
        for(int k = m.belt.size - 1; k >= 0; k--) l.add(m.belt.get(k));
        l.addAll(m.drills);
        l.addAll(wet);
        take(l);
        return l;
    }

    static float perMinute(Drill d, Item i){
        return DrillFlow.capacity(d,i,d.size*d.size,0,1);
    }

    /** The drill that costs least for this much, among those that need nothing but the ground. */
    private @Nullable Drill drill(Item i, float rate){
        Drill best = null;
        float low = Float.MAX_VALUE;
        for(Block b : content.blocks()){
            if(!(b instanceof Drill d) || Plan.available(b) != null || d.tier < i.hardness || d.consPower != null || d.consumers.length > 1) continue;
            int n = Mathf.ceil(rate / perMinute(d, i));
            boolean ok = true;
            for(ItemStack s : d.requirements) ok &= purse.get(s.item) >= s.amount * state.rules.buildCostMultiplier * n;
            float c = Book.value(d) * n + n * 8f;
            if(ok && c < low){
                low = c;
                best = d;
            }
        }
        return best;
    }

    // ---- power ----

    private Seq<BuildPlan> power(Shelf.Laid at, float need){
        BuildPlan plug = at.plans.find(p -> p.block instanceof PowerNode);
        if(plug == null) throw new CmdError(print.name + " has no power node to tie it to");
        PowerNode node = (PowerNode)Blocks.powerNode;
        for(Block b : content.blocks()) if(b instanceof PowerNode k && b.size == 1 && Plan.available(b) == null && k.laserRange > 0){
            node = k;
            break;
        }
        Building grid = null;
        float near = Float.MAX_VALUE;
        for(Building b : player.team().data().buildings){
            if(b.power == null || !(b.block instanceof PowerNode || b.block instanceof PowerGenerator) || b.block instanceof PowerNode k && b.power.links.size >= k.maxNodes) continue;
            Book.Grid g = Book.grid(b, 0, 0);
            if(g == null || !g.bears(need, 1e6f)) continue;
            float d = b.dst2(plug.drawx(), plug.drawy());
            if(d < near){
                near = d;
                grid = b;
            }
        }
        Seq<BuildPlan> l = new Seq<>();
        if(grid != null){
            chain(node, plug, grid.tile.x, grid.tile.y, grid.block, l);
            return l;
        }
        //sun: the cheapest thing that makes power out of nothing
        Block sun = null;
        float low = Float.MAX_VALUE;
        for(Block b : content.blocks()){
            if(!(b instanceof SolarGenerator g) || Plan.available(b) != null) continue;
            int n = Mathf.ceil(need * 1.05f / (g.powerProduction * 60f * light()));
            boolean ok = n < 60;
            for(ItemStack s : b.requirements) ok &= purse.get(s.item) >= s.amount * state.rules.buildCostMultiplier * n;
            float c = Book.value(b) * n;
            if(ok && c < low){
                low = c;
                sun = b;
            }
        }
        if(sun == null){
            fire(need, node, plug, l);
            return l;
        }
        int n = Mathf.ceil(need * 1.05f / (((PowerGenerator)sun).powerProduction * 60f * light()));
        field(sun, n, node, plug, l);
        return l;
    }

    /** Small dedicated array for an isolated consumer. Avoid the input and output routes. */
    static Seq<BuildPlan> panels(BuildPlan consumer, Seq<BuildPlan> reserved, Func<Item,Integer> purse){
        float light = state.rules.solarMultiplier * (state.rules.lighting ? 1f - state.rules.ambientLight.a : 1f);
        SolarGenerator sun = (SolarGenerator)Blocks.solarPanel;
        PowerNode node = (PowerNode)Blocks.powerNode;
        if(light <= 0 || Plan.available(sun) != null || Plan.available(node) != null) throw new CmdError("no usable sunlight or panels");
        int n = Mathf.ceil(consumer.block.consPower.usage * 1.12f / (sun.powerProduction * light));
        if(n < 1 || n > 18) throw new CmdError("not enough sunlight for a small array");
        Spot s = new Spot(null,1f,purse);
        s.take(reserved);
        Seq<BuildPlan> l = new Seq<>();
        s.field(sun,n,node,consumer,l);
        return l;
    }

    /** A small power station by itself, with a node that others can be tied to. */
    static Seq<BuildPlan> station(float need, int nx, int ny, Func<Item, Integer> purse){
        Spot s = new Spot(null, 1f, purse);
        Seq<BuildPlan> l = new Seq<>();
        s.fire(need, (PowerNode)Blocks.powerNode, null, nx, ny, l);
        return l;
    }

    /** Something that needs power, a station of its own on the coal at cx,cy, and the line from there. Coal costs nothing, panels cost silicon. */
    static Seq<BuildPlan> lit(BuildPlan what, float need, int cx, int cy, Func<Item, Integer> purse){
        return lit(what, need, cx, cy, purse, new Seq<>());
    }

    static Seq<BuildPlan> lit(BuildPlan what, float need, int cx, int cy, Func<Item, Integer> purse, Seq<BuildPlan> clear){
        PowerNode node = (PowerNode)Blocks.powerNode;
        if(Plan.available(node) != null) throw new CmdError("no power nodes here");
        Spot s = new Spot(null, 1f, purse);
        s.take(clear);
        s.take(Seq.with(what));
        Seq<BuildPlan> l = new Seq<>(), line = new Seq<>();
        s.fire(need, node, null, cx, cy, l);
        BuildPlan from = l.select(p -> p.block == node).min(p -> Mathf.dst2(p.x, p.y, what.x, what.y));
        s.chain(node, from, what.x, what.y, what.block, line);
        l.addAll(line);
        l.insert(0, what);
        return l;
    }

    private void fire(float need, PowerNode node, BuildPlan plug, Seq<BuildPlan> out){
        fire(need, node, plug, plug.x, plug.y, out);
    }

    /** Generators right between the drills that dig their coal: no belt, nothing to run dry. */
    private void fire(float need, PowerNode node, @Nullable BuildPlan plug, int nx, int ny, Seq<BuildPlan> out){
        String none = "no grid with " + (int)need + " power/s to spare, and nothing that makes it can be paid";
        ConsumeGenerator gen = (ConsumeGenerator)Blocks.combustionGenerator;
        Item coal = Items.coal;
        if(Plan.available(gen) != null) throw new CmdError(none);
        int n = Math.max(1, Mathf.ceil(need / (gen.powerProduction * 60f) - 0.15f));
        float burns = 3600f / gen.itemDuration;
        Drill d = drill(coal, burns * n);
        if(d == null || purse.get(gen.requirements[0].item) < gen.requirements[0].amount * n) throw new CmdError(none);
        float tile = 3600f / d.getDrillTime(coal);
        Seq<BuildPlan> gens = new Seq<>(), made = new Seq<>();
        for(int k = 0; k < n; k++){
            Seq<BuildPlan> best = null, not = avoid(null);
            not.addAll(made);
            float value = 0;
            for(Vec2 v : patches(coal, nx, ny, 3)) for(int x = (int)v.x - 9; x <= v.x + 9; x++) for(int y = (int)v.y - 9; y <= v.y + 9; y++){
                Slice.breathe();
                if(Plan.survey(gen, x, y, 0, not) != null) continue;
                Seq<BuildPlan> l = new Seq<>();
                l.add(new BuildPlan(x, y, 0, gen));
                float dug = 0;
                //every place where a drill touches it, the richest first
                Seq<int[]> at = new Seq<>();
                int s = d.size, o = (s - 1) / 2;
                for(int a = 0; a < s; a++) for(int[] c : new int[][]{{x + 1, y - a}, {x - s, y - a}, {x - a, y + 1}, {x - a, y - s}}){
                    int c0 = Plan.oreCount(d, c[0] + o, c[1] + o, coal);
                    if(c0 >= Math.max(2, s * s / 2)) at.add(new int[]{c[0] + o, c[1] + o, c0});
                }
                at.sort(c -> -c[2]);
                for(int[] c : at){
                    if(dug >= burns * 0.95f) break;
                    Seq<BuildPlan> with = new Seq<>(not);
                    with.addAll(l);
                    if(Plan.survey(d, c[0], c[1], 0, with) != null || Plan.spills(d, c[0], c[1], coal)) continue;
                    l.add(new BuildPlan(c[0], c[1], 0, d));
                    dug += c[2] * tile;
                }
                if(dug < burns * 0.6f) continue;
                float far = Mathf.dst(x, y, gens.isEmpty() ? nx : gens.peek().x, gens.isEmpty() ? ny : gens.peek().y);
                float q = Math.min(1f, dug / burns) * 100f / (far + 30f) / (l.size + 6f);
                if(q > value){
                    value = q;
                    best = l;
                }
            }
            if(best == null) break;
            gens.add(best.first());
            made.addAll(best);
        }
        if(gens.isEmpty()) throw new CmdError(none + ", and there is no coal to burn");
        poorest = Math.min(poorest, Math.min(1f, gens.size * gen.powerProduction * 60f / need));
        out.addAll(made);
        take(made);
        BuildPlan from = plug;
        if(from == null){
            //the first node beside the first generator, within reach of as many of them as it gets
            Seq<BuildPlan> not = avoid(null);
            int most = 0, r = (int)node.laserRange;
            BuildPlan g = gens.first();
            for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
                int x = g.x + dx, y = g.y + dy, k = 0;
                if(!reaches(node, x, y, gen, g.x, g.y) || Plan.survey(node, x, y, 0, not) != null) continue;
                for(BuildPlan o : gens) if(reaches(node, x, y, gen, o.x, o.y)) k++;
                if(k <= most) continue;
                most = k;
                from = new BuildPlan(x, y, 0, node, new Point2[0]);
            }
            if(from == null) throw new CmdError("no room for a node beside the generators");
            out.add(from);
            take(Seq.with(from));
        }
        for(BuildPlan g : gens){
            Seq<BuildPlan> line = new Seq<>();
            if(from != plug && from.block == node && reaches(node, from.x, from.y, gen, g.x, g.y) && ((Point2[])from.config).length < node.maxNodes){
                from.config = Seq.with((Point2[])from.config).add(new Point2(g.x - from.x, g.y - from.y)).toArray(Point2.class);
                continue;
            }
            chain(node, from, g.x, g.y, gen, line);
            out.addAll(line);
            from = line.peek();
        }
    }

    /** Wire a new consumer to an existing supply, keeping all of the planned ore line clear. */
    static void connect(Building supply, BuildPlan consumer, Seq<BuildPlan> plans){
        connect(new BuildPlan(supply.tile.x, supply.tile.y, supply.rotation, supply.block),consumer,plans);
    }

    /** Quote the same route against a planned source before paying for it. */
    static void connect(BuildPlan supply, BuildPlan consumer, Seq<BuildPlan> plans){
        Spot s = new Spot(null, 1f, i -> 0);
        s.take(plans);
        Seq<BuildPlan> wires = new Seq<>();
        Block node = Plan.available(Blocks.powerNodeLarge) == null && Plan.pays(Blocks.powerNodeLarge, 4)
            ? Blocks.powerNodeLarge : Blocks.powerNode;
        s.chain((PowerNode)node, supply, consumer.x, consumer.y, consumer.block, wires);
        plans.addAll(wires);
    }

    private static float light(){
        return Math.max(0.05f, state.rules.solarMultiplier * (state.rules.lighting ? 1f - state.rules.ambientLight.a : 1f));
    }

    /** A block of panels that touch a row of diodes… no: panels in a square, one node in reach of each. */
    private void field(Block sun, int n, PowerNode node, BuildPlan plug, Seq<BuildPlan> out){
        int per = Math.max(1, node.maxNodes - 2), left = n;
        Seq<BuildPlan> nodes = new Seq<>();
        BuildPlan from = plug;
        while(left > 0){
            int k = Math.min(per, left);
            Seq<BuildPlan> best = null;
            //a small group around its node, as near to the last node as it goes
            search:
            for(int r = 2; r < 40; r++) for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
                if(Math.max(Math.abs(dx), Math.abs(dy)) != r) continue;
                Slice.breathe();
                int x = from.x + dx, y = from.y + dy;
                if(!reaches(node, x, y, from.block, from.x, from.y)) continue;
                if(Plan.survey(node, x, y, 0, avoid(null)) != null) continue;
                Seq<BuildPlan> g = around(sun, k, node, x, y);
                if(g != null){
                    best = g;
                    break search;
                }
            }
            if(best == null) throw new CmdError("no room for " + n + " " + sun.name + " near by");
            BuildPlan q = best.peek();
            Seq<Point2> links = new Seq<>();
            links.add(new Point2(from.x - q.x, from.y - q.y));
            for(BuildPlan s : best) if(s != q) links.add(new Point2(s.x - q.x, s.y - q.y));
            q.config = links.toArray(Point2.class);
            out.addAll(best);
            take(best);
            from = q;
            left -= k;
        }
    }

    private @Nullable Seq<BuildPlan> around(Block sun, int k, PowerNode node, int x, int y){
        Seq<BuildPlan> l = new Seq<>(), not = avoid(null);
        BuildPlan q = new BuildPlan(x, y, 0, node);
        not.add(q);
        int s = sun.size;
        for(int r = 1; r <= node.laserRange + s && l.size < k; r++) for(int dx = -r; dx <= r && l.size < k; dx++) for(int dy = -r; dy <= r && l.size < k; dy++){
            if(Math.max(Math.abs(dx), Math.abs(dy)) != r) continue;
            int px = x + dx, py = y + dy;
            if(!reaches(node, x, y, sun, px, py) || Plan.survey(sun, px, py, 0, not) != null) continue;
            BuildPlan p = new BuildPlan(px, py, 0, sun);
            l.add(p);
            not.add(p);
        }
        if(l.size < k) return null;
        l.add(q);
        return l;
    }

    private static boolean reaches(PowerNode n, int x, int y, Block b, int bx, int by){
        float fx = x * 8 + n.offset, fy = y * 8 + n.offset, tx = bx * 8 + b.offset, ty = by * 8 + b.offset;
        float dx = Math.max(0, Math.abs(fx - tx) - b.size * 4f), dy = Math.max(0, Math.abs(fy - ty) - b.size * 4f);
        float range = n.laserRange * 8f + n.size * 4f - 8f;
        //A large node exactly tangent to a generator's hitbox fails the engine's overlap test.
        return n.size == 1 ? dx * dx + dy * dy <= range * range : dx * dx + dy * dy < range * range;
    }

    /** Nodes from the plug towards a building of the grid, each linked to the one before. */
    private void chain(PowerNode node, BuildPlan plug, int gx, int gy, Block grid, Seq<BuildPlan> out){
        BuildPlan from = plug;
        for(int k = 0; k < 40; k++){
            boolean near = from != plug && (node.size == 1 ? reaches(node, gx, gy, node, from.x, from.y)
                : reaches(node, from.x, from.y, grid, gx, gy) && !PowerNode.insulated(from.x, from.y, gx, gy));
            if(near){
                Point2[] old = (Point2[])from.config;
                from.config = Seq.with(old).add(new Point2(gx - from.x, gy - from.y)).toArray(Point2.class);
                take(out);
                return;
            }
            BuildPlan best = null;
            float top = Float.MAX_VALUE;
            int r = (int)node.laserRange;
            Seq<BuildPlan> not = avoid(null);
            not.addAll(out);
            for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
                Slice.breathe();
                int x = from.x + dx, y = from.y + dy;
                float d = Mathf.dst(x, y, gx, gy);
                if(d >= top || !reaches(node, x, y, from.block, from.x, from.y) || Plan.survey(node, x, y, 0, not) != null) continue;
                if(node.size > 1 && PowerNode.insulated(from.x, from.y, x, y)) continue;
                top = d;
                best = new BuildPlan(x, y, 0, node, new Point2[]{new Point2(from.x - x, from.y - y)});
            }
            if(best == null || top >= Mathf.dst(from.x, from.y, gx, gy)) throw new CmdError("no way for a power line to the grid at " + gx + "," + gy);
            out.add(best);
            from = best;
        }
        throw new CmdError("the grid is too far away");
    }
}
