package claudectl;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.Net;
import static mindustry.Vars.*;

/** v160.9, local industry regression. Pass the pre-expansion .msav as the only
 * argument and -Dclaudectl.localPlanning=true -Dclaudectl.catalog=<private folder>.
 * Use a disposable java.io.tmpdir. Saves are read only. Stop waves and give the
 * posted order one builder without combat or competing work. */
public class IndustryReplayCheck{
    static final Team us = Team.sharded;

    public static void main(String[] args){
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("industry-replay"));
                headless = true;
                loadLocales = false;
                Vars.loadSettings();
                Vars.init();
                content.createBaseContent();
                mods.loadScripts();
                content.createModContent();
                content.init();
                mods.loadModPatches();
                bases.load();
                logic = new Logic();
                netServer = new NetServer();
                Time.setDeltaProvider(() -> 1f);
            }

            public void update(){
                check(args);
                System.out.println("Industry replay passed");
                System.exit(0);
            }
        }, 0f, t -> { t.printStackTrace(); System.exit(1); });
    }

    static void expect(boolean ok, String what){
        if(!ok) throw new AssertionError(what);
    }

    static void check(String[] args){
        expect(args.length==1,"pass one local .msav");
        ServerSide.shelf();
        expect(Econ.library!=null && Econ.library.size>Shelf.prints.size,"local planning and catalog required");
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(args[0]));
        state.set(GameState.State.playing);
        Seat.player=Player.create();
        Seat.player.team(us);
        var core=us.core();
        expect(core!=null,"save must contain the friendly core");
        Seat.player.unit(UnitTypes.alpha.spawn(us,core.x,core.y));
        expect(!state.rules.infiniteResources && !core.cheating() && state.rules.buildCostMultiplier>0,"paid construction required");
        Role.now=Role.ALONE;
        Role.handed=true;
        var board=Auto.board;
        board.managed=true;
        var solo=new Solo();
        var econ=new Econ();
        state.rules.waves=state.rules.canGameOver=false;
        for(Unit u:Groups.unit) if(u.team!=us) u.remove();
        // A save has no ownership ledger. Even if we own the presses, the
        // shared ammunition line must prevent their retirement.
        for(Building b:us.data().buildings) if(b.block==Blocks.graphitePress) Deed.take(b,"cmd");
        int prev=core.items.get(Items.graphite);
        // Let the first order wait until the baseline minute has elapsed.
        for(int t=0;t<3600;t++){
            tick();
            if(t%60==0){
                solo.industry.outlook(board,core,solo);
                expect(board.canExpand() && board.shortOf==Items.graphite && board.target==core.storageCapacity/2,
                    "wrong goal "+board.shortOf+" target "+board.target);
            }
            if(t%2==0 && board.get(Econ.build)==null){
                econ.run(board);
                Thread reading=Econ.reader;
                if(reading!=null) try{
                    reading.join(30000);
                    expect(!reading.isAlive(),"local blueprint indexing timed out");
                }catch(InterruptedException e){
                    throw new AssertionError(e);
                }
            }
        }
        int baseline=core.items.get(Items.graphite)-prev;
        expect(baseline>0,"old presses never delivered");
        // The real planner can now choose the land under ruins. Give its
        // demolition orders the same moving Alpha as the new factory.
        int cleared=0;
        var main=new MainLine(solo);
        for(int t=0;t<60*180 && (board.get(Econ.build)==null || !Pilot.queueEmpty());t++){
            if(t%30==0){
                solo.industry.outlook(board,core,solo);
                main.survey(core,board);
                if(board.get(Econ.build)==null && main.prepare(core,false)) cleared+=Seat.player.unit().plans.size;
            }
            if(t%2==0 && board.get(Econ.build)==null) econ.run(board);
            Pilot.tick();
            Seat.player.unit().updateBuilding(true);
            tick();
        }
        System.out.println("clearance orders="+cleared);
        var order=board.get(Econ.build);
        if(order==null){
            for(var s:econ.looked) if(s.item==Items.graphite)
                System.err.println(s.getClass().getSimpleName()+" graphite, gain "+s.gain()+", failure "+s.fail);
            throw new AssertionError("no graphite order from the planner");
        }
        expect(econ.doing instanceof EconStep.Make,"expected blueprint construction");
        var make=(EconStep.Make)econ.doing;
        expect(make.item==Items.graphite && make.p.in.isEmpty() && make.p.dry(),"expected self-contained graphite plant");
        float rated=make.p.rate.item[Items.graphite.id];
        expect(Math.abs(rated-240f)<0.1f && make.rate>0 && econ.spare>=make.needs,"unexpected design or power deficit");
        expect(make.upgrade==null && !order.plans.contains(p->p.breaking),"must keep ammunition workshops");
        var prior=econ.books.lines.find(l->l.item==Items.graphite && l.ammo);
        expect(prior!=null && prior.makers.size==3,"expected three starter presses on the shared line");
        var originals=prior.nodes.map(n->n.build);
        originals.addAll(prior.makers.map(m->m.b));
        var plans=order.plans.copy();
        System.out.printf("graphite target=%d baseline=%d/min design=%.1f/min planned gain=%.1f/min pieces=%d%n",
            board.target,baseline,rated,make.rate,plans.size);
        int stockBefore=core.items.get(Items.graphite);
        String error=Plan.order(plans,false,"econ",Econ.build);
        expect(error==null,"unsafe order "+error);
        Unit unit=Seat.player.unit();
        int built=0;
        float far=0;
        while(built<60*300 && !Pilot.queueEmpty()){
            Pilot.tick();
            unit.updateBuilding(true);
            tick();
            built++;
            far=Math.max(far,unit.dst(core));
        }
        System.out.printf("build ticks=%d max distance=%.1f tiles graphite net during build=%d%n",
            built,far/tilesize,core.items.get(Items.graphite)-stockBefore);
        expect(Pilot.queueEmpty() && !plans.contains(p->p.tile().block()!=p.block),"unfinished blueprint");
        expect(stockBefore>core.items.get(Items.graphite),"no graphite spent on the new plant");
        expect(far>tilesize,"builder stayed at the core");
        var machine=plans.find(p->p.block==Blocks.multiPress);
        expect(machine!=null,"missing advanced press");
        var press=machine.tile().build;
        int[] result=new int[3];
        for(int i=0;i<result.length;i++){
            int stock=core.items.get(Items.graphite);
            for(int j=0;j<3600;j++){
                tick();
                econ.books.sample(Long.MAX_VALUE);
            }
            result[i]=core.items.get(Items.graphite)-stock;
            System.out.println("minute "+(i+1)+" graphite "+result[i]+" power "+press.power.status);
        }
        int scans=0;
        while(!econ.books.look(Long.MAX_VALUE)) expect(++scans<100,"flow graph did not settle");
        expect(econ.books.lines.contains(l->l.item==Items.graphite && !l.mixed && l.ammo && l.into.any() &&
            !prior.makers.contains(old->!l.makers.contains(m->m.b==old.b))),"ammunition line or old inlet lost");
        expect(econ.books.lines.contains(l->l.item==Items.graphite && !l.mixed && l.into.any() &&
            l.makers.contains(m->m.b==press)),"new factory not connected to core");
        expect(!originals.contains(b->b==null || !b.isValid()),"old line changed");
        expect(press.power.status>=0.95f,"new press not powered");
        expect(result[1]>2*baseline && result[2]>2*baseline,"no sustained increase");
    }

    static void tick(){
        double before=state.tick;
        logic.update();
        if(state.tick==before) state.tick++;
    }
}
