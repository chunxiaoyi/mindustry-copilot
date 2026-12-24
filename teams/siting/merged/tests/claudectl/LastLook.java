package claudectl;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.distribution.*;
import static mindustry.Vars.*;
/** A team mate lays a belt where ours is about to go: between the preview and the order, and while the order waits. Finding 5. LastLook [map] */
public class LastLook{
    static int bad;

    static void check(String what, boolean ok, String more){
        System.out.println((ok ? "ok   " : "FAIL ") + what + (ok ? "" : ": " + more));
        if(!ok) bad++;
    }

    /** a belt of a team mate, across */
    static Building mate(BuildPlan p){
        world.tile(p.x, p.y).setBlock(Blocks.conveyor, player.team(), (p.rotation + 1) % 4);
        Building b = world.build(p.x, p.y);
        b.lastAccessed = "mate";
        world.tileChanges++;
        return b;
    }

    static BuildPlan belt(Seq<BuildPlan> l){
        return l.find(p -> p.block instanceof Conveyor && world.build(p.x, p.y) == null);
    }

    public static void main(String[] a) throws Exception{
        Lab.boot();
        for(String map : a.length > 0 ? a : new String[]{"serpulo/windsweptIslands", "serpulo/overgrowth", "serpulo/stainedMountains"}){
            Lab.load(map);
            Plant.reset();
            Schematic s = Prints.air().get(0);
            schematics.all().clear();
            schematics.all().add(s);
            Building core = player.team().core();
            for(int d = 0; d < 4; d++) if(Build.validPlace(Blocks.vault, player.team(), core.tile.x + 5 * arc.math.geom.Geometry.d4x(d), core.tile.y + 5 * arc.math.geom.Geometry.d4y(d), 0)) Lab.build(Seq.with(new BuildPlan(core.tile.x + 5 * arc.math.geom.Geometry.d4x(d), core.tile.y + 5 * arc.math.geom.Geometry.d4y(d), 0, Blocks.vault)));
            Lab.fill();
            Seq<BuildPlan> seen = Plant.plan(s, Plant.parse(s.name() + " edge=ok anyway=ok")).offers.first().plans;
            JobTest.say("?plant " + s.name() + " edge=ok anyway=ok");
            BuildPlan p = belt(seen);
            Building b = mate(p);
            String go = JobTest.say("plant " + s.name() + " edge=ok anyway=ok");
            check(map + ": built between preview and order, a new way is found", !go.startsWith("ERROR") && !Plant.jobs.first().plans.contains(q -> Plan.overlap(q.block, q.x, q.y, b.block, b.tile.x, b.tile.y)), go);
            if(Plant.jobs.isEmpty()) continue;
            BuildPlan w = belt(Pilot.waiting);
            int had = Pilot.waiting.size;
            Building c = mate(w);
            for(int k = 0; k < 40; k++) Plant.tick();
            check(map + ": built while the order waited, only that one is withdrawn", !Pilot.waiting.contains(q -> q.x == w.x && q.y == w.y) && Pilot.waiting.size == had - 1, had + " → " + Pilot.waiting.size);
            Plant.reset();
            Pilot.waiting.clear();
            Lab.load(map);
            Lab.build(Seq.with(new BuildPlan(player.team().core().tile.x + 5, player.team().core().tile.y, 0, Blocks.vault)));
            Lab.fill();
            go = JobTest.say("plant " + s.name() + " edge=ok anyway=ok");
            int n = Pilot.waiting.size;
            for(int k = 0; k < 40; k++) Plant.tick();
            check(map + ": nobody in the way, nothing is withdrawn", !go.startsWith("ERROR") && Pilot.waiting.size == n && n > 0, go + " " + n + " → " + Pilot.waiting.size);
            Pilot.waiting.clear();
        }
        System.out.println(bad == 0 ? "all good" : bad + " bad");
        System.exit(0);
    }
}
