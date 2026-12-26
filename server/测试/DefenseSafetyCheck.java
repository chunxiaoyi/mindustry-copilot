package claudectl;

import arc.files.Fi;
import mindustry.content.*;
import mindustry.core.GameState;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;

import static mindustry.Vars.*;
import static claudectl.DefenseSafety.Use.*;
import static claudectl.DefenseSafety.blocked;
import static claudectl.DepotCheck.*;

/** Purpose-specific decisions on an isolated board. Optionally pass a
 * local copy of the 06/01 coastal incident. No live orders are sent. */
public final class DefenseSafetyCheck{
    public static void main(String[] args){
        start(()->{
            yard();
            reset();
            state.wave=3;
            var board=Auto.board;
            expect(!board.reserved(22,20) && LocalIndustry.clear(Blocks.kiln,22,20),"peaceful site");
            var breach=world.tile(20,20);
            var entry=world.tile(9,20);
            var hit=world.tile(22,20);
            DefenseSectors.fail(Mobility.air,breach,entry,hit);
            state.tick++;
            expect(!Neck.outside(22,20) && board.reserved(22,20) && !LocalIndustry.clear(Blocks.kiln,22,20),
                "actual hit behind the land wall");
            expect(Neck.exposedRelay(Blocks.powerNode,22,20) && board.reserved(Blocks.mechanicalPump,22,20),
                "keep the power relay and pump off a hot impact");
            expect(!board.reserved(Blocks.conveyor,22,20) && !blocked(transit,22,20),"allow supplies and transit");
            var grid=Grid.survey();
            expect(grid.free(22,20) && grid.fits(Blocks.conveyor,22,20) && !grid.fits(Blocks.kiln,22,20),
                "a supply corridor is not a factory site");
            expect(Plan.route(Blocks.conveyor,19,20,25,20,null,Items.copper).length==7,"no detour for an ammunition line");
            state.wave++;
            expect(!blocked(industry,22,20),"single hit expires");
            DefenseSectors.fail(Mobility.air,breach,entry,null);
            state.tick++;
            expect(blocked(industry,24,20) && blocked(relay,9,20) && !blocked(pump,24,20),
                "two waves protect both ends of a vulnerable approach");
            expect(!blocked(industry,24,60) && !blocked(relay,24,60),"do not close the other side");
            world.tile(20,28).setBlock(Blocks.scatter,us,0);
            var aa=(ItemTurretBuild)world.build(20,28);
            state.tick++;
            expect(blocked(industry,24,20),"empty turret grants no protection");
            aa.handleStack(Items.lead,5,Seat.player.unit());
            logic.update();
            state.tick++;
            expect(!blocked(industry,24,20) && blocked(industry,20,20),"live AA narrows but never erases a breach");
            state.wave++;
            DefenseSectors.fail(Mobility.ship,breach,entry,null);
            state.wave++;
            DefenseSectors.fail(Mobility.ship,breach,entry,null);
            expect(blocked(industry,24,20),"AA does not cover ships");
            Shelled.fell(world.tile(60,60).pos(),true);
            Shelled.fell(world.tile(60,60).pos(),true);
            expect(blocked(industry,60,60) && blocked(relay,60,60),"repeated destruction even inside a safe sector");
            world.tile(30,30).setBlock(Blocks.cyclone,us,0);
            world.tile(33,30).setBlock(Blocks.thoriumWallLarge,us,0);
            expect(Neck.exposedRelay(Blocks.powerNodeLarge,35,29) && !Neck.exposedRelay(Blocks.powerNode,32,30),
                "relay footprint behind the screen");
            yard();
            reset();
            expect(!blocked(relay,20,20) && !blocked(industry,60,60),"no history leaks into a new match");
            if(args.length>0) shore(args[0]);
        });
    }

    static void reset(){
        GunRow.reset();
        Neck.reset();
        Shelled.reset();
        DefenseSectors.reset();
        Auto.board.clear();
        Auto.board.managed=true;
    }

    static void shore(String file){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(file));
        state.set(GameState.State.playing);
        seat();
        reset();
        SeaLanes.survey(us.core());
        int x=229,y=215;
        expect(SeaLanes.exposed(x,y) && blocked(industry,x,y) && blocked(relay,x,y),"reserve the open bank");
        expect(!blocked(pump,x,y) && !blocked(supply,x,y) && !blocked(transit,x,y),"preserve coastal support");
    }
}
