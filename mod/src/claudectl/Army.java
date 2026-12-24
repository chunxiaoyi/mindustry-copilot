package claudectl;

import arc.*;
import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * Leads everything that can fight. At home the fighters stand together near our turrets, meet what comes and go back.
 * Away they gather, travel and strike as one group, and come home when it goes wrong. Nobody goes alone.
 */
public class Army extends Algo{
    public static Army instance;
    /** says something to the people in the match; the log takes it while nobody is connected here */
    public static @Nullable Cons<String> say;

    enum Phase{guard, announce, gather, march, strike}

    /** share of the group's health that has to be left at the end, by prediction, before anybody leaves */
    private static final float wantAuto = 0.5f, wantAttack = 0.3f, wantSwarm = 0.25f;
    /** tiles around our buildings that are defended */
    private static final int reachMine = 22, reachDefend = 10;
    /** how much stronger a group has to be before it tries a place again where one failed */
    private static final float stronger = 1.4f;

    String mode;
    private String by = "default";
    /** what a person pointed at, null for the best there is */
    private @Nullable Vec2 goal;
    private String before = "mine";
    private final Front front = new Front();

    // the fight at home
    private final IntIntMap aims = new IntIntMap();
    private final Seq<Unit> foes = new Seq<>();
    private boolean fighting;
    private double lookedAt, hitAt, fightAt, quietAt = -1, thoughtAt, aimedAt;
    private int fightLost, fightUnits;
    private String stand = "";
    private @Nullable Vec2 post;
    private String postKey = "", postWhy = "";

    // the way out
    private static class Plan{
        Building target;
        Fight.Odds odds;
        /** the prediction, corrected by how far off the last ones were */
        float left;
        /** by layer: ground 0, water 1, air 2 */
        @SuppressWarnings("unchecked") final Seq<Vec2>[] way = new Seq[3];
        final Vec2[] stage = new Vec2[3];
        final Seq<Unit> units = new Seq<>();
    }

    /** Fits a group out before it leaves, for example with something that blows up. */
    public interface Loader{
        /** asked every round while they gather; they leave when it says yes or their time is up */
        boolean ready(Seq<Unit> group, Building target);

        /** the attack is off or over: whatever they still carry goes back */
        void cancel(Seq<Unit> group);
    }

    static @Nullable Loader loader;

    private static class Failed{
        float x, y, power;
    }

    private Phase phase = Phase.guard;
    private final IntSet squad = new IntSet();
    private @Nullable Plan plan;
    private final Seq<Building> todo = new Seq<>();
    private @Nullable Plan best;
    private String bestWhy = "";
    private double scoutAt, phaseAt, sortieAt = -1e9, grewAt = -1e9, leaveAt, holdUntil = -1, swarmAsked = -1e9;
    private int sure, start, crowd;
    private float looked, startHealth, strikeHealth, targetHealth;
    private int bad;
    /** losses in the last strikes against what was predicted */
    private float rough = 1.1f;
    private boolean swarm, forced;
    private double postAt;
    private final Seq<Failed> failed = new Seq<>();
    private final Seq<Building> guns = new Seq<>();
    private double gunsAt = -1e9;
    private final boolean[] sent = new boolean[3];
    private final IntMap<Vec3> tracks = new IntMap<>();
    private final IntSet stuck = new IntSet();

    Army(){
        super("army", 30, "leads the fighters: guards the base as one group, attacks only together and only when it pays");
        instance = this;
        mode = Core.settings.getString("claudectl-army-mode", "mine");
    }

    // ---- what people and other classes say ----

    /** @param mode mine, defend, attack or auto · @param target world units, only for attack */
    public String mode(String mode, @Nullable Vec2 target, String who){
        if(!Seq.with("mine", "defend", "attack", "auto").contains(mode)) return "army has no mode " + mode + ", there are: mine, defend, attack, auto";
        if(mode.equals("attack") && target != null && aimAt(target) == null) return "there is no enemy building near " + tiles(target.x, target.y);
        boolean change = !mode.equals(this.mode) || target != null || goal != null;
        if(change && phase != Phase.guard) comeHome(mode + " was ordered by " + who, false);
        if(mode.equals("attack") && target != null && !this.mode.equals("attack")) before = this.mode;
        this.mode = mode;
        by = who;
        goal = mode.equals("attack") ? target : null;
        holdUntil = -1;
        fresh();
        //somebody who names the place knows that it failed before
        if(target != null) failed.removeAll(f -> Mathf.dst(f.x, f.y, target.x, target.y) < 25 * 8f);
        Core.settings.put("claudectl-army-mode", target == null ? mode : before);
        if(change) Auto.log(name, who + " set the mode", mode + (target == null ? "" : " " + tiles(target.x, target.y)));
        return "army: " + mode + (target == null ? "" : " " + tiles(target.x, target.y)) + (Auto.on && on ? "" : ", but it is switched off, see: auto on");
    }

    /** Everything that can fight goes now, over the best way, for the nearest enemy core or the given place. A second call within a minute goes in spite of bad odds. */
    public String swarm(@Nullable Vec2 target, String who){
        if(!Auto.on || !on) return Talk.tr("带兵的开关没开", "the army is switched off, see: auto on");
        Seq<Unit> l = fighters();
        if(l.isEmpty() || front.rally == null) return Talk.tr("没有能打的兵", "there is nobody who could fight");
        Building b = target == null ? enemyCore() : aimAt(target);
        if(b == null) return target == null ? Talk.tr("没有敌方核心可打", "there is no enemy core to go for") : "there is no enemy building near " + tiles(target.x, target.y);
        Plan p = plan(l, b);
        if(p == null) return Talk.tr("我们的兵到不了 ", "nobody of ours gets to ") + place(b);
        boolean poor = p.left <= 0f || p.left < want(b);
        if(poor && state.tick - swarmAsked > 3600){
            swarmAsked = state.tick;
return Talk.tr("算下来打不过：" + troops(p.units) + " 打 " + place(b) + "，" + (p.left > 0 ? "估计只剩 " + Math.round(p.left * 100) + "% 血" : "会全没") + "。一分钟内再喊一次就真冲", "that looks bad: " + troops(p.units) + " against " + place(b) + ", " + odds(p) + ". Say it again within a minute and they go anyway");
        }
        swarmAsked = -1e9;
        if(phase != Phase.guard) comeHome(who + " called for the swarm", false);
        swarm = true;
        forced = poor;
        gather(p, "swarm for " + who + (poor ? ", in spite of bad odds" : ""), 20 * 60);
        return Talk.tr("SWARM！" + troops(p.units) + " 集合，冲 " + place(b), "swarm: " + troops(p.units) + " go for " + place(b) + ", " + odds(p));
    }

    /** Nobody attacks any more, everybody comes home. */
    public String stopAll(){
        boolean out = phase != Phase.guard;
        if(out) comeHome("somebody said stop", false);
        if(mode.equals("attack")) mode("mine", null, by);
        if(mode.equals("auto")) holdUntil = state.tick + 5 * 3600;
        return (out ? "the group comes home" : "nobody is attacking") + (mode.equals("auto") ? ", no attack for five minutes" : "");
    }

    @Override
    public String set(String words){
        String[] w = words.trim().split("\\s+");
        int i = w[0].equals("mode") ? 1 : 0;
        if(i >= w.length) return "mode " + mode + ". There are: mine, defend, attack [x,y], auto. Also: swarm [x,y] | stop | where";
        Vec2 to = null;
        if(i + 1 < w.length && (w[i].equals("attack") || w[i].equals("swarm"))){
            int[] p = Cmd.pos(w[i + 1]);
            to = new Vec2(p[0] * 8f, p[1] * 8f);
        }
        return switch(w[i]){
            case "swarm" -> swarm(to, "command");
            case "stop" -> stopAll();
            case "where" -> front.text();
            case "mine", "defend", "attack", "auto" -> mode(w[i], to, "command");
            default -> null;
        };
    }

    // ---- rounds ----

    @Override
    public void reset(){
        front.reset();
        aims.clear();
        squad.clear();
        failed.clear();
        guns.clear();
        rough = 1.1f;
        phase = Phase.guard;
        plan = null;
        goal = null;
        post = null;
        fighting = swarm = forced = false;
        quietAt = -1;
        gunsAt = sortieAt = swarmAsked = grewAt = -1e9;
        crowd = 0;
        holdUntil = -1;
        stand = "";
        fresh();
    }

    @Override
    public void stop(){
        //their orders outlive the release, so they get a last one that is safe
        if(front.rally != null) stand(Herd.held(name));
        squad.clear();
        phase = Phase.guard;
        Herd.releaseAll(name);
    }

    @Override
    public void run(Board board){
        Seq<Unit> all = fighters();
        front.tick(all.size);
        if(front.rally == null) return;
        boolean out = phase == Phase.march || phase == Phase.strike;
        for(Unit u : all) Herd.claim(u, name, Herd.ARMY, !squad.contains(u.id) ? "guard" : phase == Phase.strike ? "strike" : phase == Phase.march ? "on the way" : "gather");
        Seq<Unit> away = all.select(u -> squad.contains(u.id));
        Seq<Unit> home = out ? all.select(u -> !squad.contains(u.id)) : all;
        if(state.tick - gunsAt > 300){
            gunsAt = state.tick;
            guns.clear();
            for(var d : state.teams.active) if(enemy(d.team)) for(Building b : d.buildings) if(b.block instanceof Turret) guns.add(b);
        }
        guardPost(board);
        threats();
        guard(home);
        if(out && foes.any() && needed(home, away)) comeHome("the base needs them", false);
        else campaign(all, away);
    }

    /** Defending and attacking takes everybody; otherwise small carriers belong to those who deliver. */
    boolean callsAll(){
        return Auto.runs(name) && (mode.equals("defend") || mode.equals("attack"));
    }

    private Seq<Unit> fighters(){
        boolean lend = !callsAll() && !swarm && Auto.runs("haul");
        if(lend) for(Unit u : Herd.held(name)) if(Haul.carrier(u.type)) Herd.release(u, name);
        return player.team().data().units.select(u -> fights(u.type) && !(lend && Haul.carrier(u.type)) && Herd.free(u, name, Herd.ARMY));
    }

    /** Real weapons. Flying builders and healers carry some too, but are worth more alive. */
    static boolean fights(UnitType t){
        return t.canAttack && t.estimateDps() >= 3f && !(t.flying && t.buildSpeed > 0) && t.playerControllable;
    }

    /** Drops bombs while it flies over something, and can do nothing else. */
    static boolean bomber(UnitType t){
        return t.circleTarget && !t.targetAir;
    }

    private static boolean enemy(Team t){
        return t != player.team() && t != Team.derelict;
    }

    private static int layer(UnitType t){
        return t.flying ? 2 : t.naval ? 1 : 0;
    }

    // ---- home ----

    private void threats(){
        foes.clear();
        int reach = mode.equals("defend") ? reachDefend : reachMine;
        for(Unit u : Groups.unit){
            Slice.breathe();
            if(!enemy(u.team) || !u.isValid() || u.type.estimateDps() <= 0 || !u.targetable(player.team()) || u.inFogTo(player.team())) continue;
            float a = front.away(u.x, u.y) * 8f, r = u.range();
            if(a > reach * 8f + r) continue;
            //somebody who stays at home beside their own turrets is no threat
            if(a > r + 32f && guns.contains(g -> g.within(u, ((Turret)g.block).range) && Fight.dps(g) > 0)) continue;
            foes.add(u);
            front.seen(u);
        }
    }

    private boolean hits(Unit u){
        return front.away(u.x, u.y) * 8f <= u.range() + 8f;
    }

    /** The lower, the more it matters. */
    private float pressing(Unit u){
        CoreBuild c = state.teams.closestCore(u.x, u.y, player.team());
        return (c == null ? 0 : u.dst(c) / 8f) - (hits(u) ? 40f : 0f);
    }

    private void guardPost(Board board){
        Board.Need top = null;
        for(Board.Need n : board.all(Board.Kind.GUARD)) if(top == null && board.urgency(n) >= 50 && front.away(n.x * 8f, n.y * 8f) <= 40) top = n;
        if(top == null){
            post = null;
            postKey = "";
            return;
        }
        top.taken = name;
        //the trouble moves about; the guard follows when it is far off, not at every step
        if(post != null && top.key.equals(postKey) && Mathf.dst(post.x, post.y, top.x * 8f, top.y * 8f) < 25 * 8f && state.tick - postAt < 3600) return;
        postKey = top.key;
        postAt = state.tick;
        post = front.room(top.x, top.y, 12, player.team().core());
        postWhy = top.what;
        if(post != null) Auto.log(name, "needed at " + top, "the guard stands at " + tiles(post.x, post.y));
    }

    private Vec2 rally(){
        return post != null ? post : front.rally;
    }

    private void guard(Seq<Unit> l){
        if(foes.isEmpty()){
            if(quietAt < 0) quietAt = state.tick;
            if(fighting && state.tick - quietAt > 180){
                fighting = false;
                stand = "";
                aims.clear();
                int lost = Watch.losses.count(x -> x.at >= fightAt);
                Auto.log(name, "fight over after " + (int)((quietAt - fightAt) / 60) + " s", fightLost + " of ours killed, " + lost + " buildings lost, back to the rally place");
            }
            if(!fighting) stand(l);
            return;
        }
        quietAt = -1;
        if(l.isEmpty()) return;
        if(!fighting){
            fighting = true;
            fightAt = state.tick;
            fightLost = 0;
            fightUnits = l.size;
        }else{
            fightLost += Math.max(0, fightUnits - l.size);
            fightUnits = l.size;
        }
        defend(l);
    }

    private void defend(Seq<Unit> l){
        Unit first = foes.min(this::pressing);
        Seq<Unit> here = foes.select(u -> u.within(first, 25 * 8f));
        Vec2 at = post != null ? post : front.against(first.x, first.y, first.isFlying()), c = centre(l);
        //whoever is far off joins the others first
        Seq<Unit> late = l.select(u -> !u.within(at, 25 * 8f) && !u.within(c, 25 * 8f) && !u.within(first, 25 * 8f));
        Seq<Unit> in = l.select(u -> !late.contains(u) && !bomber(u.type));
        late.addAll(l.select(u -> bomber(u.type) && !late.contains(u)));
        stand(late);
        if(in.isEmpty()) return;
        if(stand.isEmpty() || state.tick - thoughtAt > (stand.equals("meet") ? 180 : 90)){
            thoughtAt = state.tick;
            Vec2 mid = centre(in);
            //somebody who comes anyway is met where the turrets help, not halfway
            boolean hit = here.contains(this::hits), close = here.contains(u -> u.within(mid, u.range() + 7 * 8f) || front.away(u.x, u.y) <= 4);
            if(!hit) hitAt = state.tick;
            Vec2 deep = back(at);
            String was = stand;
            Fight.Odds o = null;
            //the prediction plays the fight through, so it is only asked when the answer isn't plain
            float ratio = power(in) / Math.max(1f, power(here));
            if(close) stand = "meet";
            else if(ratio > 2.5f) stand = first.isFlying() || state.tick - hitAt > 600 ? "meet" : "wait";
            else{
                boolean out = first.isFlying() || state.tick - hitAt > 600;
                if(out) o = Fight.meet(in, here, first.x, first.y);
                if(out && o.win && o.left >= 0.5f) stand = "meet";
                else{
                    o = Fight.meet(in, here, at.x, at.y);
                    stand = "wait";
                    if(!o.win){
                        Fight.Odds d = Fight.meet(in, here, deep.x, deep.y);
                        if(d.left > o.left + 0.1f){
                            stand = "back";
                            o = d;
                        }
                    }
                }
            }
            if(!stand.equals(was)){
                if(was.isEmpty() || stand.equals("back")) Auto.log(name, here.size + " enemies (" + Ctl.counts(kinds(here)) + ") at " + tiles(first.x, first.y) + (hit ? ", they shoot at us" : "") + ", " + (o != null ? o.why : "we are " + Strings.autoFixed(ratio, 1) + " times as strong"),
                    in.size + (stand.equals("meet") ? " go to meet them" : (stand.equals("wait") ? " wait for them at " : " fall back to the turrets at ") + (stand.equals("wait") ? tiles(at.x, at.y) : tiles(deep.x, deep.y))));
            }
        }
        if(stand.equals("meet")) engage(in, foes);
        else stand(in, stand.equals("back") ? back(at) : at);
    }

    /** Two thirds of the way to the core, where other turrets may help. */
    private Vec2 back(Vec2 at){
        CoreBuild core = player.team().core();
        return new Vec2(Mathf.lerp(at.x, core.x, 0.6f), Mathf.lerp(at.y, core.y, 0.6f));
    }

    /** Everybody to one place, the rally place if none is given, each kind of movement by itself. */
    private void stand(Seq<Unit> l){
        stand(l, rally());
    }

    private void stand(Seq<Unit> l, Vec2 at){
        byLayer(l, (k, w) -> {
            Vec2 to = k == 1 ? water(w, at) : at;
            if(to != null) Herd.move(w, to.x, to.y);
        });
    }

    /** Ships can't stand on land: they stay on the water where they are unless the place is one. */
    private @Nullable Vec2 water(Seq<Unit> l, Vec2 at){
        var t = world.tileWorld(at.x, at.y);
        return t != null && t.floor().isLiquid ? at : null;
    }

    private static void byLayer(Seq<Unit> l, Cons2<Integer, Seq<Unit>> each){
        for(int k = 0; k < 3; k++){
            int q = k;
            Seq<Unit> w = l.select(u -> layer(u.type) == q);
            if(w.any()) each.get(k, w);
        }
    }

    // ---- who shoots at whom ----

    private static final IntFloatMap hurts = new IntFloatMap();

    /** Damage per second against this one, its armour taken off. */
    private static float hurts(UnitType t, Unit e){
        int k = t.id << 12 | e.type.id;
        float s = hurts.get(k, -1f);
        if(s >= 0) return s;
        s = 0;
        for(Weapon w : t.weapons){
            Slice.breathe();
            if(w.bullet == null || !(e.isFlying() ? w.bullet.collidesAir : w.bullet.collidesGround)) continue;
            float d = Math.max(1f, w.bullet.damage + w.bullet.splashDamage);
            s += w.dps() * Math.max(minArmorDamage, (d - e.type.armor) / d);
        }
        hurts.put(k, s);
        return s;
    }

    /** Fire on what matters most, no more guns on one than it takes. A target is kept until it is gone, looked at again every five seconds. */
    private void engage(Seq<Unit> l, Seq<Unit> all){
        boolean again = state.tick - aimedAt > 300;
        if(again) aimedAt = state.tick;
        int n = all.size;
        IntIntMap index = new IntIntMap();
        float[] hp = new float[n], worth = new float[n], fire = new float[n];
        boolean flak = false;
        for(int i = 0; i < n; i++){
            Unit f = all.get(i);
            index.put(f.id, i);
            hp[i] = f.health + f.shield;
            worth[i] = (f.type.estimateDps() + 5f) * (hits(f) ? 2f : 1f);
            flak |= !f.isFlying() && f.type.targetAir;
        }
        ObjectMap<Unit, Seq<Unit>> on = new OrderedMap<>();
        Seq<Unit> free = new Seq<>(), none = new Seq<>();
        for(Unit u : l){
            Slice.breathe();
            int i = again ? -1 : index.get(aims.get(u.id, -1), -1);
            if(i < 0) free.add(u);
            else{
                on.get(all.get(i), Seq::new).add(u);
                fire[i] += hurts(u.type, all.get(i));
            }
        }
        for(Unit u : free){
            Slice.breathe();
            int top = -1, had = aims.get(u.id, -1);
            float most = 0, step = 1f / Math.max(0.1f, u.type.speed * 60f), range = u.range();
            boolean light = flak && u.type.flying && u.type.health < 200;
            for(int i = 0; i < n; i++){
                Unit f = all.get(i);
                float d = hurts(u.type, f);
                if(d <= 0 || light && !f.isFlying() || !u.canTarget(f)) continue;
                float w = worth[i] / (0.5f + Math.max(0f, u.dst(f) - range) * step + hp[i] / (d * l.size));
                if(fire[i] * 3f >= hp[i]) w *= 0.15f;
                if(had == f.id) w *= 1.5f;
                if(w > most){
                    most = w;
                    top = i;
                }
            }
            if(top < 0){
                aims.remove(u.id);
                none.add(u);
                continue;
            }
            Unit f = all.get(top);
            aims.put(u.id, f.id);
            on.get(f, Seq::new).add(u);
            fire[top] += hurts(u.type, f);
        }
        for(var e : on) Herd.attack(e.value, null, e.key);
        if(none.any()){
            if(phase == Phase.strike && squad.contains(none.first().id)) byLayer(none, (k, w) -> Herd.attack(w, null, plan.target));
            else if(!squad.contains(none.first().id) || phase == Phase.guard) stand(none);
        }
    }

    // ---- away ----

    private void fresh(){
        todo.clear();
        best = null;
        sure = 0;
        scoutAt = 0;
        looked = 0;
        bestWhy = "";
    }

    private @Nullable Building enemyCore(){
        Vec2 at = rally();
        Building b = null;
        for(var d : state.teams.active) if(enemy(d.team)) for(CoreBuild c : d.cores) if(b == null || c.dst2(at) < b.dst2(at)) b = c;
        return b;
    }

    private static @Nullable Building aimAt(Vec2 p){
        Building b = null;
        for(var d : state.teams.active) if(enemy(d.team)){
            Building x = Units.closestBuilding(d.team, p.x, p.y, 12 * 8f, q -> true);
            if(x != null && (b == null || x.dst2(p) < b.dst2(p))) b = x;
        }
        return b;
    }

    /** The whole way for everybody who can go there, and what comes of it. Null when nobody can. */
    private @Nullable Plan plan(Seq<Unit> l, Building target){
        Plan p = new Plan();
        p.target = target;
        int[] main = {-1};
        float[] most = {0};
        byLayer(l.select(u -> u.type.targetGround), (k, w) -> {
            Vec2 c = centre(w);
            Seq<Vec2> way = Fight.route(main(w), c.x, c.y, target.x, target.y);
            if(way == null) return;
            p.way[k] = way;
            p.units.addAll(w);
            float hp = w.sumf(Healthc::health);
            if(hp > most[0]){
                most[0] = hp;
                main[0] = k;
            }
        });
        //this thinks in bites, and the game goes on in between: they may all have died
        if(p.units.isEmpty() || most[0] <= 0f || !p.units.contains(u -> layer(u.type) == main[0])) return null;
        UnitType first = main(p.units.select(u -> layer(u.type) == main[0]));
        p.units.sort(u -> u.type == first ? 0 : 1);
        p.odds = Fight.strike(p.units, p.way[main[0]], target);
        p.left = p.odds.win || last(target) && p.odds.left > 0f ? Mathf.clamp(1f - (1f - p.odds.left) * rough) : 0f;
        return p;
    }

    /** Looks at one possible target per round, and decides when all were looked at. */
    private void scout(Seq<Unit> all){
        if(todo.any()){
            Building b = todo.pop();
            Plan p = b.isValid() ? plan(all, b) : null;
            if(p != null && (best == null || score(p) > score(best))) best = p;
            if(todo.any()) return;
            if(best != null) decide(best, all);
            best = null;
            looked = power(all);
            scoutAt = state.tick + (sure > 0 ? 60 : 300);
            return;
        }
        if(state.tick < scoutAt) return;
        Building to = goal != null ? aimAt(goal) : enemyCore();
        if(goal != null && to == null){
            Auto.log(name, "nothing left at " + tiles(goal.x, goal.y), "back to " + before);
            mode(before, null, by);
            return;
        }
        if(mode.equals("auto") && (state.tick < holdUntil || state.tick - sortieAt < 3600)){
            bestWhy = state.tick < holdUntil ? "told to stop, no attack for " + (int)((holdUntil - state.tick) / 60) + " s" : "resting after the last attack";
            return;
        }
        //the same group in front of the same enemies gets the same answer
        if(sure == 0 && Math.abs(power(all) - looked) < looked * 0.1f && state.tick < scoutAt + 900) return;
        //the goal, what covers it, and what stands closest to us
        Vec2 at = rally();
        if(to != null) todo.add(to);
        Seq<Building> cover = to == null ? new Seq<>() : guns.select(g -> g.isValid() && g.within(to, ((Turret)g.block).range + 16f));
        cover.sort(g -> g.dst2(at));
        for(int i = 0; i < Math.min(8, cover.size); i++) todo.add(cover.get(i));
        if(goal == null){
            Seq<Building> near = guns.select(g -> g.isValid() && !cover.contains(g)).sort(g -> g.dst2(at));
            for(int i = 0; i < Math.min(5, near.size); i++) todo.add(near.get(i));
        }
        if(todo.isEmpty()) bestWhy = "there is no enemy building";
    }

    /** The goal itself when it can be had cheaply, otherwise first whatever costs least and covers it. */
    private float score(Plan p){
        boolean main = goal != null ? p.target == aimAt(goal) : p.target instanceof CoreBuild;
        //a turret that does much of the shooting is worth more than one that hardly matters
        float all = main ? 0f : guns.sumf(g -> g.isValid() && g.within(p.target, 25 * 8f) ? Fight.dps(g) : 0f), share = all <= 0 ? 0f : Fight.dps(p.target) / all;
        return (p.left > 0f ? 1f : 0f) + p.left + share * 0.5f + (main && p.left >= 0.7f ? 1f : main && p.left >= want(p.target) ? 0.3f : 0f) - (warned(p) ? 3f : 0f);
    }

    /** A group that wasn't clearly weaker failed there. */
    private boolean warned(Plan p){
        float w = power(p.units);
        return failed.contains(f -> Mathf.dst(f.x, f.y, p.target.x, p.target.y) < 25 * 8f && w < f.power * stronger);
    }

    static float power(Seq<Unit> l){
        return Mathf.sqrt(l.sumf(u -> u.health + u.shield) * l.sumf(u -> u.type.estimateDps()));
    }

    private void decide(Plan p, Seq<Unit> all){
        boolean auto = mode.equals("auto");
        float want = want(p.target);
        if(all.size > crowd) grewAt = state.tick;
        crowd = all.size;
        String no = p.units.size < 3 && !(p.units.sumf(Healthc::health) > 3000) ? "only " + p.units.size + " fighters"
            : warned(p) ? "a group like this one failed at " + tiles(p.target.x, p.target.y)
            : p.left <= 0f || p.left < want ? "no attack on " + label(p.target) + ", " + odds(p) : p.left < 0.85f && state.tick - grewAt < 3600 ? "more fighters are coming, waiting for them, now " + odds(p) + " at " + label(p.target) : null;
        if(no == null && auto && (quietAt < 0 || state.tick - quietAt < 1800)) no = "the base is not quiet long enough";
        bestWhy = no == null ? "" : no;
        if(no != null){
            sure = 0;
            return;
        }
        if(++sure < (auto ? 3 : 2)) return;
        sure = 0;
        if(auto){
            plan = p;
            enter(Phase.announce);
            leaveAt = state.tick + 15 * 60;
            tell(Talk.tr("15 秒后出击：" + troops(p.units) + "，打 " + place(p.target) + "，估计剩 " + Math.round(p.left * 100) + "% 血。不想打就喊停", "I attack " + place(p.target) + " in 15 seconds with " + troops(p.units) + ", " + odds(p) + ". Say stop to keep them here"));
            Auto.log(name, label(p.target) + ": " + odds(p) + ", " + p.odds.why, "announced an attack with " + p.units.size);
        }else gather(p, odds(p) + ", " + p.odds.why, 45 * 60);
    }

    private void enter(Phase to){
        phase = to;
        phaseAt = state.tick;
    }

    private void gather(Plan p, String saw, int limit){
        plan = p;
        squad.clear();
        for(Unit u : p.units) squad.add(u.id);
        enter(Phase.gather);
        leaveAt = state.tick + limit;
        Auto.log(name, saw, p.units.size + " gather at " + tiles(rally().x, rally().y) + " for " + label(p.target));
    }

    private float ring(int n){
        return 7 * 8f + 8f * Mathf.sqrt(n);
    }

    private void campaign(Seq<Unit> all, Seq<Unit> l){
        switch(phase){
            case guard -> {
                if(!mode.equals("attack") && !mode.equals("auto")) bestWhy = "";
                else if(mode.equals("auto") && Role.now == Role.KEEP) bestWhy = "no attack while everybody is away";
                else if(foes.isEmpty()) scout(all);
            }
            case announce -> {
                if(foes.any()) comeHome("enemies are at the base", false);
                else if(!plan.target.isValid()) comeHome("the target is gone", false);
                else if(Role.now == Role.KEEP) comeHome("everybody else is away", false);
                else if(state.tick >= leaveAt) gather(plan, "nobody objected", 45 * 60);
            }
            case gather -> {
                //whoever is needed at home is there anyway
                if(foes.any() && !swarm){
                    leaveAt += every;
                    return;
                }
                Vec2 at = rally();
                Seq<Unit> in = l.select(u -> u.within(at, ring(l.size)));
                if(l.isEmpty()) comeHome("nobody is left", false);
                else if(loader != null && state.tick < leaveAt && !loader.ready(l, plan.target)) return;
                else if(in.size >= l.size * 0.9f || state.tick >= leaveAt) depart(in);
            }
            case march -> march(l);
            case strike -> strike(l);
        }
    }

    private void depart(Seq<Unit> l){
        Plan p = l.isEmpty() || !plan.target.isValid() ? null : plan(l, plan.target);
        if(p == null || !forced && (p.left <= 0f || p.left < want(p.target) * 0.7f)){
            comeHome(p == null ? "the target is gone or out of reach" : "only " + l.size + " came together, " + odds(p), false);
            return;
        }
        setOut(p);
        Auto.log(name, l.size + " are together, " + odds(p), "they leave for " + label(p.target));
        tell(Talk.tr("出发：" + troops(p.units) + "，去打 " + place(p.target), troops(p.units) + " leave for " + place(p.target)));
    }

    private static boolean last(Building b){
        return state.rules.attackMode && b instanceof CoreBuild && state.teams.active.sum(d -> enemy(d.team) ? d.cores.size : 0) == 1;
    }

    /** The last enemy core ends the match, so it may cost more; something on the way there isn't worth half the group. */
    private float want(Building b){
        if(b != (goal != null ? aimAt(goal) : enemyCore()) && !swarm) return mode.equals("auto") ? wantAuto : 0.4f;
        float w = swarm ? wantSwarm : mode.equals("auto") ? wantAuto : wantAttack;
        return last(b) ? w * 0.6f : w;
    }

    private void setOut(Plan p){
        plan = p;
        squad.clear();
        for(Unit u : p.units) squad.add(u.id);
        byLayer(p.units, (k, w) -> {
            Vec2 c = centre(w);
            p.stage[k] = stage(main(w), c, p.way[k], k);
        });
        start = p.units.size;
        startHealth = p.units.sumf(Healthc::health);
        java.util.Arrays.fill(sent, false);
        tracks.clear();
        stuck.clear();
        enter(Phase.march);
        //nobody waits for ever for one that got stuck
        float[] eta = {0};
        byLayer(p.units, (k, w) -> eta[0] = Math.max(eta[0], eta(w, p, k)));
        leaveAt = state.tick + eta[0] * 1.6f + 20 * 60;
    }

    /** The last place on the way that nobody shoots at. */
    private Vec2 stage(UnitType t, Vec2 from, Seq<Vec2> way, int layer){
        Seq<Vec2> l = new Seq<>();
        l.add(from);
        l.addAll(way);
        Vec2 safe = null;
        for(int i = l.size - 1; i > 0; i--){
            Vec2 a = l.get(i), b = l.get(i - 1);
            int n = Math.max(1, (int)(a.dst(b) / 24f));
            for(int k = 0; k < n; k++){
                float x = Mathf.lerp(a.x, b.x, k / (float)n), y = Mathf.lerp(a.y, b.y, k / (float)n);
                if(Fight.danger(t, x, y) > 0){
                    safe = null;
                    continue;
                }
                if(layer == 0 && !front.stands((int)(x / 8), (int)(y / 8))) continue;
                //a little room, so that the front rank isn't in reach either
                if(safe == null) safe = new Vec2(x, y);
                else if(safe.dst(x, y) >= 32f) return new Vec2(x, y);
            }
        }
        return from.cpy();
    }

    /** Ticks until the slowest is at the stage. */
    private float eta(Seq<Unit> w, Plan p, int layer){
        Vec2 at = centre(w);
        float len = 0;
        for(Vec2 v : before(p.way[layer], at, p.stage[layer])){
            len += at.dst(v);
            at = v;
        }
        return ticks(w, len, layer);
    }

    private static float ticks(Seq<Unit> w, float way, int layer){
        return way * (layer == 2 ? 1f : 1.35f) / Math.max(0.05f, w.min(u -> u.type.speed).type.speed);
    }

    private boolean lossesOnTheWay(Seq<Unit> l){
        return !forced && l.sumf(Healthc::health) < startHealth * Math.min(0.7f, plan.left - 0.1f);
    }

    private void march(Seq<Unit> l){
        if(l.isEmpty()){
            fail("all lost on the way");
            return;
        }
        if(!plan.target.isValid()){
            done(l);
            return;
        }
        if(lossesOnTheWay(l)){
            fail("lost " + (int)(100 - 100 * l.sumf(Healthc::health) / startHealth) + "% of the health on the way");
            return;
        }
        if(meets(l)) return;
        float[] ground = {0};
        byLayer(l, (k, w) -> {
            if(k != 2) ground[0] = Math.max(ground[0], eta(w, plan, k));
        });
        int[] there = {0};
        byLayer(l, (k, w) -> {
            Vec2 to = plan.stage[k];
            there[0] += w.count(u -> u.within(to, ring(w.size)));
            //fast ones leave later, so that all get there together
            if(k == 2 && !sent[2] && ground[0] > eta(w, plan, 2) + 120f) return;
            sent[k] = true;
            Seq<Unit> held = w.select(u -> stuck(u, to, ring(w.size)));
            //somebody who can't get past a way point goes by the game's own path finding from there
            if(held.any()) Herd.move(held, to.x + 24f, to.y);
            held = w.select(u -> !stuck.contains(u.id));
            if(held.any()) Herd.move(held, before(plan.way[k], centre(w), to));
        });
        if(there[0] >= l.size * 0.9f || state.tick > leaveAt){
            Seq<Unit> in = l.select(u -> u.within(plan.stage[layer(u.type)], ring(l.size) * 1.5f));
            if(in.size < l.size * 0.5f && !forced){
                fail("only " + in.size + " of " + l.size + " got to " + tiles(plan.stage[layer(main(l))].x, plan.stage[layer(main(l))].y));
                return;
            }
            if(in.isEmpty()) in = l;
            attack(in);
        }
    }

    /** Whether it has been standing about for eight seconds on the way; that sticks until the group sets out again. */
    private boolean stuck(Unit u, Vec2 to, float ring){
        if(stuck.contains(u.id)) return true;
        Vec3 p = tracks.get(u.id);
        if(p == null || !u.within(p.x, p.y, 16f) || u.within(to, ring)) tracks.put(u.id, new Vec3(u.x, u.y, (float)(state.tick - phaseAt)));
        else if(state.tick - phaseAt - p.z > 480) return stuck.add(u.id);
        return false;
    }

    /** The way up to the stage, with few points on it: the game finds the way between them, and at each one a crowd can get stuck. */
    private Seq<Vec2> before(Seq<Vec2> way, Vec2 from, Vec2 stage){
        Seq<Vec2> l = new Seq<>();
        int at = 0, end = way.size - 1;
        for(int i = 1; i < way.size; i++){
            if(way.get(i).dst2(from) < way.get(at).dst2(from)) at = i;
            if(way.get(i).dst2(stage) < way.get(end).dst2(stage)) end = i;
        }
        Vec2 last = from;
        for(int i = at; i < end; i++){
            Vec2 p = way.get(i);
            if(p.dst(last) < 24 * 8f || p.dst(stage) < 16 * 8f) continue;
            l.add(open(p));
            last = p;
        }
        return l.add(stage);
    }

    /** The tile beside it with the most room around. */
    private Vec2 open(Vec2 p){
        int x = (int)(p.x / 8f), y = (int)(p.y / 8f), best = Integer.MIN_VALUE;
        Vec2 to = p;
        for(int dx = -4; dx <= 4; dx++) for(int dy = -4; dy <= 4; dy++){
            if(!front.stands(x + dx, y + dy)) continue;
            int n = -Math.max(Math.abs(dx), Math.abs(dy));
            for(Point2 d : Geometry.d8) for(int r = 1; r <= 3; r++) if(front.stands(x + dx + d.x * r, y + dy + d.y * r)) n += 2;
            if(n > best){
                best = n;
                to = new Vec2((x + dx) * 8f, (y + dy) * 8f);
            }
        }
        return to;
    }

    private void attack(Seq<Unit> in){
        Plan p = plan(in, plan.target);
        if(p == null || !forced && (p.left <= 0f || p.left < want(p.target) * 0.8f)){
            fail(p == null ? "no way to the target" : "in front of it the odds are worse, " + odds(p));
            return;
        }
        for(int k = 0; k < 3; k++) if(p.way[k] == null) p.way[k] = plan.way[k];
        plan = p;
        squad.clear();
        for(Unit u : p.units) squad.add(u.id);
        strikeHealth = p.units.sumf(Healthc::health);
        targetHealth = Math.max(1f, p.target.health);
        bad = 0;
        aims.clear();
        enter(Phase.strike);
        Auto.log(name, in.size + " stand before " + label(p.target) + ", " + odds(p) + ", " + p.odds.why, "strike");
    }

    private void strike(Seq<Unit> l){
        if(l.isEmpty()){
            fail("all lost");
            return;
        }
        if(!plan.target.isValid()){
            done(l);
            return;
        }
        float lost = 1f - l.sumf(Healthc::health) / strikeHealth, done = 1f - plan.target.health / targetHealth;
        if(!forced){
            //what the prediction allowed for is no reason to waste it halfway
            float said = 1f - plan.left;
            if(lost > Mathf.clamp(said + 0.1f, 0.4f, 0.65f) && done < 0.5f){
                fail((int)(lost * 100) + "% of the health is gone and the target still has " + (int)(100 - done * 100) + "%");
                return;
            }
            //once a second: how does it end from here on? Two bad answers in a row, because a single volley can look like that
            if(lost > 0.15f && done < 0.75f && state.tick - lookedAt >= 60){
                lookedAt = state.tick;
                Fight.Odds now = Fight.strike(l, null, plan.target);
                bad = now.left <= 0f ? bad + 1 : 0;
                if(bad >= 2){
                    fail((int)(lost * 100) + "% of the health for " + (int)(done * 100) + "% of the target, and " + now.why);
                    return;
                }
            }
        }
        float limit = Math.min(plan.odds.seconds * 3f, 180f) + 60f;
        if(state.tick - phaseAt > limit * 60f && done < 0.05f){
            fail("nobody gets at it");
            return;
        }
        if(meets(l)) return;
        byLayer(l, (k, w) -> Herd.attack(w, null, plan.target));
    }

    /** Enemy units beside the group come first, for those who can hit them. @return whether there were any */
    private boolean meets(Seq<Unit> l){
        Vec2 c = centre(l);
        Seq<Unit> near = new Seq<>();
        for(Unit u : Groups.unit){
            Slice.breathe();
            if(enemy(u.team) && u.isValid() && u.type.estimateDps() > 0 && u.targetable(player.team()) && !u.inFogTo(player.team()) && u.within(c, u.range() + 12 * 8f)) near.add(u);
        }
        if(near.isEmpty()) return false;
        if(near.sumf(u -> u.type.estimateDps()) < l.sumf(u -> u.type.estimateDps()) * 0.05f) return false;
        if(!forced){
            Fight.Odds o = Fight.meet(l, near, c.x, c.y);
            if(!o.win || o.left < 0.25f){
                fail("ran into " + Ctl.counts(kinds(near)) + ", " + o.why);
                return true;
            }
        }
        Seq<Unit> bombs = l.select(u -> bomber(u.type));
        engage(l.select(u -> !bomber(u.type)), near);
        if(phase == Phase.strike && bombs.any()) Herd.attack(bombs, null, plan.target);
        return true;
    }

    /** The target is down: the next one right away if they are still strong, otherwise home. */
    private void done(Seq<Unit> l){
        String what = "took down the target at " + tiles(plan.target.x, plan.target.y) + " with " + l.size + " of " + start + " alive";
        learn(l.sumf(Healthc::health));
        sortieAt = state.tick;
        Building to = goal != null ? aimAt(goal) : enemyCore();
        if(l.sumf(Healthc::health) > startHealth * 0.5f && to != null && foes.isEmpty() && !(goal != null && plan.target.within(goal, 24f))){
            Seq<Building> next = guns.select(g -> g.isValid() && g.within(to, ((Turret)g.block).range + 16f)).sort(g -> g.dst2(centre(l)));
            next.truncate(3);
            next.insert(0, to);
            Plan b = null;
            for(Building x : next){
                Slice.breathe();
                Plan p = plan(l, x);
                if(p != null && p.left >= (x == to ? 0.5f : 0.6f) && !warned(p) && (b == null || score(p) > score(b))) b = p;
            }
            if(b != null){
                Auto.log(name, what, "on to " + label(b.target) + ", " + odds(b));
                setOut(b);
                return;
            }
        }
        if(goal != null && plan.target.within(goal, 24f)){
            Vec2 g = goal;
            goal = null;
            mode = before;
            Auto.log(name, tiles(g.x, g.y) + " is done", "mode " + mode + " again");
        }
        tell(Talk.tr("拿下 " + tiles(plan.target.x, plan.target.y) + "，" + start + " 个回来 " + l.size + " 个", what));
        comeHome(what, false);
    }

    /** After a strike: were the losses what they were said to be? */
    private void learn(float health){
        if(phase != Phase.strike) return;
        float done = plan.target.isValid() ? 1f - plan.target.health / targetHealth : 1f, lost = 1f - health / strikeHealth, said = Math.max(0.03f, 1f - plan.odds.left) * Math.max(0.15f, done);
        rough = Mathf.clamp(Mathf.lerp(rough, Mathf.clamp(lost / said, 0.5f, 5f), 0.5f), 1f, 4f);
    }

    private void fail(String why){
        learn(player.team().data().units.sumf(u -> squad.contains(u.id) ? u.health : 0f));
        Failed f = new Failed();
        f.x = plan.target.x;
        f.y = plan.target.y;
        f.power = Math.max(1f, startHealth <= 0 ? 0 : power(plan.units));
        failed.add(f);
        tell(Talk.tr("打不动 " + place(plan.target) + "，先撤", "attack on " + place(plan.target) + " broken off: " + why));
        comeHome(why, true);
    }

    private void comeHome(String why, boolean lost){
        if(phase == Phase.march || phase == Phase.strike) sortieAt = state.tick;
        if(phase != Phase.guard) Auto.log(name, why, lost ? "attack broken off, everybody home" : phase == Phase.announce || phase == Phase.gather ? "no attack" : "everybody home");
        if(loader != null && plan != null) loader.cancel(player.team().data().units.select(u -> squad.contains(u.id)));
        squad.clear();
        aims.clear();
        plan = null;
        swarm = forced = false;
        enter(Phase.guard);
        fresh();
    }

    /** Whether the base can't hold without those who are away, and they would come in time. */
    private boolean needed(Seq<Unit> home, Seq<Unit> away){
        if(swarm || !foes.contains(this::hits)) return false;
        CoreBuild core = player.team().core();
        //a person sent them: only the core is a reason to call them back
        if(mode.equals("attack") && !(core.healthf() < 0.6f && foes.contains(u -> u.within(core, 30 * 8f)))) return false;
        if(plan.target.isValid() && phase == Phase.strike && plan.target.health < targetHealth * 0.25f) return false;
        if(away.isEmpty() || ticks(away, centre(away).dst(rally()), 0) > 90 * 60) return false;
        Unit first = foes.min(this::pressing);
        float guns = 0;
        for(Building b : player.team().data().buildings) if(b.block instanceof Turret t && b.within(first, t.range + 40f)) guns += Fight.dps(b);
        if(foes.sumf(u -> u.health + u.shield) < guns * 8f) return false;
        return home.isEmpty() || Fight.meet(home, foes, first.x, first.y).left < 0.4f;
    }

    // ---- words ----

    private static void tell(String s){
        if(say != null) say.get(s);
        else Log.info("[claude-control] army: @", s);
    }

    private static Vec2 centre(Seq<Unit> l){
        return new Vec2(l.sumf(u -> u.x) / Math.max(1, l.size), l.sumf(u -> u.y) / Math.max(1, l.size));
    }

    /** The kind that brings the most health. */
    private static UnitType main(Seq<Unit> l){
        ObjectFloatMap<UnitType> m = new ObjectFloatMap<>();
        for(Unit u : l) m.increment(u.type, 0f, u.health);
        return l.max(u -> m.get(u.type, 0f)).type;
    }

    private static ObjectIntMap<String> kinds(Seq<Unit> l){
        ObjectIntMap<String> m = new ObjectIntMap<>();
        for(Unit u : l) m.increment(u.type.name);
        return m;
    }

    private static String tiles(float x, float y){
        return (int)(x / 8f) + "," + (int)(y / 8f);
    }

    /** Names as players see them, for the chat. */
    private static String troops(Seq<Unit> l){
        ObjectIntMap<String> m = new ObjectIntMap<>();
        for(Unit u : l) m.increment(u.type.localizedName);
        return Ctl.counts(m);
    }

    private static String place(Building b){
        return b.block.localizedName + " " + tiles(b.x, b.y);
    }

    private static String label(Building b){
        return b.block.name + "@" + b.tile.x + "," + b.tile.y;
    }

    private static String odds(Plan p){
        return p.left > 0f ? "about " + Math.round(p.left * 100) + "% of the health left" : "it would be lost";
    }

    @Override
    public String line(){
        Seq<Unit> l = Herd.held(name);
        if(l.isEmpty()) return mode + ": no fighters";
        StringBuilder s = new StringBuilder(mode).append(by.equals("default") ? "" : " (" + by + ")").append(": ");
        Vec2 at = front.rally == null ? null : rally();
        Seq<Unit> home = l.select(u -> !squad.contains(u.id) || phase == Phase.gather);
        if(at == null) return s + "looking at the map";
        if(home.any()){
            s.append(Ctl.counts(kinds(home))).append(fighting ? stand.equals("meet") ? " fight " + foes.size + " enemies" : stand.equals("wait") ? " wait beside the turrets for " + foes.size + " enemies" : " fall back before " + foes.size + " enemies"
                : phase == Phase.gather ? " gather" : " guard").append(" at ").append(tiles(at.x, at.y)).append(" (").append(home.count(u -> u.within(at, ring(home.size)))).append(" there), ").append(post != null ? postWhy : front.why);
        }
        if(phase == Phase.march || phase == Phase.strike) s.append(home.any() ? "; " : "").append(Ctl.counts(kinds(l.select(u -> squad.contains(u.id))))).append(phase == Phase.march ? " on the way to " : " strike ").append(label(plan.target));
        else if(phase == Phase.announce) s.append("; attack on ").append(label(plan.target)).append(" in ").append((int)Math.max(0, (leaveAt - state.tick) / 60)).append(" s");
        else if(!bestWhy.isEmpty()) s.append("; ").append(bestWhy);
        return s.toString();
    }
}
