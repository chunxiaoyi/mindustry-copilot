package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.production.Drill;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** The same survey and demolition path for every breakable neutral block.
 * Synthetic v160.9 yard only. No schematics, user saves or network. */
public final class RuinCoverageCheck{
    public static void main(String[] args){
        start(RuinCoverageCheck::check);
    }

    static Plan.Route straight(Block belt){
        var item=belt.hasItems ? Items.copper : null;
        var route=Plan.route(belt,46,40,50,40,null,item);
        return Plan.neat(belt,46,40,50,40,null,item,route);
    }

    static void samePlans(Seq<BuildPlan> a,Seq<BuildPlan> b,String where){
        expect(a.size==b.size,"plan size changed "+where);
        for(int i=0;i<a.size;i++){
            BuildPlan p=a.get(i), q=b.get(i);
            expect(p.block==q.block && p.x==q.x && p.y==q.y && p.rotation==q.rotation,"plan changed "+where+" #"+i);
        }
    }

    static void sameRoute(Plan.Route a,Plan.Route b,String where){
        samePlans(a.plans,b.plans,where);
        expect(a.cost==b.cost && a.bridges==b.bridges && a.junctions==b.junctions,"route cost changed "+where);
    }

    static Plan.Mine copper(){
        return Plan.mine(Items.copper,(Drill)Blocks.mechanicalDrill,Blocks.conveyor,1,48,40,3,40,40);
    }

    static void mining(){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        Gives.forget();
        for(int x=48;x<=49;x++) for(int y=40;y<=41;y++) world.tile(x,y).setOverlay(Blocks.oreCopper);
        var empty=copper();
        expect(empty.ore==4 && empty.belt.any() && empty.route.length>1,"control patch");
        world.tile(48,40).setBlock(Blocks.salvo,Team.derelict,0);
        var belt=empty.belt.first();
        world.tile(belt.x,belt.y).setBlock(Blocks.router,Team.derelict,0);
        world.tile(empty.ex,empty.ey).setBlock(Blocks.conveyor,Team.derelict,0);
        Gives.forget();
        var projected=copper();
        samePlans(empty.drills,projected.drills,"drills");
        samePlans(empty.belt,projected.belt,"ore collector");
        sameRoute(empty.route,projected.route,"ore route");
        var plans=new Seq<>(projected.drills);
        plans.addAll(projected.belt);
        plans.addAll(projected.route.plans);
        var area=Auto.board.clearance;
        expect(area.defer(plans) && area.work!=null && area.work.ruins.size==3 && Seat.player.unit().plans.isEmpty(),
            "defer the entire mine, including the route, without building fragments");
    }

    static void check(){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        var area=Auto.board.clearance;
        var core=us.core();
        var u=Seat.player.unit();
        Tile t=world.tile(48,40);
        var empty=straight(Blocks.conveyor);
        var pipe=straight(Blocks.conduit);
        expect(empty.length==5 && empty.bridges==0 && pipe.length==5 && pipe.bridges==0,"straight control routes");
        for(Block kind:new Block[]{Blocks.meltdown,Blocks.spectre,Blocks.foreshadow}){
            t.setBlock(kind,Team.derelict,0);
            expect(SiteClearance.repairable(t.build) && !SiteClearance.space(t) && !area.removable(t.build)
                && !area.eligible(t.build) && !Plan.clearRuin(t.build),"preserve "+kind);
            expect(!Plan.route(Blocks.conveyor,46,40,52,40,null,Items.copper).plans.contains(p->
                world.build(p.x,p.y)==t.build),"route around "+kind);
            t.setAir();
        }
        for(Block kind:new Block[]{Blocks.scrapWallLarge,Blocks.duo,Blocks.pneumaticDrill,Blocks.graphitePress,
                Blocks.conveyor,content.block("bridge-conveyor"),Blocks.powerNode,Blocks.liquidContainer,Blocks.container}){
            t.setBlock(kind,Team.derelict,0);
            Building b=t.build;
            if(b instanceof ItemTurret.ItemTurretBuild gun){
                gun.handleStack(Items.copper,3,u);
                expect(gun.totalAmmo>0,"real ammunition");
            }else if(b.items!=null) b.items.add(Items.copper,1);
            if(b.liquids!=null) b.liquids.add(Liquids.water,2);
            if(kind==content.block("bridge-conveyor")){
                world.tile(51,40).setBlock(kind,Team.derelict,0);
                b.configured(u,new arc.math.geom.Point2(3,0));
            }
            expect(!Econ.stands(new BuildPlan(48,40,0,kind)),"neutral does not count as built");
            var plan=Seq.with(new BuildPlan(48,40,0,Blocks.kiln));
            expect(area.removable(b) && SiteClearance.space(t),"can reclaim "+kind);
            expect(Grid.survey().free(48,40) && !new Grid().free(48,40),"only preview treats as clear "+kind);
            sameRoute(empty,straight(Blocks.conveyor),"belt through "+kind);
            sameRoute(pipe,straight(Blocks.conduit),"pipe through "+kind);
            expect(!Plan.route(Blocks.conveyor,46,40,50,40,plan,Items.copper).plans.contains(p->
                Plan.overlap(p.block,p.x,p.y,Blocks.kiln,48,40)),"retain reservation over "+kind);
            var g=new EconGround(new EconFlow(null,null),Seq.with((Building)core));
            while(!g.step(Long.MAX_VALUE)){}
            expect(g.fits(Blocks.kiln,48,40) && LocalIndustry.canAdd(Blocks.kiln,48,40,0,null),"preview "+kind);
            var found=new Seq<Building>();
            String why=area.inspect(plan,found);
            expect(why==null && found.size==1 && found.first()==b,"one original blocker "+kind+" "+why);
            expect(area.request(plan,core) && area.needed(b) && area.eligible(b),"schedule "+kind);
            expect(Plan.clearRuin(b),"order "+kind);
            boolean checked=false;
            for(int i=0;i<720 && u.plans.size>0;i++){
                Plan.guard(u);
                u.updateBuilding(true);
                logic.update();
                if(!checked && t.build instanceof ConstructBlock.ConstructBuild){
                    checked=true;
                    expect(new Flow(null,null).at(48,40)==null && new Drip(null).at(48,40)==null,
                        "a demolition is not a new supply "+kind);
                    sameRoute(empty,straight(Blocks.conveyor),"during demolition "+kind);
                    var endpoint=Plan.route(Blocks.conveyor,46,40,48,40,null,Items.copper);
                    expect(endpoint.plans.peek().x==48 && endpoint.plans.peek().y==40,"deconstruction is not an endpoint "+kind);
                }
            }
            // Cheap belts may disappear within one tick.
            if(kind==Blocks.graphitePress || kind==Blocks.liquidContainer)
                expect(checked,"observed dismantling in progress "+kind);
            expect(!b.isValid() && t.build==null && area.work.clear(),"demolish "+kind);
            sameRoute(empty,straight(Blocks.conveyor),"after demolition "+kind);
            expect(!area.request(plan,core) && Plan.whyNot(Blocks.kiln,48,40,0,null,"econ")==null,"recheck "+kind);
            System.out.println("cleared "+kind);
        }
        t.setBlock(Blocks.conveyor,Team.derelict,0);
        var same=Seq.with(new BuildPlan(48,40,0,Blocks.titaniumConveyor));
        Auto.board.managed=false;
        expect(!SiteClearance.space(t) && !straight(Blocks.conveyor).plans.contains(p->p.x==48 && p.y==40),
            "ordinary construction has no demolition permit");
        Auto.board.managed=true;
        expect(Plan.clearRuin(t.build),"queue controlled demolition");
        Pilot.held.add(new BuildPlan(48,40,0,Blocks.router));
        Plan.guard(u);
        expect(u.plans.isEmpty() && !area.removable(t.build) && !Plan.clearRuin(t.build) &&
            area.inspect(same,new Seq<>())!=null,"a new player order cancels demolition and direct replacement");
        Pilot.held.clear();
        var ally=Player.create();
        ally.team(us);
        ally.unit(UnitTypes.alpha.spawn(us,core.x,core.y));
        ally.add();
        ally.unit().plans.addLast(new BuildPlan(47,40,0,Blocks.kiln));
        expect(!area.removable(t.build) && !Plan.clearRuin(t.build),"protect allied project over a ruin");
        ally.unit().plans.clear();
        ally.remove();
        expect(area.removable(t.build),"reconsider after release");
        t.setBlock(Blocks.conveyor,us,0);
        expect(!SiteClearance.space(t) && !Plan.clearRuin(t.build),"leave friendly buildings");
        t.setBlock(Blocks.conveyor,Team.crux,0);
        expect(!SiteClearance.space(t) && !Plan.clearRuin(t.build),"leave foreign buildings");
        t.setBlock(ConstructBlock.get(1),Team.derelict,0);
        expect(!SiteClearance.space(t) && !Plan.clearRuin(t.build),"no construct counts as a ruin");
        t.setBlock(Blocks.stoneWall);
        expect(!SiteClearance.space(t),"rock is not an abandoned building");
        t.setBlock(Blocks.worldProcessor,Team.derelict,0);
        expect(!SiteClearance.space(t) && !Plan.clearRuin(t.build),"privileged map logic");
        t.setBlock(Blocks.scrapWall,Team.derelict,0);
        var plan=Seq.with(new BuildPlan(48,40,0,Blocks.kiln));
        expect(area.request(plan,core),"plan before the terrain changes");
        t.setAir();
        t.setFloor(Blocks.deepwater.asFloor());
        expect(area.work.clear() && area.inspect(plan,new Seq<>())!=null,"recheck terrain after clearance");
        t.setFloor(Blocks.stone.asFloor());
        t.setBlock(Blocks.salvo,Team.derelict,0);
        var factory=Seq.with(new BuildPlan(45,40,0,Blocks.multiplicativeReconstructor));
        var blocked=LocalIndustry.clearanceFootprint(factory);
        expect(factory.size==1 && blocked.size==2 && blocked.peek().x==48 &&
            area.request(blocked,core) && area.needed(t.build),"payload exit is cleared without ordering a placeholder");
        mining();
    }
}
