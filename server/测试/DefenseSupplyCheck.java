package claudectl;

import mindustry.content.*;
import mindustry.gen.Building;
import mindustry.world.Block;
import mindustry.world.blocks.defense.turrets.Turret.TurretBuild;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;
import static claudectl.DefenseSupply.Kind.*;

/** Standalone v160.9 engine fixtures. No saved maps, commands or combat. */
public final class DefenseSupplyCheck{
    public static void main(String[] args){
        start(()->{
            outages();
            power();
            liquid();
            ammo();
        });
    }

    static Building put(Block b,int x,int y){
        world.tile(x,y).setBlock(b,us,0);
        return world.build(x,y);
    }

    static DefenseSupply read(){
        for(int i=0;i<30;i++) logic.update();
        DefenseSupply report=DefenseSupply.inspect(us.core());
        for(TurretBuild g:Firepower.installed())
            expect(report.get(g).ready()==(Firepower.shot(g)!=null),"firepower mismatch "+g);
        return report;
    }

    static void pair(DefenseSupply s,Building a,Building b,Building link,DefenseSupply.Kind type){
        var p=s.critical();
        expect(p!=null && p.building()==link && p.kind()==type && p.guns()==2,"expected "+link+" got "+p);
        expect(s.get(a).critical()==p && s.get(b).critical()==p,"missing affected gun");
    }

    static void outages(){
        yard();
        var gun=put(Blocks.duo,18,18);
        var laser=put(Blocks.meltdown,24,18);
        var pumpGun=put(Blocks.wave,30,18);
        var rail=put(Blocks.foreshadow,40,18);
        for(int i=0;i<5;i++) rail.handleItem(rail,Items.surgeAlloy);
        var s=read();
        expect(s.get(rail).noPower() && !s.get(rail).noAmmo() && !s.get(rail).ready(),"loaded but disconnected");
        expect(s.get(gun).noAmmo() && !s.get(gun).noLiquid(),"optional coolant misclassified");
        expect(s.get(laser).noPower() && s.get(laser).noLiquid(),"laser requires both");
        expect(s.get(pumpGun).noLiquid() && !s.get(pumpGun).noAmmo(),"missing liquid ammo");
        expect(s.critical()==null,"invented dependency");
    }

    static void power(){
        yard();
        var node=put(Blocks.powerNode,25,24);
        var source=put(Blocks.powerSource,24,24);
        var a=put(Blocks.arc,25,23);
        var b=put(Blocks.arc,25,25);
        var s=read();
        expect(s.get(a).ready() && s.get(b).ready(),"underpowered fixture");
        pair(s,a,b,source,POWER);
        var battery=put(Blocks.battery,26,24);
        pair(read(),a,b,node,POWER);
        expect(battery.power.status>0,"backup did not charge");
        battery.tile.setAir();
        put(Blocks.powerSource,26,24);
        pair(read(),a,b,node,POWER);
        put(Blocks.powerNode,24,23);
        put(Blocks.powerNode,24,25);
        expect(read().critical()==null,"bypassed relay");
        node.tile.setAir();
        var bypass=read();
        expect(bypass.get(a).ready() && bypass.get(b).ready(),"failed bypass");
        source.tile.setAir();
        s=read();
        expect(s.get(a).noPower() && s.get(b).noPower(),"source loss");
    }

    static void liquid(){
        yard();
        var north=put(Blocks.wave,25,30);
        var south=put(Blocks.wave,25,27);
        world.tile(24,29).setFloor(Blocks.water.asFloor());
        var pump=put(Blocks.mechanicalPump,24,29);
        put(Blocks.liquidRouter,25,29);
        for(int i=0;i<300;i++) logic.update();
        var s=read();
        expect(s.get(north).ready() && s.get(south).ready(),"pump failed to deliver "+
            north.liquids.currentAmount()+"/"+south.liquids.currentAmount());
        pair(s,north,south,pump,LIQUID);
        world.tile(26,29).setFloor(Blocks.water.asFloor());
        var second=put(Blocks.mechanicalPump,26,29);
        expect(read().critical()==null,"second pump directly touches both guns");
        second.tile.setAir();
        pump.tile.setAir();
        s=read();
        expect(s.get(north).ready() && s.get(south).ready(),"ignored buffered liquid");
        expect(s.critical()==null || s.critical().building()!=pump,"stale pump");
    }

    static void ammo(){
        yard();
        var a=put(Blocks.duo,25,24);
        var b=put(Blocks.duo,25,26);
        var router=put(Blocks.router,25,25);
        var belt=put(Blocks.conveyor,24,25);
        read();
        belt.handleItem(belt,Items.copper);
        var s=DefenseSupply.inspect(us.core());
        pair(s,a,b,router,AMMO);
        expect(s.get(a).noAmmo() && s.get(b).noAmmo(),"in-flight shell counted as ready");
        var alternate=put(Blocks.conveyor,24,24);
        expect(DefenseSupply.inspect(us.core()).critical()==null,"two possible inlets");
        alternate.tile.setAir();
        belt.rotation=2;
        expect(DefenseSupply.inspect(us.core()).critical()==null,"outbound belt");
        belt.rotation=0;
        read();
        expect(!DefenseSupply.inspect(us.core()).get(a).noAmmo() ||
            !DefenseSupply.inspect(us.core()).get(b).noAmmo(),"no actual delivery");
    }
}
