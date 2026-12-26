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
    static final int limit = 8;
    private static int session = 1, desired = 1;
    static int initial = 1, built;
    static boolean changed;
    private static final Seq<Helper> workers = new Seq<>();
    private static final IntSet claimed = new IntSet();

    static void init(){
        netServer.clientCommands.<Player>register("swarm", "[count]", "查看或设置协作总人数（1 至 " + limit + "）", (args, p) -> {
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
            if(e.breaking || e.unit == null || workers.isEmpty()) return;
            Player p = e.unit.getPlayer();
            for(Helper w : workers) if(w.pilot == p){
                w.finished++;
                built++;
                break;
            }
        });
        Events.run(Trigger.beforeGameUpdate, Swarm::tick);
    }

    static int parse(String s){
        if(s == null || !s.matches("[1-9][0-9]?")) return -1;
        int n = Integer.parseInt(s);
        return n <= limit ? n : -1;
    }

    static String command(String arg){
        if(!arg.isEmpty()){
            int n = parse(arg);
            if(n < 1) return "请输入 /swarm 1 到 /swarm " + limit + " 之间的整数";
            if(!Seat.wanted) return "主机甲已被管理员停用";
            session = n;
            resize(n);
        }
        return "Copilot 协作目标 " + desired + " 人，当前 " + count() + " 人，本局助手完成 " + built + " 座建筑";
    }

    static int count(){
        return Seat.seated() ? 1 + workers.size : 0;
    }

    static void begin(int requested){
        initial = desired = requested > 0 ? requested : session;
        changed = false;
        built = 0;
    }

    private static void resize(int n){
        if(n != desired && Bench.now != null){
            changed = true;
            Bench.note("swarm " + desired + " -> " + n);
        }
        desired = n;
        sync();
    }

    static void sync(){
        if(!Seat.seated() || !net.server() || !state.isGame() || !Seat.wanted) return;
        while(workers.size >= desired) retire();
        while(workers.size + 1 < desired){
            int number = workers.size + 2;
            Helper w = new Helper(number);
            workers.add(w);
            People.crew.add(w.pilot);
            Seat.occupy(w.pilot, number);
        }
    }

    private static void retire(){
        Helper w = workers.pop();
        Player p = w.pilot;
        if(p.isAdded()){
            Unit u = p.dead() ? null : p.unit();
            if(u != null) w.stop(u);
            p.remove();
            if(u != null && u.isAdded() && u.spawnedByCore) Call.unitDespawn(u);
            Call.playerDisconnect(p.id);
        }
        People.crew.remove(p, true);
    }

    static void clear(){
        while(workers.any()) retire();
        claimed.clear();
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
        if(workers.size + 1 != desired) sync();
        if(workers.isEmpty()) return;
        for(int i = 0; i < workers.size; i++){
            Helper w = workers.get(i);
            //An admin kick must not be undone by normal respawn. Keep the lower numbered seats.
            if(!w.pilot.isAdded() || w.pilot.con.kicked || w.pilot.team() != player.team()){
                session = w.number - 1;
                resize(session);
                return;
            }
        }
        CoreBuild core = player.team().core();
        boolean active = Auto.on && Auto.halted == null && core != null && !state.gameOver;
        Unit lead = player.dead() ? null : player.unit();
        claimed.clear();
        if(lead != null && lead.buildPlan() != null) claimed.add(pos(lead.buildPlan()));
        for(Helper w : workers) w.check(lead, active);
        if(!active) return;
        for(Helper w : workers) if(!w.pilot.dead()) w.work(lead, core);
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
        BuildPlan source, copy;
        int finished;
        float distance, lastX, lastY;
        double until, retry, mineAt;
        Tile ore;

        Helper(int number){
            this.number = number;
            pilot = Seat.create(number);
        }

        void stop(Unit u){
            if(copy != null) u.plans.remove(copy, true);
            source = copy = null;
            u.mineTile = null;
            u.controlWeapons(true, false);
            pilot.shooting = false;
        }

        void check(Unit lead, boolean active){
            if(pilot.dead()){
                body = null;
                source = copy = null;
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
                source = copy = null;
                retry = mineAt = 0;
                ore = null;
            }
            lastX = u.x;
            lastY = u.y;
            if(!active){
                stop(u);
                return;
            }
            if(source == null) return;
            if(lead == null || lead.plans.indexOf(source, true) < 0 || u.plans.indexOf(copy, true) < 0
                || state.tick >= until || !safe(source) || Pilot.cantAfford(source, lead.core())){
                stop(u);
                return;
            }
            claimed.add(pos(source));
        }

        BuildPlan next(Unit u, Unit lead, CoreBuild core){
            if(lead == null || lead.plans.isEmpty() || !u.canBuild() || state.tick < retry) return null;
            BuildPlan best = null;
            float score = Float.MAX_VALUE;
            int i = 0;
            for(BuildPlan q : lead.plans){
                if(++i > 128) break;
                if(claimed.contains(pos(q)) || !safe(q) || Pilot.cantAfford(q, core)) continue;
                float d = Math.max(0, u.dst(q) - u.type.buildRange * 0.8f) + i * 2;
                if(d >= score) continue;
                score = d;
                best = q;
            }
            //With only a large building left, several players can work on the same construction site.
            if(best == null && lead.activelyBuilding()){
                BuildPlan q = lead.buildPlan();
                if(q != null && q.block != null && q.block.buildTime >= 120 && q.build() instanceof ConstructBuild && safe(q)) best = q;
            }
            if(best == null) retry = state.tick + 10;
            return best;
        }

        void work(Unit lead, CoreBuild core){
            Unit u = pilot.unit();
            if(source == null && u.plans.isEmpty()){
                source = next(u, lead, core);
                if(source != null){
                    copy = new BuildPlan(source.x, source.y, source.rotation, source.block);
                    Plan.own(copy, Plan.owner(source));
                    u.addBuild(copy);
                    claimed.add(pos(source));
                    until = state.tick + 60 * 20;
                }
            }
            u.updateBuilding(source != null);
            u.mineTile = null;
            if(source != null){
                approach(u, source.tile().worldx(), source.tile().worldy(), Pilot.buildRange(u) * 0.78f);
            }else if(u.canMine()){
                //Use only ore close enough for the core to pull it in. No unpaid transfers or remote inventory edits.
                if(state.tick >= mineAt){
                    mineAt = state.tick + 90;
                    Item first = core.items.get(Items.copper) < core.items.get(Items.lead) * 2 ? Items.copper : Items.lead;
                    ore = near(u, core, first);
                    if(ore == null) ore = near(u, core, first == Items.copper ? Items.lead : Items.copper);
                }
                if(ore != null && ore.block() == Blocks.air && u.getMineResult(ore) != null){
                    approach(u, ore.worldx(), ore.worldy(), u.type.mineRange * 0.6f);
                    if(u.within(ore, u.type.mineRange) && u.within(core, mineTransferRange)
                        && Pilot.room(core, u.getMineResult(ore), 1)) u.mineTile = ore;
                }
            }
            Pilot.shoot(pilot, u, null);
        }

        Tile near(Unit u, CoreBuild core, Item i){
            if(!Pilot.room(core, i, 1)) return null;
            Tile t = indexer.findClosestOre(core.x, core.y, i);
            if(t == null || !t.within(core, mineTransferRange * 0.8f) || t.block() != Blocks.air || u.getMineResult(t) != i
                || (t.overlay().itemDrop == null ? t.floor() : t.overlay()).playerUnmineable) return null;
            return t;
        }

        void approach(Unit u, float x, float y, float stop){
            float d = u.dst(x, y) - stop;
            if(d > 0) u.movePref(move.set(x - u.x, y - u.y).setLength(Math.min(u.speed(), Math.max(d / 12f, 0.1f))));
        }
    }
}
