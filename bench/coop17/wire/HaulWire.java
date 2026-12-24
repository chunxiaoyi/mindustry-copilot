package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;
class HaulWire extends Game{
    Haul.Manager man;
    int writes;
    void post(LogicBuild cpu){
        man=new Haul.Manager(us,new Haul.Manager.Out(){
            public void write(LogicBuild p,byte[] config){writes++;p.configureAny(config);}
            public void ask(String k,Seq<BuildPlan> plans,float u,String why){}
            public void done(String k){}
            public boolean personal(Unit u){return false;}
            public void log(String a,String z){}
        });
        if(cpu==null)return;
        Haul.Manager.Post p=new Haul.Manager.Post();
        p.x=cpu.tileX();p.y=cpu.tileY();p.at=cpu;p.block=(LogicBlock)cpu.block;p.core=home;p.key="test";
        // Haul v3 keeps its own proof: the program and links it last saw confirmed. What stands there now was put there by us (install / take).
        p.known=cpu.code;p.links=cpu.links.copy();
        man.posts.add(p);
    }
    void end(boolean reset)throws Exception{
        HaulAuto auto=new HaulAuto();
        var f=HaulAuto.class.getDeclaredField("man");f.setAccessible(true);f.set(auto,man);
        if(reset)auto.reset();else auto.stop();
    }
    void poll(){man.second=9;man.tick();}
    static boolean free(Unit u){return Haul.free(u);}
    static void install(LogicBuild proc,Building dst){
        Haul.Job j=new Haul.Job();j.core=home;j.cores.add(home);j.at=proc;
        j.pens.add(new float[]{home.x/tilesize,home.y/tilesize,home.block.size/2f+14});j.slots=1;j.type=UnitTypes.flare;j.wants.add(Haul.supply(dst,Items.graphite,90));
        proc.configureAny(Haul.code(j).config());
    }
}
