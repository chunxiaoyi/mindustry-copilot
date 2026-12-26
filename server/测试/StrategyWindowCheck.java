package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Controlled route forecasts, real turrets, a real survey from the paid
 * delivery fixture. Do not use timing of these tests as a survival score. */
public final class StrategyWindowCheck{
    private static class Forecast extends Solo{
        float air=2,land=2;
        int reads;
        @Override float at(boolean sky,int wave){reads++;return sky?air:land;}
    }

    static void window(){
        yard();
        var c=us.core();
        var b=Auto.board;
        b.clear();
        b.managed=true;
        var w=b.window;
        var solo=new Forecast();
        state.rules.waves=state.rules.waveTimer=true;
        state.wavetime=90*60;
        state.rules.waveSpacing=60*60;
        int count=0;
        for(int x:new int[]{25,30,35}){
            world.tile(x,40).setBlock(Blocks.cyclone,us,0);
            var gun=(TurretBuild)world.build(x,40);
            gun.handleStack(Items.metaglass,20,Seat.player.unit());
            count++;
        }
        expect(Solo.turrets().size==count && !solo.spare(1),"legacy 4-gun gate");
        for(int i=0;i<3;i++) logic.update();
        expect(solo.industrySafe(w),"ready three "+w.status()+" ready="+Solo.turrets().count(t->t.hasAmmo() && t.enabled));
        var shared=new MainLine(solo);
        var first=shared.forecast(c,2);
        int checks=solo.reads;
        expect(first==shared.forecast(c,2) && checks==solo.reads && !first.due() && first.publish(w),
            "same frame must use the same bid");
        state.tick++;
        state.wavetime=60*60;
        solo.air=1.5f;
        expect(!solo.industrySafe(w),"cannot borrow MainLine margin");
        var urgent=shared.forecast(c,2);
        expect(urgent!=first && urgent.air() && urgent.due() && !urgent.publish(w),"industry borrowed urgent time");
        state.tick++;
        solo.air=.25f;
        expect(!solo.industrySafe(w),"uncovered air");
        solo.air=2;
        world.build(25,40).enabled=false;
        expect(!solo.industrySafe(w),"disabled turret");
        world.build(25,40).enabled=true;
        world.tile(20,40).setBlock(Blocks.duo,us,0);
        expect(!solo.industrySafe(w),"empty gun");
        ((TurretBuild)world.build(20,40)).handleStack(Items.copper,10,Seat.player.unit());
        for(int i=0;i<3;i++) logic.update();
        state.tick++;
        expect(solo.industrySafe(w),"ready four "+w.status());
        state.tick++;
        solo.land=.5f;
        expect(!solo.industrySafe(w),"more guns, weak route");
        var bill=new ObjectFloatMap<mindustry.type.Item>();
        bill.put(Items.copper,11000);
        var paid=new MainLine.Offer("test",()->false);
        paid.takes.put(Items.copper,11000);
        var due=new MainLine.Forecast(3,false,true,149f/60,true,null,1,null,1,paid,.9f,2,null);
        expect(due.due() && !due.publish(w),"ignored reinforcement wait");
        var pieces=new Seq<BuildPlan>();
        for(int i=0;i<30;i++) pieces.add(new BuildPlan(38+i,50,0,Blocks.copperWallLarge));
        expect(w.update(3,180,30,"priced",bill) && !w.fits(c,pieces,true),"material conflict");
        expect(w.update(0,100,16,"bounded",bill) && w.fits(c,pieces,true) && !w.fits(c,pieces,false),"segment/whole");
        b.outlook(true,null,0);
        expect(b.canExpand(),"fresh lease");
        state.wave++;
        expect(!b.canExpand() && !w.fits(c,pieces,true),"lease crossed a wave");
        w.update(0,100,16,"bounded",bill);
        state.tick+=61*16;
        expect(!w.fits(c,pieces,true),"expired");
        state.rules.waves=false;
    }

    static void silicon(){
        var hold=new SiliconStart();
        expect(!hold.defer(3000,2700,1400,false),"ample");
        expect(hold.defer(2400,1880,1560,false),"no survey");
        hold.surveyed(510);
        state.tick+=60*21;
        expect(hold.defer(2400,1880,1560,false),"startup shortfall");
        expect(!hold.defer(2400,2180,1560,false),"both fit");
        expect(!hold.defer(2400,1880,1560,true),"already supplied");
        state.tick+=60*25;
        expect(!hold.defer(2400,1880,1560,false),"permanent hold");
        hold.reset();
        expect(hold.defer(2400,1880,1560,false),"map reset");
        hold.surveyed(0);
        expect(!hold.defer(2400,1880,1560,false),"unroutable");
        hold.reset();
        hold.defer(2400,1880,1560,false);
        state.tick+=60*20;
        expect(!hold.defer(2400,1880,1560,false),"survey timeout");
    }

    static void field(Econ e,String key,Object value) throws ReflectiveOperationException{
        var f=Econ.class.getDeclaredField(key);
        f.setAccessible(true);
        f.set(e,value);
    }

    static void relief() throws ReflectiveOperationException{
        var k=DeliveryRetryCheck.attempt(true,1,false,true);
        expect(k.fail==null && k.allowed() && k.gain()>0,"fixture");
        var e=k.e;
        var c=us.core();
        var i=k.item;
        c.items.set(i,100);
        e.taken=new float[content.items().size];
        e.model=new EconModel();
        e.spare=k.needs+100;
        e.now=i;
        field(e,"role",Role.ALONE);
        field(e,"aim",i);
        field(e,"need",1800f);
        field(e,"idle",Econ.never);
        var chain=Econ.class.getDeclaredField("chain");
        chain.setAccessible(true);
        @SuppressWarnings("unchecked") var list=(Seq<mindustry.type.Item>)chain.get(e);
        list.add(i);
        var method=Econ.class.getDeclaredMethod("time",Econ.Plot.class,mindustry.world.blocks.storage.CoreBlock.CoreBuild.class);
        method.setAccessible(true);
        for(float drain:new float[]{.5f,1,1.8f}){
            e.income[i.id]=-drain*k.gain();
            var p=new Econ.Plot(k);
            p.time=(float)method.invoke(e,p,c);
            e.plots=Seq.with(p);
            e.choose();
            System.out.println("drain="+(-e.income[i.id])+" gain="+k.gain()+" time="+p.time+" credit="+p.relief);
            expect(e.free==p && (drain<1?p.time<Econ.never:p.time==Econ.never && p.relief>0),"partial "+drain);
        }
        var b=Auto.board;
        b.supply.begin(b,c);
        c.items.set(Items.silicon,500);
        state.tick+=121;
        b.supply.begin(b,c);
        b.supply.request(Items.silicon,2500,90,"primary");
        b.supply.request(i,1800,60,"alternate");
        e.now=Items.silicon;
        list.set(0,e.now);
        field(e,"aim",e.now);
        field(e,"need",2500f);
        e.looked=Seq.with(k);
        var redirect=Econ.class.getDeclaredMethod("redirect",Board.class,mindustry.world.blocks.storage.CoreBlock.CoreBuild.class);
        redirect.setAccessible(true);
        e.spare=0;
        expect(!(boolean)redirect.invoke(e,b,c) && e.now==Items.silicon,"no power");
        e.spare=k.needs+100;
        expect((boolean)redirect.invoke(e,b,c) && e.now==i && e.free.relief>0,"alternate not rescored");
        expect(SupplyRelief.value(1520,900,0,177,96,1,10)>0,"sustained relief");
        expect(SupplyRelief.value(1520,900,0,0,96,1,10)==0,"one-time spend");
        expect(SupplyRelief.value(1520,900,0,177,96,11,10)==0,"late");
        expect(SupplyRelief.value(200,0,150,177,96,1,10)==0,"earlier outage");
        expect(SupplyRelief.value(200,0,20,177,96,.25f,10)>0,"timely payback");
    }

    public static void main(String[] args){
        start(()->{
            Deed.init();
            Role.now=Role.ALONE;
            Role.handed=true;
            window();
            silicon();
            try{relief();}catch(ReflectiveOperationException x){throw new AssertionError(x);}
        });
    }
}
