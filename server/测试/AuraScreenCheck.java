package claudectl;

import arc.files.Fi;
import arc.math.geom.Geometry;
import arc.struct.Seq;
import mindustry.content.*;
import mindustry.core.GameState;
import mindustry.entities.units.BuildPlan;
import mindustry.gen.Building;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Standalone with DepotCheck's isolated v160.9 harness. Optional read-only copies of reports 01 and 02. */
public class AuraScreenCheck{
    static ForceProjector shield;

    public static void main(String[] args){
        start(()->{
            shield=(ForceProjector)Blocks.forceProjector;
            Deed.init();
            for(int dir=0;dir<4;dir++) test(dir);
            setup(0);
            Neck.found().first().x=54;
            for(int y:new int[]{39,41}) world.tile(56,y).setBlock(Blocks.thoriumWallLarge,us,0);
            expect(!AuraScreen.covered(shield,50,40),"opposite bank cannot protect this shore");
            stage();
            if(args.length==2){
                replay(args[0],false);
                replay(args[1],true);
            }else expect(args.length==0,"pass two save copies or neither");
        });
    }

    static AuraSite scan(){
        var site=new AuraSite();
        for(Building b:us.data().buildings) site.look(b,0);
        site.rows(0,site.h);
        site.fits(shield.size,0,site.h);
        return site;
    }

    static void setup(int dir){
        yard();
        Auto.board.clear();
        Neck.reset();
        var gate=new Neck();
        gate.kinds=4;
        gate.x=50+Geometry.d4x(dir)*12;
        gate.y=40+Geometry.d4y(dir)*12;
        Neck.found().add(gate);
    }

    static void test(int dir){
        setup(dir);
        var site=scan();
        expect(!AuraScreen.covered(shield,50,40),"no physical screen");
        var plans=AuraScreen.propose(site,shield,50,40,new Seq<>());
        expect(plans!=null && plans.size==2,"two large walls on face "+dir);
        for(BuildPlan p:plans){
            expect(p.block instanceof Wall && p.block.size==2 && Build.validPlace(p.block,us,p.x,p.y,0),"placeable large wall");
            expect(!Plan.overlap(p.block,p.x,p.y,shield,50,40),"keep the projector clear");
            world.tile(p.x,p.y).setBlock(p.block,us,0);
        }
        expect(AuraScreen.covered(shield,50,40) && AuraScreen.propose(site,shield,50,40,new Seq<>()).isEmpty(),
            "reuse standing walls");
        world.tile(plans.first().x,plans.first().y).setAir();
        expect(!AuraScreen.covered(shield,50,40),"exposed after loss");
        expect(AuraScreen.covered(Blocks.mender,50,40) && AuraScreen.covered(shield,25,25),"rear and other projectors unchanged");
    }

    static void stage(){
        setup(0);
        var aura=new Aura();
        var site=scan();
        var spot=new AuraHalo.Spot(new AuraHalo.Kind(shield,false),50,40,null);
        var walls=AuraScreen.propose(site,shield,50,40,new Seq<>());
        var plans=Seq.with(new BuildPlan(50,40,0,shield));
        plans.addAll(walls);
        var board=Auto.board;
        try{
            var ask=Aura.class.getDeclaredMethod("ask",Board.class,AuraHalo.Spot.class,String.class,String.class,
                Seq.class,float.class,int.class,int.class,float.class,float.class);
            var refresh=Aura.class.getDeclaredMethod("refresh",Board.class);
            ask.setAccessible(true);
            refresh.setAccessible(true);
            ask.invoke(aura,board,spot,"screen","test",plans,40f,50,40,-1f,0f);
            var first=board.get("screen");
            expect(first.plans.size==2 && first.plans.allMatch(p->p.block instanceof Wall)
                && board.get("screen:later").taken!=null,"only walls released to builders");
            int metal=us.core().items.get(Items.thorium);
            expect(Plan.order(new Seq<>(first.plans),false,"aura","screen")==null,"queue walls");
            var u=Seat.player.unit();
            for(int i=0;i<1800 && !AuraScreen.covered(shield,50,40);i++){
                Plan.guard(u);
                u.updateBuilding(true);
                logic.update();
            }
            expect(AuraScreen.covered(shield,50,40) && us.core().items.get(Items.thorium)<metal,"walls built and paid");
            refresh.invoke(aura,board);
            expect(board.get("screen")!=null && board.get("screen").plans.size==1 &&
                board.get("screen").plans.first().block==shield,"now the projector can start");
            var p=walls.first();
            world.tile(p.x,p.y).setAir();
            refresh.invoke(aura,board);
            expect(board.get("screen")==null && board.get("screen:later")==null,"drop if wall lost before start");
            System.out.println("paid wall construction, staged release and cancellation passed");
        }catch(ReflectiveOperationException e){
            throw new AssertionError(e);
        }
    }

    static void replay(String path,boolean built){
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(path));
        state.set(GameState.State.playing);
        seat();
        Neck.reset();
        Neck.all(us.core());
        var site=scan();
        expect(Neck.faces(251,206,shield.radius/tilesize,7).primary()==0,"east shore");
        expect(!AuraScreen.covered(shield,251,206) && AuraScreen.propose(site,shield,251,206,new Seq<>())==null,
            "cannot screen the original site");
        if(built) expect(world.build(251,206).block==shield,"actual exposed projector");
        else{
            expect(Plan.whyNot(shield,251,206,0,null)==null,"site otherwise placeable");
            var pick=new AuraPicker(site);
            pick.halo[AuraHalo.SHIELD]=new AuraHalo(AuraHalo.SHIELD,1);
            expect(!pick.works(new AuraHalo.Spot(pick.plain(shield),251,206,null),true)
                && pick.refused.get("no wall in front",0)==1,"normal picker rejects before wiring");
        }
        int alternatives=0;
        for(int x=239;x<=263;x++) for(int y=194;y<=218;y++){
            if((x-251)*(x-251)+(y-206)*(y-206)>144 || !site.free(shield,x,y,new Seq<>())
                || Plan.whyNot(shield,x,y,0,null)!=null) continue;
            if(AuraScreen.propose(site,shield,x,y,new Seq<>())!=null) alternatives++;
        }
        System.out.println("wave "+state.wave+" old site rejected, nearby sites before wiring "+alternatives);
        expect(alternatives>0,"other sites survive");
    }
}
