package claudectl;

import arc.struct.Seq;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Independent preflight in a disposable world. Uses the mod's own builder, pickup and deposit path. */
public final class LabProbe{
    public static void main(String[] args){
        boolean paced = args.length > 0 && args[0].equals("normal");
        start(() -> {
            yard();
            Seat.player.clearUnit();
            Bench.on = true;
            Seat.sit();
            Seat.player.team(us);
            var core = us.core();
            var u = UnitTypes.alpha.spawn(us, core.x, core.y);
            Seat.player.unit(u);
            SeatAudit.start();
            int x = 74, y = 40;
            state.rules.infiniteResources = false;
            core.items.set(Items.copper, 200);
            expect(!u.within(x * tilesize, y * tilesize, Pilot.buildRange(u)), "not a remote build");
            u.addBuild(new BuildPlan(x, y, 0, Blocks.duo));
            int paid = 0;
            long started = System.nanoTime();
            for(int tick = 0; tick < 1800; tick++){
                state.tick = tick;
                if(paced) java.util.concurrent.locks.LockSupport.parkNanos(started + tick * 1_000_000_000L/60 - System.nanoTime());
                Pilot.tick();
                u.updateBuilding(true);
                logic.update();
                expect(SeatAudit.invalid(true)==0, "pilot lost");
                if(world.build(x,y) instanceof ItemTurretBuild gun){
                    if(paid == 0){
                        paid = 200 - core.items.get(Items.copper);
                        expect(paid > 0 && !gun.hasAmmo(), "build cost or free ammo");
                        Pilot.supplies.put(gun, Seq.with(Items.copper));
                    }
                    if(gun.hasAmmo()){
                        int sent = 200 - core.items.get(Items.copper) - paid;
                        expect(sent > 0 && u.dst(core) > tilesize && gun.totalAmmo > 0, "delivery receipt");
                        System.out.println("LAB_PROBE " + (paced ? "normal" : "fast") + " " +
                            tick + " " + paid + " " + sent + " " + gun.totalAmmo + " " + SeatAudit.end());
                        return;
                    }
                }
            }
            throw new AssertionError("pilot stalled: x="+u.tileX()+" cost="+paid+" stock="+core.items.get(Items.copper)+" tile="+world.tile(x,y).block());
        });
    }
}
