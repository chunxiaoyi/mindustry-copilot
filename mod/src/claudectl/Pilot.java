package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Flies the player's own unit: goes to build plans that are out of range, mines, carries items, shoots.
 * Everything here goes through the same calls and limits a human at the keyboard has.
 */
public class Pilot{
    static final Seq<BuildPlan> waiting = new Seq<>();
    /** plans for places where something of ours has to be taken down first; the game would drop them */
    static final Seq<BuildPlan> held = new Seq<>();
    static final Seq<Job> jobs = new Seq<>();
    static final Seq<Last> last = new Seq<>();

    /** Pieces that join a new line to what runs already: laid once everything else of it stands, or not at all. */
    static class Last{
        final Seq<BuildPlan> first, join;
        final String by;
        final @arc.util.Nullable String key;

        Last(Seq<BuildPlan> first, Seq<BuildPlan> join, String by, @arc.util.Nullable String key){
            this.first = first;
            this.join = join;
            this.by = by;
            this.key = key;
        }

        /** @return true once it is settled */
        boolean tick(Unit u){
            boolean stands = true;
            for(BuildPlan p : first){
                Building b = world.build(p.x, p.y);
                if(b != null && b.block == p.block && (!b.block.rotate || b.rotation == p.rotation)) continue;
                stands = false;
                boolean coming = b instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild c && c.current == p.block;
                for(BuildPlan q : u.plans) if(!q.breaking && q.x == p.x && q.y == p.y && q.block == p.block) coming = true;
                if(coming) continue;
                Auto.log(by, p.block.name + "@" + p.x + "," + p.y + " didn't get built", "the line isn't joined to the others, so that nothing spills");
                return true;
            }
            if(stands) Plan.commit(join, true, by, key);
            return stands;
        }
    }
    static @arc.util.Nullable Vec2 goal;
    static boolean hold;
    static @arc.util.Nullable Item digItem;
    static @arc.util.Nullable Tile digTile;
    static boolean autoShoot = true;
    static @arc.util.Nullable Vec2 shootAt;
    static float depositWait;
    /** buildings that are kept stocked from the core by hand, with the items they get */
    static final OrderedMap<Building, Seq<Item>> supplies = new OrderedMap<>();
    /** A one-batch commissioning target. Normal deliveries remain unbounded. */
    static final ObjectMap<Building,ItemSeq> targets=new ObjectMap<>();
    /** served before all others */
    static final ObjectSet<Building> urgent = new ObjectSet<>();
    static String lastFail;
    static @arc.util.Nullable Player friend;
    static boolean assist;
    static @arc.util.Nullable BuildPlan assistPlan;
    /** go home and get a fresh unit when badly hurt */
    static boolean retreat = true;
    static boolean fleeing, delivering, savingUp;

    static abstract class Job{
        String name;
        int age;

        Job(String name){
            this.name = name;
        }

        /** @return true when finished */
        abstract boolean tick(Unit u);
    }

    static void reset(){
        RearGuard.reset();
        waiting.clear();
        held.clear();
        last.clear();
        jobs.clear();
        supplies.clear();
        targets.clear();
        goal = null;
        hold = false;
        digItem = null;
        digTile = null;
        shootAt = null;
        autoShoot = true;
        lastFail = null;
        friend = null;
        assist = false;
        assistPlan = null;
        fleeing = delivering = savingUp = false;
    }

    /** Works on what the followed player is building right now. */
    static void helpBuild(Unit u, Unit f){
        BuildPlan q = f.activelyBuilding() ? f.buildPlan() : null;
        if(assistPlan != null && (q == null || q.x != assistPlan.x || q.y != assistPlan.y || q.breaking != assistPlan.breaking)){
            u.plans.remove(assistPlan, true);
            assistPlan = null;
        }
        if(q == null) return;
        for(BuildPlan p : u.plans) if(p.x == q.x && p.y == q.y && p.breaking == q.breaking) return;
        assistPlan = q.breaking ? new BuildPlan(q.x, q.y) : new BuildPlan(q.x, q.y, q.rotation, q.block, q.config);
        u.addBuild(assistPlan, false);
    }

    static float buildRange(Unit u){
        return state.rules.infiniteResources ? Float.MAX_VALUE : u.type.buildRange;
    }

    static void tick(){
        if(player == null || player.dead()) return;
        Deed.tick();
        Plan.guard(player.unit());
        Unit u = player.unit();
        //a server takes the unit of a player who isn't its own for one that is steered from far away and puts it back every
        //frame to where that player last said it was. Whoever sits here never says anything, so it would stand on the core for good
        if(!net.client()) u.lastUpdated(0);
        if(depositWait > 0) depositWait -= arc.util.Time.delta / 60f;
        if(!fleeing && RearGuard.respond(player)) return;

        if(waiting.size > 0 && u.canBuild()){
            for(BuildPlan p : waiting) u.addBuild(p);
            waiting.clear();
            // A pilot returning after yielding its seat may find a reclaimed ruin.
            Plan.guard(u);
        }
        if(held.size > 0 && u.canBuild()){
            var it = held.iterator();
            while(it.hasNext()){
                BuildPlan p = it.next();
                if(Plan.beingRemoved(p.block, p.x, p.y)) continue;
                it.remove();
                u.addBuild(p);
            }
        }
        if(last.size > 0 && u.canBuild()) last.removeAll(l -> l.tick(u));
        //nothing affordable: put the building tool away meanwhile, so the unit can dig and shoot
        if(u.plans.size > 0 && !state.rules.infiniteResources){
            CoreBuild c = u.core();
            boolean any = false, full = false;
            for(BuildPlan p : u.plans){
                if(!cantAfford(p, c)) any = true;
                if(p.breaking || c == null || p.isRotation(u.team) || affordRest(p, c)) full = true;
            }
            if(!any) savingUp = true;
            else if(full) savingUp = false;
        }else savingUp = false;
        control.input.isBuilding = !savingUp;
        u.updateBuilding(!savingUp);

        Vec2 move = null;
        float stop = 4f;

        if(friend != null && !friend.isAdded()){
            Ctl.note("stopped following " + NetCtl.name(friend) + ", they are gone");
            friend = null;
        }
        if(assist && friend != null && !friend.dead()) helpBuild(u, friend.unit());

        CoreBuild home = u.closestCore();
        if(fleeing && (u.healthf() > 0.9f || home == null)) fleeing = false;
        if(retreat && !fleeing && home != null && u.healthf() < 0.35f){
            fleeing = true;
            Ctl.note("badly hurt (" + (int)(u.healthf() * 100) + "%), falling back to the core");
        }

        //building goes on while the hands are full, so an empty turret needn't wait until everything stands
        if(jobs.isEmpty() && supplies.size > 0 && !fleeing && (u.plans.isEmpty() || savingUp || empty())) restock(u);

        if(fleeing){
            move = new Vec2(home.x, home.y);
            stop = 16f;
            //same as pressing the respawn key at the core
            if(u.within(home, 48f) && u.spawnedByCore){
                fleeing = false;
                Call.unitClear(player);
                return;
            }
        }else if(jobs.size > 0){
            Job j = jobs.first();
            j.age++;
            jobTarget = null;
            boolean done = j.tick(u);
            if(j.age > 60 * 60 && !done && j instanceof Errand e && e.end.isEmpty()){
                e.stop("gave up after 60 s");
                e.age = 0;
                e.since = -1000;
            }else if(j.age > 60 * 60 && !done){
                lastFail = j.name + ": gave up after 60 s";
                Ctl.note(lastFail);
                done = true;
            }
            if(done) jobs.remove(0);
            else if(jobTarget != null){
                move = jobTarget;
                stop = jobStop;
            }
        }else if(goal != null){
            move = goal;
            if(u.within(goal, 8f) && !hold) goal = null;
        }else if(u.plans.size > 0 && !savingUp){
            move = buildTarget(u);
            stop = buildRange(u) * 0.6f;
            Vec2 calm = shelter(u, home);
            if(calm != null){
                move = calm;
                stop = 4f;
            }
        }else if(friend != null && !friend.dead() && digItem == null){
            move = new Vec2(friend.unit().x, friend.unit().y);
            stop = 40f;
        }

        //mining, unless something comes close enough to be shot
        boolean threat = digItem != null && autoShoot && u.type.hasWeapons() && Units.closestTarget(u.team, u.x, u.y, u.range(), x -> x.checkTarget(u.type.targetAir, u.type.targetGround), x -> false) != null;
        if(threat || jobs.size > 0) u.mineTile = null;
        if(digItem != null && !threat && jobs.isEmpty()){
            if(digTile == null || digTile.block() != Blocks.air || u.getMineResult(digTile) != digItem) digTile = findDig(u, digItem);
            if(digTile == null){
                lastFail = "nothing left to dig for " + digItem.name + " that this unit can reach";
                Ctl.note(lastFail);
                digItem = null;
            }else{
                boolean far = home == null || !digTile.within(home, mineTransferRange), foreign = u.stack.amount > 0 && u.item() != digItem;
                if(home == null && foreign || home != null && foreign && !room(home, u.item(), u.stack.amount)){
                    lastFail = "can't dig " + digItem.name + ": the hands are full of " + u.stack.amount + " " + u.item().name + " and the core has no room for it";
                    Ctl.note(lastFail);
                    digItem = null;
                    u.mineTile = null;
                }else if(home != null && u.stack.amount > 0 && (foreign || far && (delivering || !u.acceptsItem(digItem)))){
                    //too far for the core to pull the ore in, so it is carried home like a player would
                    delivering = true;
                    u.mineTile = null;
                    if(!u.within(home, itemTransferRange * 0.9f)){
                        if(move == null){
                            move = new Vec2(home.x, home.y);
                            stop = itemTransferRange * 0.5f;
                        }
                    }else if(depositWait <= 0){
                        if(dropOff(u) == Off.NOWHERE){
                            lastFail = "stopped digging: the core has no room for more " + u.item().name + ", still holding " + u.stack.amount;
                            Ctl.note(lastFail);
                            digItem = null;
                            delivering = false;
                        }
                        depositWait = Math.max(state.rules.itemDepositCooldown, 0.5f);
                    }
                }else if(u.within(digTile.worldx(), digTile.worldy(), u.type.mineRange)){
                    delivering = false;
                    if(u.mineTile != digTile) u.mineTile = digTile;
                }else if(move == null){
                    delivering = false;
                    move = new Vec2(digTile.worldx(), digTile.worldy());
                    stop = u.type.mineRange * 0.6f;
                }
            }
        }

        if(move != null && !u.within(move, stop)){
            Vec2 v = new Vec2(move).sub(u.x, u.y);
            float d = v.len() - stop;
            v.setLength(Math.min(u.speed(), Math.max(d / 12f, 0.1f)));
            u.movePref(v);
        }

        shoot(player, u, shootAt);
    }

    /** Shooting, with the limits the desktop input has: not while building or mining. */
    static void shoot(Player pilot, Unit u, @arc.util.Nullable Vec2 shootAt){
        boolean fire = false;
        if(!u.activelyBuilding() && u.mineTile == null && u.type.hasWeapons()){
            float tx = 0, ty = 0;
            if(shootAt != null){
                tx = shootAt.x;
                ty = shootAt.y;
                fire = true;
            }else if(autoShoot){
                Teamc t = Units.closestTarget(u.team, u.x, u.y, u.range(), x -> x.checkTarget(u.type.targetAir, u.type.targetGround), x -> u.type.targetGround);
                if(t != null){
                    Vec2 p = Predict.intercept(u, t, u.type.weapons.first().bullet.speed);
                    tx = p.x;
                    ty = p.y;
                    fire = true;
                }
            }
            if(fire){
                u.aim(tx, ty);
                if(u.type.omniMovement && u.type.faceTarget) u.lookAt(tx, ty);
            }
        }
        if(!fire) u.lookAt(u.prefRotation());
        u.controlWeapons(true, fire);
        pilot.shooting = fire;
    }

    /** rounds that hands brought to guns since somebody last asked */
    static int brought;

    private static void carried(Unit u, Building to){
        if(to instanceof ItemTurret.ItemTurretBuild t && u.item() != null){
            var b = ((ItemTurret)t.block).ammoTypes.get(u.item());
            if(b != null) brought += Math.round(Math.min(u.stack.amount, t.acceptStack(u.item(), u.stack.amount, u)) * b.ammoMultiplier);
        }
    }

    /** Whether a turret that is fed by hand has nothing left to shoot. */
    private static boolean empty(){
        for(Building b : supplies.keys()) if(b instanceof ItemTurret.ItemTurretBuild t && t.isValid() && !t.hasAmmo()) return true;
        return false;
    }

    /** Turns an empty hopper into a take and a put errand. */
    static void restock(Unit u){
        CoreBuild core = u.closestCore();
        if(core == null) return;
        for(Building b : supplies.keys().toSeq()) if(!b.isValid()){
            supplies.remove(b);
            targets.remove(b);
        }
        Building best = null;
        Item bring = null;
        int amount = 0;
        float bestShare = 0.45f; //don't fly for a handful
        for(var e : supplies) for(Item i : e.value){
            int room = e.key.acceptStack(i, 999, u), have = e.key.items == null ? 0 : e.key.items.get(i);
            var quota=targets.get(e.key);
            if(quota!=null) room=Math.min(room,Math.min(quota.get(i)-have,Book.forProduction(i)));
            if(e.key instanceof ItemTurret.ItemTurretBuild t){
                have = t.totalAmmo;
                room = have * 2 > ((ItemTurret)t.block).maxAmmo ? 0 : Math.max(room, 1);
            }
            if(room <= 0 || core.items.get(i) <= 0) continue;
            float share = quota!=null ? .99f : room / (float)(room + have);
            if(share > 0.45f && urgent.contains(e.key)) share += 1f;
            if(share > bestShare){
                bestShare = share;
                best = e.key;
                bring = i;
                amount = room;
            }
        }
        if(best != null){
            jobs.add(new Errand(null, best, bring, amount));
        }
    }

    static Vec2 jobTarget;
    static float jobStop;

    static void jobMove(float x, float y, float stop){
        jobTarget = new Vec2(x, y);
        jobStop = stop;
    }

    /** Nearest plan worth flying to, or null when something useful is already in range. */
    static final boolean sheltered = !Boolean.getBoolean("claudectl.nocover");
    private static final Menders.Threats around = new Menders.Threats();
    private static @arc.util.Nullable Vec2 cover;
    private static double coverAt = -1e9;

    /**
     * The building tool reaches far, so there is no need to stand where they shoot: somewhere on the calm side of the work
     * does as well. When the way there leads through their fire it goes round by the core.
     * @return where to go, null when it is quiet anyway
     */
    static @arc.util.Nullable Vec2 shelter(Unit u, @arc.util.Nullable CoreBuild home){
        if(!sheltered || state.rules.infiniteResources || home == null) return null;
        if(state.tick >= coverAt && state.tick - coverAt < 20) return cover;
        coverAt = state.tick;
        cover = null;
        around.look();
        BuildPlan p = u.buildPlan();
        if(p == null) return null;
        boolean fly = u.isFlying();
        float range = u.type.buildRange, px = p.drawx(), py = p.drawy();
        boolean here = around.fire(u.x, u.y, fly) > 0;
        if(!here && u.within(px, py, range * 0.95f)) return null;
        Vec2 best = null;
        float least = Float.MAX_VALUE;
        for(int k = 0; k < 48; k++){
            float a = k % 16 * 22.5f, r = range * (k < 16 ? 0.85f : k < 32 ? 0.55f : 0.25f), x = px + Angles.trnsx(a, r), y = py + Angles.trnsy(a, r);
            if(x < 0 || y < 0 || x > world.unitWidth() || y > world.unitHeight() || Neck.outside((int)(x / tilesize), (int)(y / tilesize)) && !Neck.outside(p.x, p.y) || around.fire(x, y, fly) > 0) continue;
            float v = Mathf.dst(x, y, u.x, u.y) + 0.4f * Mathf.dst(x, y, home.x, home.y);
            if(v >= least) continue;
            least = v;
            best = new Vec2(x, y);
        }
        //nowhere to stand: wait at home until they are gone
        if(best == null) return here ? cover = new Vec2(home.x, home.y) : null;
        if(!here && !crossed(u, best, fly)) return null;
        if(crossed(u, best, fly) && !u.within(home, 80f) && !crossed(u, new Vec2(home.x, home.y), fly)) best.set(home.x, home.y);
        return cover = best;
    }

    private static boolean crossed(Unit u, Vec2 to, boolean fly){
        for(int k = 1; k < 8; k++) if(around.fire(Mathf.lerp(u.x, to.x, k / 8f), Mathf.lerp(u.y, to.y, k / 8f), fly) > 0) return true;
        return false;
    }

    static Vec2 buildTarget(Unit u){
        float range = buildRange(u) - 8f, best = Float.MAX_VALUE;
        BuildPlan pick = null;
        CoreBuild core = u.core();
        //the game takes a plan whose middle is in reach and then waits forever when its tile isn't, which happens with blocks of even size
        BuildPlan first = u.plans.first();
        if(first.tile() != null && u.within(first, buildRange(u)) && !u.within(first.tile(), buildRange(u))) return new Vec2(first.tile().worldx(), first.tile().worldy());
        boolean anyFree = false;
        for(BuildPlan p : u.plans) if(!cantAfford(p, core)) anyFree = true;
        for(BuildPlan p : u.plans){
            if(anyFree && cantAfford(p, core)) continue;
            float d = p.dst(u);
            if(d < best){
                best = d;
                pick = p;
            }
        }
        if(pick == null || best <= range) return null;
        return new Vec2(pick.drawx(), pick.drawy());
    }

    static boolean affordRest(BuildPlan p, Building core){
        if(p.block == null) return true;
        for(ItemStack s : p.block.requirements) if(core.items.get(s.item) < s.amount * state.rules.buildCostMultiplier * (1f - p.progress)) return false;
        return true;
    }

    static boolean cantAfford(BuildPlan p, Building core){
        if(p.breaking || core == null || p.block == null || state.rules.infiniteResources) return false;
        if(p.isRotation(player.team()) || p.isDerelictRepair()) return false;
        for(ItemStack s : p.block.requirements){
            int need = Mathf.round(s.amount * state.rules.buildCostMultiplier);
            if(need > 0 && !core.items.has(s.item, p.progress > 0 ? 1 : Math.min(need, 15))) return true;
        }
        return p.stuck && !core.items.has(p.block.requirements);
    }

    static String queueLine(){
        int n = waiting.size + held.size + last.sum(l -> l.join.size);
        String extra = held.size > 0 ? " (" + held.size + " wait until the old ones are gone)" : "";
        if(!player.dead()){
            Unit u = player.unit();
            n += u.plans.size;
            if(u.plans.size > 0 && !state.rules.infiniteResources){
                Building core = player.team().core();
                ItemSeq total = new ItemSeq();
                for(BuildPlan p : u.plans){
                    if(!p.breaking && p.block != null && !p.isRotation(player.team()))
                        for(ItemStack s : p.block.requirements) total.add(s.item, Mathf.round(s.amount * state.rules.buildCostMultiplier * (1f - p.progress)));
                }
                Seq<String> miss = new Seq<>();
                if(core != null) for(ItemStack s : total.toSeq()) if(core.items.get(s.item) < s.amount) miss.add(s.item.name + " " + (s.amount - core.items.get(s.item)));
                if(miss.size > 0) extra += " (still short of " + miss.toString(", ") + ")";
            }
        }
        String j = jobs.size > 0 ? "doing " + jobs.toString(", ", x -> x.name) : null;
        if(n == 0) return j;
        return "queue " + n + " left" + extra + (savingUp ? ", saving up" : "") + (j == null ? "" : " · " + j);
    }

    static boolean queueEmpty(){
        return waiting.size == 0 && held.size == 0 && last.size == 0 && (player.dead() ? control.input.lastPlans.size == 0 : player.unit().plans.size == 0);
    }

    static Tile findDig(Unit u, Item item){
        CoreBuild core = u.closestCore();
        Position from = core != null ? core : u;
        Tile best = null;
        float bd = Float.MAX_VALUE;
        for(Tile t : world.tiles){
            if(t.block() != Blocks.air || u.getMineResult(t) != item) continue;
            //a human can't click-mine these by default either
            if(t.overlay().itemDrop == null && t.floor().playerUnmineable) continue;
            if(t.overlay().itemDrop != null && t.overlay().playerUnmineable) continue;
            float d = t.dst2(from);
            if(d < bd){
                bd = d;
                best = t;
            }
        }
        return best;
    }

    enum Off{DONE, FAR, NOWHERE}

    /** Puts what is carried into the core. Never throws anything away: it says so when the core is too far or has no room. */
    static Off dropOff(Unit u){
        if(u.stack.amount <= 0) return Off.DONE;
        CoreBuild core = u.closestCore();
        if(core == null || !room(core, u.item(), u.stack.amount)) return Off.NOWHERE;
        if(!u.within(core, itemTransferRange)) return Off.FAR;
        Call.transferInventory(player, core);
        return Off.DONE;
    }

    /** A full core refuses items or burns them. */
    static boolean room(CoreBuild core, Item item, int amount){
        int room = core.storageCapacity - core.items.get(item);
        return state.rules.coreIncinerates ? room >= amount : room > 0;
    }

    // ---- item carrying ----

    /** On a server the answer to a transfer comes a moment later, so every step waits for its effect. */
    static abstract class Carry extends Job{
        int since = -1000;
        int before;
        Item had;
        /** why the hands can't be freed */
        String stuck;

        Carry(String name){
            super(name);
        }

        /** @return true while the last request may still be on its way */
        boolean pending(Unit u){
            if(age - since > 60) return false;
            if(u.stack.amount != before || u.item() != had){
                since = -1000;
                return false;
            }
            return true;
        }

        void asked(Unit u){
            since = age;
            before = u.stack.amount;
            had = u.item();
        }
    }

    /** Frees the hands on the way to a job. @return true once they are free or hold the wanted item */
    private static boolean handsFree(Unit u, Item wanted, Carry j){
        if(u.stack.amount <= 0 || u.item() == wanted) return true;
        int n = u.stack.amount;
        Item it = u.item();
        switch(dropOff(u)){
            case FAR -> {
                CoreBuild c = u.closestCore();
                jobMove(c.x, c.y, itemTransferRange * 0.5f);
            }
            case NOWHERE -> j.stuck = "the hands are full of " + n + " " + it.name + " and the core has no room for it";
            case DONE -> {
                j.since = j.age;
                j.before = n;
                j.had = it;
            }
        }
        return false;
    }

    /**
     * One delivery from the core by hand: empty the hands, fetch, bring, see that it arrived, take the rest back. It is one job,
     * so nothing is delivered that wasn't fetched for it, and nothing goes on after it is over or called off.
     */
    public static class Errand extends Carry{
        /** the need it is for */
        public final @arc.util.Nullable String key;
        public final Building to;
        public final Item item;
        public final int amount;
        /** what really arrived */
        public int delivered;
        /** empty while it runs well, then "done", "called off" or what went wrong */
        public String end = "";
        private int stage, tries;

        private final boolean limited;
        Errand(@arc.util.Nullable String key, Building to, Item item, int amount){
            super("bring " + item.name + " to " + to.block.name + "@" + to.tile.x + "," + to.tile.y);
            this.key = key;
            this.to = to;
            this.item = item;
            this.amount = amount;
            limited=key==null && targets.containsKey(to);
        }

        /** It is over once nothing of it is left in the hands either. */
        public boolean over(){
            return !jobs.contains(this);
        }

        /** Stops it; what is already in the hands goes back to the core. */
        public void cancel(){
            if(end.isEmpty()) end = "called off";
            if(player.dead() || stage == 0) jobs.remove(this, true);
        }

        private boolean stop(String why){
            end = why;
            if(!why.equals("done")){
                lastFail = name + ": " + why;
                Ctl.note(lastFail);
            }
            return false;
        }

        @Override
        boolean tick(Unit u){
            if(!end.isEmpty()){
                //the way back; the hands are ours only as far as they hold what was fetched
                if(stage == 0) return true;
                if(pending(u)) return false;
                if(u.stack.amount <= 0 || u.item() != item || handsFree(u, null, this)) return true;
                if(stuck != null) Ctl.note(name + ": still holding " + u.stack.amount + " " + item.name + ", the core has no room for it");
                return stuck != null;
            }
            if(!to.isValid()) return stop("the target is gone");
            if(pending(u)) return false;
            int carried = u.stack.amount > 0 && u.item() == item ? u.stack.amount : 0;
            if(stage == 2){
                //asked to put it in: what is missing from the hands has arrived
                int gone = before - carried;
                if(gone > 0){
                    delivered += gone;
                    tries = 0;
                    if(delivered >= amount || to.acceptStack(item, 1, u) <= 0) return stop("done");
                    stage = carried > 0 ? 1 : 0;
                }else if(++tries > 2) return stop("no sign that the server took it");
                else stage = 1;
            }
            //not handed over, or lost on the way, with the unit perhaps
            if(stage == 1 && carried == 0) stage = 0;
            if(stage == 0){
                if(!handsFree(u, null, this)){
                    if(stuck != null) stop(stuck);
                    return false;
                }
                CoreBuild core = u.closestCore();
                if(core == null) return stop("no core");
                if(core.items.get(item) <= 0) return stop("the core has no " + item.name);
                if(!u.within(core, itemTransferRange * 0.9f)){
                    jobMove(core.x, core.y, itemTransferRange * 0.5f);
                    return false;
                }
                if(++tries > 4) return stop("the server didn't hand it over");
                if(!Gate.pass(false)){
                    tries--;
                    return false;
                }
                int n = Math.min(amount - delivered, u.maxAccepted(item));
                if(limited){
                    var quota=targets.get(to);
                    if(quota==null || !supplies.containsKey(to)) return stop("done");
                    n=Math.min(n,Math.min(quota.get(item)-to.items.get(item),Book.forProduction(item)));
                    if(n<=0) return stop("done");
                }
                asked(u);
                stage = 1;
                Call.requestItem(player, core, item, Math.max(1, n));
                return false;
            }
            if(!u.within(to, itemTransferRange * 0.9f)){
                jobMove(to.x, to.y, itemTransferRange * 0.5f);
                return false;
            }
            if(depositWait > 0) return false;
            if(!to.interactable(u.team) || !to.allowDeposit() || to.acceptStack(item, carried, u) <= 0) return stop(delivered > 0 ? "done" : "it doesn't accept " + item.name + " right now");
            if(!Gate.pass(false)) return false;
            asked(u);
            before = carried;
            stage = 2;
            carried(u, to);
                Call.transferInventory(player, to);
            depositWait = state.rules.itemDepositCooldown;
            return false;
        }
    }

    /** Brings this much from the core once. Ask the errand how it went; call it off when it isn't wanted any more. */
    public static Errand bring(String key, Building to, Item item, int amount){
        Errand e = new Errand(key, to, item, amount);
        jobs.add(e);
        return e;
    }

    static Job take(Building from, Item item, int amount){
        return new Carry("take " + amount + " " + item.name){
            int tries;

            @Override
            boolean tick(Unit u){
                if(!from.isValid()) return fail("the source is gone");
                if(!pending(u) && !handsFree(u, item, this)) return stuck != null && fail(stuck);
                if(!u.within(from, itemTransferRange * 0.9f)){
                    jobMove(from.x, from.y, itemTransferRange * 0.5f);
                    return false;
                }
                if(pending(u)) return false;
                if(!handsFree(u, item, this)) return stuck != null && fail(stuck);
                if(tries > 0 && u.stack.amount > 0) return true;
                int n = Math.min(amount, u.maxAccepted(item));
                if(n <= 0) return true;
                if(from.items == null || from.items.get(item) <= 0) return fail("there is no " + item.name + " in it");
                if(++tries > 3) return fail("the server didn't hand it over");
                if(!Gate.pass(false)){
                    tries--;
                    return false;
                }
                int b = u.stack.amount;
                Item it = u.item();
                Call.requestItem(player, from, item, n);
                since = age;
                before = b;
                had = it;
                return false;
            }
        };
    }

    static Job put(Building to){
        return new Carry("put into " + to.block.name + "@" + to.tile.x + "," + to.tile.y){
            boolean sent;

            @Override
            boolean tick(Unit u){
                if(!to.isValid()) return fail("the target is gone");
                if(sent){
                    if(pending(u)) return false;
                    return u.stack.amount == before && u.item() == had ? fail("no sign that the server took it, still holding " + before + " " + had.name) : true;
                }
                if(u.stack.amount <= 0) return fail("nothing is being carried");
                if(!u.within(to, itemTransferRange * 0.9f)){
                    jobMove(to.x, to.y, itemTransferRange * 0.5f);
                    return false;
                }
                if(depositWait > 0) return false;
                if(!to.interactable(u.team) || !to.allowDeposit() || to.acceptStack(u.item(), u.stack.amount, u) <= 0) return fail("it doesn't accept " + u.item().name + " right now");
                if(!Gate.pass(false)) return false;
                asked(u);
                sent = true;
                carried(u, to);
                Call.transferInventory(player, to);
                depositWait = state.rules.itemDepositCooldown;
                return false;
            }
        };
    }

    /** Carries ammo from the core to turrets until each is full or the core runs out. */
    static Job feed(Seq<Building> targets, Item item){
        return new Carry("feed " + item.name + " to " + targets.size + " turrets"){
            int fed;

            @Override
            boolean tick(Unit u){
                targets.removeAll(b -> !b.isValid() || b.acceptStack(item, 1, u) <= 0 || (b instanceof ItemTurret.ItemTurretBuild t && t.totalAmmo + 5 > ((ItemTurret)t.block).maxAmmo));
                if(targets.isEmpty()){
                    Ctl.note("fed " + item.name + " in " + fed + " trips");
                    return true;
                }
                if(pending(u)) return false;
                CoreBuild core = u.closestCore();
                if(core == null) return fail("no core");
                if(u.stack.amount <= 0 || u.item() != item){
                    if(!u.within(core, itemTransferRange * 0.9f)){
                        jobMove(core.x, core.y, itemTransferRange * 0.5f);
                        return false;
                    }
                    if(!handsFree(u, item, this)) return stuck != null && fail(stuck);
                    if(!Gate.pass(false)) return false;
                    asked(u);
                    if(core.items.get(item) <= 0) return fail("the core has no " + item.name);
                    Call.requestItem(player, core, item, u.maxAccepted(item));
                    return false;
                }
                Building to = targets.min(b -> b.dst2(u));
                if(!u.within(to, itemTransferRange * 0.9f)){
                    jobMove(to.x, to.y, itemTransferRange * 0.5f);
                    return false;
                }
                if(depositWait > 0 || !Gate.pass(false)) return false;
                asked(u);
                carried(u, to);
                Call.transferInventory(player, to);
                depositWait = state.rules.itemDepositCooldown;
                fed++;
                age = since = 0;
                return false;
            }
        };
    }

    static boolean fail(String why){
        String n = jobs.size > 0 ? jobs.first().name : "job";
        lastFail = n + ": " + why;
        Ctl.note(lastFail);
        //what was to be delivered with it was never fetched
        if(n.startsWith("take ")) while(jobs.size > 1 && jobs.get(1).name.startsWith("put ")) jobs.remove(1);
        return true;
    }

    // ---- standing orders survive a save ----

    static final String ordersTag = "claude-control-orders";

    static void remember(){
        StringBuilder o = new StringBuilder();
        if(digItem != null) o.append("dig ").append(digItem.name).append(';');
        for(var e : supplies) if(e.key.isValid()) o.append("supply ").append(e.key.tile.x).append(',').append(e.key.tile.y).append(' ').append(e.value.toString(" ", i -> i.name)).append(';');
        if(o.length() == 0) state.rules.tags.remove(ordersTag);
        else state.rules.tags.put(ordersTag, o.toString());
    }

    static String recall(){
        String o = net.active() ? null : state.rules.tags.get(ordersTag);
        if(o == null || o.isEmpty()) return "";
        StringBuilder done = new StringBuilder();
        for(String l : o.split(";")){
            String[] w = l.trim().split(" ");
            try{
                //only these two are ever read from a save, a map file can't make the mod do anything else
                if(w[0].equals("dig") && w.length == 2){
                    digItem = content.item(w[1]);
                    digTile = null;
                }else if(w[0].equals("supply") && w.length > 2){
                    int[] p = Cmd.pos(w[1]);
                    Building b = world.build(p[0], p[1]);
                    if(b == null || b.team != player.team()) continue;
                    Seq<Item> k = new Seq<>();
                    for(int i = 2; i < w.length; i++) if(content.item(w[i]) != null) k.add(content.item(w[i]));
                    supplies.put(b, k);
                }else continue;
                done.append(done.length() == 0 ? "" : ", ").append(l.trim());
            }catch(CmdError ignored){
            }
        }
        return done.toString();
    }
}
