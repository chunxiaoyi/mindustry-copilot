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
        for(Helper w : workers) if(!w.pilot.dead()) w.work(lead, core);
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
        boolean returning;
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

        BuildPlan next(Unit u, Unit lead, CoreBuild core){
            if(lead == null || lead.plans.isEmpty() || !u.canBuild() || state.tick < retry) return null;
            BuildPlan best = null, shared = null;
            float score = Float.MAX_VALUE;
            int i = 0;
            for(BuildPlan q : lead.plans){
                if(++i > 128) break;
                int hands = claimed.get(pos(q),0);
                if(hands > 0){
                    if(shared != null || !(q.build() instanceof ConstructBuild site)) continue;
                    float remaining = site.buildCost * (q.breaking ? site.progress : 1 - site.progress);
                    float perTick = u.type.buildSpeed * state.rules.buildSpeed(core.team);
                    float travel = Math.max(0,u.dst(q) - Pilot.buildRange(u) * .86f) / Math.max(.1f,u.speed());
                    if(remaining <= (travel + 1) * perTick * hands) continue;
                }
                if(q.breaking ? !Plan.canShareSalvage(q) : !safe(q) || Pilot.cantAfford(q,core)) continue;
                if(hands > 0){
                    if(approachable(u,q)) shared = q;
                    continue;
                }
                float d = Math.max(0, u.dst(q) - u.type.buildRange * 0.8f) + i * 2;
                if(d >= score || !approachable(u, q)) continue;
                score = d;
                best = q;
            }
            // A distinct order comes first. Spare builders join one already started site.
            if(best == null) best = shared;

            if(best == null) retry = state.tick + 10;
            return best;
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
            if(source==null && removal==null && RearGuard.respond(pilot)) return;
            if(source == null && removal==null && u.plans.isEmpty()){
                BuildPlan job = next(u,lead,core);
                if(job != null){
                    if(job.breaking){
                        removal = Plan.shareSalvage(u,job);
                        if(removal != null) root = job;
                    }else{
                        source = job;
                        copy = new BuildPlan(source.x, source.y, source.rotation, source.block);
                        Plan.own(copy, Plan.owner(source));
                        u.addBuild(copy);
                    }
                    if(removal != null || source != null){
                        claim(job);
                        until = state.tick + 60 * 20;
                    }
                }
            }

            // Idle offers are actual derelicts, never a copy of another player's demolition.
            if(source==null && removal==null && lead!=null && state.tick<validUntil && state.tick>=retry-10 &&
                u.plans.isEmpty() && u.canBuild()){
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
