package claudectl;

import arc.struct.*;
import arc.math.geom.*;
import arc.util.Nullable;
import mindustry.ctype.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.campaign.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.liquid.*;
import mindustry.world.blocks.payloads.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.sandbox.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.StorageBlock.StorageBuild;
import mindustry.world.blocks.units.*;
import static mindustry.Vars.*;

/** Common port rules for static plans, the live base and repair tracing. */
final class SupplyNetwork{
    static boolean directional(Block k){
        return k instanceof Conveyor || k instanceof Duct || k instanceof DuctRouter || k instanceof OverflowDuct;
    }

    static boolean admits(Block from,Block to,int d,int rot){
        if(d<0 || ((d+2)&3)==rot) return false;
        if(to instanceof Conveyor) return !(to instanceof ArmoredConveyor) || from instanceof Conveyor || d==rot;
        if(to instanceof Duct duct) return !duct.armored || from.isDuct || d==rot;
        return d==rot;
    }

    static boolean turn(Block k,Object cfg,int in,int d,boolean instant,Item item){
        if(item.id>=64){
            if(in<0 || d<0 || in>=4 && instant || d==((in+2)&3)) return false;
            if(k instanceof Sorter s) return ((cfg==item)!=s.invert)==(d==(in&3));
            return !(k instanceof DuctRouter && cfg!=null) || (cfg==item)==(d==(in&3));
        }
        return route(k,cfg,in,d,instant,Ports.bit(item))!=0;
    }

    private static long route(Block k,Object cfg,int in,int d,boolean instant,long items){
        if(in<0 || d<0 || in>=4 && instant || d==((in+2)&3)) return 0;
        if(!(k instanceof Sorter) && !(k instanceof DuctRouter && cfg!=null)) return items;
        long match=cfg instanceof Item item ? items&Ports.bit(item) : 0;
        if(k instanceof Sorter s && s.invert) match=items&~match;
        return d==(in&3) ? match : items&~match;
    }

    abstract static class Port<N extends Port<N>>{
        final Block block;
        final int x, y, rot;
        final @Nullable Object config;
        final @Nullable Building build;
        final boolean fresh;
        /** items that can pass through here, and what a machine or container can hold */
        long items, holds;
        /** where they come in from */
        final Seq<N> from = new Seq<>(false, 2);
        final LongSeq fromItems = new LongSeq(2);
        /** what a processor's program sets this unloader to, one after the other; 0 when none does */
        long set;
        /** a program keeps it switched off because it has no item set */
        boolean shut;
        /** absolute position a bridge or driver points at, -1 for none */
        int link = -1;
        Seq<N> incoming;
        Seq<N> near;
        boolean queued;
        /** a driver of a blueprint that shoots at something outside of it */
        boolean outward;

        Port(Block block, int x, int y, int rot, Object config, Building build, boolean fresh){
            this.block = block;
            this.x = x;
            this.y = y;
            this.rot = rot;
            this.config = config;
            this.build = build;
            this.fresh = fresh;
        }

        @Override
        public String toString(){
            return block.name + "@" + x + "," + y;
        }
    }

    /** Both views use precisely the same geometry, acceptance masks and
     * pass-through logic. Their world setup and work budgets differ. */
    abstract static class Ports<N extends Port<N>>{
        abstract N at(int x,int y);
        abstract void hand(N from,@Nullable N to,long items);
        private static final ObjectMap<Block,Long> filters=new ObjectMap<>();

        /** Blocks that have nothing to do with items only cost time here. */
        static boolean moves(Block b){
            return b.hasItems || b instanceof Unloader || b instanceof Junction || b instanceof DuctJunction || b instanceof DuctRouter || b instanceof OverflowDuct || b instanceof Sorter || b instanceof OverflowGate;
        }

        static boolean carrier(Block b){
            return b instanceof Conveyor || b instanceof Junction || b instanceof DuctJunction || b instanceof DuctRouter || b instanceof OverflowDuct || b instanceof Router || b instanceof Sorter || b instanceof OverflowGate
                || b instanceof ItemBridge && b.hasItems || b instanceof MassDriver || b instanceof StackConveyor || b instanceof Duct;
        }

        /** What keeps items in a row, so that a second kind blocks the first. */
        static boolean belt(Block b){
            return carrier(b) && !(b instanceof Sorter || b instanceof OverflowGate || b instanceof Junction || b instanceof DuctJunction);
        }

        /** Direction from the tile of a that touches b to b's tile, -1 when they don't touch. */
        static int dir(Port<?> a, Port<?> b){
            int alo = Plan.lo(a.block, a.x), ahi = Plan.hi(a.block, a.x), blo = Plan.lo(a.block, a.y), bhi = Plan.hi(a.block, a.y);
            int clo = Plan.lo(b.block, b.x), chi = Plan.hi(b.block, b.x), dlo = Plan.lo(b.block, b.y), dhi = Plan.hi(b.block, b.y);
            boolean alongY = blo <= dhi && dlo <= bhi, alongX = alo <= chi && clo <= ahi;
            if(alongY && ahi + 1 == clo) return 0;
            if(alongX && bhi + 1 == dlo) return 1;
            if(alongY && chi + 1 == alo) return 2;
            if(alongX && dhi + 1 == blo) return 3;
            return -1;
        }

        Seq<N> near(N n){
            if(n.near != null) return n.near;
            Seq<N> l = new Seq<>(false, 4);
            int x0 = Plan.lo(n.block, n.x) - 1, x1 = Plan.hi(n.block, n.x) + 1, y0 = Plan.lo(n.block, n.y) - 1, y1 = Plan.hi(n.block, n.y) + 1;
            for(int x = x0 + 1; x < x1; x++){
                add(l, at(x, y0));
                add(l, at(x, y1));
            }
            for(int y = y0 + 1; y < y1; y++){
                add(l, at(x0, y));
                add(l, at(x1, y));
            }
            return n.near = l;
        }

        private void add(Seq<N> l, @Nullable N n){
            if(n != null && !l.contains(n, true)) l.add(n);
        }

        /** The neighbour of a one-tile block in a direction. */
        @Nullable N next(N n, int d){
            return at(n.x + Geometry.d4x(d), n.y + Geometry.d4y(d));
        }

        private static Item[] all = {};

        /** The items as an array. Loops over the game's own lists share one iterator, and blueprints are read on a thread of their own: there and in all that it calls only this will do. */
        static Item[] items(){
            Item[] l = all;
            if(l.length != content.items().size) all = l = content.items().toArray(Item.class);
            return l;
        }

        static long bit(Item i){
            return i.id < 64 ? 1L << i.id : 0;
        }

        static synchronized long filter(Block b){
            Long f = filters.get(b);
            if(f == null){
                long m = 0;
                for(Item i : items()) if(b.consumesItem(i)) m |= bit(i);
                filters.put(b, f = m);
            }
            return f;
        }

        private boolean stackEnd(N n){
            N f = next(n, n.rot);
            return f == null || !(f.block instanceof StackConveyor);
        }

        /** a plastanium line only loads where nothing of its kind feeds it */
        private boolean stackStart(N n){
            if(stackEnd(n)) return false;
            for(int d = 0; d < 4; d++){
                N o = next(n, d);
                if(o != null && o.block instanceof StackConveyor && o.rot == (d + 2) % 4) return false;
            }
            return true;
        }

        /** @return which of these items a hands to b if there is room, never mind how full it is now */
        long accepts(N a, N b, long items){
            Block k = b.block;
            int d = dir(a, b);
            boolean linked = a.link >= 0 && a.link == Point2.pack(b.x, b.y);
            if(d < 0 && !linked) return 0;
            if(directional(k)) return admits(a.block,k,d,b.rot)?items:0;
            if(k instanceof StackConveyor) return a.block instanceof StackConveyor ? (a.rot == d ? items : 0) : stackStart(b) && d != (b.rot + 2) % 4 ? items : 0;
            if(k instanceof Junction || k instanceof DuctJunction) return next(b, d) != null ? items : 0;
            if(k instanceof Router || k instanceof Sorter || k instanceof OverflowGate) return items;
            if(k instanceof ItemBridge){
                if(linked) return items;
                if(b.link < 0 || !k.hasItems) return 0;
                //not from the side the bridge leaves to
                int out = b.x == Point2.x(b.link) ? (Point2.y(b.link) > b.y ? 1 : 3) : Point2.x(b.link) > b.x ? 0 : 2;
                return (d + 2) % 4 == out ? 0 : items;
            }
            if(k instanceof MassDriver) return linked || b.link >= 0 || b.outward ? items : 0;
            if(k instanceof StorageBlock || k instanceof ItemVoid || k instanceof Incinerator || k instanceof ItemIncinerator || k instanceof LaunchPad) return items;
            if(k instanceof Unloader || k instanceof LandingPad) return 0;
            if(k instanceof ItemTurret t){
                long m = 0;
                for(Item i : t.ammoTypes.keys()) m |= bit(i);
                return items & m;
            }
            if(k instanceof UnitFactory f){
                int plan = b.build instanceof UnitFactory.UnitFactoryBuild u ? u.currentPlan : b.config instanceof Integer i ? i : b.config instanceof UnitType u ? f.plans.indexOf(p -> p.unit == u) : -1;
                if(plan < 0 || plan >= f.plans.size) return 0;
                long m = 0;
                for(ItemStack s : f.plans.get(plan).requirements) m |= bit(s.item);
                return items & m;
            }
            return items & filter(k);
        }

        /** Everything a machine would ever take. */
        static long wants(Port<?> n){
            if(n.block instanceof ItemTurret t){
                long m = 0;
                for(Item i : t.ammoTypes.keys()) m |= bit(i);
                return m;
            }
            return filter(n.block);
        }

        /** Where a carrier sends items on to. */
        void pass(N n, @Nullable N from, long items){
            Block k = n.block;
            if(k instanceof Conveyor || k instanceof Duct) hand(n, next(n, n.rot), items);
            else if(k instanceof StackConveyor s){
                if(!stackEnd(n) || !s.outputRouter) hand(n, next(n, n.rot), items);
                else for(N o : near(n)) hand(n, o, items);
            }else if(k instanceof Router) for(N o : near(n)) hand(n, o, items);
            else if(k instanceof ItemBridge || k instanceof MassDriver){
                if(n.link >= 0) hand(n, at(Point2.x(n.link), Point2.y(n.link)), items);
                if(n.link < 0 && !n.outward || k instanceof MassDriver && n.incoming != null) for(N o : near(n)) if(spills(n, o)) hand(n, o, items);
            }else{
                boolean duct=k instanceof DuctRouter || k instanceof OverflowDuct;
                if(from==null && !duct) return;
                int d=duct ? n.rot : dir(from,n);
                if(d<0) return;
                if(k instanceof Junction || k instanceof DuctJunction){ hand(n,next(n,d),items); return; }
                for(int side=-1;side<=1;side++){
                    int out=(d+side)&3;
                    N to=next(n,out);
                    if(to==null) continue;
                    int in=!duct && from.block.instantTransfer ? d+4 : d;
                    hand(n,to,route(k,n.config,in,out,to.block.instantTransfer,items));
                }
            }
        }

        /** A bridge end gives to every side but the ones its bridges come from. */
        boolean spills(N n, N to){
            if(!(n.block instanceof ItemBridge) || n.incoming == null) return true;
            int d = dir(n, to);
            for(N i : n.incoming){
                int in = i.x == n.x ? (i.y > n.y ? 1 : 3) : i.x > n.x ? 0 : 2;
                if(in == d) return false;
            }
            return true;
        }

        long through(N from, @Nullable N n, long items, int depth){
            if(n == null || items == 0) return 0;
            long in = accepts(from, n, items);
            if(in == 0 || depth > 6 || !(n.block instanceof Sorter || n.block instanceof OverflowGate)) return in;
            int d = dir(from, n);
            long accepted=0;
            for(int side=-1;side<=1;side++){
                int out=(d+side)&3;
                N to=next(n,out);
                if(to==null) continue;
                int port=from.block.instantTransfer ? d+4 : d;
                long sent=route(n.block,n.config,port,out,to.block.instantTransfer,in);
                accepted|=through(n,to,sent,depth+1);
            }
            return accepted;
        }
    }

    record Report(boolean connected,boolean supplied,boolean shared,Building source,Building bottleneck,
                  float capacity,long airborne,double lastAirTick,boolean complete){}
    record Request(Building dest,UnlockableContent material,float perSecond){}

    private record Key(Building dest,UnlockableContent material){}
    private record Receipt(long count,double tick){}
    private record Route(Report report,Seq<Doctor.Spot> path){}

    private static Object map;
    private static double sampled=-1;
    private static Doctor.Net current;
    private static final ObjectMap<Key,Receipt> receipts=new ObjectMap<>();
    private static final ObjectMap<Key,Route> routes=new ObjectMap<>();
    private static int budget;

    private static void refresh(){
        if(map!=world.tiles || state.tick<sampled){
            receipts.clear();
            current=null;
            map=world.tiles;
        }
        if(sampled!=state.tick || current==null){
            routes.clear();
            sampled=state.tick;
            budget=8192;
        }
    }

    /** Only the processor that owned this delivery can credit its target.
     * Replacing a building at the same tile always starts a new ledger. */
    static void received(Building dest,Item item,long amount){
        if(amount<=0 || !dest.isValid() || world.build(dest.pos())!=dest) return;
        refresh();
        if(receipts.size>=2048) receipts.keys().toSeq().each(k->{
            if(!k.dest.isValid()) receipts.remove(k);
        });
        Key k=new Key(dest,item);
        Receipt previous=receipts.get(k);
        receipts.put(k,new Receipt(amount+(previous==null?0:previous.count),state.tick));
        routes.remove(k);
    }

    static Report query(Building dest,UnlockableContent material){
        return route(dest,material).report;
    }

    static boolean entering(Request req){
        var r=route(req.dest,req.material);
        if(!r.report.complete || !r.report.supplied || r.path.isEmpty()) return false;
        var feeder=r.path.peek().n.build;
        return stock(feeder,req.material);
    }

    /** Estimate a single live feed path in units/second. This is a snapshot
     * of ability, not a promise, delivery, or a sum of alternate paths. */
    private static Route route(Building dest,UnlockableContent material){
        refresh();
        if(dest==null || !dest.isValid() || world.build(dest.pos())!=dest ||
            !(material instanceof Item || material instanceof Liquid)) return absent(null,false);
        Doctor.Net net=Doctor.net(dest.team);
        if(current!=net){
            routes.clear();
            current=net;
        }
        Key k=new Key(dest,material);
        Route known=routes.get(k);
        if(known!=null) return known;
        var r=find(net,dest,material,receipts.get(k));
        if(routes.size<1024) routes.put(k,r);
        return r;
    }

    private static Route absent(Receipt air,boolean complete){
        return new Route(new Report(false,false,false,null,null,0,
            air==null?0:air.count,air==null?-1:air.tick,complete),new Seq<>());
    }

    /** Doctor also models ghost plans. Never follow a missing, unpowered
     * or unfinished link here. A unit cargo pad is not a fixed route. */
    private static boolean open(Doctor.Spot s,UnlockableContent c){
        var n=s.n;
        if(Doctor.Net.dead(n) || !n.build.isValid() || n.block instanceof UnitCargoLoader ||
            n.block instanceof UnitCargoUnloadPoint) return false;
        if(c instanceof Liquid liquid && Doctor.Net.carries(n.block,c) && n.build.liquids!=null &&
            n.build.liquids.current()!=liquid && n.build.liquids.currentAmount()>.2f) return false;
        return true;
    }

    private static boolean stock(Building b,UnlockableContent c){
        if(c instanceof Item i) return b.items!=null && b.items.has(i);
        return b.liquids!=null && b.liquids.get((Liquid)c)>.001f;
    }

    private static Route find(Doctor.Net net,Building dest,UnlockableContent c,Receipt air){
        var node=net.node(dest);
        if(node==null || !node.stands() || budget<=0) return absent(air,false);
        var start=net.spot(c,node,-1);
        var queue=new Seq<Doctor.Spot>();
        var after=new ObjectMap<Doctor.Spot,Doctor.Spot>();
        queue.add(start);
        after.put(start,start);
        Doctor.Spot dry=null;
        int limit=Math.min(budget,1024);
        int i=0;
        for(;i<queue.size && i<limit;i++){
            var s=queue.get(i);
            budget--;
            if(s!=start){
                var b=s.n.build;
                if(s.n==net.hub || b instanceof StorageBuild || Doctor.makes(s.n,c)){
                    if(stock(b,c) || !(b instanceof StorageBuild) && b.enabled && b.efficiency>0f)
                        return path(net,s,start,after,c,air,true);
                    if(dry==null) dry=s;
                    continue;
                }
                if(!Doctor.Net.carries(s.n.block,c)) continue;
            }
            for(var prev:net.from(s,c)){
                if(after.containsKey(prev) || prev.n==start.n || !open(prev,c)) continue;
                after.put(prev,s);
                queue.add(prev);
            }
        }
        if(i<queue.size) return absent(air,false);
        return dry==null?absent(air,true):path(net,dry,start,after,c,air,false);
    }

    private static Route path(Doctor.Net net,Doctor.Spot source,Doctor.Spot target,
          ObjectMap<Doctor.Spot,Doctor.Spot> after,UnlockableContent c,Receipt air,boolean live){
        float cap=Float.POSITIVE_INFINITY;
        Building bottleneck=null;
        Seq<Doctor.Spot> path=new Seq<>();
        boolean shared=false;
        int routers=0;
        for(var s=source;s!=target;s=after.get(s)){
            if(s.n.block instanceof LiquidRouter) routers++;
            path.add(s);
            int outs=0;
            for(var dest:net.to(s,c)) if(open(dest,c) && ++outs>1){ shared=true; break; }
        }
        for(var s:path){
            float rate=rate(s,c,routers);
            if(rate<cap){ cap=rate; bottleneck=s.n.build; }
        }
        boolean known=cap>0 && Float.isFinite(cap);
        return new Route(new Report(true,live,shared,source.n.build,bottleneck,known?cap:0,
            air==null?0:air.count,air==null?-1:air.tick,known),path);
    }

    private static float rate(Doctor.Spot s,UnlockableContent c,int routers){
        var n=s.n;
        if(n.build instanceof StorageBuild) return Float.POSITIVE_INFINITY;
        if(Doctor.makes(n,c)) return Doctor.full(n,c)/(c instanceof Item?60f:1f);
        if(c instanceof Liquid){
            if(n.block instanceof LiquidJunction) return Float.POSITIVE_INFINITY;
            if(n.block instanceof LiquidRouter) return n.block.liquidCapacity*60f;
            if(n.block instanceof ItemBridge || n.block instanceof DirectionBridge) return Pipes.bridgeFlow;
            return Pipes.flow(n.block,routers);
        }
        if(n.block instanceof Sorter || n.block instanceof OverflowGate) return Float.POSITIVE_INFINITY;
        if(n.block instanceof Router) return 60f*n.build.timeScale();
        float lane=EconBooks.carries(n.block);
        return Float.isFinite(lane)?lane*n.build.timeScale()/60f:0;
    }

    /** Requests arrive in priority order. Budget each physical lane and
     * source once, across item types and destinations. Crossings retain
     * their independent directions. No construction or dispatch here. */
    static float[] allocate(Seq<Request> requests){
        float[] result=new float[requests.size];
        var used=new ObjectFloatMap<Object>();
        for(int i=0;i<requests.size;i++){
            var req=requests.get(i);
            if(!(req.perSecond>0)) continue;
            var r=route(req.dest,req.material);
            if(!r.report.complete || !r.report.supplied) continue;
            float rate=Math.min(req.perSecond,r.report.capacity);
            int routers=r.path.count(s->s.n.block instanceof LiquidRouter);
            for(var s:r.path) rate=Math.min(rate,rate(s,req.material,routers)-used.get(lane(s),0));
            if(rate<=0) continue;
            result[i]=rate;
            for(var s:r.path) used.increment(lane(s),0,rate);
        }
        return result;
    }

    private record Crossing(Building building,int direction){}

    private static Object lane(Doctor.Spot s){
        return s.n.block instanceof Junction || s.n.block instanceof DuctJunction ||
            s.n.block instanceof LiquidJunction ? new Crossing(s.n.build,s.in&3) : s.n.build;
    }
}
