package claudectl;

import arc.files.Fi;
import arc.math.Mathf;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Isolated saved incident. Same Alpha, actual enemy, fire, stock and damaged
 * factory. No later waves, other planners or instant construction. */
public final class RearGuardCheck{
    public static void main(String[] args){
        start(()->{
            Deed.init();
            for(int seed=0;seed<3;seed++) replay(args[0],seed);
        });
    }

    static void replay(String path,int seed){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(path));
        state.set(GameState.State.playing);
        state.rules.waves=state.rules.canGameOver=false;
        Mathf.rand.setSeed(seed);
        Unit alpha=Groups.unit.find(u->u.team==us && u.type==UnitTypes.alpha);
        Unit flare=Groups.unit.find(u->u.team==state.rules.waveTeam && u.type==UnitTypes.flare);
        Building silicon=world.build(175,47);
        expect(alpha!=null && flare!=null && silicon.block==Blocks.siliconSmelter,"incident saved");
        Seat.player=Player.create();
        Seat.player.team(us);
        Seat.player.add();
        Seat.player.unit(alpha);
        Role.handed=true;
        Role.now=Role.ALONE;
        var board=Auto.board;
        board.clear();
        board.managed=true;
        Pilot.reset();
        Book.reset();
        Auto.on=true;
        Auto.halted=null;
        var guard=new Guard();
        guard.reset();
        float x=alpha.x,y=alpha.y,travel=0;
        int kill=0;
        for(int t=1;t<=2200;t++){
            double before=state.tick;
            Pilot.tick();
            if(t%60==1) guard.run(board);
            logic.update();
            if(state.tick==before) state.tick++;
            travel=Math.max(travel,alpha.dst(x,y)/tilesize);
            if(!flare.isValid() && kill==0) kill=t;
        }
        int loaded=0,near=0;
        for(Building b:us.data().buildings) if(b instanceof ItemTurretBuild gun &&
            Deed.holds(gun,"guard") && gun.within(silicon,gun.range())){
            near++;
            if(gun.hasAmmo()) loaded++;
        }
        System.out.printf("rear %d max flight %.1f kill %d silicon %b posts %d loaded %d%n",
            seed,travel,kill,silicon.isValid(),near,loaded);
        expect(kill>0 && travel>25 && alpha.isValid(),"interception");
        expect(!RearGuard.engaged() && near==1 && loaded==1,"one loaded local post");
    }
}
