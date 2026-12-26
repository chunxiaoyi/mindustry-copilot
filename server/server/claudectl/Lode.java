package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Where to dig, the same way for every ore: no patch is too small or too far by itself, each is reckoned up. All rows of drills
 * along a belt that fit the ground are tried; what a row digs in the time ahead, at the price of what becomes of it, less its
 * drills, its belt all the way home and the time until all that is paid and the first of it arrives. Home is the core or a line
 * that carries the same and has room, so scattered patches end up on one belt.
 */
final class Lode{
    /** middle of the row */
    int x, y, drills, ore, along;
    /** belts from there, dug and made a minute, minutes until the first comes home */
    float way, dug, made, late, score;
    /** on the enemy's side of the line: it stands until somebody comes by */
    boolean out;
    static final float visit = 3f;
    /** The line or linked store selected by ways. Null means the core itself. */
    @Nullable Building to;
    private CoreHub.Intake intake;
    private Item product;

    boolean validDestination(CoreBuild core){
        if(intake!=null) return intake.live(core,product);
        if(to==null) return true;
        if(!to.isValid() || to.team!=core.team) return false;
        if(product!=null) return CoreHub.capacity(core,to,product)>0;
        return !(to instanceof mindustry.world.blocks.storage.StorageBlock.StorageBuild box)
            || box.linkedCore==core && box.items==core.items;
    }

    /** What becomes of the ore. */
    static final class Use{
        final Item ore, out;
        /** what comes out of one, and how many a minute it can take at most */
        float ratio = 1, eats = Float.MAX_VALUE;
        /** drills at most, and minutes ahead that count */
        int most = 6;
        float ahead = 6;
        /** stands beside it and is paid with it */
        final Seq<ItemStack> with = new Seq<>();

        Use(Item ore, Item out){
            this.ore = ore;
            this.out = out;
        }

        Use beside(Block b, int n){
            for(ItemStack s : b.requirements) with.add(new ItemStack(s.item, (int)(s.amount * n * state.rules.buildCostMultiplier)));
            return this;
        }
    }

    interface Purse{
        float have(Item i);

        float comes(Item i);
    }

    @Override
    public String toString(){
        return drills + " drills at " + x + "," + y + " dig " + Math.round(dug) + " a minute, " + Math.round(way) + " belts " + (to == null ? "home" : "to the line at " + to.tile.x + "," + to.tile.y);
    }

    // ---- the ground, the same for all ores ----

    /** 0 free, 1 nothing can stand there, 2 a belt of ours that can be crossed */
    private static byte[] ground = {};
    private static double seen = -1e9;

    static void reset(){
        seen = -1e9;
    }

    private static void look(){
        int w = world.width(), h = world.height();
        if(ground.length == w * h && state.tick >= seen && state.tick - seen < 60 * 4) return;
        seen = state.tick;
        if(ground.length != w * h) ground = new byte[w * h];
        for(int i = 0; i < w * h; i++){
            Tile t = world.tiles.geti(i);
            byte g = 0;
            if(CoreHub.on && Auto.board.managed && Auto.board.reserved(t.x,t.y)) g=1;
            else if(t.build != null && (!CoreHub.on || SiteClearance.standing(t.build)!=null))
                g = (byte)(t.build.team == player().team() && t.build.block instanceof Conveyor ? 2 : 1);
            else if(t.build==null && t.solid() && !t.block().alwaysReplace || t.floor().isDeep() && !Blocks.conveyor.floating || t.floor() == Blocks.empty) g = 1;
            else if(Shelled.reached(t.x, t.y) || GunRow.holds(t.x, t.y) || !Neck.open && Neck.outside(t.x, t.y)) g = 1;
            ground[i] = g;
        }
    }

    private static Player player(){
        return Seat.player;
    }

    // ---- the way home ----

    private static final int FAR = 260;

    /** belts from every tile to the nearest place that takes them, and which place that is */
    private static int[] home, end;

    private static void ways(IntSeq from, boolean bridges,Item product){
        int w = world.width(), h = world.height();
        if(home == null || home.length != w * h){
            home = new int[w * h];
            end = new int[w * h];
        }
        java.util.Arrays.fill(home, Integer.MAX_VALUE);
        IntSeq[] open = new IntSeq[16];
        for(int i = 0; i < 16; i++) open[i] = new IntSeq();
        for(int i = 0; i < from.size; i++){
            int p=from.get(i);
            int cost=IntakeReserve.enabled && Auto.board.supply.approach.avoids(product,p%w,p/w) ? 6 : 0;
            home[p] = cost;
            end[p] = p;
            open[cost].add(p);
        }
        for(int d = 0, idle = 0; idle < 16 && d < FAR; d++){
            IntSeq l = open[d & 15];
            if(l.isEmpty()){
                idle++;
                continue;
            }
            idle = 0;
            for(int k = 0; k < l.size; k++){
                int p = l.get(k);
                if(home[p] != d) continue;
                int x = p % w, y = p / w;
                for(int r = 0; r < 4; r++){
                    int dx = Geometry.d4x(r), dy = Geometry.d4y(r), nx = x + dx, ny = y + dy;
                    if(nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    int n = nx + ny * w, cost = 1;
                    if(ground[n] != 0){
                        //across a belt goes a junction, over anything else a bridge of three tiles at most
                        int j = 0;
                        boolean belts = true;
                        while(j < 3 && nx >= 0 && ny >= 0 && nx < w && ny < h && ground[nx + ny * w] != 0){
                            belts &= ground[nx + ny * w] == 2;
                            nx += dx;
                            ny += dy;
                            j++;
                        }
                        if(nx < 0 || ny < 0 || nx >= w || ny >= h || ground[nx + ny * w] != 0 || !belts && !bridges) continue;
                        n = nx + ny * w;
                        cost = belts ? 1 + 3 * j : 8 + j;
                    }
                    if(d + cost >= home[n]) continue;
                    home[n] = d + cost;
                    end[n] = end[p];
                    open[(d + cost) & 15].add(n);
                }
            }
            l.clear();
        }
    }

    // ---- the ore ----

    /**
     * The row that is worth most, null when there is none that pays within the time ahead.
     * @param lines carry the same and may be joined, each with its room  @param doors whether the core has an entrance left for it
     * @param dead places where it didn't work
     */
    static @Nullable Lode best(Use u, Drill d, CoreBuild core, Seq<Solo.Trunk> lines, boolean doors, @Nullable IntSeq dead, Purse purse){
        look();
        int w = world.width(), h = world.height(), s = d.size;
        IntSeq from = new IntSeq();
        IntFloatMap room = new IntFloatMap();
        IntMap<Building> dock=new IntMap<>();
        boolean hub=CoreHub.on && Auto.board.managed;
        IntMap<CoreHub.Intake> intakes=new IntMap<>();
        if(doors && hub){
            for(var edge:CoreHub.intakes(core,u.out,null)){
                int p=edge.x()+edge.y()*w;
                if(intakes.containsKey(p)) continue;
                intakes.put(p,edge);
                from.add(p);
                if(edge.store()!=core) dock.put(p,edge.store());
            }
        }else if(doors) for(Building store:Solo.stores(core)) for(Point2 e : Edges.getEdges(store.block.size)){
            int x = store.tile.x + e.x, y = store.tile.y + e.y;
            if(x >= 0 && y >= 0 && x < w && y < h && ground[x + y * w] == 0 && !from.contains(x+y*w)){
                from.add(x + y * w);
                if(store!=core) dock.put(x+y*w,store);
            }
        }
        for(Solo.Trunk t : lines) for(Building b : t.belts) if(!b.within(core, 5 * tilesize) && t.room > 0){
            int p = b.tile.x + b.tile.y * w;
            float spare=t.room;
            if(hub){
                if(t.item!=u.out) continue;
                spare=Math.min(spare,CoreHub.capacity(core,b,t.item)-t.load);
                if(spare<=0) continue;
                boolean side=false;
                for(int dir=0;dir<4;dir++) if(CoreHub.side(b,t.item,b.tileX()-Geometry.d4x(dir),b.tileY()-Geometry.d4y(dir),dir)){
                    side=true;
                    break;
                }
                if(!side) continue;
            }
            if(!room.containsKey(p)) from.add(p);
            room.put(p, Math.max(room.get(p, 0f), spare));
        }
        if(from.isEmpty()) return null;
        ways(from, Plan.pays(Blocks.itemBridge, 2),u.out);

        //how much a drill with its lower left corner there would find
        boolean low = u.ore.lowPriority;
        int[] mine = new int[(w + 1) * (h + 1)], other = new int[(w + 1) * (h + 1)], shut = new int[(w + 1) * (h + 1)];
        for(int y = 0; y < h; y++) for(int x = 0; x < w; x++){
            int p = x + y * w, q = x + 1 + (y + 1) * (w + 1), up = x + (y + 1) * (w + 1), dn = x + 1 + y * (w + 1), di = x + y * (w + 1);
            Item o = ground[p] == 1 ? null : world.tiles.geti(p).drop();
            mine[q] = (o == u.ore ? 1 : 0) + mine[up] + mine[dn] - mine[di];
            other[q] = (o != null && o != u.ore && o.hardness <= d.tier && (low ? !o.lowPriority : !o.lowPriority) ? 1 : 0) + other[up] + other[dn] - other[di];
            shut[q] = (ground[p] != 0 ? 1 : 0) + shut[up] + shut[dn] - shut[di];
        }
        byte[] val = new byte[w * h];
        int any = 0;
        for(int y = 0; y + s <= h; y++) for(int x = 0; x + s <= w; x++){
            int a = x + y * (w + 1), b = x + s + y * (w + 1), c = x + (y + s) * (w + 1), e = x + s + (y + s) * (w + 1);
            int n = mine[e] - mine[b] - mine[c] + mine[a];
            if(n < Math.max(1, s * s / 2) || shut[e] - shut[b] - shut[c] + shut[a] > 0) continue;
            int o = other[e] - other[b] - other[c] + other[a];
            if(low ? o > 0 : o >= n) continue;
            val[x + y * w] = (byte)n;
            any++;
        }
        if(any == 0) return null;

        //prices of a drill, a belt and what stands beside it, by item
        Seq<Item> pay = new Seq<>();
        for(ItemStack i : d.requirements) pay.addUnique(i.item);
        for(ItemStack i : Blocks.conveyor.requirements) pay.addUnique(i.item);
        for(ItemStack i : u.with) pay.addUnique(i.item);
        int k = pay.size;
        float[] drill = new float[k], belt = new float[k], fix = new float[k], price = new float[k], have = new float[k], comes = new float[k];
        float m = state.rules.buildCostMultiplier;
        for(int i = 0; i < k; i++){
            Item t = pay.get(i);
            for(ItemStack q : d.requirements) if(q.item == t) drill[i] += q.amount * m;
            for(ItemStack q : Blocks.conveyor.requirements) if(q.item == t) belt[i] += q.amount * m;
            for(ItemStack q : u.with) if(q.item == t) fix[i] += q.amount;
            price[i] = Worth.of(t);
            have[i] = purse.have(t);
            comes[i] = purse.comes(t);
        }
        float worth = Worth.of(u.out)*u.ratio, tile = DrillFlow.capacity(d,u.ore,1,0,1);

        Lode best = null;
        int rows = (u.most + 1) / 2 + 2;
        for(int o = 0; o < 2; o++){
            boolean vert = o == 0;
            int A = vert ? w : h, L = vert ? h : w;
            for(int a = 0; a < A; a++) for(int st = 0; st + s <= L; st++){
                //a row begins where there is something to dig
                int r0 = a + 1 + s <= A ? val[vert ? a + 1 + st * w : st + (a + 1) * w] : 0, l0 = a - s >= 0 ? val[vert ? a - s + st * w : st + (a - s) * w] : 0;
                if(r0 + l0 == 0) continue;
                int ore = 0, n = 0;
                int first = vert ? a + st * w : st + a * w;
                for(int row = 0; row < rows && n < u.most; row++){
                    int b = st + row * s;
                    if(b + s > L) break;
                    boolean ok = true;
                    for(int c = b; c < b + s && ok; c++) ok = ground[vert ? a + c * w : c + a * w] == 0;
                    if(!ok) break;
                    int r = a + 1 + s <= A ? val[vert ? a + 1 + b * w : b + (a + 1) * w] : 0, l = a - s >= 0 ? val[vert ? a - s + b * w : b + (a - s) * w] : 0;
                    if(r + l == 0) continue;
                    if(r > 0){
                        ore += r;
                        n++;
                    }
                    if(l > 0 && n < u.most){
                        ore += l;
                        n++;
                    }
                    int along = b + s - st, last = vert ? a + (b + s - 1) * w : b + s - 1 + a * w;
                    int out = home[first] <= home[last] ? first : last;
                    if(home[out] == Integer.MAX_VALUE) break;
                    int goal = end[out];
                    float dug = Math.min(ore * tile, u.eats), take = room.containsKey(goal) ? room.get(goal, 0f) : Float.MAX_VALUE;
                    if(hub) take=Math.min(take,EconBooks.carries(Blocks.conveyor));
                    float made = Math.min(dug * u.ratio, take), late = home[out] / 8f / 60f + 0.2f;
                    if(best != null && made / u.ratio * worth * (u.ahead - late) <= best.score) continue;
                    float cost = 0, wait = 0, len = along + home[out];
                    for(int i = 0; i < k; i++){
                        float c = n * drill[i] + len * belt[i] + fix[i];
                        cost += c * price[i];
                        if(c > have[i]) wait = Math.max(wait, comes[i] < 2 ? 99 : (c - have[i]) / comes[i]);
                    }
                    boolean beyond = Neck.outside(first % w, first / w) || Neck.outside(last % w, last / w);
                    float ahead = beyond ? Math.min(visit, u.ahead) : u.ahead;
                    float score = made / u.ratio * worth * (ahead - late - Math.min(wait, u.ahead * 0.7f)) - cost;
                    if(best != null && score <= best.score) continue;
                    int mx = vert ? a : st + along / 2, my = vert ? st + along / 2 : a;
                    boolean no = false;
                    if(dead != null) for(int i = 0; i < dead.size && !no; i++) no = Math.abs(Point2.x(dead.get(i)) - mx) < 5 && Math.abs(Point2.y(dead.get(i)) - my) < 5;
                    if(no) continue;
                    if(best == null) best = new Lode();
                    best.x = mx;
                    best.y = my;
                    best.drills = n;
                    best.ore = ore;
                    best.along = along;
                    best.way = home[out];
                    best.dug = ore * tile;
                    best.made = made;
                    best.late = late;
                    best.out = beyond;
                    best.score = score;
                    best.to = room.containsKey(goal) ? world.tiles.geti(goal).build : dock.get(goal);
                    best.intake=intakes.get(goal);
                    best.product=hub?u.out:null;
                }
            }
        }
        return best;
    }

    /** the square around its middle that holds the whole row */
    int reach(){
        return Math.max(5, along / 2 + 4);
    }
}
