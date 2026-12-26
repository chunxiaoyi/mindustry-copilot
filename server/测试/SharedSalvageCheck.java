package claudectl;

import arc.Events;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.BlockBuildEndEvent;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import java.util.Arrays;

import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Finite-resource v160.9 checks with the core pilots already in reach.
 * The only fixture edits are setup, takeover, and simulated seat removal. */
public final class SharedSalvageCheck{
    static Unit[] pilots;
    static int finished;

    public static void main(String[] args){
        start(() -> {
            Events.on(BlockBuildEndEvent.class,e -> {if(e.breaking) finished++;});
            int[] baseline = null;
            int solo = 0;
            for(int count : new int[]{1,2,4,8,16,28,32,64}){
                setup(count);
                BuildPlan root = order(48);
                for(int i=1;i<count;i++) share(i,root);
                int ticks = finish(48);
                var got = Arrays.stream(Blocks.fuse.requirements).mapToInt(s -> us.core().items.get(s.item)).toArray();
                System.out.println("pilots="+count+" ticks="+ticks+" refund="+Arrays.toString(got)+" ended="+finished);
                expect(finished==1 && us.core().items.total()>0,"single paid demolition");
                if(count==1){
                    baseline=got;
                    solo=ticks;
                }else{
                    expect(ticks<solo && Arrays.equals(baseline,got),"parallel work accelerated with one refund");
                }
            }
            int serial=pair(false), parallel=pair(true);
            expect(parallel<serial,"independent demolition may start before lead reaches it");
            System.out.println("two Fuse wrecks, serial="+serial+" parallel="+parallel);
            handoff();
            takeover();
            cancellation();
        });
    }

    static void setup(int n){
        People.crew.clear();
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        us.core().items.clear();
        state.rules.infiniteResources=false;
        state.rules.deconstructRefundMultiplier=.5f;
        pilots=new Unit[n];
        finished=0;
        Seat.player.unit().remove();
        for(int i=0;i<n;i++){
            Player p=i==0 ? Seat.player : Player.create();
            p.team(us);
            Unit u=pilots[i]=UnitTypes.gamma.create(us);
            u.spawnedByCore=true;
            u.set(us.core());
            u.add();
            p.unit(u);
            if(i>0) People.crew.add(p);
            p.add();
        }
    }

    static BuildPlan order(int x){
        var t=world.tile(x,40);
        t.setBlock(Blocks.fuse,Team.derelict,0);
        BuildPlan root=Plan.salvage(pilots[0],t.build);
        expect(root!=null && Plan.canShareSalvage(root),"authorized lead plan");
        return root;
    }

    static BuildPlan share(int i, BuildPlan root){
        BuildPlan copy=Plan.shareSalvage(pilots[i],root);
        expect(copy!=null && copy!=root && !Plan.canShareSalvage(copy),"one revocable copy for "+i);
        return copy;
    }

    static void tick(){
        for(Unit u:pilots) if(u.isAdded()){
            Plan.guard(u);
            u.updateBuilding(true);
        }
        logic.update();
    }

    static int finish(int x){
        int ticks=0;
        while(world.build(x,40)!=null && ticks<1800){
            tick();
            ticks++;
        }
        expect(world.build(x,40)==null,"unfinished after "+ticks);
        for(Unit u:pilots){
            Plan.guard(u);
            for(int i=0;i<u.plans.size;i++) expect(u.plans.get(i).x!=x,"stale copy");
        }
        return ticks;
    }

    static int pair(boolean split){
        setup(2);
        order(48);
        BuildPlan second=order(54);
        if(split) share(1,second);
        int ticks=finish(48)+finish(54);
        expect(finished==2,"two independent demolitions");
        return ticks;
    }

    static void handoff(){
        setup(3);
        BuildPlan first=order(48), second=order(54);
        expect(!Plan.clearRuin(second.build()),"normal duplicate blocked");
        BuildPlan copy=share(1,second);
        tick();
        expect(first.build() instanceof ConstructBuild && second.build() instanceof ConstructBuild,
            "start two distinct ruins in parallel");
        expect(!second.initialized && Plan.canShareSalvage(second),"lead keeps queued fallback");
        Plan.releaseSalvage(pilots[1],copy);
        Plan.releaseSalvage(pilots[0],second);
        expect(pilots[1].plans.isEmpty() && Plan.canShareSalvage(second),"release copy only");
        Player retiring=pilots[1].getPlayer();
        retiring.remove();
        People.crew.remove(retiring,true);
        pilots[1].remove();
        tick();
        expect(Plan.canShareSalvage(second),"progress survives worker departure");
        share(2,second);
        finish(48);
        finish(54);
        expect(finished==2,"each queue entry finishes once");
        System.out.println("parallel dispatch, departure and reassignment passed");
    }

    static void takeover(){
        setup(2);
        BuildPlan root=order(48);
        share(1,root);
        tick();
        Tile tile=root.tile();
        expect(tile.build instanceof ConstructBuild,"observed removal");
        Player ally=Player.create();
        ally.team(us);
        ally.unit(UnitTypes.gamma.spawn(us,us.core().x,us.core().y));
        ally.add();
        ally.unit().plans.addLast(new BuildPlan(49,40,0,Blocks.conveyor));
        for(Unit u:pilots){
            Plan.guard(u);
            expect(u.plans.isEmpty(),"yield to allied placement on footprint");
        }
        expect(!Plan.canShareSalvage(root),"revoked in progress");
        ally.remove();
        setup(2);
        root=order(48);
        share(1,root);
        root.tile().setBlock(Blocks.fuse,us,0);
        tick();
        expect(root.build()!=null && root.build().team==us && root.build().block==Blocks.fuse &&
            pilots[0].plans.isEmpty() && pilots[1].plans.isEmpty(),"do not dismantle a replacement");
        setup(2);
        root=order(48);
        share(1,root);
        tick();
        var site=(ConstructBuild)root.build();
        site.prevBuild.clear();
        tick();
        expect(pilots[0].plans.isEmpty() && pilots[1].plans.isEmpty() && site.isValid(),
            "deconstruction placeholder lost its original identity");
        System.out.println("new claims and replacement protection passed");
    }

    static void cancellation(){
        setup(2);
        Tile t=world.tile(48,40);
        t.setBlock(Blocks.meltdown,Team.derelict,0);
        expect(!Plan.clearRuin(t.build),"protect restorable heavy weapon");
        BuildPlan other=new BuildPlan(48,40);
        pilots[0].addBuild(other);
        expect(Plan.shareSalvage(pilots[1],other)==null,"manual demolition is never delegated");
        pilots[0].plans.clear();
        BuildPlan root=order(54);
        share(1,root);
        pilots[0].plans.clear();
        tick();
        expect(pilots[1].plans.isEmpty() && root.build().team==Team.derelict,"cancellation invalidates copied order");
        root=order(48);
        share(1,root);
        pilots[1].getPlayer().remove();
        Plan.guard(pilots[1]);
        expect(pilots[1].plans.isEmpty() && Plan.canShareSalvage(root),"a lost seat has no independent right");
        System.out.println("unapproved work and withdrawal passed");
    }
}
