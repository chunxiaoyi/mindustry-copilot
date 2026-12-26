package claudectl;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.Net;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import static mindustry.Vars.*;

/** Headless v160.9. No network. Optionally pass two local copies of the reports' saves, read only. */
public class CoolingCheck{
    static final Team us = Team.sharded;

    public static void main(String[] args){
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("cooling"));
                headless = true;
                loadLocales = false;
                Vars.loadSettings();
                Vars.init();
                content.createBaseContent();
                mods.loadScripts();
                content.createModContent();
                content.init();
                mods.loadModPatches();
                bases.load();
                logic = new Logic();
                netServer = new NetServer();
                Time.setDeltaProvider(() -> 1f);
            }

            public void update(){
                check(args);
                System.out.println("Cooling checks passed");
                System.exit(0);
            }
        }, 0f, t -> { t.printStackTrace(); System.exit(1); });
    }

    static void expect(boolean ok,String why){
        if(!ok) throw new AssertionError(why);
    }

    static void check(String[] args){
        synthetic(Blocks.water,false);
        synthetic(Blocks.tar,false);
        synthetic(Blocks.water,true);
        if(args.length==2){
            replay(args[0],true);
            replay(args[1],false);
        }else expect(args.length==0,"pass both private saves or neither");
    }

    static void prepare(){
        state.rules.canGameOver=state.rules.waves=false;
        for(Unit u:Groups.unit) if(u.team!=us) u.remove();
        Seat.player=Player.create();
        Seat.player.team(us);
        var c=us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us,c.x,c.y));
        GunRow.reset();
        GunRow.ahead();
    }

    static void face(GunRow row,int x,int y){
        Neck n=row.neck=new Neck();
        n.kinds=4;
        n.x=x; n.y=y; n.px=row.x; n.py=row.y+2;
        n.approach.add(x+world.width()*y);
        GunRow.all.add(row);
    }

    static void synthetic(Block source,boolean tight){
        logic.reset();
        state.rules=new Rules();
        state.rules.defaultTeam=us;
        world.loadGenerator(48,48,tiles->{
            for(int x=0;x<48;x++) for(int y=0;y<48;y++) tiles.set(x,y,new Tile(x,y,Blocks.stone,Blocks.air,Blocks.air));
            tiles.get(5,5).setBlock(Blocks.coreShard,us,0);
        });
        logic.play();
        prepare();
        for(Item i:content.items()) us.core().items.set(i,2000);
        for(int y:new int[]{17,23}) world.tile(19,y).setFloor(source.asFloor());
        if(tight){
            for(int x=20;x<24;x++) for(int y=24;y<=25;y++) world.tile(x,y).setFloor(Blocks.deepwater.asFloor());
            world.tile(19,17).setFloor(Blocks.stone.asFloor());
        }
        boolean wet=source==Blocks.water && !tight;
        GunRow row=new GunRow(20,20,0,2,4);
        face(row,22,36);
        row.item=Items.copper;
        Seq<BuildPlan> batch=row.grow((ItemTurret)Blocks.salvo,4);
        expect(batch.count(p->p.block==Blocks.mechanicalPump)==(wet?2:0),"one independent pump on each bank, never oil");
        expect(batch.count(p->p.block==Blocks.liquidRouter)==(wet?4:0),"a router for each barrel");
        exercise(row,batch,4,wet);
    }

    // Optional replay of the first two cooperation 05 captures. Rewind only
    // each reported battery in memory. Keep terrain, inlet and older end wall.
    static void replay(String file,boolean first){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(file));
        state.set(GameState.State.playing);
        prepare();
        int x=first?252:249,y=first?197:190,size=first?2:3;
        ItemTurret gun=(ItemTurret)(first?Blocks.salvo:Blocks.cyclone);
        for(int j=y;j<y+2*size;j+=size){
            Building old=world.build(x+1,j);
            expect(old.block==gun && old.liquids.get(Liquids.water)==0,"original dry gun");
        }
        if(first) expect(world.build(255,196).liquids.get(Liquids.water)>0,"original pump was full");
        for(int i=x+1;i<=x+size+3;i++) for(int j=y-1;j<y+6;j++){
            Building b=world.build(i,j);
            if(b==null || !first && i>=253 && j>=195) continue;
            if(b.block==gun || b.block==Blocks.mechanicalPump || b.block==Blocks.conduit ||
                b.block==Blocks.liquidRouter || b.block instanceof mindustry.world.blocks.defense.Wall) b.tile.setAir();
        }
        GunRow row=new GunRow(x,y,1,size,6);
        row.side=-1;
        face(row,280,205);
        row.item=first?Items.thorium:Items.metaglass;
        Seq<BuildPlan> batch=row.grow(gun,2);
        expect(batch.count(p->p.block==Blocks.mechanicalPump)==2,"two direct pumps on shallow water");
        exercise(row,batch,2,true);
    }

    static void exercise(GunRow row,Seq<BuildPlan> batch,int count,boolean wet){
        Seq<Building> guns=new Seq<>();
        for(BuildPlan p:batch){
            for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++) for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++)
                expect(world.build(x,y)==null,"overlap at "+x+","+y);
            world.tile(p.x,p.y).setBlock(p.block,us,p.rotation);
            if(p.block instanceof ItemTurret) guns.add(world.build(p.x,p.y));
        }
        expect(guns.size==count,"all gun positions preserved");
        expect(new GunRow.Screen(us.core()).solve(row,row.neck,null)==0,"continuous wall still feasible");
        Building belt=world.build(row.x,row.y);
        for(int i=0;i<600;i++){
            if(belt.acceptItem(belt,row.item)) belt.handleItem(belt,row.item);
            logic.update();
        }
        for(Building g:guns){
            float water=g.liquids.get(Liquids.water);
            System.out.println(g+" water="+water+" ammo="+((ItemTurret.ItemTurretBuild)g).totalAmmo);
            expect((water>0)==wet,"water delivered by the engine");
            expect(((ItemTurret.ItemTurretBuild)g).totalAmmo>0,"inlet can still feed every gun");
        }
    }
}
