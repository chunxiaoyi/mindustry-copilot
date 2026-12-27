package claudectl;

import java.util.List;
import mindustry.content.*;
import mindustry.game.SpawnGroup;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;
import static claudectl.WorldProjection.*;

/** Engine-backed checks of batch indexing, projection and noninterference. */
public final class WorldForecastCheck{
    public static void main(String[] args){
        start(()->{clock();funding();});
    }

    static void clock(){
        yard();
        state.rules.waves=state.rules.waveTimer=true;
        state.rules.winWave=5;
        state.rules.waveSpacing=1200;
        state.wave=1;
        state.wavetime=600;
        var group=new SpawnGroup(UnitTypes.dagger);
        group.begin=0;
        group.spacing=2;
        group.unitAmount=3;
        group.shields=20;
        group.shieldScaling=10;
        expect(WorldTimeline.count(group,1)==group.getSpawned(0) && WorldTimeline.count(group,1)==3,"first batch");
        expect(WorldTimeline.count(group,2)==0 && WorldTimeline.count(group,3)>0,"empty then live");
        expect(WorldTimeline.shield(group,3)==group.getShield(2),"shield index");
        expect(DefenseAssessment.hardness(group,2)==0 && DefenseAssessment.hardness(group,3)>0,"assessment follows timeline");
        var clock=WorldTimeline.capture();
        expect(clock.until(1)==10 && clock.until(3)==50 && clock.through(12)==4,"clock units");
        expect(WorldTimeline.count(group,5)==0 && WorldTimeline.count(group,0)==0,"past last or before first");
        state.wave=5;
        state.enemies=1;
        expect(WorldTimeline.capture().start()==4 && WorldTimeline.capture().until(4)==0,"residual");
        state.rules.attackMode=true;
        expect(WorldTimeline.count(group,5)==group.getSpawned(4),"attack objective is separate");
        state.rules.attackMode=false;
        state.rules.winWave=0;
        var synthetic=new SpawnGroup(UnitTypes.dagger);
        synthetic.begin=5;
        var extra=Broods.extra();
        extra.add(synthetic);
        try{
            expect(WorldTimeline.count(synthetic,5)==synthetic.getSpawned(5) && WorldTimeline.count(synthetic,5)>0,
                "enemy factories keep their own time base");
            expect(WorldTimeline.index(group,5)==4,"synthetic must not shift another source");
        }finally{extra.remove(synthetic,true);}
    }

    static void illegal(Runnable r){
        try{r.run();throw new AssertionError("expected rejection");}
        catch(IllegalArgumentException expected){}
    }

    static void funding(){
        yard();
        var c=us.core();
        var item=Items.thorium;
        int before=c.items.get(item),id=WorldForecast.pool(c);
        var other=world.tile(14,14);
        other.setBlock(Blocks.coreNucleus,us,0);
        var b=(mindustry.world.blocks.storage.CoreBlock.CoreBuild)other.build;
        expect(c.items==b.items && c.id!=b.id && WorldForecast.pool(b)==WorldForecast.pool(c),"shared inventory");
        expect(c.items.get(item)==before,"no free stock from another receiver");
        var balance=new Balance(100,10,5,5,15,5);
        var s=new Snapshot(10,3,id,item.id,120,balance,-60,2);
        expect(s.current(130,3) && !s.current(131,3) && !s.current(10,4),"expiration");
        expect(balance.available()==60 && run(s,List.of(),100,false).firstShortage()==60,"baseline");
        var cost=Event.bill("drill",0,30);
        var first=new Event("mine",20,0,1,id,c.id,60,true);
        var branch=List.of(cost,first);
        var hit=run(s,branch,100,false);
        var late=run(s,branch,100,true);
        expect(hit.minimum()==10 && hit.firstReceipt()==20 && hit.funded(),"first receipt");
        expect(late.firstShortage()==30 && late.skipped()==1 && Double.isNaN(late.firstReceipt()),"no speculative borrowing");
        var borrow=List.of(new Event("credit",0,0,100,id,c.id,0,false),Event.bill("unpaid",0,61));
        expect("unpaid".equals(run(s,borrow,20,false).reason()),"no same-frame credit");
        var full=run(s,List.of(borrow.get(0)),0,false);
        expect(full.overflow()==80 && full.end()==80,"saturate physical pool");
        illegal(()->run(s,List.of(cost,cost),20,false));
        illegal(()->run(s,List.of(first,cost),20,false));
        illegal(()->run(s,List.of(new Event("elsewhere",1,0,10,id+1,c.id,0,false)),20,false));
        expect("second".equals(run(s,List.of(cost,Event.bill("second",0,31)),5,false).reason()),"same pool cannot fund both");
        var t=timing(30,20,50,60);
        expect(t.returnSlack()==10 && t.deliverySlack()==-10 && t.latestStart()==-10,"independent deadlines");
        int[] prefix={0,20,40,45,65,85,90};
        var fixed=WorldForecast.response(prefix,180,40,20,false);
        var reacts=WorldForecast.response(prefix,180,40,20,true);
        expect(fixed.count()==3 && reacts.count()==5 && fixed.remaining()-reacts.remaining()==40,"next discretionary bill");
        expect(c.items.get(item)==before && id==WorldForecast.pool(c),"simulation did not spend");
    }
}
