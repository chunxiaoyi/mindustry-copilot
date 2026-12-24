package claudectl;

import mindustry.content.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.game.*;
import mindustry.gen.*;
import arc.struct.*;
import static mindustry.Vars.*;

// Supplemental, unscored. Use the same Lab but a different entry point.
class Bench extends Lab{
    static TurretBuild gun;
    static Waves.Wave get(Block block,boolean connected,boolean air,boolean enemy){
        logic.reset();Rules r=new Rules();state.rules=r;r.waves=true;r.waveTimer=true;r.canGameOver=false;r.airUseSpawns=true;
        r.spawns=new Seq<>();SpawnGroup g=new SpawnGroup(air?UnitTypes.flare:UnitTypes.dagger);g.spacing=0;r.spawns.add(g);
        world.loadGenerator(72,40,tiles->{
            for(int x=0;x<72;x++)for(int y=0;y<40;y++)tiles.set(x,y,new Tile(x,y,Blocks.stone,Blocks.air,Blocks.air));
            tiles.get(55,20).setBlock(Blocks.coreShard,us,0);tiles.get(6,20).setOverlayQuiet(Blocks.spawn);
            if(enemy)tiles.get(10,8).setBlock(Blocks.groundFactory,Team.crux,0);
        });
        state.rules=r;logic.play();r.canGameOver=false;
        gun=(TurretBuild)put(block,43,23,0);
        if(block==Blocks.lancer&&connected){var source=put(Blocks.powerSource,46,23,0);source.configureAny(gun.pos());}
        if(block==Blocks.wave&&connected)gun.liquids.add(Liquids.slag,20);
        if(block==Blocks.duo&&connected){gun.handleStack(Items.copper,3,null);gun.handleStack(Items.graphite,3,null);}
        ticks(20);int ammo=gun.totalAmmo;float hp=us.core().health,pow=gun.power==null?0:gun.power.status,liquid=gun.liquids==null?0:gun.liquids.currentAmount();
        Object head=gun.ammo.isEmpty()?null:gun.ammo.peek();int changes=world.tileChanges;int wave=state.wave;
        for(int i=0;i<2000;i++){
            state.tick++;
            Waves.Forecast f=Waves.look(us,1);
            if(f.waves().isEmpty())continue;
            if(g.spacing!=0||wave!=state.wave||ammo!=gun.totalAmmo||hp!=us.core().health||
               (gun.power!=null&&gun.power.status!=pow)||(gun.liquids!=null&&gun.liquids.currentAmount()!=liquid)||
               (head!=null&&head!=gun.ammo.peek())||world.tileChanges!=changes)throw new AssertionError("modified scene");
            return f.waves().first();
        }
        throw new AssertionError("unfinished");
    }
    static void run(String[] args){
        for(Block b:new Block[]{Blocks.lancer,Blocks.wave,Blocks.duo}){
            float off=get(b,false,false,false).lanes().first().have(),on=get(b,true,false,false).lanes().first().have();
            System.out.println("TEST "+b.name+" empty="+off+" supplied="+on);
            if(off!=0||on<=0)throw new AssertionError("supply "+b.name);
        }
        if(get(Blocks.lancer,true,true,false).lanes().first().have()!=0)throw new AssertionError("air");
        if(!Float.isNaN(get(Blocks.duo,true,false,true).holdChance()))throw new AssertionError("factory");
        System.out.println("TEST air excluded, factory unknown, no observed mutations");
    }
}
