package claudectl;
import exam.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.ai.types.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import java.util.*;
import static mindustry.Vars.*;
/** Direct probes of the submitted Java classes. No real network or player data. */
public class ReviewProbe implements Scene{
    Map<String,Object> n=new LinkedHashMap<>();
    Building replaced; Unit craft; LogicBuild cpu;
    boolean stole;
    class Crash extends Algo{
        int stops;
        Crash(){super("crash",1,"controlled failure");on=true;}
        public void run(Board b){throw new IllegalStateException("intentional");}
        public void stop(){stops++;}
    }
    public void setup(Exam e){
        e.field(74,50,Blocks.coreShard,40,20);
        player=Player.create();player.name="Exam";player.team(Team.sharded);player.unit(e.hands);
        e.hands.set(5*8,20*8);e.hands.addItem(Items.graphite,5);
        Pilot.dropOff(e.hands);
        n.put("cargoLeft",e.hands.stack.amount);
        e.hands.set(24*8,16*8);
        e.core.items.set(Items.copper,600);e.core.items.set(Items.lead,200);
        Board b=new Board(); Crew crew=new Crew();
        // One coordinate, two different buildings. No packet is sent.
        e.put(Blocks.conveyor,27,22,0);
        Board.Need cut=b.post("douse","cut",Board.Kind.REMOVE,27,22,83,120,"cut");
        cut.plans.add(new BuildPlan(27,22));
        replaced=e.put(Blocks.copperWall,27,22,0);
        replaced.lastAccessed="friend";
        crew.run(b);
        boolean queued=false;for(BuildPlan p:e.hands.plans)if(p.breaking&&p.x==27&&p.y==22)queued=true;
        n.put("replacementQueued",queued);
        crew.stop();
        n.put("stillTaken",cut.taken!=null);
        b.drop("cut");
        n.put("queueAfterStop",e.hands.plans.size);
        // Standing supply survives cancellation.
        Building dst=e.put(Blocks.duo,31,23,0);
        Board.Need sup=b.post("ammo","fill",Board.Kind.SUPPLY,31,23,80,120,"ammo");sup.item=Items.copper;
        crew.run(b); b.drop("fill");crew.run(b);crew.stop();
        n.put("standingSupply",Pilot.supplies.containsKey(dst));
        // Old queue collision.
        e.hands.addBuild(new BuildPlan(31,24,0,Blocks.conveyor));
        String reason=Plan.whyNot(Blocks.conveyor,31,24,1,null);
        if(reason==null)Plan.commit(Seq.with(new BuildPlan(31,24,1,Blocks.conveyor)),true);
        boolean present=false;for(BuildPlan p:e.hands.plans)if(p.x==31&&p.y==24&&p.rotation==0)present=true;
        n.put("manualPlanReplaced",!present);
        // Algorithm exception path.
        Crash c=new Crash(); Auto.algos.clear();Auto.algos.add(c);Auto.on=true;
        double saved=state.tick;
        for(int i=0;i<3;i++){state.tick=saved+i;Auto.tick();}
        state.tick=saved;Auto.on=false;Auto.algos.clear();
        n.put("disabled",!c.on);n.put("stops",c.stops);
        Unit f=UnitTypes.flare.spawn(Team.sharded,e.core.x,e.core.y+32);
        if(!(f.controller() instanceof CommandAI))f.controller(new CommandAI());
        ((CommandAI)f.controller()).commandPosition(new arc.math.geom.Vec2(64,64));f.lastCommanded="friend";
        Herd.reset();
        n.put("claimBeforePoll",Herd.claim(f,"mine",1,"claim"));
        n.put("hasOrder",((CommandAI)f.controller()).hasCommand());
        // A different processor now occupies the same post.
        cpu=(LogicBuild)e.put(Blocks.microProcessor,36,18,0);
        cpu.updateCode("set human 1\nend");
        Haul.Manager m=new Haul.Manager(Team.sharded,new Haul.Manager.Out(){
            public void write(LogicBuild p,byte[] config){if(p==cpu){n.put("writesForeign",true);p.configureAny(config);}}
            public void ask(String k,Seq<BuildPlan> s,float u,String why){}
            public void done(String k){}
            public boolean personal(Unit u){return u==craft;}
            public void log(String a,String z){}
        });
        Haul.Manager.Post post=new Haul.Manager.Post();
        post.core=(CoreBuild)e.core;post.x=36;post.y=18;post.block=(LogicBlock)Blocks.microProcessor;post.key="post";m.posts.add(post);
        craft=UnitTypes.flare.spawn(Team.sharded,e.core.x-16,e.core.y+16);craft.addItem(Items.copper,6);
        n.put("ladenFree",Haul.free(craft));
        // real manager after team lists were refreshed
        man=m;
        e.hands.controller(new AIController(){@Override public void updateUnit(){}});
        player=null;
    }
    Haul.Manager man;
    public void tick(Exam e){
        if(e.tick==15)UnitTypes.flare.spawn(Team.sharded,e.core.x,e.core.y-24);
        if(e.tick==30){
            n.put("available",man.usable(UnitTypes.flare)); n.put("typeEligible",Haul.carrier(UnitTypes.flare));
            man.second=9;man.tick();n.put("overwritten",Haul.ours(cpu));
        }
        if(craft.controller() instanceof LogicAI)stole=true;
    }
    public Exam.Mark mark(Exam e){
        if(e.tick<180)return null;
        n.put("replacementGone",!replaced.isValid() && world.build(27,22)==null);n.put("ownedUnitTaken",stole);
        boolean ok=!(Boolean.TRUE.equals(n.get("overwritten"))||Boolean.TRUE.equals(n.get("replacementQueued"))||Boolean.TRUE.equals(n.get("standingSupply"))||Boolean.TRUE.equals(n.get("manualPlanReplaced"))||Boolean.TRUE.equals(n.get("claimBeforePoll"))||((int)n.get("stops"))==0);
        return new Exam.Mark(ok,ok?"safe":"regression reproduced",n);
    }
}
