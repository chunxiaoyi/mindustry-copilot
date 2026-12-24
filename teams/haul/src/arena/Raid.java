package arena;

import arc.*;
import arc.files.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import claudectl.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.entities.bullet.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** The same units against the same real base, with and without something in their holds. */
public class Raid{
    final ObjectMap<String, String> o = new ObjectMap<>();
    final String line;
    Team en, me;

    Raid(String line){
        this.line = line;
        for(String p : line.trim().split("\\s+")){
            int e = p.indexOf('=');
            o.put(p.substring(0, e), p.substring(e + 1));
        }
    }

    int i(String k, int d){ return o.containsKey(k) ? Integer.parseInt(o.get(k)) : d; }
    String s(String k, String d){ return o.get(k, d); }

    static float worth(Block b){
        float v = 0;
        for(ItemStack q : b.requirements) v += q.amount * q.item.cost;
        return v;
    }

    /** what a unit costs with all its upgrades */
    static float cost(UnitType t){
        float best = Float.MAX_VALUE;
        for(Block b : content.blocks()){
            if(b instanceof mindustry.world.blocks.units.UnitFactory f) for(var p : f.plans) if(p.unit == t){
                float v = 0;
                for(ItemStack q : p.requirements) v += q.amount * q.item.cost;
                best = Math.min(best, v);
            }
            if(b instanceof mindustry.world.blocks.units.Reconstructor r) for(var u : r.upgrades) if(u[1] == t){
                float v = cost(u[0]);
                for(var c : r.consumers) if(c instanceof mindustry.world.consumers.ConsumeItems q) for(ItemStack z : q.items) v += z.amount * z.item.cost;
                best = Math.min(best, v);
            }
        }
        return best;
    }

    static float fire(Building b, boolean air){
        if(!(b instanceof TurretBuild t) || !(b.block instanceof Turret k) || (air ? !k.targetAir : !k.targetGround)) return 0;
        BulletType a = t.hasAmmo() ? t.peekAmmo() : null;
        if(a == null) return 0;
        return Math.min(3000, a.estimateDPS() * k.shoot.shots * 60f / k.reload * a.reloadMultiplier);
    }

    String go() throws Exception{
        logic.reset();
        long seed = i("seed", 1);
        Mathf.rand.setSeed(seed * 104729L + 7);
        String map = s("map", "");
        if(map.contains("save:")) mindustry.io.SaveIO.load(new Fi(map.substring(5)));
        else{
            mindustry.maps.Map m = mindustry.io.MapIO.createMap(Core.files.absolute(map), true);
            Rules r = m.applyRules(Gamemode.attack);
            world.loadMap(m, r);
            state.rules = r;
            logic.play();
        }
        Rules r = state.rules;
        r.waves = false;
        r.waveTimer = false;
        r.canGameOver = false;
        r.disableUnitCap = true;
        r.fog = false;
        me = r.defaultTeam;
        en = r.waveTeam;
        if(en.data().cores.isEmpty()) for(var t : state.teams.present) if(t.team != me && t.cores.any()) en = t.team;
        if(en.data().cores.isEmpty()) return line + " => no enemy core";
        state.set(mindustry.core.GameState.State.playing);
        //enemy factories make no units meanwhile, so that every run meets the same base
        boolean live = i("live", 0) == 1;
        if(!live) r.teams.get(en).unitBuildSpeedMultiplier = 0.0001f;
        for(int k = 0; k < i("warm", 10) * 60; k++) step();
        if(!live) for(Unit u : Groups.unit.copy(new Seq<>())) if(u.team == en) u.remove();

        UnitType type = content.unit(s("unit", "zenith"));
        Item item = s("item", "none").equals("none") ? null : content.item(s("item", "none"));
        float each = cost(type) + (item == null ? 0 : type.itemCapacity * item.cost);
        CoreBuild near = null, home = me.core();
        for(CoreBuild c : en.data().cores) if(near == null || home != null && c.dst2(home) < near.dst2(home)) near = c;
        int builds = en.data().buildings.size;
        ObjectMap<Building, Float> had = new ObjectMap<>();
        for(Building b : en.data().buildings) had.put(b, b.health);
        float coreHp = near.health;
        String no = item == null ? null : Blast.cant(me);
        if(no != null && i("force", 0) == 0) return line + " => stays home: " + no;
        if(s("mode", "").equals("again")) return again(type, home, had, builds);
        if(s("mode", "").equals("site")) return site(home, had, builds);
        if(s("mode", "").equals("mixed")) return mixed(type, home, had, builds);
        if(s("mode", "").equals("sortie")) return sortie(type, item, each, home, had, builds);
        String first = "";
        int spent = 0, sent = 0, wave = 0;
        Teamc target = near;
        for(; wave < i("waves", 1) && near.isValid(); wave++){
            target = near;
            String what = s("target", "core");
            long t0 = System.nanoTime();
            Blast.Fire map2 = new Blast.Fire(me, type);
            Vec2 from = home == null ? new Vec2(world.unitWidth() / 2f, world.unitHeight() / 2f) : new Vec2(home.x, home.y);
            Blast.Approach ap = null;
            Blast.Aim aim = null;
            if(what.equals("best")){
                aim = Blast.best(map2, type, item, from.x, from.y, me, i("n", 10), each);
                if(aim == null){
                    first += " [nothing worth it, plan ms " + (System.nanoTime() - t0) / 1000000 + "]";
                    break;
                }
                target = aim.target;
                ap = aim.way;
            }else if(what.equals("random")){
                Seq<Building> l = new Seq<>();
                for(Building b : en.data().buildings) if(Blast.inside(b.x, b.y)) l.add(b);
                arc.math.Rand rr = new arc.math.Rand(seed * 7919 + wave);
                //somewhere that is defended, but not hopeless
                for(int k = 0; k < 60; k++){
                    target = l.get(rr.random(l.size - 1));
                    ap = Blast.way(map2, type, map2.flood(from.x, from.y, type.speed), target.getX(), target.getY());
                    if(ap.fire > 500 && ap.fire < i("upto", 25000)) break;
                }
            }else if(!what.equals("core")){
                //densest worth within the reach of a blast; "guns" counts guns only
                float best = -1;
                Seq<Building> l = new Seq<>();
                for(Building b : en.data().buildings) if(what.equals("guns") ? b.block instanceof Turret : what.equals("value") || b.block.name.contains(what)) l.add(b);
                if(l.isEmpty()) return line + " => nothing like " + what;
                for(Building b : l){
                    float v = 0;
                    for(Building q : l) if(q.within(b, 50)) v += worth(q.block);
                    if(home != null) v /= 1f + b.dst(home) / 4000f;
                    if(v > best){
                        best = v;
                        target = b;
                    }
                }
            }
            Vec2 goal = new Vec2(target.getX(), target.getY());
            if(ap == null && i("route", 1) == 2){
                //the simple way: straight from home, wherever that leads
                ap = new Blast.Approach();
                float d = from.dst(goal), k = 0;
                for(; k < d; k += 16) if(map2.at(Mathf.lerp(from.x, goal.x, k / d), Mathf.lerp(from.y, goal.y, k / d)) > 0) break;
                k = Math.max(0, Math.min(k, d - 160) - 64);
                ap.x = Mathf.lerp(from.x, goal.x, k / d);
                ap.y = Mathf.lerp(from.y, goal.y, k / d);
                ap.fire = map2.line(ap.x, ap.y, goal.x, goal.y, type.speed);
            }
            if(ap == null) ap = i("route", 1) == 1 ? Blast.way(map2, type, map2.flood(from.x, from.y, type.speed), goal.x, goal.y) : Blast.approach(map2, type, goal.x, goal.y);
            float ms = (System.nanoTime() - t0) / 1e6f;
            int need = item == null ? 0 : Blast.need((Building)target, type, item, ap);
            int n = s("n", "").equals("mix") ? new int[]{5, 9, 14, 24}[(int)((wave + seed) % 4)] : s("n", "").equals("need") ? Math.min(60, Mathf.ceil(need * i("pct", 100) / 100f)) : o.containsKey("budget") ? Math.max(1, Math.round(i("budget", 1000) / each)) : aim != null ? Math.min(i("n", 10), aim.need + 1) : i("n", 10);
            if(i("mix", 0) == 1) return line + " => " + (int)ap.fire + " " + ap.path.size + " MIX" + mix(ap, goal, type);
            Seq<Unit> l = new Seq<>();
            float ang = Angles.angle(ap.x, ap.y, ap.path.any() ? ap.path.first().x : goal.x, ap.path.any() ? ap.path.first().y : goal.y);
            String form = s("form", "blob");
            for(int k = 0; k < n; k++){
                float x = ap.x, y = ap.y, g = type.hitSize * i("gap", 100) / 100f;
                if(form.equals("wide")){
                    x += Angles.trnsx(ang + 90, (k - (n - 1) / 2f) * g);
                    y += Angles.trnsy(ang + 90, (k - (n - 1) / 2f) * g);
                }else if(form.equals("col")){
                    x -= Angles.trnsx(ang, k * g);
                    y -= Angles.trnsy(ang, k * g);
                }else{
                    x += Angles.trnsx(k * 137.5f, Mathf.sqrt(k) * g * 0.9f);
                    y += Angles.trnsy(k * 137.5f, Mathf.sqrt(k) * g * 0.9f);
                }
                l.add(put(type, x, y, item));
            }
            sent += n;
            spent += each * n;
            if(o.containsKey("decoy")){
                String[] q = s("decoy", "").split(":");
                UnitType dt = content.unit(q[0]);
                int dn = Integer.parseInt(q[1]);
                //they start so that they come under fire "ahead" tiles before the others
                for(int k = 0; k < dn; k++){
                    float d = Mathf.sqrt(k) * dt.hitSize * 0.9f;
                    l.add(put(dt, ap.x + Angles.trnsx(k * 137.5f, d) + Angles.trnsx(ang, i("ahead", 0) * 8), ap.y + Angles.trnsy(k * 137.5f, d) + Angles.trnsy(ang, i("ahead", 0) * 8), null));
                }
                spent += cost(dt) * dn;
            }
            int t = 0, loadLeft = 0;
            float lossDist = 0;
            int there = 0;
            float[] parts = split(ap, goal, type);
            IntSet gone = new IntSet();
            int[] at = new int[l.size];
            boolean crash = s("mode", "attack").equals("crash");
            int first0 = n;
            for(int k = 0; k < l.size; k++) order(l.get(k), k < first0 || crash ? crash : true, ap, 0, goal, target);
            for(; t < i("limit", 90) * 60; t++){
                step();
                boolean any = false;
                for(int k = 0; k < l.size; k++){
                    Unit u = l.get(k);
                    if(u.isValid()){
                        if(k < n) any = true;
                        if(at[k] < ap.path.size && u.within(ap.path.get(at[k]), 48 + (k % 3) * 8)) order(u, k < first0 ? crash : true, ap, ++at[k], goal, target);
                    }else if(k < n && gone.add(u.id)){
                        lossDist += u.dst(goal) / 8;
                        if(u.within(goal, 32 + ((Building)target).block.size * 4)) there++;
                    }
                }
                if(!any && t > 30){
                    for(int k = 0; k < 120; k++) step();
                    break;
                }
                if(!crash && target instanceof Building b && !b.isValid()) break;
            }
            if(i("debug", 0) == 1){
                Blast.Fire now = new Blast.Fire(me, type);
                float f = 0, lx = ap.x, ly = ap.y;
                for(Vec2 q : ap.path){
                    f += now.line(lx, ly, q.x, q.y, type.speed);
                    lx = q.x;
                    ly = q.y;
                }
                f += now.line(lx, ly, goal.x, goal.y, type.speed);
                first += " {start " + (int)(ap.x / 8) + "," + (int)(ap.y / 8) + " path " + ap.path.toString(" ", q -> (int)(q.x / 8) + "," + (int)(q.y / 8)) + " goal " + (int)(goal.x / 8) + "," + (int)(goal.y / 8) + " fire afterwards " + (int)f + " mix" + mix(ap, goal, type) + " left at " + l.select(Unit::isValid).toString(" ", u -> (int)(u.x / 8) + "," + (int)(u.y / 8) + " " + (int)u.health) + "}";
            }
            if(i("say", 0) == 1 || wave == 0) first += " [" + ((Building)target).block.name + " fire " + (int)ap.fire + " wide " + (int)ap.wide + " need " + need + (aim == null ? "" : " value " + (int)aim.value + (aim.win ? " WIN" : "")) + " n " + n + " arrived " + (there + l.count(u -> u.isValid() && u.within(goal, 60))) + " parts " + (int)parts[0] + "/" + (int)parts[1] + "/" + (int)parts[2] + "/" + (int)parts[3] + " bends " + ap.path.size + " plan ms " + (int)ms + " t " + t / 60 + "s died at " + (gone.size == 0 ? "-" : (int)(lossDist / gone.size)) + (((Building)target).isValid() ? "" : " HIT") + "]";
            int left = l.count(Unit::isValid);
            for(Unit u : l) if(u.isValid()){
                spent -= cost(u.type) + (u.stack.amount == 0 ? 0 : u.stack.amount * u.item().cost);
                u.remove();
            }
            if(left > 0) first += " left " + left;
        }
        float lost = 0, hp = 0;
        int guns = 0, cnt = 0;
        for(var e : had){
            float now = e.key.isValid() ? e.key.health : 0;
            hp += Math.max(0, e.value - now);
            if(!e.key.isValid()){
                lost += worth(e.key.block);
                cnt++;
                if(e.key.block instanceof Turret) guns++;
            }
        }
        return line + " =>" + first + " | waves " + wave + " sent " + sent + " spent " + spent + " net " + (int)(lost - spent) + " worth " + (int)lost + " hp " + (int)hp + " buildings " + cnt + "/" + builds + " guns " + guns + " corehp " + (int)coreHp + " core " + (near.isValid() ? (int)(100 * near.healthf()) + "%" : "DOWN");
    }

    /**
     * n of the same units start together from the same place along the same way to the same target. Those with a hold full of
     * explosives go on to a place right on top of it, the others attack it. pct says how many of each. "ctrl" gives the divers' orders to
     * all, with the holds empty: what the load itself is worth. lead: the attackers leave so many seconds before the divers.
     */
    String again(UnitType type, CoreBuild home, ObjectMap<Building, Float> had, int builds) throws Exception{
        //as many as it takes for the best target, then the next lot, until they are used up or nothing pays any more
        Item item = content.item(s("load", "blast-compound"));
        int n = i("n", 24), waves = 0;
        float each = cost(type) + type.itemCapacity * item.cost, spent = 0;
        Vec2 from = home == null ? new Vec2(world.unitWidth() / 2f, world.unitHeight() / 2f) : new Vec2(home.x, home.y);
        String log = "";
        while(n > 0 && waves < 12){
            Blast.Aim aim = Blast.best(new Blast.Fire(me, type), type, item, from.x, from.y, me, Math.min(n, i("plan", 12)), each);
            if(aim == null) break;
            Vec2 goal = new Vec2(aim.target.x, aim.target.y);
            Seq<Unit> l = new Seq<>();
            int[] leg = new int[aim.need];
            for(int k = 0; k < aim.need; k++){
                float g = type.hitSize * 0.9f * Mathf.sqrt(k);
                l.add(put(type, aim.way.x + Angles.trnsx(k * 137.5f, g), aim.way.y + Angles.trnsy(k * 137.5f, g), item));
                order(l.peek(), true, aim.way, 0, goal, aim.target);
            }
            for(int t = 0; t < 60 * 60 && aim.target.isValid() && l.contains(Unit::isValid); t++){
                step();
                for(int k = 0; k < l.size; k++) if(l.get(k).isValid() && leg[k] < aim.way.path.size && l.get(k).within(aim.way.path.get(leg[k]), 56)) order(l.get(k), true, aim.way, ++leg[k], goal, aim.target);
            }
            log += " " + aim.target.block.name + (aim.target.isValid() ? "-" : "+") + aim.need;
            for(Unit u : l) if(u.isValid() && u.controller() instanceof CommandAI ai){
                ai.commandQueue.clear();
                ai.command(mindustry.ai.UnitCommand.moveCommand);
                ai.commandPosition(new Vec2(aim.way.x, aim.way.y));
            }
            for(int t = 0; t < 30 * 60 && l.contains(u -> u.isValid() && !u.within(aim.way.x, aim.way.y, 80)); t++) step();
            for(Unit u : l){
                if(u.isValid()){
                    if(u.stack.amount == 0) spent += type.itemCapacity * item.cost;
                    u.remove();
                }else{
                    n--;
                    spent += each;
                }
            }
            waves++;
            //the time it takes to load the next lot and to fly there
            for(int t = 0; t < 40 * 60; t++) step();
        }
        float lost = 0;
        int cnt = 0;
        for(var e : had) if(!e.key.isValid()){
            lost += worth(e.key.block);
            cnt++;
        }
        return line + " => waves " + waves + log + " left " + n + (waves > 0 ? " HIT" : "") + " | net " + (int)(lost - spent) + " worth " + (int)lost + " spent " + (int)spent + " buildings " + cnt + "/" + builds + " cores " + en.data().cores.size;
    }

    String mixed(UnitType type, CoreBuild home, ObjectMap<Building, Float> had, int builds) throws Exception{
        Item item = content.item(s("load", "blast-compound"));
        int n = i("n", 12), full = Math.round(n * i("pct", 50) / 100f), lead = i("lead", 0) * 60;
        boolean ctrl = i("ctrl", 0) == 1;
        Blast.Fire f = new Blast.Fire(me, type);
        Vec2 from = home == null ? new Vec2(world.unitWidth() / 2f, world.unitHeight() / 2f) : new Vec2(home.x, home.y);
        //one target for all variants: what all n of them, loaded, would go for
        Blast.Aim aim = Blast.best(f, type, item, from.x, from.y, me, i("plan", n), cost(type) + type.itemCapacity * item.cost);
        if(aim == null) return line + " => stays home";
        String at = s("at", "best");
        if(at.equals("core")){
            CoreBuild c = null;
            for(CoreBuild q : en.data().cores) if(c == null || q.dst2(from) < c.dst2(from)) c = q;
            aim = Blast.at(f, type, item, from.x, from.y, c, cost(type) + type.itemCapacity * item.cost);
        }
        if(s("k", "").equals("need")) full = Math.min(n, aim.need);
        if(i("solo", 0) == 1) n = full;
        Building target = aim.target;
        Vec2 goal = new Vec2(target.x, target.y);
        IntSeq order = new IntSeq();
        for(int k = 0; k < n; k++) order.add(k);
        order.shuffle();
        Seq<Unit> l = new Seq<>(), foes = new Seq<>();
        boolean[] dive = new boolean[n];
        int[] leg = new int[n];
        for(int k = 0; k < n; k++){
            dive[k] = order.indexOf(k) < full;
            float g = type.hitSize * 0.9f * Mathf.sqrt(k);
            l.add(put(type, aim.way.x + Angles.trnsx(k * 137.5f, g), aim.way.y + Angles.trnsy(k * 137.5f, g), dive[k] && !ctrl ? item : null));
        }
        for(Unit u : Groups.unit) if(u.team == en) foes.add(u);
        int air = foes.count(u -> u.isFlying()), t = 0, hit = -1, arrived = 0;
        int wait = Math.max(0, -lead), hold = Math.max(0, lead);
        for(; t < i("limit", 60) * 60; t++){
            for(int k = 0; k < n; k++){
                Unit u = l.get(k);
                if(!u.isValid()) continue;
                boolean go = dive[k] ? t >= hold : t >= wait;
                if(dive[k] ? t == hold : t == wait) order(u, dive[k], aim.way, 0, goal, target);
                else if(go && leg[k] < aim.way.path.size && u.within(aim.way.path.get(leg[k]), 56)) order(u, dive[k], aim.way, ++leg[k], goal, target);
            }
            step();
            if(!target.isValid()){
                hit = t / 60;
                break;
            }
            if(!l.contains(Unit::isValid)) break;
            if(t > hold && t > wait && !l.contains(u -> u.isValid() && !dive[l.indexOf(u)]) && !l.contains(u -> u.isValid() && !u.within(goal, 40)) && ctrl) break;
        }
        int then = l.count(Unit::isValid);
        //the way they came, home again; "stay" sends those without a load on to the next core for as long again
        if(s("then", "home").equals("next")){
            for(int k = 0; k < i("limit", 60) * 60 && l.contains(Unit::isValid); k++){
                if(k % 60 == 0){
                    for(Unit u : l) if(u.isValid() && u.stack.amount == 0 && u.controller() instanceof CommandAI ai && (ai.attackTarget == null || !(ai.attackTarget instanceof Building b) || !b.isValid())){
                        Building c = null;
                        for(CoreBuild q : en.data().cores) if(c == null || q.dst2(u) < c.dst2(u)) c = q;
                        if(c != null) ai.commandTarget(c);
                    }
                }
                step();
            }
        }
        Seq<Vec2> back = new Seq<>();
        for(int k = aim.way.path.size - 1; k >= 0; k--) back.add(aim.way.path.get(k));
        back.add(new Vec2(aim.way.x, aim.way.y));
        for(Unit u : l) if(u.isValid() && u.controller() instanceof CommandAI ai){
            ai.command(mindustry.ai.UnitCommand.moveCommand);
            ai.commandQueue.clear();
            ai.commandPosition(back.first());
            for(int k = 1; k < back.size; k++) ai.commandQueue(back.get(k));
        }
        for(int k = 0; k < 40 * 60; k++){
            step();
            if(!l.contains(u -> u.isValid() && !u.within(back.peek(), 80))) break;
        }
        float lost = 0, spent = 0, foe = 0;
        int cnt = 0;
        for(var e : had) if(!e.key.isValid()){
            lost += worth(e.key.block);
            cnt++;
        }
        for(int k = 0; k < n; k++){
            Unit u = l.get(k);
            if(!u.isValid()) spent += cost(type) + (dive[k] && !ctrl ? type.itemCapacity * item.cost : 0);
            else if(dive[k] && !ctrl && u.stack.amount == 0) spent += type.itemCapacity * item.cost;
        }
        for(Unit u : foes) if(!u.isValid()) foe += Math.min(1e6f, cost(u.type));
        return line + " => " + target.block.name + " value " + (int)aim.value + " need " + aim.need + " full " + full + "/" + n + (hit >= 0 ? " HIT t " + hit : " no t " + t / 60) + " left then " + then + " home " + l.count(Unit::isValid) + " foes " + foes.size + " air " + air + " | net " + (int)(lost - spent) + " worth " + (int)lost + " spent " + (int)spent + " buildings " + cnt + "/" + builds + " cores " + en.data().cores.size;
    }

    /** Where a reactor of ours may be put down, and what goes when it blows up there. */
    String site(CoreBuild home, ObjectMap<Building, Float> had, int builds) throws Exception{
        Block r = content.block(s("block", "thorium-reactor"));
        var g = (mindustry.world.blocks.power.PowerGenerator)r;
        if(!state.rules.reactorExplosions) return line + " => rule off: reactors don't explode";
        String rules = (state.rules.polygonCoreProtection ? "polygon" : "radius " + (int)(state.rules.enemyCoreBuildRadius / 8)) + (state.rules.placeRangeCheck ? " rangecheck" : "") + (state.rules.unitPayloadsExplode ? " PAYLOADS EXPLODE" : "") + (state.rules.unitPayloadUpdate ? " payloads update" : "");
        Seq<Object[]> l = new Seq<>();
        int ok = 0;
        for(int x = 2; x < world.width() - 2; x += 2) for(int y = 2; y < world.height() - 2; y += 2){
            if(!Blast.inside(x * 8, y * 8) || !Build.validPlace(r, me, x, y, 0, false)) continue;
            float[] v = {0};
            int fx = x, fy = y;
            mindustry.entities.Units.nearbyBuildings(x * 8f, y * 8f, g.explosionRadius * 8, b -> {
                if(b.team == en && b.health < g.explosionDamage * (1f - b.dst(fx * 8f, fy * 8f) / (g.explosionRadius * 8f))) v[0] += worth(b.block);
            });
            ok++;
            if(v[0] > 0) l.add(new Object[]{x, y, v[0]});
        }
        l.sort(q -> -(float)q[2]);
        Seq<Object[]> top = new Seq<>();
        for(Object[] q : l) if(top.size < 4 && !top.contains(z -> Mathf.dst((int)z[0], (int)z[1], (int)q[0], (int)q[1]) < 15)) top.add(q);
        UnitType t = content.unit(s("unit", "oct"));
        Blast.Fire f = new Blast.Fire(me, t);
        Vec2 from = home == null ? new Vec2(world.unitWidth() / 2f, world.unitHeight() / 2f) : new Vec2(home.x, home.y);
        var fl = f.flood(from.x, from.y, t.speed);
        StringBuilder o = new StringBuilder();
        for(Object[] q : top){
            int x = (int)q[0], y = (int)q[1];
            float was = 0, now = 0;
            int cnt = 0;
            for(var e : had) if(e.key.isValid()) was += worth(e.key.block);
            Building near = mindustry.entities.Units.closestBuilding(en, x * 8, y * 8, 1e5f, b -> b instanceof CoreBuild);
            float core = near == null ? 0 : near.dst(x * 8, y * 8) / 8, hp = near == null ? 0 : near.health;
            for(int k = 0; k < i("count", 1); k++){
                Tile at = world.tile(x, y);
                at.setBlock(r, me, 0);
                at.build.items.set(Items.thorium, r.itemCapacity);
                at.build.kill();
            }
            for(int k = 0; k < 120; k++) step();
            for(var e : had) if(e.key.isValid()) now += worth(e.key.block); else cnt++;
            o.append(" | ").append(x).append(',').append(y).append(" thought ").append((int)(float)q[2]).append(" got ").append((int)(was - now)).append(" gone ").append(cnt).append(" fire ").append((int)f.at(x * 8, y * 8)).append(" way ").append((int)fl.fire(x * 8, y * 8)).append(" core ").append((int)core).append(" -").append(near == null ? 0 : (int)(hp - near.health));
        }
        return line + " => " + rules + " sites " + ok + " with something " + l.size + " price " + (int)worth(r) + " builds " + builds + o;
    }

    /** The real thing from start to end: from standing about at home to the last one down or back. */
    String sortie(UnitType type, Item item, float each, CoreBuild home, ObjectMap<Building, Float> had, int builds) throws Exception{
        if(home == null) return line + " => no home";
        int n = i("n", 12);
        home.items.set(item, home.storageCapacity);
        int had0 = home.items.get(item);
        Haul.Manager.Post post = new Haul.Manager.Post();
        post.core = home;
        post.block = (mindustry.world.blocks.logic.LogicBlock)Blocks.microProcessor;
        if(!Haul.site(post, new Seq<>(), new Seq<>())) return line + " => no room for a processor";
        world.tile(post.x, post.y).setBlock(post.block, me, 0);
        var proc = (mindustry.world.blocks.logic.LogicBlock.LogicBuild)world.build(post.x, post.y);
        arc.math.Rand rr = new arc.math.Rand(i("seed", 1));
        Seq<Unit> l = new Seq<>();
        for(int k = 0; k < n; k++) l.add(put(type, home.x + rr.range(200f), home.y + rr.range(200f), null));
        //somebody else's of the same kind, standing about at the same core
        Seq<Unit> other = new Seq<>();
        for(int k = 0; k < i("others", 0); k++) other.add(put(type, home.x + rr.range(150f), home.y + rr.range(150f), null));
        for(int k = 0; k < 120; k++) step();
        long t0 = System.nanoTime();
        Blast.Aim aim = Blast.best(new Blast.Fire(me, type), type, item, home.x, home.y, me, n, each);
        int ms = (int)((System.nanoTime() - t0) / 1000000);
        if(aim == null) return line + " => stays home: nothing worth it, plan ms " + ms;
        l.truncate(aim.need);
        StringBuilder log = new StringBuilder();
        int[] t = {0};
        Sortie so = new Sortie(me, l, item, proc, aim, new Sortie.Out(){
            @Override public void move(Unit u, Vec2 to, boolean queue){
                if(!(u.controller() instanceof CommandAI ai)) return;
                if(queue) ai.commandQueue(new Vec2(to));
                else{
                    ai.commandQueue.clear();
                    ai.command(mindustry.ai.UnitCommand.moveCommand);
                    ai.commandPosition(new Vec2(to));
                }
            }
            @Override public void attack(Unit u, Building b){
                if(u.controller() instanceof CommandAI ai) ai.commandTarget(b);
            }
            @Override public void write(mindustry.world.blocks.logic.LogicBlock.LogicBuild p, String code, Seq<mindustry.world.blocks.logic.LogicBlock.LogicLink> links){
                if(p.isValid()) p.configureAny(mindustry.world.blocks.logic.LogicBlock.compress(code, links));
            }
            @Override public boolean lost(Unit u){
                return !(u.controller() instanceof CommandAI);
            }
            @Override public void log(String saw, String did){
                log.append("\n   t=").append(t[0] / 60).append(' ').append(saw).append(" => ").append(did);
            }
        });
        Sortie.Phase was = null;
        for(; t[0] < i("limit", 300) * 60 && so.phase != Sortie.Phase.DONE; t[0]++){
            step();
            if(t[0] % 15 == 0) so.tick();
            if(i("say", 0) == 2 && t[0] % 60 == 0 && (so.phase == Sortie.Phase.LOAD || so.phase == Sortie.Phase.UNLOAD)) log.append("\n      t=").append(t[0] / 60).append(' ').append(l.toString(" ", u -> (int)(u.dst(home) / 8) + (u.controller() instanceof CommandAI ? "c" : "L") + u.stack.amount));
            if(so.phase != was){
                was = so.phase;
                if(i("say", 0) == 1) log.append("\n   t=").append(t[0] / 60).append(' ').append(was).append(' ').append(so.line()).append(so.phase == Sortie.Phase.LOAD ? " others " + other.toString(" ", u -> (int)(u.dst(so.spot()) / 8) + "") + " mine " + l.toString(" ", u -> (int)(u.dst(so.spot()) / 8) + "") + " zone " + so.reach() : "");
            }
            if(o.containsKey("cancel") && so.phase == Sortie.Phase.valueOf(s("cancel", "MARCH"))) so.cancel("test");
        }
        for(int k = 0; k < 120; k++) step();
        float lost = 0;
        for(var e : had) if(!e.key.isValid()) lost += worth(e.key.block);
        int back = l.count(Unit::isValid), laden = l.count(u -> u.isValid() && u.stack.amount > 0);
        return line + " => " + aim.target.block.name + " value " + (int)aim.value + " need " + aim.need + " phase " + so.phase + " t " + t[0] / 60 + "s net " + (int)(lost - (aim.need - back) * each) + " worth " + (int)lost + " back " + back + " still laden " + laden + " others laden " + other.count(u -> u.stack.amount > 0) + " others under processors " + other.count(u -> !(u.controller() instanceof CommandAI)) + " item used " + (had0 - home.items.get(item)) + " result: " + so.result + log;
    }

    /** single shots, those that hit everybody, flak, beams that pull: damage each does on the way */
    float[] split(Blast.Approach ap, Vec2 goal, UnitType type){
        float[] m = new float[4];
        Seq<Vec2> line = new Seq<>();
        line.add(new Vec2(ap.x, ap.y));
        line.addAll(ap.path);
        line.add(goal);
        for(Building g : en.data().buildings){
            float f = Blast.shot(g, type);
            if(f <= 0) continue;
            float r = ((mindustry.logic.Ranged)g).range(), in = 0;
            for(int k = 1; k < line.size; k++){
                Vec2 p = line.get(k - 1), q = line.get(k);
                float d = p.dst(q);
                for(float s = 0; s < d; s += 8) if(g.within(Mathf.lerp(p.x, q.x, s / d), Mathf.lerp(p.y, q.y, s / d), r + type.hitSize / 2)) in += 8;
            }
            in *= f / type.speed / 60;
            if(g instanceof TurretBuild t && t.peekAmmo() instanceof FlakBulletType) m[2] += in;
            else if(g instanceof TractorBeamTurret.TractorBeamBuild) m[3] += in;
            else{
                float w = Blast.spread(g);
                m[0] += in * (1 - w);
                m[1] += in * w;
            }
        }
        return m;
    }

    /** who does the damage on the way, by kind of gun */
    String mix(Blast.Approach ap, Vec2 goal, UnitType type){
        ObjectFloatMap<String> m = new ObjectFloatMap<>();
        Seq<Vec2> line = new Seq<>();
        line.add(new Vec2(ap.x, ap.y));
        line.addAll(ap.path);
        line.add(goal);
        for(Building g : en.data().buildings){
            float f = Blast.shot(g, type);
            if(f <= 0) continue;
            float r = ((mindustry.logic.Ranged)g).range(), in = 0;
            for(int k = 1; k < line.size; k++){
                Vec2 p = line.get(k - 1), q = line.get(k);
                float d = p.dst(q);
                for(float s = 0; s < d; s += 8) if(g.within(Mathf.lerp(p.x, q.x, s / d), Mathf.lerp(p.y, q.y, s / d), r + type.hitSize / 2)) in += 8;
            }
            if(in > 0){
                String a = g instanceof TurretBuild t && t.peekAmmo() != null && g.block instanceof ItemTurret it ? "/" + it.ammoTypes.findKey(t.peekAmmo(), true) : "";
                m.increment(g.block.name + a, 0, in / type.speed / 60 * f);
                m.increment("#" + g.block.name + a, 0, 1);
            }
        }
        StringBuilder s = new StringBuilder();
        Seq<String> ks = new Seq<>();
        for(var e : m) ks.add(e.key);
        ks.sort(k -> -m.get(k, 0));
        for(String k : ks) if(!k.startsWith("#")) s.append(' ').append(k).append('x').append((int)m.get("#" + k, 0)).append('=').append((int)m.get(k, 0));
        return s.toString();
    }

    Unit put(UnitType t, float x, float y, Item item){
        Unit u = t.create(me);
        u.set(x, y);
        if(item != null) u.addItem(item, t.itemCapacity);
        u.add();
        return u;
    }

    void order(Unit u, boolean crash, Blast.Approach ap, int k, Vec2 goal, Teamc target){
        if(!(u.controller() instanceof CommandAI ai)) return;
        if(k < ap.path.size || crash){
            ai.command(mindustry.ai.UnitCommand.moveCommand);
            ai.commandPosition(new Vec2(k < ap.path.size ? ap.path.get(k) : goal));
            if(i("ram", 0) == 1) ai.setStance(mindustry.ai.UnitStance.holdFire);
        }else ai.commandTarget(target);
    }

    void step(){
        asyncCore.begin();
        logic.update();
        asyncCore.end();
    }
}
