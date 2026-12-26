package claudectl;

import mindustry.content.*;
import mindustry.world.*;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Controlled stock, permissions and storage geometry. Does not score survival. */
public final class IndustryTimingCheck{
    static void switches(){
        String[] keys={"investmentA","deliveryB","batteryC","supplyD","firstSupply","factoryAccess",
            "industrialWindow","partialSupply","siliconStart","reconstructorDuty"};
        boolean[] actual={GunInvestment.enabled,EconStep.Make.deliveryEnabled,AmmoDemand.enabled,
            AmmoEndurance.enabled,SupplyPlan.early,IntakeReserve.enabled,IndustryWindow.enabled,
            SupplyRelief.enabled,SiliconStart.enabled,AuraWorth.reconstructorDuty};
        for(int i=0;i<keys.length;i++){
            String value=System.getProperty("claudectl."+keys[i]);
            expect(actual[i]==(value==null || Boolean.parseBoolean(value)),keys[i]);
        }
    }

    static void stock(){
        var b=Auto.board;
        var c=us.core();
        var i=Items.metaglass;
        var plan=b.supply;
        c.items.set(i,2500);
        expect(plan.begin(b,c),"initial inventory");
        var s=plan.get(i);
        state.tick+=1800;
        c.items.remove(i,250);
        expect(plan.begin(b,c),"startup payment");
        plan.firstSource(c,i,900,600,false);
        expect(plan.goals.isEmpty(),"single withdrawal without a working battery");
        plan.firstSource(c,i,900,600,true);
        if(!SupplyPlan.early){
            expect(plan.goals.isEmpty(),"early disabled");
            return;
        }
        expect(plan.goals.size==1 && plan.goals.first().target()==2850,"first source");
        state.tick+=1800;
        c.items.add(i,200);
        plan.begin(b,c);
        plan.firstSource(c,i,900,600,true);
        expect(plan.goals.size==1 && plan.goals.first().target()==2850,"refund hides use or raises target");
        plan.request(i,3600,90,"urgent");
        plan.firstSource(c,i,900,600,true);
        expect(plan.goals.size==1 && plan.goals.first().target()==3600 && plan.goals.first().priority()==90,
            "lost higher priority");
        state.tick+=121;
        plan.begin(b,c);
        s.blueprint=true;
        plan.firstSource(c,i,900,600,true);
        expect(plan.goals.isEmpty(),"duplicate commissioned factory");
        s.blueprint=false;
        state.tick+=s.lead*60+1;
        plan.begin(b,c);
        plan.firstSource(c,i,900,600,true);
        expect(plan.goals.isEmpty(),"stale peak");
    }

    static void access(boolean link){
        yard();
        var b=Auto.board;
        b.clear();
        b.managed=true;
        Role.now=Role.ALONE;
        Role.handed=true;
        var c=us.core();
        if(link) world.tile(44,40).setBlock(Blocks.vault,us,0);
        for(var store:CoreHub.stores(c)) for(var side:Edges.getEdges(store.block.size)){
            var tile=world.tile(store.tileX()+side.x,store.tileY()+side.y);
            if(tile.block()==Blocks.air) tile.setBlock(Blocks.copperWall,us,0);
        }
        int x=link?46:43;
        world.tile(x,40).setAir();
        var a=b.supply.approach;
        a.update(c,Items.metaglass);
        expect(a.avoids(Items.copper,x,40)==IntakeReserve.enabled,"intake");
        expect(!a.avoids(Items.metaglass,x,40),"excluded own product");
        expect(a.avoids(null,x+3,40)==IntakeReserve.enabled,"outer reach");
        expect(!b.reserved(x,40),"advisory should not own land");
        world.tile(x+3,40).setBlock(Blocks.copperWall,us,0);
        a.update(c,Items.metaglass);
        expect(!a.avoids(null,x,40),"blocked approach");
        world.tile(x+3,40).setAir();
        a.update(c,Items.metaglass);
        state.tick+=361;
        expect(!a.avoids(null,x,40),"stale reservation");
        a.update(c,Items.metaglass);
        Role.now=Role.HELP;
        expect(!a.avoids(null,x,40),"human takeover");
        Role.now=Role.ALONE;
        b.supply.reset();
        expect(!a.avoids(null,x,40),"map reset");
    }

    static void geometry(){
        var cells=new arc.struct.IntSet();
        var l=arc.struct.Seq.with(new mindustry.entities.units.BuildPlan(22,21,0,Blocks.itemBridge),
            new mindustry.entities.units.BuildPlan(23,21,0,Blocks.kiln));
        expect(EconStep.Make.current(l,cells),"adjacent legal site");
        l.add(new mindustry.entities.units.BuildPlan(24,22,0,Blocks.conveyor));
        expect(!EconStep.Make.current(l,cells),"missed overlap with multiblock");
        l.pop();
        l.add(new mindustry.entities.units.BuildPlan(22,21,0,Blocks.conveyor));
        expect(!EconStep.Make.current(l,cells),"bridge occupied twice");
        l.pop();
        world.tile(22,21).setBlock(Blocks.powerNodeLarge,us,0);
        expect(!EconStep.Make.current(l,cells),"completed node did not invalidate survey");
    }

    static void gridWait(){
        yard();
        var board=Auto.board;
        board.clear();
        board.managed=true;
        Role.now=Role.ALONE;
        Role.handed=true;
        var c=us.core();
        var i=Items.metaglass;
        c.items.set(i,2000);
        var s=board.supply;
        s.begin(board,c);
        s.request(i,3000,60,"test");
        var e=new Econ();
        e.income=new float[content.items().size];
        var print=DeliveryRetryCheck.glass();
        var make=new EconStep.Make(e,print,i);
        make.plans.add(new mindustry.entities.units.BuildPlan(20,20,0,Blocks.kiln));
        make.finish();
        make.needs=180;
        make.loose=true;
        make.rate=50;
        var failed=new EconStep.Attach(e,print,i,false);
        failed.fails("no tiles free at the core");
        var offers=arc.struct.Seq.<EconStep>with(failed,make);
        expect(e.blocker(i,offers).contains("power"),"failed layout masked power");
        s.delay(i,30,"power");
        expect(s.approach.overlaps(Items.silicon,make.plans)==IntakeReserve.enabled,"untracked waiting footprint");
        expect(!s.approach.overlaps(i,make.plans) && !board.reserved(20,20),"self or hard conflict");
        s.approach.watch(c,s);
        expect(!s.available(s.goals.first(),c),"unpowered");
        state.tick++;
        s.delay(i,30,"no way into the core");
        expect(!s.approach.overlaps(Items.silicon,make.plans),"route failure supersedes wait");
        state.tick++;
        expect(e.blocker(i,offers).contains("power"),"missing renewed power request");
        s.delay(i,30,"power");
        world.tile(15,15).setBlock(Blocks.steamGenerator,us,0);
        world.tile(14,15).setBlock(Blocks.powerSource,us,0);
        world.build(14,15).placed();
        for(int n=0;n<30;n++) DeliveryRetryCheck.tick();
        expect(Power.spare(world.build(15,15))>=3,"fixture grid");
        s.approach.watch(c,s);
        expect(s.available(s.goals.first(),c)==IntakeReserve.enabled,"grid wake");
        expect(s.approach.deferOptional(make.plans)==IntakeReserve.enabled,"protect review");
        expect((s.approach.boost(s.goals.first())>0)==IntakeReserve.enabled,"reprioritize");
        state.tick+=1201;
        expect(!s.approach.deferOptional(make.plans) && s.approach.boost(s.goals.first())==0,"release review");
        make.loose=false;
        e.spare=200;
        expect(e.blocker(i,offers).contains("no improving"),"powered");
    }

    public static void main(String[] args){
        start(()->{
            switches();
            yard();
            Auto.board.clear();
            Auto.board.managed=true;
            stock();
            access(false);
            access(true);
            gridWait();
            geometry();
        });
    }
}
