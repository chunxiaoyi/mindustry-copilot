package claudectl;

import arc.Events;
import arc.files.Fi;
import arc.struct.*;
import mindustry.content.*;
import mindustry.core.GameState;
import mindustry.entities.units.AIController;
import mindustry.game.EventType.UnitDestroyEvent;
import mindustry.gen.*;
import mindustry.type.UnitType;
import mindustry.world.Tile;

import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Assertions on terrain and independent sector histories. Optional 06/01
 * and 06/05 saves. All positions and scripted steering are test-only. */
public class SeaLaneCheck{
    public static void main(String[] args){
        start(()->{
            terrain();
            history();
            if(args.length==2){
                single(args[0],false);
                single(args[0],true);
                fleet(args[0],true);
                fleet(args[1],false);
            }else expect(args.length==0,"pass a pair of incident saves");
        });
    }

    static void terrain(){
        yard();
        Tile water=world.tile(8,8),land=world.tile(9,8),wall=world.tile(10,8);
        water.setFloor(Blocks.deepwater.asFloor());
        wall.setBlock(Blocks.thoriumWallLarge,us,0);
        expect(Mobility.of(UnitTypes.dagger)==Mobility.foot && !Mobility.foot.terrain(water),"foot cannot cross deep water");
        expect(Mobility.of(UnitTypes.risso)==Mobility.ship && !Mobility.ship.terrain(land) && Mobility.ship.terrain(water),"water route");
        expect(Mobility.of(UnitTypes.toxopid)==Mobility.legs && Mobility.legs.terrain(wall),"climb the wall");
        expect(Mobility.of(UnitTypes.elude)==Mobility.hover && Mobility.hover.terrain(water) && Mobility.hover.terrain(land),"hover route");
        expect(Mobility.of(UnitTypes.flare)==Mobility.air && Mobility.air.terrain(water) && Mobility.air.terrain(wall),"air ignores walls");
        Neck foot=new Neck();
        expect(!foot.takes(UnitTypes.flare) && !foot.takes(UnitTypes.toxopid) && !foot.takes(UnitTypes.risso),"no fallback to the wrong line");
        Neck ship=new Neck();
        ship.kinds=4;
        Seq<Tile> path=new Seq<>();
        for(int x=15;x<=39;x++){
            Tile t=world.tile(x,15);
            t.setFloor(Blocks.deepwater.asFloor());
            path.add(t);
        }
        ship.shippingLane(path);
        expect(ship.joins(path) && !ship.joins(Seq.with(path.first(),path.peek())),"shared channel versus incidental contact");
        SeaLanes.survey(us.core());
        expect(!SeaLanes.connected(8,8) && !SeaLanes.exposed(9,8),"isolated water without a naval spawn");
    }

    static void history(){
        DefenseSectors.listen();
        DefenseSectors.reset();
        Tile in=world.tile(27,15), outer=world.tile(16,15);
        state.wave=2;
        var first=DefenseSectors.fail(Mobility.ship,in,outer,null);
        DefenseSectors.fail(Mobility.ship,in,outer,world.tile(27,16));
        expect(first.failures==1 && first.firstHit!=null,"one wave, one failure");
        state.wave++;
        DefenseSectors.fail(Mobility.ship,world.tile(28,15),outer,null);
        state.wave+=10;
        expect(DefenseSectors.pressure(Mobility.ship,in)==2 && DefenseSectors.pressure(Mobility.legs,in)==0,"quiet waves and unrelated attackers");
        for(int i=0;i<2;i++){
            Unit ship=UnitTypes.risso.spawn(state.rules.waveTeam,outer.worldx(),outer.worldy());
            Events.fire(new UnitDestroyEvent(ship));
            ship.remove();
            state.wave++;
        }
        expect(DefenseSectors.pressure(Mobility.ship,in)==1,"two defended waves lower priority");
        yard();
        expect(DefenseSectors.active().isEmpty(),"forget on a new map");
    }

    static void load(String file){
        logic.reset();
        GunRow.reset();
        Pilot.reset();
        Deed.reset();
        Leaks.reset();
        mindustry.io.SaveIO.load(new Fi(file));
        state.set(GameState.State.playing);
        seat();
        Role.now=Role.ALONE;
        Role.handed=true;
        state.rules.canGameOver=false;
        for(int i=0;i<4;i++) logic.update();
        var core=us.core();
        Neck.all(core);
        Auto.board.clear();
        Auto.board.managed=true;
        Auto.board.clearance.survey(core);
        expect(!state.rules.infiniteResources && !core.cheating(),"no subsidies");
        expect(SeaLanes.connected(244,222) && SeaLanes.connected(226,223),"deep channel to ship spawn");
        expect(SeaLanes.exposed(226,212) && SeaLanes.exposed(229,215),"keep the exposed station site clear");
        expect(SeaLanes.approaches().contains(t->t.within(226*tilesize,223*tilesize,10*tilesize)),"retain an alternate route");
        state.rules.waveTimer=false;
        state.wavetime=15000;
    }

    static void build(FrontSupport support){
        Unit builder=Seat.player.unit();
        int t=0;
        var clear=new MainLine(new Solo());
        boolean ordered=support.banks(us.core());
        if(!ordered){
            expect(Auto.board.clearance.pending(),"waiting for the actual coastal site");
            while(t<2400 && !ordered){
                clear.survey(us.core(),Auto.board);
                if(Auto.board.clearance.pending()) clear.prepare(us.core(),false);
                double previous=state.tick;
                Pilot.tick();
                builder.updateBuilding(true);
                logic.update();
                // Standalone logic.update does not run the server clock.
                if(state.tick==previous) state.tick++;
                if(Pilot.queueEmpty() && !Auto.board.clearance.pending()) ordered=support.banks(us.core());
                t++;
            }
        }
        expect(ordered,"post a supplied battery");
        for(;t<4800 && !Pilot.queueEmpty();t++){
            Pilot.tick();
            builder.updateBuilding(true);
            logic.update();
        }
        expect(Pilot.queueEmpty(),"construction finished");
        for(int i=0;i<1100;i++) logic.update();
        int guns=Solo.turrets().count(g->g.block.size>=2 && g.hasAmmo() && g.peekAmmo().collidesGround &&
            g.within(226*tilesize,223*tilesize,g.range()));
        System.out.println("paid bank "+t+" ticks, loaded guns in reach "+guns);
        expect(guns>=2,"actual ammo and range");
    }

    static Unit ship(UnitType type,int j,boolean steer){
        Unit u=type.spawn(state.rules.waveTeam,(244+j*3)*tilesize,(222+j%3)*tilesize);
        if(steer) u.controller(new AIController(){
            public void updateMovement(){moveTo(world.tile(216,223),2); faceTarget();}
        });
        return u;
    }

    static void single(String file,boolean protect){
        load(file);
        state.rules.waves=false;
        if(protect) build(new FrontSupport());
        for(UnitType t:new UnitType[]{UnitTypes.risso,UnitTypes.minke,UnitTypes.bryde}){
            Unit u=ship(t,0,true);
            u.set(244*tilesize,223*tilesize);
            boolean through=false;
            for(int i=0;i<900 && !u.dead();i++){
                logic.update();
                if(!u.dead() && u.tileX()<=217) through=true;
            }
            System.out.println("scripted "+t.name+" protected="+protect+" through="+through+" hp="+(int)u.health);
            expect(protect ? !through && u.dead() : through,"single ship interception");
            if(!u.dead()) u.remove();
            for(int i=0;i<180;i++) logic.update();
        }
    }

    static void fleet(String file,boolean steer){
        load(file);
        if(steer){
            state.rules.waves=false;
            FrontSupport support=new FrontSupport();
            build(support);
            state.wave=13;
            state.tick+=1000;
            build(support);
        }
        Seq<Unit> fleet=new Seq<>();
        for(int j=0;j<6;j++) fleet.add(ship(j%3==0?UnitTypes.bryde:j%3==1?UnitTypes.minke:UnitTypes.risso,j,steer));
        IntSet middle=new IntSet(),inner=new IntSet();
        for(int i=0;i<1500;i++){
            logic.update();
            for(Unit u:fleet) if(!u.dead() && u.tileY()>=215 && u.tileY()<=229){
                if(u.tileX()<=229) middle.add(u.id);
                if(u.tileX()<=217) inner.add(u.id);
            }
        }
        System.out.println("fleet steer="+steer+" crossed middle="+middle.size+" inner="+inner.size+" alive="+fleet.count(u->!u.dead()));
    }
}
