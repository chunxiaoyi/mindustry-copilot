package claudectl;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.Net;
import mindustry.world.*;
import mindustry.world.blocks.storage.StorageBlock.*;
import static mindustry.Vars.*;

/** v160.9 isolated headless check. Optional arguments are copies of private saves. */
public final class DepotCheck{
    static final Team us=Team.sharded;

    public static void main(String[] args){
        start(()->check(args));
    }

    static void start(Runnable test){
        platform=new Platform(){};
        net=new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("depot"));
                headless=true;
                loadLocales=false;
                Vars.loadSettings();
                Vars.init();
                content.createBaseContent();
                mods.loadScripts();
                content.createModContent();
                content.init();
                mods.loadModPatches();
                bases.load();
                logic=new Logic();
                netServer=new NetServer();
                Time.setDeltaProvider(()->1f);
            }
            public void update(){
                test.run();
                System.out.println("Checks passed");
                System.exit(0);
            }
        },0f,t->{t.printStackTrace(); System.exit(1);});
    }

    static void expect(boolean ok,String msg){
        if(!ok) throw new AssertionError(msg);
    }

    static void seat(){
        Seat.player=Player.create();
        Seat.player.team(us);
        Seat.player.unit(UnitTypes.alpha.spawn(us,us.core().x,us.core().y));
        Book.reset();
    }

    static void yard(){
        logic.reset();
        state.rules.defaultTeam=us;
        state.rules.waves=state.rules.canGameOver=false;
        world.loadGenerator(80,80,tiles->{
            for(int x=0;x<80;x++) for(int y=0;y<80;y++) tiles.set(x,y,new Tile(x,y,Blocks.stone,Blocks.air,Blocks.air));
            tiles.get(40,40).setBlock(Blocks.coreNucleus,us,0);
        });
        logic.play();
        seat();
        for(var item:content.items()) us.core().items.set(item,11000);
    }

    static int ports(){
        IntSet distinct=new IntSet();
        for(Port.End e:Ends.sink(new Grid(),Items.copper,null,true).ends) distinct.add(Point2.pack(e.x,e.y));
        return distinct.size;
    }

    /** Instant placement with cost deducted. No claim about travel time, construction or actual item flow. */
    static void fill(boolean clean){
        var c=us.core();
        int before=ports(), capacity=c.storageCapacity, large=0, small=0;
        while(true){
            String line=Depot.expand(c);
            if(line==null) line=Depot.wanted(c);
            if(line==null) break;
            expect(small+large<20,"nonterminating expansion");
            String[] a=line.split("[ ,]");
            Block b=content.block(a[1]);
            int x=Integer.parseInt(a[2]),y=Integer.parseInt(a[3]);
            expect(Depot.layout(c).contains(new Depot.Slot(b,x,y),false),"outside the chosen ring: "+line);
            expect(Build.validPlace(b,us,x,y,0),"invalid "+line);
            for(int i=Plan.lo(b,x);i<=Plan.hi(b,x);i++) for(int j=Plan.lo(b,y);j<=Plan.hi(b,y);j++)
                expect(world.build(i,j)==null && world.tile(i,j).overlay().itemDrop==null,"would cover existing property or ore");
            for(var cost:b.requirements){
                int need=Math.round(cost.amount*state.rules.buildCostMultiplier);
                expect(c.items.get(cost.item)>=need,"unfunded order");
                c.items.remove(cost.item,need);
            }
            world.tile(x,y).setBlock(b,us,0);
            expect(world.build(x,y) instanceof StorageBuild s && s.linkedCore==c && s.items==c.items,"unlinked storage");
            if(b==Blocks.vault) large++;
            else if(b==Blocks.container) small++;
            else throw new AssertionError(line);
        }
        int after=ports();
        System.out.println("wave "+state.wave+" added "+large+" vaults / "+small+" containers, ports "+before+" -> "+after+
            ", capacity "+capacity+" -> "+c.storageCapacity);
        if(clean){
            expect(large==8 && small==2 && c.storageCapacity==21600,"complete ring");
            expect(after>=36,"perimeter available to actual routing");
        }else expect(after>=before,"lost access");
    }

    /** Short on material twice. Only one vault now, then the containers, then the rest. */
    static void partial(){
        yard();
        var c=us.core();
        c.items.set(Items.titanium,250);
        c.items.set(Items.thorium,125);
        var ring=Depot.layout(c);
        expect(ring.size==10 && ring.contains(s->s.order().equals(Depot.wanted(c))),"reserved outlet on ring");
        fill(false);
        expect(c.storageCapacity==14000 && c.items.get(Items.titanium)==0 && c.items.get(Items.thorium)==0,
            "pay for exactly one vault");
        c.items.set(Items.titanium,3000);
        fill(false);
        expect(Depot.layout(c)==ring && c.storageCapacity==14600 && Depot.expand(c)==null,
            "only two permanent containers while waiting for thorium");
        c.items.set(Items.thorium,1800);
        fill(false);
        expect(Depot.layout(c)==ring && ring.allMatch(s->s.installed(c)) && c.storageCapacity==21600,
            "finish the original ring after resupply");
    }

    static void mismatch(){
        yard();
        var c=us.core();
        var rotated=Depot.ring(c,2);
        var aligned=rotated.find(s->s.block()==Blocks.container && s.x()<c.tile.x);
        world.tile(aligned.x(),aligned.y()).setBlock(aligned.block(),us,0);
        // A different legacy container touches the core, but matches no permitted rotation.
        world.tile(43,40).setBlock(Blocks.container,us,0);
        Building old=world.build(43,40);
        var ring=Depot.layout(c);
        expect(ring.allMatch(s->rotated.contains(s,false)) && Depot.x==aligned.x() && Depot.y==aligned.y(),
            "prefer existing exact alignment and reserve its outlet");
        fill(false);
        expect(world.build(43,40)==old && old.items==c.items && aligned.installed(c),"retain both existing stores");
        expect(Depot.layout(c)==ring && Depot.expand(c)==null && Depot.wanted(c)==null,
            "do not rotate or fill arbitrary gaps");
    }

    /** Five live blue belts. Count accepted units including those already in transit. */
    static void inlets(boolean cancel){
        yard();
        var core=us.core();
        var unit=Seat.player.unit();
        for(var s:Depot.ring(core,0)) if(s.y()!=44) world.tile(s.x(),s.y()).setBlock(s.block(),us,0);
        for(int x=38;x<=42;x++) for(int y=43;y<=54;y++) world.tile(x,y).setBlock(Blocks.titaniumConveyor,us,3);
        var upgrade=new CoreExpansion();
        expect(!upgrade.begin(core),"leave other players' belts alone");
        for(int x=38;x<=42;x++) for(int y=43;y<=54;y++) Deed.take(world.build(x,y),"cmd");
        int before=core.items.get(Items.lead),fed=0,started=0;
        int metal=core.items.get(Items.titanium);
        for(int tick=0;tick<3700;tick++){
            if(tick<3340) for(int x=38;x<=42;x++){
                Building b=world.build(x,53);
                if(b.acceptItem(b.back(),Items.lead)){b.handleItem(b.back(),Items.lead);fed++;}
            }
            if(cancel && tick==182) core.items.set(Items.titanium,0);
            if(!upgrade.resume(core) && tick>=180 && tick%60==0 && started<3 && upgrade.begin(core)) started++;
            Plan.guard(unit);
            unit.updateBuilding(true);
            logic.update();
        }
        int received=core.items.get(Items.lead)-before;
        expect(started==(cancel?1:3) && fed>2000 && fed==received,"all accepted lead reaches core");
        if(!cancel) expect(core.storageCapacity==21600 && metal-core.items.get(Items.titanium)==750,"pay for three vaults");
        for(int x=38;x<=42;x++){
            Building b=world.build(x,46);
            expect(b.rotation==3 && (cancel ? b.front().block==Blocks.titaniumConveyor :
                b.front().block==Blocks.vault && b.front().items==core.items),"all five ports live");
        }
        System.out.println("inlets, cancel="+cancel+", accepted "+fed+", received "+received);
    }

    /** One planned footprint, its conveyor home and a separate ruin. */
    static void clearance(){
        yard();
        var core=us.core();
        var u=Seat.player.unit();
        var board=Auto.board;
        board.clear();
        board.managed=true;
        var area=board.clearance;
        world.tile(34,40).setBlock(Blocks.scrapWall,Team.derelict,0);
        world.tile(51,40).setBlock(Blocks.scrapWallLarge,Team.derelict,0);
        world.tile(46,40).setBlock(Blocks.scrapWall,Team.derelict,0);
        world.tile(48,37).setBlock(Blocks.container,Team.derelict,0);
        world.build(48,37).items.add(Items.copper,2);
        world.tile(50,46).setBlock(Blocks.scrapWall,Team.derelict,0);
        world.tile(45,35).setBlock(Blocks.titaniumConveyor,Team.derelict,0);
        expect(area.removable(world.build(51,40)),"planning must not depend on crew availability");
        area.survey(core);
        Building wall=world.build(51,40),belt=world.build(46,40);
        expect(area.removable(wall) && area.removable(belt) && area.removable(world.build(48,37)),"derelict inventory is not ownership");
        Seq<BuildPlan> plan=Seq.with(new BuildPlan(51,40,0,Blocks.graphitePress));
        for(int x=50;x>=43;x--) plan.add(new BuildPlan(x,40,2,Blocks.conveyor));
        var preview=new Seq<Building>();
        expect(area.inspect(plan,preview)==null && preview.size==2 && !area.pending(),"preview has no side effects");
        expect(Plan.whyNot(Blocks.graphitePress,51,40,0,null,"econ")!=null,"real build still blocked");
        world.tile(52,41).setFloor(Blocks.deepwater.asFloor());
        expect(area.inspect(plan,new Seq<>())!=null && !area.request(plan,core),"deep water remains a blocker");
        world.tile(52,41).setFloor(Blocks.stone.asFloor());
        expect(area.request(plan,core) && area.needed(wall) && area.needed(belt) &&
            !area.needed(world.build(34,40)),"whole route reserved first");
        expect(area.nearby(world.build(50,46)) && area.nearby(world.build(45,35)) &&
            !area.needed(world.build(50,46)) && area.eligible(world.build(48,37)),"area and lane clearance includes derelict stores");
        for(Building b:Seq.with(belt,wall)){
            expect(area.pending(),"wait for all planned demolition");
            expect(Plan.clearRuin(b),"salvage permission");
            expect(area.inspect(plan,new Seq<>())==null,"queued removal is not a permanent wall");
            for(int i=0;i<600 && u.plans.size>0;i++){
                Plan.guard(u);
                u.updateBuilding(true);
                logic.update();
                if(world.build(b.tile.x,b.tile.y) instanceof mindustry.world.blocks.ConstructBlock.ConstructBuild c){
                    String why=area.inspect(plan,new Seq<>());
                    expect(why==null,"during removal: "+why+" "+c.activeDeconstruct+" "+c.prevBuild+" "+c.team+" original "+b.team);
                }
            }
            expect(!b.isValid(),"actually removed");
        }
        expect(!area.pending() && area.work.clear() && !area.request(plan,core),"site is ready");
        for(BuildPlan p:plan) expect(Build.validPlace(p.block,us,p.x,p.y,p.rotation),"clear footprint");
        expect(Plan.clearRuin(world.build(34,40)),"start last debris");
        world.tile(34,40).setBlock(Blocks.conveyor,us,0);
        Plan.guard(u);
        expect(u.plans.isEmpty() && world.build(34,40).team==us,"cancel on takeover");
        board.clear();
    }

    static void check(String[] args){
        Deed.init();
        clearance();
        inlets(true);
        inlets(false);
        partial();
        mismatch();
        yard();
        fill(true);
        yard();
        var c=us.core();
        c.items.set(Items.titanium,0);
        expect(Depot.expand(c)==null && Depot.wanted(c)==null,"empty treasury");
        c.items.set(Items.titanium,4000);
        Depot.look();
        expect(Depot.wanted(c)!=null,"first small store");
        Pilot.waiting.add(new BuildPlan(Depot.x,Depot.y,0,Blocks.router));
        expect(Depot.wanted(c)==null,"queued plan");
        Pilot.waiting.clear();
        world.tile(Depot.x,Depot.y).setBlock(Blocks.unloader,us,0);
        expect(Depot.wanted(c)==null,"late unloader");
        world.tile(40,44).setOverlay(Blocks.oreCopper);
        fill(false);
        yard();
        c=us.core();
        world.tile(43,40).setBlock(Blocks.container,us,0);
        expect(world.build(43,40).items==c.items,"attached container");
        expect(Build.validPlace(Blocks.vault,us,44,40,0),"engine allows in-place replacement");
        int old=c.storageCapacity;
        Build.beginPlace(Seat.player.unit(),Blocks.vault,us,44,40,0,null);
        expect(c.storageCapacity<old && world.build(43,40).items!=c.items,"upgrade would interrupt service");
        for(String path:args){
            logic.reset();
            mindustry.io.SaveIO.load(new Fi(path));
            state.set(GameState.State.playing);
            seat();
            fill(false);
        }
        if(args.length==3) bentInlets(args[2]);
    }

    /** The replay format omits ownership. Explicitly model the bot's own
     * conveyor ends in this test only. No new storage placed by hand. */
    static void bentInlets(String path){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(path));
        state.set(GameState.State.playing);
        seat();
        var c=us.core();
        var u=Seat.player.unit();
        state.rules.waves=state.rules.canGameOver=false;
        for(Unit other:Groups.unit) if(other.team!=us) other.remove();
        for(int i=0;i<4;i++) logic.update();
        for(Building b:us.data().buildings)
            if(b.block instanceof mindustry.world.blocks.distribution.Conveyor) Deed.take(b,"cmd");
        int old=c.storageCapacity,open=ports();
        var op=new CoreExpansion();
        for(int i=0;i<3000;i++){
            if(!op.resume(c) && i%60==0) op.begin(c);
            Plan.guard(u);
            u.updateBuilding(true);
            logic.update();
        }
        System.out.println("inlet replay, capacity "+old+" -> "+c.storageCapacity+", free ports "+open+" -> "+ports());
        expect(c.storageCapacity>=old+1000 && u.plans.isEmpty(),"vault on an existing input");
    }
}
