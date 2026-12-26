package claudectl;

import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import mindustry.world.blocks.logic.LogicBlock.LogicBuild;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Isolated engine fixture. No action on the player's world or files. */
public final class HaulDemandCheck{
    public static void main(String[] args){ start(HaulDemandCheck::check); }

    private static void check(){
        yard();
        Gate.reset();
        Auto.board.clear();
        Auto.board.managed=true;
        Pilot.reset();
        Deed.reset();
        var haul=new HaulAuto();
        haul.on=true;
        expect(Haul.carrier(UnitTypes.flare) && !Haul.carrier(UnitTypes.mono) && !Haul.carrier(UnitTypes.mega),"suitable type");
        world.tile(14,14).setBlock(Blocks.duo,us,0);
        var gun=(ItemTurretBuild)world.build(14,14);
        world.tile(65,60).setBlock(Blocks.graphitePress,us,0);
        var press=world.build(65,60);
        for(int k=0;k<10;k++) haul.run(Auto.board);
        var d=haul.demand();
        System.out.println("before "+d);
        expect(d.available() && d.defense()==1 && d.production()==1 && d.committed()==0 &&
            d.delivered()==0 && d.urgency()>80 && d.tripTicks()>210,"zero fleet feedback");
        expect(!Auto.board.all(Board.Kind.BUILD).any(),"forecast only");
        gun.handleStack(Items.copper,gun.acceptStack(Items.copper,100,null),null);
        press.items.add(Items.coal,10);
        for(int k=0;k<5;k++) haul.run(Auto.board);
        expect(haul.demand().defense()==0 && haul.demand().production()==0,"fixed supply takes over");
        gun.ammo.clear();
        gun.totalAmmo=0;
        for(var b:content.blocks()) if(b instanceof mindustry.world.blocks.logic.LogicBlock) state.rules.bannedBlocks.add(b);
        for(int k=0;k<5;k++) haul.run(Auto.board);
        expect(!haul.demand().available(),"no aircraft for an unusable processor");
        state.rules.bannedBlocks.clear();
        for(int k=0;k<5;k++) haul.run(Auto.board);
        expect(haul.demand().available(),"outstanding request returns");
        var cargo=UnitTypes.flare.spawn(us,us.core().x,us.core().y);
        cargo.addItem(Items.lead,4);
        expect(!Haul.free(cargo),"carrying team cargo");
        world.tile(50,50).setBlock(Blocks.microProcessor,us,0);
        var foreign=(LogicBuild)world.build(50,50);
        foreign.code="ubind @flare";
        for(int k=0;k<5;k++) haul.run(Auto.board);
        expect(!haul.demand().available() && foreign.code.equals("ubind @flare"),"foreign binding takes priority");
        foreign.code=Haul.sign+" old";
        for(int k=0;k<5;k++) haul.run(Auto.board);
        expect(!haul.demand().available() && foreign.code.equals(Haul.sign+" old"),"prior deployment is not ours");
        haul.stop();
        expect(!haul.demand().available() && cargo.stack.amount==4 && foreign.code.equals(Haul.sign+" old"),"stop preserves cargo and old code");
        foreign.code="print 42";
        UnitTypes.flare.spawn(us,us.core().x,us.core().y);
        for(int i=0;i<3;i++) logic.update();
        for(int k=0;k<5;k++) haul.run(Auto.board);
        var posts=Auto.board.all(Board.Kind.BUILD);
        expect(posts.any(),"asked for a real processor");
        var site=posts.first().plans.first();
        world.tile(site.x,site.y).setBlock(site.block,us,0);
        var stranger=(LogicBuild)world.build(site.x,site.y);
        expect(!Deed.holds(stranger),"independent construction");
        for(int k=0;k<10;k++) haul.run(Auto.board);
        expect(stranger.code.isEmpty() && stranger.links.isEmpty(),"never configure an unowned blank processor");
        haul.stop();
    }
}
