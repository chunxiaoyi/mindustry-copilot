package claudectl;

import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.Block;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;

import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Run twice, with -Dclaudectl.supplyD=false and with the development default, on v160.9. */
public final class AmmoEnduranceCheck{
    private static Building put(int x,int y,Block block,int d){
        world.tile(x,y).setBlock(block,us,d);
        return world.build(x,y);
    }

    private static void advance(int n){
        for(int i=0;i<n;i++){
            double tick=state.tick;
            logic.update();
            if(state.tick==tick) state.tick++;
            SupplyMeter.tick(us);
        }
    }

    private static GunRow row(int x,int y,int d){
        var row=new GunRow(x,y,d,1,3);
        row.item=Items.copper;
        GunRow.all.add(row);
        return row;
    }

    static void check(){
        yard();
        GunRow.reset();
        SupplyMeter.reset();
        var c=us.core();
        var tap=put(43,40,Blocks.unloader,0);
        tap.configured(Seat.player.unit(),Items.copper);
        var belt=put(44,40,Blocks.titaniumConveyor,0);
        put(45,40,Blocks.router,0);
        var a=(ItemTurretBuild)put(45,41,Blocks.duo,0);
        put(45,39,Blocks.titaniumConveyor,3);
        put(45,38,Blocks.router,0);
        var b=(ItemTurretBuild)put(46,38,Blocks.duo,0);
        var left=row(44,40,0);
        var right=row(45,39,3);
        var defense=new DefenseAssessment(new Solo());
        var kind=(ItemTurret)Blocks.duo;
        boolean d=AmmoEndurance.enabled;
        expect(left.many()==1 && right.many()==1,"physical batteries");
        c.items.set(Items.copper,0);
        SupplyMeter.tick(us);
        SupplyMeter.query(a,Items.copper);
        SupplyMeter.query(b,Items.copper);
        float dry=GunRow.rate(belt,Items.copper,null);
        expect(d ? dry==0 : dry>0, "empty extractor "+dry);
        c.items.set(Items.copper,2000);
        expect(GunRow.rate(belt,Items.copper,null)>0,"stocked tap is still a planning option");
        expect(!AmmoEndurance.needsFeed(left),"new line is not a proven fault");
        advance(300);
        float first=left.supply(), second=right.supply();
        System.out.println("D="+d+" empty tap="+dry+" delivered="+first+"/"+second+" magazines="+a.totalAmmo+"/"+b.totalAmmo);
        expect(a.totalAmmo>0 && b.totalAmmo>0 && first>0 && second>0,"both consumers received live copper");
        belt.applySlowdown(.1f,30f);
        float throttled=left.supply()+right.supply();
        if(d) expect(throttled>0 && throttled<=60.01f,"shared belt "+throttled);
        c.items.set(Items.copper,3);
        float shortStock=left.supply()+right.supply();
        if(d) expect(shortStock>0 && shortStock<=3*60f/25f+.001f,"shared stock counted twice "+shortStock);
        var copper=kind.ammoTypes.get(Items.copper);
        float uses=60f/kind.reload*copper.reloadMultiplier*kind.ammoPerShot;
        float longRounds=60f*uses*(AmmoEndurance.lasting(a,copper,60)+AmmoEndurance.lasting(b,copper,60));
        expect(Math.abs(longRounds-a.totalAmmo-b.totalAmmo-3*copper.ammoMultiplier)<.01f,"long fight "+longRounds);
        System.out.println("shared belt="+throttled+" 60s rounds="+longRounds);
        c.items.set(Items.copper,0);
        float empty=left.supply()+right.supply();
        if(d) expect(empty==0,"did not revoke cached credit");
        c.items.set(Items.copper,2000);
        belt.enabled=false;
        if(d) expect(left.supply()+right.supply()==0,"disabled shared trunk");
        belt.enabled=true;
        advance(1000);
        expect(a.totalAmmo==kind.maxAmmo && b.totalAmmo==kind.maxAmmo,"charged magazines");
        expect(!AmmoEndurance.needsFeed(left),"full stationary magazine");
        a.ammo.clear();
        a.totalAmmo=0;
        a.handleItem(c,Items.copper);
        a.handleItem(c,Items.graphite);
        var graphite=kind.ammoTypes.get(Items.graphite);
        var top=a.ammo.peek();
        float mixed=defense.lasts(a,graphite);
        expect(top==a.ammo.peek() && top.type()==graphite,"read mutated ammo order");
        if(d) expect(Math.abs(mixed-top.amount*kind.reload/(25f*60*graphite.reloadMultiplier*kind.ammoPerShot))<.001f,
            "credited wrong ammunition "+mixed);
        var lone=(ItemTurretBuild)put(20,20,Blocks.duo,0);
        lone.handleItem(c,Items.copper);
        float hand=defense.lasts(lone,kind.ammoTypes.get(Items.copper));
        if(d) expect(hand>0 && hand<.1f,"assumed manual supplies "+hand);
        float brief=AmmoEndurance.lasting(lone,copper,2);
        expect(Math.abs(brief*uses*2-lone.totalAmmo)<.001f,"short fight overcredit "+brief);
        expect(AmmoEndurance.lasting(lone,copper,.5f)==1,"short fight undercredit");
        System.out.println("three items="+shortStock+" empty="+empty+" graphite="+mixed+" unsupported="+hand);

        var vault=put(40,44,Blocks.vault,0);
        var secondTap=put(40,46,Blocks.unloader,1);
        secondTap.configured(Seat.player.unit(),Items.copper);
        put(40,47,Blocks.titaniumConveyor,1);
        put(40,48,Blocks.router,0);
        var other=(ItemTurretBuild)put(41,48,Blocks.duo,0);
        var remote=row(40,47,1);
        SupplyMeter.query(other,Items.copper);
        advance(240);
        expect(vault.items==c.items && other.totalAmmo>0,"linked storage exercised");
        c.items.set(Items.copper,3);
        float joint=left.supply()+right.supply()+remote.supply();
        if(d) expect(left.supply()>0 && remote.supply()>0 && joint<=7.201f,"shared vault "+joint);
        System.out.println("core+vault="+joint+" brief fraction="+brief);

        // Both assessment entry points must spend the same two rounds in the same exposure.
        a.enabled=b.enabled=other.enabled=false;
        var wave=defense.battle(c,1);
        wave.kinds.clear();
        wave.kinds.add(UnitTypes.dagger);
        wave.routes.clear();
        float all=defense.taken(false,UnitTypes.dagger,c,1);
        var neck=new Neck();
        neck.x=neck.px=23;
        neck.y=neck.py=20;
        wave.routes.add(neck);
        wave.shares.clear();
        float local=defense.taken(neck,UnitTypes.dagger,c,1);
        float expected=d ? AmmoWorth.against(kind,copper,UnitTypes.dagger)*lone.totalAmmo/uses :
            DefenseAssessment.bite(kind,copper,UnitTypes.dagger);
        expected*=Firepower.factor(lone,copper);
        System.out.println("exposure all="+all+" local="+local+" expected="+expected);
        expect(Math.abs(all-expected)<.01f && Math.abs(local-expected)<.01f,"engagement duration at both entry points");
    }

    public static void main(String[] args){start(AmmoEnduranceCheck::check);}
}
