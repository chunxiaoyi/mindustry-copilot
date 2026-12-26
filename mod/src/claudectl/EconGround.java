package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.sandbox.*;
import mindustry.world.blocks.storage.*;

import static mindustry.Vars.*;

/** The map as somebody who wants to build sees it: free tiles, ore, and where something would spill onto a belt. Made in slices. */
public class EconGround{
    /** beside a belt or anything else that moves items on, beside something that takes items, beside the core */
    static final int BELT = 1, TAKES = 2, CORE = 4, SPILL = 8;

    final int w = world.width(), h = world.height();
    final boolean[] free = new boolean[w * h];
    /** id + 1 of what a drill finds there, of the liquid a pump finds */
    final byte[] ore = new byte[w * h], wet = new byte[w * h];
    // Deep liquids are candidates for pumps, never for the overland belt search.
    final IntSeq liquids=new IntSeq();
    final byte[] beside = new byte[w * h];
    /** what machines there would drop onto a belt on this tile */
    final long[] dumps = new long[w * h];
    /** free tiles in the rectangle from 0,0, with a margin row */
    final int[] sum = new int[(w + 1) * (h + 1)];
    /** what a belt from around the core to this tile would cost, in belts; {@link #lost} where none can go */
    final short[] home = new short[w * h];
    static final short lost = Short.MAX_VALUE;
    private final EconFlow flow;
    private final Seq<Building> stores;
    private final IntSeq[] ring = new IntSeq[16];
    private int waiting, reached;
    private int stage, at;
    private final boolean fog = state.rules.fog && state.rules.staticFog;

    EconGround(EconFlow flow, Seq<Building> stores){
        this.flow = flow;
        this.stores = stores;
    }

    /** @return true when it is finished */
    boolean step(long until){
        if(stage == 0){
            for(; at < h; at++){
                if((at & 3) == 3 && System.nanoTime() > until) return false;
                for(int x = 0; x < w; x++){
                    Tile t = world.rawTile(x, at);
                    int i = x + at * w;
                    var f = t.floor();
                    free[i] = SiteClearance.space(t) && !f.isDeep() && f.placeableOn && world.getDarkness(x, at) < 3 && (!fog || fogControl.isDiscovered(player.team(), x, at));
                    if(free[i] && Auto.board.reserved(x,at)) free[i]=false;
                    Item o = t.drop();
                    if(o != null) ore[i] = (byte)(o.id + 1);
                    if(f.liquidDrop != null && !f.isDeep()) wet[i] = (byte)(f.liquidDrop.id + 1);
                    if(f.liquidDrop!=null && SiteClearance.space(t) && (!fog || fogControl.isDiscovered(player.team(),x,at))) liquids.add(i);
                }
            }
            stage = 1;
            at = 0;
            //what is ordered already
            if(!player.dead()) for(BuildPlan p : player.unit().plans) if(!p.breaking) block(p);
            for(BuildPlan p : Pilot.waiting) if(!p.breaking) block(p);
            for(BuildPlan p : Pilot.held) if(!p.breaking) block(p);
            for(var set:Pilot.last) for(var p:set.join) if(!p.breaking) block(p);
            for(Board.Need n : Auto.board.all(Board.Kind.BUILD)) if(!n.by.equals("econ")) for(BuildPlan p : n.plans) if(!p.breaking) block(p);
        }
        if(stage == 1){
            for(; at < flow.nodes.size; at++){
                if((at & 31) == 31 && System.nanoTime() > until) return false;
                EconFlow.Node n = flow.nodes.get(at);
                    mark(n.block, n.x, n.y, n.rot, EconBooks.core(n), n.items | n.holds, beside, dumps);
            }
            stage = 2;
            at = 0;
        }
        if(stage == 2) for(; at < h; at++){
            if((at & 15) == 15 && System.nanoTime() > until) return false;
            int row = 0;
            for(int x = 0; x < w; x++){
                if(free[x + at * w]) row++;
                sum[x + 1 + (at + 1) * (w + 1)] = sum[x + 1 + at * (w + 1)] + row;
            }
        }
        if(stage == 2){
            java.util.Arrays.fill(home, lost);
            for(int i = 0; i < ring.length; i++) ring[i] = new IntSeq();
            //the sides may all be taken, so it starts a few tiles out
            for(Building b : stores) for(int x = Plan.lo(b.block, b.tile.x) - 6; x <= Plan.hi(b.block, b.tile.x) + 6; x++) for(int y = Plan.lo(b.block, b.tile.y) - 6; y <= Plan.hi(b.block, b.tile.y) + 6; y++) if(in(x, y) && open(x + y * w)) reach(x + y * w, 0);
            stage = 3;
        }
        for(int n = 0; waiting > 0; reached++){
            IntSeq l = ring[reached & 15];
            while(l.size > 0){
                if((++n & 127) == 0 && System.nanoTime() > until) return false;
                int i = l.pop(), x = i % w, y = i / w;
                waiting--;
                if(home[i] != reached) continue;
                for(Point2 d : Geometry.d4) for(int r = 1; r <= 4; r++){
                    int nx = x + d.x * r, ny = y + d.y * r;
                    if(in(nx, ny) && open(nx + ny * w)) reach(nx + ny * w, reached + (r == 1 ? 1 : 10 + r));
                }
            }
        }
        return true;
    }

    private void reach(int i, int cost){
        if(cost >= home[i] || cost >= lost) return;
        home[i] = (short)cost;
        ring[cost & 15].add(i);
        waiting++;
    }

    /** Whether a belt that belongs to nobody yet may lie there. */
    boolean open(int i){
        return free[i] && (beside[i] & (SPILL | CORE)) == 0 && dumps[i] == 0;
    }

    // home only measures proximity to a store. A free patch six tiles
    // outside the core may have no way back in. Share this more selective
    // reverse search across all candidate prints of the same material.
    private ReturnPath entrance;
    ReturnPath entrance(Item item,Econ.Ends ends,int range){
        if(entrance==null || entrance.item!=item || entrance.range!=range ||
           !entrance.ends.goals.equals(ends.goals)) entrance=new ReturnPath(item,ends,range);
        return entrance;
    }

    /** Optimistic reachability, never permission to build. Road must still
     * check turns, bridge direction and the actual footprint of this plant. */
    final class ReturnPath{
        final Item item;
        final Econ.Ends ends;
        final int range;
        final int[] distance=new int[w*h];
        private final IntQueue front=new IntQueue();

        ReturnPath(Item item,Econ.Ends ends,int range){
            this.item=item;
            this.ends=ends;
            this.range=range;
            for(Point2 p:ends.points){
                int i=p.x+p.y*w;
                distance[i]=1;
                front.addLast(i);
            }
        }

        boolean step(long until){
            long foreign=~EconFlow.bit(item);
            for(int n=0;front.size>0;n++){
                if((n&127)==127 && System.nanoTime()>until) return false;
                int i=front.removeFirst(), x=i%w, y=i/w;
                int reach=beside[i]==0 ? Math.max(1,range) : 1;
                for(Point2 d:Geometry.d4) for(int r=1;r<=reach;r++){
                    int nx=x+r*d.x, ny=y+r*d.y;
                    if(!in(nx,ny)) break;
                    int j=nx+ny*w;
                    if(distance[j]>0 || !free[j] || (dumps[j]&foreign)!=0 ||
                       (beside[j]&(SPILL|CORE))!=0 || r>1 && (beside[j]&BELT)!=0) continue;
                    distance[j]=distance[i]+1;
                    front.addLast(j);
                }
            }
            return true;
        }

        int outward(BuildPlan port,int x,int y){
            int nx=x+port.x+Geometry.d4x(port.rotation), ny=y+port.y+Geometry.d4y(port.rotation);
            return in(nx,ny) ? distance[nx+ny*w] : 0;
        }
    }

    private void block(BuildPlan p){
        if(p.block == null) return;
        for(int x = Math.max(0, Plan.lo(p.block, p.x)); x <= Math.min(w - 1, Plan.hi(p.block, p.x)); x++) for(int y = Math.max(0, Plan.lo(p.block, p.y)); y <= Math.min(h - 1, Plan.hi(p.block, p.y)); y++) free[x + y * w] = false;
    }

    private void mark(Block b, int bx, int by, int direction, boolean core, long items, byte[] beside, long[] dumps){
        int flag = core ? CORE | TAKES : EconFlow.carrier(b) ? BELT | TAKES : b.acceptsItems || b.hasItems ? TAKES : 0;
        long out = gives(b, items);
        int x0 = Plan.lo(b, bx) - 1, x1 = Plan.hi(b, bx) + 1, y0 = Plan.lo(b, by) - 1, y1 = Plan.hi(b, by) + 1;
        for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++){
            if(x < 0 || y < 0 || x >= w || y >= h || (x == x0 || x == x1) == (y == y0 || y == y1)) continue;
            beside[x + y * w] |= (byte)flag;
            // A directed belt cannot inject into its shoulder. Keep the old
            // clearance at junctions, distributors and all forward outlets.
            if((flag&BELT)!=0 && (!(b instanceof Conveyor) || !Auto.board.managed ||
                (direction%2==0 ? y==by : x==bx)))
                beside[x+y*w]|=SPILL;
            dumps[x + y * w] |= out;
        }
    }

    /** What a block drops onto belts that merely pass by. */
    static long gives(Block b, long items){
        return b instanceof GenericCrafter || b instanceof Drill || b instanceof Separator || b instanceof Unloader || b instanceof Router || b instanceof ItemBridge || b instanceof MassDriver || b instanceof ItemSource ? items : 0;
    }

    boolean in(int x, int y){
        return x >= 0 && y >= 0 && x < w && y < h;
    }

    /** How many tiles of a rectangle are free, 0 when it leaves the map. */
    int count(int x0, int y0, int x1, int y1){
        if(x0 < 0 || y0 < 0 || x1 >= w || y1 >= h) return 0;
        int r = w + 1;
        return sum[x1 + 1 + (y1 + 1) * r] - sum[x0 + (y1 + 1) * r] - sum[x1 + 1 + y0 * r] + sum[x0 + y0 * r];
    }

    boolean fits(Block b, int x, int y){
        return count(Plan.lo(b, x), Plan.lo(b, y), Plan.hi(b, x), Plan.hi(b, y)) == b.size * b.size;
    }

    /** Tiles that plans of the same order cover, and those beside something of them that moves items. */
    static final class Over{
        /** fed is where its belts and bridges put things out */
        final IntSet taken = new IntSet(), beside = new IntSet(), fed = new IntSet();
        /** tile beside its machines to the items that they would drop on a belt there */
        private final LongMap<long[]> drops = new LongMap<>();

        /** Whether a belt with this item would pick up something else there. */
        boolean spoils(int cell, Item item){
            long[] l = drops.get(cell);
            return l != null && (l[0] & ~EconFlow.bit(item)) != 0;
        }

        /** What a planned machine drops on whatever belt lies beside it. */
        private static long drop(BuildPlan p){
            long l = 0;
            if(p.block instanceof GenericCrafter c){
                if(c.outputItems != null) for(ItemStack s : c.outputItems) l |= EconFlow.bit(s.item);
            }else if(p.block instanceof Separator c){
                for(ItemStack s : c.results) l |= EconFlow.bit(s.item);
            }else if(p.block instanceof Unloader) l = p.config instanceof Item i ? EconFlow.bit(i) : -1L;
            else if(p.block instanceof Drill d){
                for(int x = Plan.lo(d, p.x); x <= Plan.hi(d, p.x); x++) for(int y = Plan.lo(d, p.y); y <= Plan.hi(d, p.y); y++){
                    Tile t = world.tile(x, y);
                    if(t != null && d.canMine(t)) l |= EconFlow.bit(d.getDrop(t));
                }
            }
            return l;
        }

        /** The same with this row put down as well, the tiles in front of its two ends left open. */
        Over with(EconSite.Row r){
            Over o = new Over();
            o.taken.addAll(taken);
            o.beside.addAll(beside);
            o.fed.addAll(fed);
            for(var e : drops) o.drops.put(e.key, e.value.clone());
            o.add(r.plans);
            int x = r.vertical ? 0 : 1, y = 1 - x, a = Point2.pack(r.ax - x, r.ay - y), b = Point2.pack(r.bx + x, r.by + y);
            if(!beside.contains(a)) o.beside.remove(a);
            if(!beside.contains(b)) o.beside.remove(b);
            return o;
        }

        void add(Seq<BuildPlan> plans){
            add(plans,null);
        }

        /** A blueprint's inlet is already a directed conveyor. In v160.9
         * ConveyorBuild.acceptItem rejects returns from its front, even
         * for multiblock crafters. Side and rear sources can still mix. */
        void add(Seq<BuildPlan> plans, @Nullable IntIntMap inlets){
            for(BuildPlan p : plans){
                for(int d = 0; d < 4; d++) if(p.block instanceof Conveyor ? d == p.rotation : p.block instanceof ItemBridge && p.config == null) fed.add(Point2.pack(p.x + Geometry.d4x(d), p.y + Geometry.d4y(d)));
                int x0 = Plan.lo(p.block, p.x) - 1, x1 = Plan.hi(p.block, p.x) + 1, y0 = Plan.lo(p.block, p.y) - 1, y1 = Plan.hi(p.block, p.y) + 1;
                long gives = drop(p);
                for(int x = x0; x <= x1; x++) for(int y = y0; y <= y1; y++){
                    boolean ex = x == x0 || x == x1, ey = y == y0 || y == y1;
                    if(!ex && !ey) taken.add(Point2.pack(x, y));
                    else if(ex != ey){
                        if(EconFlow.moves(p.block)) beside.add(Point2.pack(x, y));
                        if(gives != 0){
                            if(inlets!=null && p.block instanceof GenericCrafter &&
                                inlets.get(Point2.pack(x,y),-1)==(x==x0?0:x==x1?2:y==y0?1:3)) continue;
                            long[] l = drops.get(Point2.pack(x, y));
                            if(l == null) drops.put(Point2.pack(x, y), l = new long[1]);
                            l[0] |= gives;
                        }
                    }
                }
            }
        }
    }

    /**
     * The cheapest line of belts and bridges from one belt to any of several ends, a little at a time.
     * It never runs beside another belt, past a machine that drops something else on it, or along the core.
     */
    final class Road{
        final Item item;
        final Conveyor belt;
        final @Nullable ItemBridge bridge;
        final BuildPlan from;
        /** tile to the directions (bits) in which a belt there arrives */
        final IntIntMap goals;
        final Over over;
        final int x0, y0, W, H;
        final float[] cost;
        final int[] back;
        final IntFloatMap best = new IntFloatMap();
        final java.util.PriorityQueue<long[]> open = new java.util.PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
        final float hop;
        int gx0 = 99999, gy0 = 99999, gx1 = -1, gy1 = -1, pops;
        /** the belts, null while it looks and when there is no way */
        @Nullable Seq<BuildPlan> path;
        int end = -1;
        float length;

        /** @param from the belt it goes on from, already part of the order */
        Road(Item item, Conveyor belt, @Nullable ItemBridge bridge, BuildPlan from, IntIntMap goals, Over over){
            this.item = item;
            this.belt = belt;
            this.bridge = bridge;
            this.from = from;
            this.goals = goals;
            this.over = over;
            for(var e : goals){
                gx0 = Math.min(gx0, Point2.x(e.key));
                gy0 = Math.min(gy0, Point2.y(e.key));
                gx1 = Math.max(gx1, Point2.x(e.key));
                gy1 = Math.max(gy1, Point2.y(e.key));
            }
            int m = 24 + (Math.abs(from.x - (gx0 + gx1) / 2) + Math.abs(from.y - (gy0 + gy1) / 2)) / 3;
            x0 = Math.max(0, Math.min(from.x, gx0) - m);
            y0 = Math.max(0, Math.min(from.y, gy0) - m);
            W = Math.min(w - 1, Math.max(from.x, gx1) + m) - x0 + 1;
            H = Math.min(h - 1, Math.max(from.y, gy1) + m) - y0 + 1;
            cost = new float[W * H * 8];
            back = new int[W * H * 8];
            java.util.Arrays.fill(cost, Float.MAX_VALUE);
            //what a pair of bridge ends costs in belts
            hop = bridge == null ? 0 : 2f + 2f * bridge.buildTime / Math.max(1f, belt.buildTime);
            if(goals.size > 0) push(from.x, from.y, from.rotation, 0, 0f, -1);
        }

        private void push(int x, int y, int d, int kind, float c, int prev){
            int s = ((x - x0) + (y - y0) * W) * 8 + d + kind * 4;
            if(c >= cost[s] - 0.0001f) return;
            cost[s] = c;
            back[s] = prev;
            float far = Math.max(0, Math.max(gx0 - x, x - gx1)) + Math.max(0, Math.max(gy0 - y, y - gy1));
            open.add(new long[]{(long)((c + far) * 1024f), s});
        }

        private boolean lies(int x, int y, boolean goal, boolean first){
            if(x < x0 || y < y0 || x >= x0 + W || y >= y0 + H) return false;
            int i = x + y * w, p = Point2.pack(x, y);
            if(!free[i] || over.taken.contains(p) || (dumps[i] & ~EconFlow.bit(item)) != 0 || over.spoils(p, item)) return false;
            if(goal) return true;
            return (beside[i] & (SPILL | CORE)) == 0 && (first || !over.beside.contains(p));
        }

        private boolean lands(int x, int y){
            return lies(x, y, false, false) && beside[x + y * w] == 0;
        }

        /** @return true when it is over, with or without a path */
        boolean step(long until){
            for(int k = 0; !open.isEmpty(); k++){
                if((k & 63) == 63 && System.nanoTime() > until) return false;
                long[] o = open.poll();
                int s = (int)o[1], d = s & 3, kind = s >> 2 & 1, c = s >> 3, x = c % W + x0, y = c / W + y0;
                float at = cost[s];
                float far = Math.max(0, Math.max(gx0 - x, x - gx1)) + Math.max(0, Math.max(gy0 - y, y - gy1));
                if(o[0] > (long)((at + far) * 1024f) + 1) continue;
                if((goals.get(Point2.pack(x, y), 0) & 1 << d) != 0 && kind == 0){
                    end = s;
                    length = at;
                    trace();
                    return true;
                }
                if(++pops > 60000) break;
                int nx = x + Geometry.d4x(d), ny = y + Geometry.d4y(d);
                boolean first = back[s] == -1;
                int g = goals.get(Point2.pack(nx, ny), 0);
                if(g != 0 && lies(nx, ny, true, first)) for(int t = 0; t < 4; t++) if((g & 1 << t) != 0 && t != (d + 2) % 4) push(nx, ny, t, 0, at + 1f + (t == d ? 0 : 0.2f), s);
                if(!lies(nx, ny, false, first)) continue;
                for(int t = 0; t < 4; t++) if(t != (d + 2) % 4) push(nx, ny, t, 0, at + 1f + (t == d ? 0 : 0.2f), s);
                if(bridge != null && (beside[nx+ny*w]&BELT)==0) for(int b = 0; b < 4; b++) if(b != (d + 2) % 4) for(int r = 2; r <= bridge.range; r++){
                    int ex = nx + Geometry.d4x(b) * r, ey = ny + Geometry.d4y(b) * r;
                    if(!lands(ex, ey)) continue;
                    //the start keeps its place in the state it came from, the end carries where it goes on to
                    for(int t = 0; t < 4; t++) if(t != (b + 2) % 4) push(ex, ey, t, 1, at + hop + r * 0.5f + (t == b ? 0 : 0.2f), s);
                }
            }
            return true;
        }

        private void trace(){
            path = new Seq<>();
            for(int s = end; back[s] != -1; s = back[s]){
                int d = s & 3, kind = s >> 2 & 1, x = (s >> 3) % W + x0, y = (s >> 3) / W + y0;
                if(kind == 0) path.add(new BuildPlan(x, y, d, belt));
                else{
                    int p = back[s], pd = p & 3, sx = (p >> 3) % W + x0 + Geometry.d4x(pd), sy = (p >> 3) / W + y0 + Geometry.d4y(pd);
                    path.add(new BuildPlan(x, y, 0, bridge));
                    path.add(new BuildPlan(sx, sy, 0, bridge, new Point2(x - sx, y - sy)));
                }
            }
            path.reverse();
        }
    }

    private int[] far = {}, next = {}, stamps = {};
    private int stamp;

    /** How far every tile is from one goal, going back along the belts. One of it serves many starts. Only one is used at a time. */
    final class Field{
        final Item item;
        final Conveyor belt;
        final @Nullable ItemBridge bridge;
        final Over over;
        final int hop, mine = ++stamp;
        private final IntSeq[] ring;
        private int at, waiting, first = -1;
        /** states somebody waits for, and how many were found */
        final IntSet starts = new IntSet();
        int found, seen;

        Field(Item item, Conveyor belt, @Nullable ItemBridge bridge, IntIntMap goals, Over over){
            this.item = item;
            this.belt = belt;
            this.bridge = bridge;
            this.over = over;
            if(far.length != w * h * 4){
                far = new int[w * h * 4];
                next = new int[w * h * 4];
                stamps = new int[w * h * 4];
            }
            //in tenths of a belt
            hop = bridge == null ? 0 : Math.min(2000, (int)(20 + 20 * bridge.buildTime / Math.max(1f, belt.buildTime)));
            ring = new IntSeq[Integer.highestOneBit(hop + (bridge == null ? 0 : bridge.range) * 5 + 16) * 2];
            for(int i = 0; i < ring.length; i++) ring[i] = new IntSeq();
            for(var e : goals){
                int x = Point2.x(e.key), y = Point2.y(e.key);
                if(in(x, y) && lies(x, y, true)) for(int d = 0; d < 4; d++) if((e.value & 1 << d) != 0) push(x, y, d, 0, -1);
            }
        }

        private boolean lies(int x, int y, boolean goal){
            int i = x + y * w, p = Point2.pack(x, y);
            return free[i] && !over.taken.contains(p) && (dumps[i] & ~EconFlow.bit(item)) == 0 && !over.spoils(p, item) && (goal || (beside[i] & (SPILL | CORE)) == 0 && !over.beside.contains(p));
        }

        /** The tile right behind an end. Blueprints with two ways in side by side leave no other way than to touch the neighbour there, once. */
        private boolean gate(int s, int x, int y){
            int i = x + y * w, p = Point2.pack(x, y);
            return (next[s] & 1) == 0 && next[next[s] >> 1] == -1 && (next[s] >> 1 & 3) == (s & 3) && free[i] && !over.taken.contains(p) && !over.fed.contains(p) && !over.spoils(p, item) && dumps[i] == 0 && beside[i] == 0;
        }

        private void push(int x, int y, int d, int c, int to){
            if(!in(x, y) || !free[x + y * w]) return;
            int s = (x + y * w) * 4 + d;
            if(stamps[s] == mine && far[s] <= c) return;
            stamps[s] = mine;
            far[s] = c;
            next[s] = to;
            ring[c & ring.length - 1].add(s);
            waiting++;
        }

        /** @return true when every start is found, or no other is worth waiting for */
        boolean step(long until){
            for(; waiting > 0; at++){
                if(first >= 0 && at > first * 2 + 400) return true;
                IntSeq l = ring[at & ring.length - 1];
                while(l.size > 0){
                    if((++seen & 63) == 0 && System.nanoTime() > until) return false;
                    int s = l.pop(), d = s & 3, i = s >> 2, x = i % w, y = i / w;
                    waiting--;
                    if(far[s] != at) continue;
                    if(starts.contains(s)){
                        if(first < 0) first = at;
                        if(++found >= starts.size) return true;
                    }
                    boolean goal = next[s] == -1;
                    boolean tight = !lies(x, y, goal);
                    if(tight && !gate(s, x, y)) continue;
                    for(int b = 0; b < 4; b++){
                        if(b == (d + 2) % 4) continue;
                        int turn = b == d ? 0 : 2;
                        push(x - Geometry.d4x(b), y - Geometry.d4y(b), b, at + 10 + turn, s * 2);
                        if(goal || tight || beside[i] != 0 || bridge == null) continue;
                        for(int r = 2; r <= bridge.range; r++){
                            int nx = x - Geometry.d4x(b) * r, ny = y - Geometry.d4y(b) * r;
                            if(!in(nx, ny) || !lies(nx, ny, false) || (beside[nx+ny*w]&BELT)!=0) continue;
                            for(int t = 0; t < 4; t++) if(t != (b + 2) % 4) push(nx - Geometry.d4x(t), ny - Geometry.d4y(t), t, at + hop + r * 5 + turn, s * 2 + 1);
                        }
                    }
                }
            }
            return true;
        }

        static int state(BuildPlan p, int w){
            return (p.x + p.y * w) * 4 + p.rotation;
        }

        /** Belts on the way from there, or -1. */
        float length(BuildPlan p){
            int s = state(p, w);
            return stamps[s] == mine && far[s] <= at ? far[s] / 10f : -1;
        }

        Seq<BuildPlan> path(BuildPlan p){
            Seq<BuildPlan> l = new Seq<>();
            for(int s = state(p, w); next[s] != -1; s = next[s] >> 1){
                int d = s & 3, i = s >> 2, nx = i % w + Geometry.d4x(d), ny = i / w + Geometry.d4y(d), t = next[s] >> 1, x = (t >> 2) % w, y = (t >> 2) / w;
                if((next[s] & 1) == 0) l.add(new BuildPlan(x, y, t & 3, belt));
                else{
                    l.add(new BuildPlan(nx, ny, 0, bridge, new Point2(x - nx, y - ny)));
                    l.add(new BuildPlan(x, y, 0, bridge));
                }
            }
            return l;
        }
    }
}
