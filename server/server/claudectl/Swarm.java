package claudectl;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static claudectl.Seat.player;
import static mindustry.Vars.*;

/** One planner, one queue and one stockpile. Each extra player works from a revocable copy of one
 * approved order. Never move the original out of the lead player's queue, even during respawn. */
final class Swarm{
    static final int adaptive = -2;
    static boolean automatic;
    static int peak;
    private static int lossCheck;
    private static double sample, caution;
    private static int session = 1, fixed = 1, desired = 1, fallback = 1;
    static int initial = 1, built, deaths;
    static boolean changed, capacityLimited;
    private static final Seq<Helper> workers = new Seq<>();
    private static final IntIntMap claimed = new IntIntMap();
    private static final Seq<Building> salvage = new Seq<>();
    private static double validUntil;
    static int cleared;

    static void offer(Seq<Building> sites){
        salvage.clear();
        for(Building b:sites){
            if(salvage.size >= Math.max(2,count()) * 2) break;
            salvage.addUnique(b);
        }
        validUntil=state.tick+270;
    }
    private static Menders.Threats danger = new Menders.Threats();
    private static final HandMining mining = new HandMining();
    private static double scanned;

    static void init(){
        SeatCapacity.init(Seat::tick);
        netServer.clientCommands.<Player>register("swarm", "[count]", "协作总人数（it 自动或正整数，总是预留一席）", (args, p) -> {
            if(args.length > 0 && !Booth.on && !p.admin){
                p.sendMessage("请由服务器管理员调整协作人数");
                return;
            }
            p.sendMessage(command(args.length == 0 ? "" : args[0]));
        });
        Events.on(WorldLoadBeginEvent.class, e -> {
            clear();
            begin(0);
        });
        Events.on(BlockBuildEndEvent.class, e -> {
            if(e.unit == null || workers.isEmpty()) return;
            Player p = e.unit.getPlayer();
            for(Helper w : workers) if(w.pilot == p){
                if(e.breaking){
                    if(w.removal!=null){
                        cleared++;
                        Auto.log("swarm","salvage","helper "+w.number+" cleared "+w.removal.x+","+w.removal.y);
                    }
                    break;
                }
                w.finished++;
                built++;
                break;
            }
        });
        Events.run(Trigger.beforeGameUpdate, Swarm::tick);
        Events.on(UnitDestroyEvent.class, e -> {
            for(Helper w : workers) if(w.body == e.unit){
                deaths++;
                w.retry = state.tick + 240;
                break;
            }
        });
    }

    static int parse(String s){
        if("it".equalsIgnoreCase(s)) return adaptive;
        if(s == null || !s.matches("[1-9][0-9]{0,9}")) return -1;
        try{ return Integer.parseInt(s); }
        catch(NumberFormatException tooLarge){ return -1; }
    }

    static String command(String arg){
        if(!arg.isEmpty()){
            int n = parse(arg);
            if(n == -1) return "请输入 /swarm it 或 /swarm 正整数";
            if(!Seat.wanted) return "主机甲已被管理员停用";
            if(Bench.now != null && (automatic ? adaptive : fixed) != n) changed = true;
            session = n;
            automatic = n == adaptive;
            if(!automatic) fixed = n;
            sample = 0;
            Seat.tick();
        }
        return "Copilot " + (automatic ? "自动" : "固定请求 " + fixed) + "，可用 " + SeatCapacity.available() +
            " 席，当前 " + count() + " 人，本局助手完成 " + built + " 座建筑，清理 " + cleared + " 处废墟";
    }


    static int count(){
        return Seat.seated() ? 1 + workers.size : 0;
    }

    static void begin(int requested){
        int mode = requested == 0 ? session : requested;
        automatic = mode == adaptive;
        fixed = automatic ? 1 : mode;
        fallback = 1;
        initial = desired = automatic ? 1 : fixed;
        peak = 0;
        sample = caution = lossCheck = 0;
        changed = false;
        capacityLimited = Seat.yielded;
        built = deaths = 0;
        salvage.clear();
        validUntil=cleared=0;
        mining.reset();
        danger = new Menders.Threats();
        scanned = -1e9;
    }

    /** Reapply the original request on every join, departure or host limit change. */
    static void reconcile(int room){
        if(!Seat.seated() || !net.server() || !state.isGame() || !Seat.wanted) return;
        int request = fixed;
        if(automatic){
            if(!Auto.on || Auto.halted != null || state.gameOver || state.tick < caution) request = 1;
            else request = netServer.admins.getPlayerLimit() > 0 ? room : fallback;
        }
        if(room == 0 || !automatic && fixed > room) capacityLimited = true;
        int next = Math.min(room,request);
        if(next != desired && Bench.now != null) Bench.note("swarm " + desired + " -> " + next + " available " + room);
        desired = next;
        while(workers.any() && workers.size >= desired) retire(desired == room && request >= room);
        // Grow in time slices on exceptionally large hosts. Shrinking is always synchronous.
        long deadline = System.nanoTime() + 2_000_000L;
        while(workers.size + 1 < desired){
            int number = workers.size + 2;
            Helper w = new Helper(number);
            workers.add(w);
            People.crew.add(w.pilot);
            Seat.occupy(w.pilot, number);
            SeatAudit.join(number, w.pilot);
            if(System.nanoTime() >= deadline) break;
        }
        peak = Math.max(peak, desired == 0 ? 0 : count());
    }


    /** Estimate paid parallel work on a host without a finite player limit. */
    static int need(Unit lead, CoreBuild core){
        if(lead == null || core == null || !lead.canBuild() || lead.plans.size < 2 || state.rules.instantBuild) return 1;
        int[] left = new int[content.items().size];
        for(Item item : content.items()) left[item.id] = core.items.get(item);
        int sites = 0, visited = 0;
        float effort = 0;
        boolean free = state.rules.infiniteResources || core.team.rules().infiniteResources;
        float price = state.rules.buildCostMultiplier;
        outer: for(BuildPlan q : lead.plans){
            if(++visited > 160) break;
            if(!safe(q)) continue;
            float fraction = q.build() instanceof ConstructBuild b ? 1f - b.progress : 1f;
            if(!free){
                for(ItemStack s : q.block.requirements)
                    if(left[s.item.id] < Math.round(s.amount * price * fraction)) continue outer;
                for(ItemStack s : q.block.requirements) left[s.item.id] -= Math.round(s.amount * price * fraction);
            }
            effort += q.block.buildTime * fraction * price;
            sites++;
        }
        float seconds = effort / (60 * Math.max(0.1f, state.rules.buildSpeed(core.team) * lead.type.buildSpeed));
        return Math.min(1 + sites / 2, Math.max(1, (int)Math.ceil(seconds / 8f)));
    }

    private static void adjust(){
        if(!automatic || !Seat.seated()) return;
        if(deaths - lossCheck >= 2){
            caution = state.tick + 60 * 30;
            lossCheck = deaths;
            sync();
        }
        if(netServer.admins.getPlayerLimit() > 0 || state.tick < sample || player.dead()) return;
        // Unlimited servers have no finite roster to fill. Estimate useful work within the fallback.
        sample = state.tick + 120;
        int work = need(player.unit(),player.team().core());
        if(state.tick < validUntil && !state.rules.instantBuild) work = Math.max(work,1+salvage.size);
        fallback = work + mining.helpers();
        sync();
    }

    static void sync(){
        reconcile(SeatCapacity.available());
    }

    private static void retire(boolean capacity){

        Helper w = workers.pop();
        SeatAudit.retire(w.number,capacity ? "capacity" : "shrink");
        Player p = w.pilot;
        if(p.isAdded()){
            if(!p.dead()){
                Unit u = p.unit();
                if(w.removal != null && w.root == null && !player.dead()){
                    Plan.guard(u);
                    if(u.plans.indexOf(w.removal,true) >= 0) player.unit().addBuild(w.removal,true);
                }
                w.stop(u);
            }
            Seat.disconnect(p);
        }

        People.crew.remove(p, true);
    }

    static void clear(){
        while(workers.any()) retire(false);
        mining.reset();
        claimed.clear();
        salvage.clear();
    }

    static int minFlown(){
        float n = Float.MAX_VALUE;
        for(Helper w : workers) n = Math.min(n, w.distance);
        return workers.isEmpty() ? 0 : Math.round(n);
    }

    static String report(){
        return workers.toString(" ", w -> w.number + "=" + Math.round(w.distance) + " tiles/" + w.finished + " built");
    }

    private static void tick(){
        if(!Seat.seated() || !Seat.wanted || !net.server()) return;
        if(!automatic && workers.isEmpty() && desired == 1) return;
        for(int i = 0; i < workers.size; i++){
            Helper w = workers.get(i);
            //An admin kick must not be undone by normal respawn. Keep the lower numbered seats.
            if(!w.pilot.isAdded() || w.pilot.con == null || w.pilot.con.kicked || w.pilot.team() != player.team()){
                Bench.lostSeat(w.number);
                session = w.number - 1;
                automatic = false;
                changed = true;
                fixed = session;
                sync();
                return;
            }
        }
        CoreBuild core = player.team().core();
        boolean active = Auto.on && Auto.halted == null && core != null && !state.gameOver;
        Unit lead = player.dead() ? null : player.unit();
        if(active && (state.tick - scanned >= 15 || state.tick < scanned)){
            danger.look();
            scanned = state.tick;
        }
        if(active) mining.update(lead, core, danger);
        else mining.reset();
        adjust();
        if(workers.isEmpty()) return;
        claimed.clear();
        if(lead != null && lead.buildPlan() != null) claim(lead.buildPlan());
        for(Helper w : workers) w.check(lead, active);
        if(!active) return;
        int free = 0;
        for(Helper w : workers){
            w.prepare();
            if(w.ready) free++;
        }
        if(free > 0 && lead != null && !lead.plans.isEmpty()) dispatch(lead,core,free);
        for(Helper w : workers) if(!w.pilot.dead() && !w.defending) w.work(lead, core);
    }

    /** A forecast lasts one frame. It never adds, removes or reserves a future order.
     * Estimate where a builder first reaches the tile, not the distance to its centre. */
    private static final class Route{
        float x, y, range, speed, rate, delay, vx, vy, acceleration;

        void start(Unit u){
            x = u.x;
            y = u.y;
            range = Pilot.buildRange(u);
            speed = Math.max(.1f,u.speed());
            rate = Math.max(.01f,u.type.buildSpeed * u.buildSpeedMultiplier * state.rules.buildSpeed(u.team));
            vx = u.vel.x;
            vy = u.vel.y;
            acceleration = Math.max(.01f,u.type.accel * speed);
            delay = 0;
        }

        float travel(BuildPlan q){
            float dx = q.tile().worldx() - x, dy = q.tile().worldy() - y;
            float length = arc.math.Mathf.len(dx,dy), walk = length - range;
            if(walk <= 0) return 0;
            // First leg starts with the actual velocity. A miner turning around cannot
            // cross even a small gap at cruise speed. Later legs use a rolling estimate.
            if(delay > 0) return walk / speed;
            float v = Math.min(speed,(dx * vx + dy * vy) / length);
            float ramp = (speed - v) / acceleration;
            float cruise = walk - (speed + v) * ramp * .5f;
            if(cruise >= 0) return ramp + cruise / speed;
            return ((float)Math.sqrt(v * v + 2 * acceleration * walk) - v) / acceleration;
        }

        void cover(BuildPlan q, float effort){
            float ticks = travel(q);
            if(ticks > 0){
                float fraction = 1 - range / q.tile().dst(x,y);
                x += (q.tile().worldx() - x) * fraction;
                y += (q.tile().worldy() - y) * fraction;
            }
            delay += ticks + Math.max(1, (float)Math.ceil(effort / rate));
        }
    }

    private static final Route leader = new Route();
    private static final Seq<BuildPlan> started = new Seq<>();
    private static final Seq<Helper> arrivals = new Seq<>();

    private static float remaining(BuildPlan q){
        if(q.build() instanceof ConstructBuild c) return c.buildCost * (q.breaking ? c.progress : 1 - c.progress);
        Block block = q.breaking ? q.tile().block() : q.block;
        return block == null ? 0 : block.buildTime * state.rules.buildCostMultiplier;
    }

    private static boolean allowed(BuildPlan q, CoreBuild core){
        if(q.tile() == null) return false;
        return q.breaking ? Plan.canShareSalvage(q) : safe(q) && !Pilot.cantAfford(q,core);
    }

    /** Compare one new flight with work already in range or on its way. For short jobs
     * count up to one return flight too. Long jobs can amortize the entire trip. */
    private static Helper pick(BuildPlan q, float effort, boolean localOnly){
        Helper best = null;
        float score = Float.MAX_VALUE;
        for(Helper w : workers){
            if(!w.ready) continue;
            float travel = w.route.travel(q);
            if(localOnly && travel > 0) continue;
            float cost = travel + Math.max(0, travel - effort / w.route.rate);
            if(cost >= score || !w.approachable(w.body,q)) continue;
            best = w;
            score = cost;
            if(score == 0) break;
        }
        if(best == null || score == 0) return best;
        Route follow = null;
        float leadTime = leader.delay + leader.travel(q);
        if(leadTime <= score){
            follow = leader;
            score = leadTime;
        }
        for(Helper w : workers){
            if(w.ready || w.route.delay > score) continue;
            float eta = w.route.delay + w.route.travel(q);
            if(eta <= score && w.approachable(w.body,q)){
                follow = w.route;
                score = eta;
            }
        }
        if(follow == null) return best;
        follow.cover(q,effort);
        return null;
    }

    private static void dispatch(Unit lead, CoreBuild core, int free){
        BuildPlan first = lead.buildPlan();
        leader.start(lead);
        if(lead.canBuild() && allowed(first,core)) leader.cover(first,remaining(first));
        else leader.delay = Float.POSITIVE_INFINITY;

        started.clear();
        int visited = 0;
        for(BuildPlan q : lead.plans){
            if(++visited > 128) break;
            int hands = claimed.get(pos(q),0);
            if(hands > 0 && q.build() instanceof ConstructBuild){
                if(allowed(q,core)) started.add(q);
                continue;
            }
            // The lead keeps the first order. Only help immediately from in range.
            boolean front = hands == 1 && q == first && q.tile() != null && !lead.within(q.tile(),Pilot.buildRange(lead));
            if((hands > 0 && !front) || !allowed(q,core)) continue;
            Helper chosen = pick(q,remaining(q),front);
            if(chosen != null && chosen.assign(q)){
                claim(q);
                if(--free == 0){
                    started.clear();
                    return;
                }
            }
        }

        // Prefer another independent order over diverting a pilot already en route.
        // Transfer only a sole, unstarted copy if a local pilot can finish before arrival.
        for(int i = 0; i < workers.size; i++){
            Helper w = workers.get(i);
            BuildPlan q = w.source;
            if(q == null || w.copy.initialized || q.build() != null || claimed.get(pos(q),0) != 1) continue;
            float travel = w.arrival;
            if(travel <= 1) continue;
            Helper local = pick(q,0,true);
            if(local != null && travel > Math.ceil(remaining(q) / local.route.rate) && local.assign(q)){
                w.stop(w.body);
                w.prepare();
            }
        }

        // Join in order of arrival. A distant pilot must not race a nearby spare hand.
        for(BuildPlan q : started){
            float effort = remaining(q);
            int hands = claimed.get(pos(q),0);
            arrivals.clear();
            for(Helper w : workers){
                if(!w.ready) continue;
                w.arrival = w.route.travel(q);
                if(effort > (w.arrival + 1) * w.route.rate * hands) arrivals.add(w);
            }
            arrivals.sort((a,b) -> Float.compare(a.arrival,b.arrival));
            for(Helper w : arrivals){
                if(effort <= (w.arrival + 1) * w.route.rate * hands) continue;
                if(w.approachable(w.body,q) && w.assign(q)){
                    hands++;
                    claim(q);
                }
            }
            arrivals.clear();
        }
        started.clear();
    }

    private static void claim(BuildPlan q){
        claimed.increment(pos(q),0,1);
    }

    private static int pos(BuildPlan q){
        return Point2.pack(q.x, q.y);
    }

    /** Never duplicate demolition, a configured machine, a player order, a replacement or a rotation. */
    static boolean safe(BuildPlan q){
        if(q.breaking || q.block == null || q.config != null || q == Pilot.assistPlan || Plan.owner(q) == null) return false;
        for(int x = Plan.lo(q.block, q.x); x <= Plan.hi(q.block, q.x); x++){
            for(int y = Plan.lo(q.block, q.y); y <= Plan.hi(q.block, q.y); y++){
                Building b = world.build(x, y);
                if(b == null) continue;
                if(!(b instanceof ConstructBuild c) || c.team != player.team() || c.current != q.block
                    || c.tile.x != q.x || c.tile.y != q.y || c.activeDeconstruct || c.rotation != q.rotation) return false;
                if(c.lastBuilder != null && c.lastBuilder.isPlayer() && !People.ours(c.lastBuilder.getPlayer())) return false;
            }
        }
        return true;
    }

    private static class Helper{
        final int number;
        final Player pilot;
        final Vec2 move = new Vec2();
        Unit body;
        BuildPlan source, copy, removal, root;
        int finished;
        float distance, lastX, lastY;
        double until, retry;
        final Route route = new Route();
        float arrival;
        boolean returning, defending, ready;
        HandMining.Site mine;

        Helper(int number){
            this.number = number;
            pilot = Seat.create(number);
        }

        void stop(Unit u){
            if(copy != null) u.plans.remove(copy, true);
            if(root != null) Plan.releaseSalvage(u,removal);
            else if(removal!=null) u.plans.remove(removal,true);
            root = removal = source = copy = null;
            u.mineTile = null;
            u.controlWeapons(true, false);
            pilot.shooting = false;
        }

        void check(Unit lead, boolean active){
            if(pilot.dead()){
                body = null;
                root = removal = source = copy = null;
                return;
            }
            Unit u = pilot.unit();
            //There is no remote client sending positions for a server-owned player.
            u.lastUpdated(0);
            if(body == u){
                float d = u.dst(lastX, lastY);
                if(d < 80) distance += d / tilesize;
            }else{
                body = u;
                root = removal = source = copy = null;
                mine = null;
                returning = false;
            }

            lastX = u.x;
            lastY = u.y;
            if(!active){
                stop(u);
                return;
            }
            if(u.healthf() < 0.45f || !RearGuard.assigned(u) && danger.fire(u.x, u.y, u.isFlying()) > 0) returning = true;
            if(returning || source != null && !approachable(u, source)){
                stop(u);
                retry = state.tick + 45;
                return;
            }
            if(removal!=null){
                Plan.guard(u);
                if(u.plans.indexOf(removal,true)<0) root=removal=null;
                else if(state.tick>=until || !removal.initialized && (lead==null || root==null && state.tick>=validUntil ||
                    !approachable(u,removal))) stop(u);
                else claim(removal);
            }

            if(source == null) return;
            if(lead == null || lead.plans.indexOf(source, true) < 0 || u.plans.indexOf(copy, true) < 0
                || state.tick >= until || !safe(source) || Pilot.cantAfford(source, lead.core())){
                stop(u);
                return;
            }
            claim(source);
        }

        void prepare(){
            ready = defending = false;
            route.delay = Float.POSITIVE_INFINITY;
            if(body == null || returning) return;
            boolean idle = source == null && removal == null;
            defending = idle && RearGuard.respond(pilot);
            if(defending || !body.canBuild() || state.tick < retry || idle && !body.plans.isEmpty()) return;
            route.start(body);
            ready = idle;
            if(!idle){
                BuildPlan current = source == null ? removal : source;
                arrival = route.travel(current);
                route.cover(current,remaining(current));
            }
        }

        boolean assign(BuildPlan job){
            if(job.breaking){
                removal = Plan.shareSalvage(body,job);
                if(removal == null) return false;
                root = job;
            }else{
                source = job;
                copy = new BuildPlan(job.x,job.y,job.rotation,job.block);
                Plan.own(copy,Plan.owner(job));
                body.addBuild(copy);
            }
            ready = false;
            until = state.tick + 60 * 20;
            arrival = route.travel(job);
            route.cover(job,remaining(job));
            return true;
        }

        /** Stop inside build range, never at the job itself. Check the path to that stand, not the target tile. */
        boolean approachable(Unit u, BuildPlan q){
            float dx = q.tile().worldx() - u.x, dy = q.tile().worldy() - u.y;
            float len = arc.math.Mathf.len(dx, dy), walk = len - Pilot.buildRange(u) * 0.86f;
            if(walk <= 0) return true;
            int steps = Math.min(16, 1 + (int)(walk / (6 * tilesize)));
            float step = walk / len / steps;
            for(int i = 1; i <= steps; i++)
                if(danger.fire(u.x + dx * step * i, u.y + dy * step * i, u.isFlying()) > 0) return false;
            return true;
        }

        void work(Unit lead, CoreBuild core){
            Unit u = pilot.unit();
            if(returning){
                approach(u, core.x, core.y, tilesize * 2);
                if(u.within(core, tilesize * 5) && u.healthf() > 0.75f) returning = false;
                Pilot.shoot(pilot, u, null);
                return;
            }
            // Idle offers are actual derelicts, never a copy of another player's demolition.
            if(ready && lead!=null && state.tick<validUntil){
                while(salvage.any()){
                    Building b=salvage.remove(0);
                    if(!Auto.board.clearance.eligible(b) || claimed.containsKey(b.pos()) || !approachable(u,new BuildPlan(b.tile.x,b.tile.y))) continue;
                    removal=Plan.salvage(u,b);
                    if(removal==null) continue;
                    claim(removal);
                    until=state.tick+60*20;
                    break;
                }
            }
            u.updateBuilding(source != null || removal!=null);
            u.mineTile = null;
            if(removal!=null){
                approach(u,removal.tile().worldx(),removal.tile().worldy(),Pilot.buildRange(u)*0.86f);
            }else if(source != null){
                approach(u, source.tile().worldx(), source.tile().worldy(), Pilot.buildRange(u) * 0.86f);
            }else if(u.plans.isEmpty() && u.canMine()){
                HandMining.Site site = mine = mining.choose(u,core,mine);
                if(site != null && danger.fire(site.x,site.y,u.isFlying()) == 0){
                    if(u.within(site.tile,u.type.mineRange) && u.within(core,mineTransferRange)
                        && u.closestCore() == core) u.mineTile = site.tile;
                    else approach(u,site.x,site.y,tilesize);
                }else approach(u, core.x, core.y, 9 * tilesize);
            }
            Pilot.shoot(pilot, u, null);
        }

        void approach(Unit u, float x, float y, float stop){
            float d = u.dst(x, y) - stop;
            if(d > 0) u.movePref(move.set(x - u.x, y - u.y).setLength(Math.min(u.speed(), Math.max(d / 12f, 0.1f))));
        }
    }
}
