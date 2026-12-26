package claudectl;

import arc.Events;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.BlockBuildEndEvent;
import mindustry.gen.*;
import mindustry.type.ItemStack;
import mindustry.world.Block;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import java.util.StringJoiner;

import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Offline engine mechanics. Builders start in range. No travel, Swarm policy, enemy or network. */
public final class SharedBuildCheck{
    static final int x=50, y=40;
    static int completions;

    public static void main(String[] args){
        start(()->{
            Events.on(BlockBuildEndEvent.class, e->{
                if(!e.breaking && (e.tile.x==x || e.tile.x==x-20) && e.tile.y==y) completions++;
            });
            System.out.println("block,builders,joinAfterTicks,shortage,completionTick,events,spent");
            for(Block b:new Block[]{Blocks.conveyor,Blocks.duo,Blocks.cyclone,Blocks.meltdown}){
                int solo=trial(b,1,0,false);
                int previous=solo;
                for(int n:new int[]{2,4,8,16,28}){
                    int elapsed=trial(b,n,1,false);
                    expect(elapsed<=previous,"slower in-range construction "+b+" "+n);
                    expect(elapsed<=1+(int)Math.ceil((solo-1)/(double)n),"lost shared progress "+b+" "+n);
                    previous=elapsed;
                }
                if(b==Blocks.cyclone){
                    expect(previous<solo,"no gain");
                    for(int lag:new int[]{0,solo/4,solo/2,solo-1}){
                        int elapsed=trial(b,8,lag,false);
                        expect(elapsed>=lag && elapsed<=solo,"join changed work before arrival");
                    }
                }
            }
            for(int n:new int[]{1,2,8,28}) trial(Blocks.cyclone,n,1,true);
            System.out.println("layout,builders,firstTick,bothTick,events,copperSpent");
            for(int n:new int[]{2,4,8,16,28}){
                pair(n,true);
                pair(n,false);
            }
        });
    }

    static Unit[] prepare(int count){
        yard();
        completions=0;
        state.rules.infiniteResources=false;
        state.rules.instantBuild=false;
        var core=us.core();
        core.items.clear();
        Unit old=Seat.player.unit();
        Seat.player.clearUnit();
        old.remove();
        Seat.sit();
        Seat.player.team(us);
        Unit[] fleet=new Unit[count];
        for(int i=0;i<count;i++){
            Player p=i==0?Seat.player:Seat.create(i+1);
            if(i!=0) Seat.occupy(p,i+1);
            Unit u=fleet[i]=UnitTypes.gamma.create(us);
            u.spawnedByCore=true;
            u.set(core.x,core.y);
            u.add();
            p.unit(u);
            expect(u.isPlayer() && u.canBuild(),"pilot");
        }
        expect(Groups.unit.size()==count,"unexpected extra builder");
        return fleet;
    }

    static int trial(Block b,int count,int lag,boolean shortage){
        Unit[] fleet=prepare(count);
        var core=us.core();
        final ItemStack scarce=b.requirements[0];
        int reserve=shortage?0:2000;
        for(var cost:b.requirements) core.items.set(cost.item,cost.amount+reserve);
        if(shortage) core.items.set(scarce.item,scarce.amount/2);
        int refill=600;
        for(int t=0;t<3000;t++){
            state.tick=t;
            if(shortage && t==refill){
                expect(world.build(x,y) instanceof ConstructBuild,"should stall for material");
                core.items.add(scarce.item,scarce.amount-scarce.amount/2);
            }
            for(int i=0;i<count;i++){
                Unit u=fleet[i];
                if(t==(i==0?0:lag)){
                    expect(u.within(x*tilesize,y*tilesize,u.type.buildRange),"outside range");
                    u.addBuild(new BuildPlan(x,y,0,b));
                    u.updateBuilding(true);
                }
            }
            logic.update();
            if(world.tile(x,y).block()!=b) continue;
            expect(arc.util.Time.delta==1f,"unexpected clock");
            if(shortage) expect(t>=refill,"built without materials");
            // Let the other pilots retire stale plans before testing for double charges.
            for(int k=1;k<=3;k++){
                state.tick=t+k;
                logic.update();
            }
            StringJoiner paid=new StringJoiner(" ");
            for(var cost:b.requirements){
                paid.add(cost.item.name+":"+(cost.amount+reserve-core.items.get(cost.item)));
                expect(core.items.get(cost.item)==reserve,"wrong bill "+b+" "+paid);
            }
            expect(completions==1,"duplicate construction");
            for(Unit u:fleet) expect(u.plans.isEmpty() && u.isPlayer(),"stale copy or pilot lost "+u+" "+u.plans.size);
            System.out.println(b.name+","+count+","+lag+","+shortage+","+(t+1)+","+completions+","+paid);
            return t+1;
        }
        throw new AssertionError("stalled "+b+" "+count+" "+world.build(x,y)+" "+core.items);
    }

    /** The same work and materials, two independent teams or all builders in sequence. */
    static void pair(int count,boolean split){
        Unit[] fleet=prepare(count);
        var core=us.core();
        var b=Blocks.cyclone;
        for(var cost:b.requirements) core.items.set(cost.item,2000);
        for(int i=0;i<count;i++){
            Unit u=fleet[i];
            if(!split || i<count/2) u.addBuild(new BuildPlan(x,y,0,b));
            if(!split || i>=count/2) u.addBuild(new BuildPlan(x-20,y,0,b));
            u.updateBuilding(true);
        }
        int first=0;
        for(int t=1;t<=800;t++){
            state.tick=t-1;
            logic.update();
            if(completions>0 && first==0) first=t;
            if(completions<2) continue;
            expect(completions==2 && world.tile(x,y).block()==b && world.tile(x-20,y).block()==b,"both guns");
            for(var cost:b.requirements)
                expect(2000-core.items.get(cost.item)==2*cost.amount,"two bills");
            System.out.println((split?"split":"sequential")+","+count+","+first+","+t+","+completions+","+(2000-core.items.get(Items.copper)));
            return;
        }
        throw new AssertionError("two sites stalled");
    }
}
