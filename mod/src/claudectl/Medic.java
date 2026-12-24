package claudectl;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.entities.abilities.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.world.blocks.units.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** Badly hurt units go to a repair point and come back when they are well. The game leaves them standing until they die. */
public class Medic extends Algo{
    /** share of the health at which a unit goes, and at which it comes back */
    static final float low = 0.35f, well = 0.9f;
    /** without an enemy around, a repair point close by is used much earlier */
    static final float calm = 0.8f;
    private static final int big = 900, small = 300;
    private static final String key = "claudectl-heal-build";

    private static class Patient{
        final Unit u;
        /** where it was, and what it was doing */
        final Vec2 from;
        final UnitCommand before;
        Building point;
        Unit healer;
        Vec2 spot;
        Seq<Vec2> way;
        double there = -1;
        final double left = state.tick;
        /** it went while nothing was going on, and is needed when something is */
        final boolean calm;

        Patient(Unit u, UnitCommand before){
            this.u = u;
            this.before = before;
            calm = u.health >= limit(u);
            from = new Vec2(u.x, u.y);
        }
    }

    private final OrderedMap<Integer, Patient> patients = new OrderedMap<>();
    /** units that found no help: left alone until then */
    private final IntMap<Double> later = new IntMap<>();
    private final Menders.Threats threats = new Menders.Threats();
    private double toldAt = -9999;
    private boolean build = Core.settings.getBool(key, false);

    Medic(){
        super("heal", 30, "badly hurt units go to a repair point by themselves and come back at 90% health");
    }

    @Override
    public void reset(){
        patients.clear();
        later.clear();
        toldAt = -9999;
    }

    @Override
    public void stop(){
        for(Patient p : patients.values()) back(p);
        patients.clear();
    }

    @Override
    public String set(String words){
        if(!words.startsWith("build")) return null;
        if(words.endsWith(" on") || words.endsWith(" off")){
            build = words.endsWith(" on");
            Core.settings.put(key, build);
        }
        return build ? "builds a repair point where hurt units have none" : "only says where a repair point would help (auto heal build on: builds it)";
    }

    @Override
    public String line(){
        if(patients.isEmpty()) return null;
        int there = 0, waiting = 0;
        for(Patient p : patients.values()) if(p.there >= 0) if(p.point == null && p.healer == null) waiting++;
        else there++;
        int way = patients.size - there - waiting;
        return Seq.with(way > 0 ? way + " on the way to repair" : "", there > 0 ? there + " under repair" : "", waiting > 0 ? waiting + " hurt at the core without help" : "").select(s -> !s.isEmpty()).toString(", ");
    }

    @Override
    public void run(Board board){
        Seq<Unit> hurt = new Seq<>();
        for(Unit u : player.team().data().units) if(!patients.containsKey(u.id) && u.health < u.maxHealth * calm && Herd.free(u, name, Herd.HEAL) && !u.type.weapons.contains(w -> w.bullet.killShooter) && later.get(u.id, 0d) < state.tick) hurt.add(u);
        if(hurt.isEmpty() && patients.isEmpty()) return;
        threats.look();
        Seq<Building> all = indexer.getFlagged(player.team(), BlockFlag.repair).select(b -> b instanceof RepairTurret.RepairPointBuild && powered(b)), points = all.select(b -> !threats.hit(b.x, b.y));
        hurt.removeAll(u -> u.health >= limit(u) && !(points.contains(b -> b.within(u, 480f)) && Herd.free(u, name, Herd.MINE + 1) && !threats.near(u.x, u.y, 240f) && Herd.idle(u)));

        for(Patient p : patients.values().toSeq()){
            Unit u = p.u;
            boolean gone = !u.isValid() || !Herd.claim(u, name, Herd.HEAL, "repair");
            if(gone){
                patients.remove(u.id);
                continue;
            }
            if(p.there < 0 && u.within(p.spot, 40f + u.hitSize / 2f)) p.there = state.tick;
            double stayed = p.there < 0 ? 0 : state.tick - p.there, away = state.tick - p.left;
            //a repair point takes minutes for a big one, half well is good enough then
            if(u.healthf() >= well || p.calm && u.healthf() > 0.6f && threats.near(p.from.x, p.from.y, 80f) || stayed > 7200 && u.healthf() > 0.6f || p.point == null && away > 3600 || p.there < 0 && away > 7200){
                if(u.healthf() < well) later.put(u.id, state.tick + 3600 * 3);
                patients.remove(u.id);
                back(p);
                continue;
            }
            boolean lost = p.healer != null && (!p.healer.isValid() || !p.healer.within(p.spot, 64f));
            if(p.point == null ? points.any() || lost : !points.contains(p.point)) go(p, points);
        }
        //the worst first; finding ways takes time, so only a few in one round
        hurt.sort(Unit::healthf);
        int started = 0;
        for(Unit u : hurt){
            Slice.breathe();
            if(started >= 3) break;
            Patient p = new Patient(u, u.controller() instanceof CommandAI ai ? ai.currentCommand() : UnitCommand.moveCommand);
            started++;
            if(!go(p, points) || u.maxHealth >= big && costs(p) > u.health + u.shield){
                later.put(u.id, state.tick + 600);
                if(p.spot != null) Auto.log(name, u.type.name + " with " + (int)(u.healthf() * 100) + "% at " + u.tileX() + "," + u.tileY() + " would die on the way to repair", "stays and fights");
                continue;
            }
            if(!Herd.claim(u, name, Herd.HEAL, "repair")) continue;
            patients.put(u.id, p);
            Auto.log(name, u.type.name + " with " + (int)(u.healthf() * 100) + "% at " + u.tileX() + "," + u.tileY(), "goes to " + (p.point != null ? p.point.block.name + "@" + p.point.tile.x + "," + p.point.tile.y : p.healer != null ? "the " + p.healer.type.name + " that heals" : "the core, " + (all.any() ? "the repair points lie under fire" : "there is no repair point")));
        }
        if(all.isEmpty() && patients.size > 0) suggest(board);
        for(Building b : points) line(b);
        for(Patient p : patients.values()) if(p.way != null) Herd.move(Seq.with(p.u), p.way);
    }

    /** Big ones cost more and take longer, small ones are well again in seconds. */
    private static float limit(Unit u){
        return u.maxHealth * (u.maxHealth >= big ? 0.45f : u.maxHealth <= small ? 0.5f : low);
    }

    private static boolean powered(Building b){
        if(b.power == null || b.power.graph == null) return false;
        return b.power.graph.getBatteryStored() > 1f || b.power.graph.getPowerProduced() > 0.01f && b.power.graph.getSatisfaction() > 0.3f;
    }

    private static float speed(Building b){
        return ((RepairTurret)b.block).repairSpeed;
    }

    /** Picks where to go: the shortest way plus the time that those before it still need there. */
    private boolean go(Patient p, Seq<Building> points){
        Unit u = p.u;
        p.point = null;
        p.healer = null;
        p.there = -1;
        float best = Float.MAX_VALUE;
        for(Building b : points){
            Slice.breathe();
            float queue = 0;
            for(Patient o : patients.values()) if(o != p && o.point == b) queue += Math.max(0, o.u.maxHealth * well - o.u.health);
            float t = u.dst(b) / Math.max(0.1f, u.type.speed) + (queue + u.maxHealth * well - u.health) / speed(b);
            if(t < best){
                best = t;
                p.point = b;
            }
        }
        if(p.point != null) p.spot = new Vec2(p.point.x, p.point.y - 8f - u.hitSize / 2f);
        else{
            if(u.maxHealth < big) for(Unit h : player.team().data().units){
                Slice.breathe();
                if(h == u || h.isPlayer() || !h.isValid() || patients.containsKey(h.id) || !u.within(h, 400f) || threats.fire(h.x, h.y, h.type.flying) > 0) continue;
                for(Ability a : h.abilities) if(a instanceof RepairFieldAbility && (p.healer == null || h.dst2(u) < p.healer.dst2(u))) p.healer = h;
            }
            if(p.healer != null) p.spot = new Vec2(p.healer.x, p.healer.y);
            else{
                Building c = u.closestCore();
                if(c == null) return false;
                p.spot = new Vec2(c.x, c.y).add(new Vec2(u.x - c.x, u.y - c.y).setLength(Math.min(u.dst(c), c.block.size * 4f + 24f + u.hitSize)));
            }
        }
        p.way = Fight.route(u.type, u.x, u.y, p.spot.x, p.spot.y);
        return p.way != null;
    }

    /** A repair point always mends the closest one, so the worst stands closest and the others further out. */
    private void line(Building b){
        Seq<Patient> l = patients.values().toSeq().select(p -> p.point == b);
        l.sort(p -> Mathf.round(p.u.healthf(), 0.2f) * 1000f + p.u.id % 100);
        float r = ((RepairTurret)b.block).repairRadius, off = b.block.size * 4f;
        for(int i = 0; i < l.size; i++){
            Slice.breathe();
            Patient p = l.get(i);
            float d = Math.min(off + p.u.hitSize / 2f + 2f + i * 8f, r + p.u.hitSize / 2f - 12f), a = 270f + (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * 50f;
            Vec2 to = new Vec2(b.x + Angles.trnsx(a, d), b.y + Angles.trnsy(a, d));
            if(to.within(p.spot, 20f)) continue;
            p.spot = to;
            p.way.set(p.way.size - 1, to);
            if(p.there >= 0) p.way = Seq.with(to);
        }
    }

    /** Damage it would take on the way out. */
    private float costs(Patient p){
        float sum = 0, x = p.u.x, y = p.u.y, step = 40f;
        for(Vec2 w : p.way){
            float d = Mathf.dst(x, y, w.x, w.y);
            for(float at = 0; at < d; at += step) sum += threats.fire(Mathf.lerp(x, w.x, at / d), Mathf.lerp(y, w.y, at / d), p.u.type.flying) * step / Math.max(0.1f, p.u.type.speed) / 60f;
            x = w.x;
            y = w.y;
        }
        return sum;
    }

    /** Back to where it was and to what it did. */
    private void back(Patient p){
        if(!p.u.isValid()) return;
        Seq<Unit> l = Seq.with(p.u);
        if(p.before != UnitCommand.moveCommand) Herd.command(l, p.before);
        else{
            Seq<Vec2> way = Fight.route(p.u.type, p.u.x, p.u.y, p.from.x, p.from.y);
            if(way != null) Herd.move(l, way);
        }
        Herd.release(p.u, name);
    }

    /** A place for a repair point that a power node reaches, on the side where the units got hurt. */
    private void suggest(Board board){
        if(Plan.available(Blocks.repairPoint) != null) return;
        String id = "point";
        Board.Need old = board.get(id);
        if(old != null){
            old.until = state.tick + 120;
            return;
        }
        if(state.tick - toldAt < 600) return;
        toldAt = state.tick;
        Building core = player.team().core();
        Vec2 mid = new Vec2();
        for(Patient p : patients.values()) mid.add(p.from);
        mid.scl(1f / patients.size);
        Seq<Building> nodes = new Seq<>();
        for(Building b : player.team().data().buildings) if(b.block instanceof mindustry.world.blocks.power.PowerNode && b.within(core, 320f) && powered(b) && threats.fire(b.x, b.y, false) == 0) nodes.add(b);
        nodes.sort(b -> b.dst(mid) + b.dst(core));
        for(int i = 0; i < Math.min(8, nodes.size); i++){
            Building n = nodes.get(i);
            for(int r = 2; r <= 5; r++) for(int d = 0; d < 8; d++){
                int x = n.tile.x + Geometry.d8(d).x * r, y = n.tile.y + Geometry.d8(d).y * r;
                Slice.breathe();
                if(Plan.whyNot(Blocks.repairPoint, x, y, 0, null) != null) continue;
                var plans = Seq.with(new BuildPlan(x, y, 0, Blocks.repairPoint));
                Board.Need need = board.post(name, id, build ? Board.Kind.BUILD : Board.Kind.TELL, x, y, 45, 120, patients.size + " hurt units have no repair point; one here gets power from " + n.block.name + "@" + n.tile.x + "," + n.tile.y + " and costs " + Plan.costText(plans));
                if(build) need.plans.addAll(plans);
                return;
            }
        }
        board.post(name, id, Board.Kind.TELL, core.tile.x, core.tile.y, 45, 120, patients.size + " hurt units have no repair point, and no power node near the core has power for one");
    }
}
