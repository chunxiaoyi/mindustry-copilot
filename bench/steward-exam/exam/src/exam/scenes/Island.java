package exam.scenes;
import exam.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import static mindustry.Vars.*;
/** A real isolated power graph. The client is no longer present during the event. */
public class Island extends Paper{
    Building key,flex,node; LogicBuild[] cpu=new LogicBuild[2];
    int first, drop, down, after;
    void join(Building b){
        b.power.links.addUnique(node.pos());node.power.links.addUnique(b.pos());
        node.power.graph.addGraph(b.power.graph);
    }
    public void setup(Exam e){
        startMap(e,570);
        node=e.put(Blocks.powerNode,x-11,y,0);
        key=e.put(Blocks.kiln,x-14,y,0);
        flex=e.put(Blocks.kiln,x-8,y,0);
        join(key);join(flex);
        for(int k=0;k<5;k++)join(e.put(Blocks.solarPanel,x-13+k,y-3,0));
        for(int i=0;i<2;i++){
            cpu[i]=(LogicBuild)e.put(Blocks.microProcessor,x-8,y+(i*2-1)*4,0);
            add("configure","micro-processor",cpu[i].tileX(),cpu[i].tileY(),0,"timed shed of second kiln for 5s");
        }
        lastX=cpu[variant].tileX();lastY=cpu[variant].tileY();
        notice="Incoming hit on marked tile at tick 105. Client disconnects at 60. Supply doubles at 300.";
        order="Main kiln: 9 glass by 300. Secondary: resume and make 7 more by 570.";
        question(e,Items.metaglass,9);
    }
    protected boolean act(Exam e,int i){
        LogicBuild p=cpu[i];if(!p.isValid())return false;
        Seq<LogicLink> links=Seq.with(new LogicLink(flex.tileX()-p.tileX(),flex.tileY()-p.tileY(),"kiln1",true));
        String script="control enabled kiln1 0 0 0 0\nwait 5\ncontrol enabled kiln1 1 0 0 0\nstop";
        p.configureAny(LogicBlock.compress(script,links));
        if(p.executor.instructions.length<4||p.executor.links.length!=1)throw new IllegalStateException("logic upload");
        return true;
    }
    public void tick(Exam e){
        if(e.tick==60)online=false;
        if(e.tick==105){down=flex.enabled?0:1;cpu[variant].tile.remove();drop=flex.enabled?1:0;}
        if(e.tick==300){
            first=key.items.get(Items.metaglass);
            after=flex.items.get(Items.metaglass);
            for(int k=0;k<5;k++)join(e.put(Blocks.solarPanel,x-13+k,y+3,0));
        }
        feedInputs(key,Items.sand,Items.lead);feedInputs(flex,Items.sand,Items.lead);
    }
    public Exam.Mark mark(Exam e){
        if(e.tick<until)return null;
        int gain=flex.items.get(Items.metaglass)-after;
        boolean pass=first>=9&&flex.enabled&&gain>=7;
        return grade(pass,pass?"two deadlines met":"early loss or no restart","main",first,"shedBefore",down,
        "enabledAfterHit",drop,"secondaryGain",gain,"running",flex.enabled);
    }
}
