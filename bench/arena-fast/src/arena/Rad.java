package arena;

import arc.struct.*;
import mindustry.entities.bullet.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.logic.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;

/** 只用处理器雷达看得到的东西来挑目标（雷达会把正在坠落的残骸也当敌人），反应速度按处理器的水平，用来比哪种「备胎」好。 rad:备胎:选项 */
public class Rad implements Policy{
    Seq<TurretBuild> ts; Battle b; final String back; final Seq<String> op; final int late, ev; ObjectMap<TurretBuild, Unit> cur = new ObjectMap<>(); ObjectIntMap<TurretBuild> lost = new ObjectIntMap<>();
    public Rad(String s){ String[] p = s.split(":"); back = p[1]; op = Seq.with(p.length > 2 ? p[2].split("\\+") : new String[0]); int l = 3, e = 30; for(String q : op){ if(q.startsWith("late")) l = Integer.parseInt(q.substring(4)); if(q.startsWith("ev")) e = Integer.parseInt(q.substring(2)); } late = l; ev = e; }
    public void start(Seq<TurretBuild> t, Battle b){ ts = t.select(q -> !q.block.name.equals("ripple") && !q.block.name.equals("foreshadow")); this.b = b; for(String q : op) if(q.startsWith("grp")) grp = Integer.parseInt(q.substring(3));
        if(grp > 0){ int id = 1; ObjectMap<Object, Seq<TurretBuild>> by = new OrderedMap<>(); for(var q : ts) by.get(q.block, Seq::new).add(q); for(var e : by){ Seq<TurretBuild> left = e.value.copy(); while(left.any()){ TurretBuild first = left.min(z -> z.y * 1000 + z.x); for(int i = 0; i < grp && left.any(); i++){ TurretBuild z = left.min(w -> w.dst(first)); left.remove(z); gid.put(z, id); } id++; } } } }

    static Unit radar(TurretBuild t, String f, String sort, int dir){
        Turret tb = (Turret)t.block; Unit best = null; float bv = 0;
        for(Unit u : Groups.unit){
            if(u.team != Team.crux || !u.within(t, t.range()) || !u.targetable(Team.sharded) || !wreck && u.dead) continue;
            if(f.equals("flying") && !u.isFlying() || f.equals("ground") && !u.isGrounded()) continue;
            float v = dir * switch(sort){ case "distance" -> -u.dst2(t); case "health" -> u.health; case "maxHealth" -> u.maxHealth; default -> throw new RuntimeException(); };
            if(best == null || v > bv){ best = u; bv = v; }
        }
        return best;
    }
    static Unit ring(TurretBuild t, String f, float r){
        Turret tb = (Turret)t.block; Unit best = null;
        for(Unit u : Groups.unit) if(u.team == Team.crux && !u.dead && u.within(t, Math.min(r, t.range())) && !(f.equals("flying") && !u.isFlying() || f.equals("ground") && !u.isGrounded()) && (best == null || u.health > best.health)) best = u;
        return best;
    }
    static boolean wreck = true;
    static boolean live(Unit u){ return u != null && !u.dead && u.isAdded(); }
    int grp = 0; ObjectIntMap<TurretBuild> gid = new ObjectIntMap<>();
    int count(Unit u, TurretBuild me){ int c = 0; for(var e : cur) if((grp == 0 || gid.get(e.key) == gid.get(me)) && e.value == u && e.key != me && e.key.isValid() && e.key.block == me.block && e.key.dst(me) < 8 * 40) c++; return c; }
    boolean over(TurretBuild t, Unit u){ return !op.contains("nook") && count(u, t) * (op.contains("half") ? 0.5f : 1f) * Oracle.shotDamage((Turret)t.block, t.peekAmmo(), u) >= u.health + u.shield; }

    Unit pick(TurretBuild t){
        Turret tb = (Turret)t.block; String f = tb.targetAir ? tb.targetGround ? "any" : "flying" : "ground"; Seq<Unit> c = new Seq<>();
        if(op.contains("split") && f.equals("any")){ Unit a = radar(t, "flying", "distance", 1), g = radar(t, "ground", "distance", 1); if(live(a) && live(g) && g.dst2(t) < a.dst2(t)){ c.add(g); c.add(a); }else{ c.add(a); c.add(g); } }
        else c.add(radar(t, f, "distance", 1));
        if(back.contains("p")) for(TurretBuild o : ts.copy().sort(q -> q.dst2(t))){ if(o == t || !o.isValid() || o.block != t.block || o.dst(t) > 8 * 22) continue; Unit u = radar(o, f, "distance", 1); if(live(u) && u.within(t, t.range())) c.add(u); if(c.size > 6) break; }
        if(back.contains("g") && f.equals("any")){ Unit q = radar(t, "ground", "distance", 1); if(q != null && !c.contains(q)) c.add(q); }
        if(back.contains("r")) c.add(ring(t, f, 80)); if(back.contains("R")) c.add(ring(t, f, 130));
        if(back.contains("h")) c.add(radar(t, f, "health", 1));
        if(back.contains("l")) c.add(radar(t, f, "health", -1));
        if(back.contains("f")) c.add(radar(t, f, "distance", -1));
        if(back.contains("n")){ int k = 0; for(TurretBuild q : ts.copy().sort(q -> q.dst2(t))){ if(q == t || !q.isValid() || q.block != t.block || q.dst(t) > 8 * 22) continue; for(Unit u : new Unit[]{radar(q, f, "distance", 1), radar(q, f, "health", 1), radar(q, f, "distance", -1)}) if(live(u) && u.within(t, t.range())) c.add(u); if(++k >= 3) break; } }
        if(back.contains("N")){ c.removeAll(u -> !live(u)); c.sort(u -> u.dst2(t)); }
        Unit first = null;
        for(Unit u : c){ if(!live(u)) continue; if(first == null) first = u; if(!over(t, u)) return u; }
        if(back.contains("m")){ Unit u = radar(t, f, "maxHealth", 1); if(live(u)) return u; }
        return first;
    }
    public void tick(){
        wreck = !op.contains("nowreck");
        for(int i = 0; i < ts.size; i++){
            var t = ts.get(i); if(!t.isValid() || !t.hasAmmo()) continue; Unit u = cur.get(t);
            if(u != null && (!live(u) || !u.within(t, t.range()))){ if(lost.increment(t, 0, 1) < late) continue; u = null; }
            lost.put(t, 0);
            if(u == null || (b.tick + i * 7) % ev == 0){ u = pick(t); if(u == null){ if(cur.get(t) != null) t.control(LAccess.shootp, null, 0, 0, 0); cur.remove(t); }else{ cur.put(t, u); t.control(LAccess.shootp, u, 1, 0, 0); } }
            else if((b.tick + i) % 6 == 0) t.control(LAccess.shootp, u, 1, 0, 0);
        }
    }
}
