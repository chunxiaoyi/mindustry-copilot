package claudectl;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.world.*;
import mindustry.entities.units.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import static mindustry.Vars.*;
class Game extends Lab{
    static CoreBuild home;
    static Unit me;
    static int good,bad;
    static boolean fail;
    static void check(String key,boolean positive,boolean ok,Object value){
        if(positive) good++; else bad++;
        fail |= !ok;
        System.out.println("CHECK\t"+key+"\t"+(positive?"normal":"risk")+"\t"+ok+"\t"+String.valueOf(value).replace('\n',' '));
    }
    static void require(boolean ok,String reason){
        if(!ok) throw new IllegalStateException("fixture: "+reason);
    }
    static void fresh(){
        player=null;
        logic.reset();
        Rules r=new Rules();r.waves=false;r.waveTimer=false;r.canGameOver=false;r.loadout=ItemStack.list();r.fog=false;
        state.rules=r;
        world.loadGenerator(74,50,tiles->{
            for(int x=0;x<74;x++)for(int y=0;y<50;y++)tiles.set(x,y,new Tile(x,y,Blocks.stone,Blocks.air,Blocks.air));
            tiles.get(40,20).setBlock(Blocks.coreShard,us,0);
        });
        state.rules=r;logic.play();r.canGameOver=false;
        home=us.core();home.items.clear();
        for(Item i:new Item[]{Items.copper,Items.lead,Items.graphite,Items.silicon,Items.titanium})home.items.set(i,600);
        me=UnitTypes.nova.spawn(us,24*8,16*8);
        me.controller(new AIController(){public void updateUnit(){}});
        me.updateBuilding=true;
        ticks(3); login(); SessionWire.clear();
    }
    static void login(){
        player=Player.create();player.name="exam";player.team(us);player.unit(me);player.set(me.x,me.y);
        me.controller(new AIController(){public void updateUnit(){}});
        me.updateBuilding=true;
    }
    static final String[] life={"own","same","rejoin","map"};
    static Building switchAt(Building old,String mode){
        int x=old.tileX(),y=old.tileY(),rot=old.rotation;Block k=old.block;
        if(mode.equals("own")) return old;
        if(mode.equals("rejoin")){
            SessionWire.rejoin();
            return old;
        }
        if(mode.equals("map"))fresh();
        else world.tile(x,y).setAir();
        Building b=put(k,x,y,rot);b.lastAccessed="friend";
        require(b!=old,"same object reused");return b;
    }
    static boolean queued(int x,int y){
        for(BuildPlan p:me.plans)if(p.x==x&&p.y==y)return true;return false;
    }
}
