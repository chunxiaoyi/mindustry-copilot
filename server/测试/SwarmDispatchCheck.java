package claudectl;

import arc.Events;
import mindustry.content.*;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.Trigger;
import mindustry.gen.*;
import mindustry.world.Block;

import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** Real Swarm event and engine queues. The offline host never opens a socket. */
public final class SwarmDispatchCheck{
    private static Unit lead;

    private static Unit pilot(Player p, int x, int y){
        Unit u = UnitTypes.gamma.spawn(us,x * tilesize,y * tilesize);
        u.spawnedByCore = true;
        p.unit(u);
        p.set(u.x,u.y);
        return u;
    }

    private static BuildPlan order(int x, int y, Block b){
        BuildPlan q = new BuildPlan(x,y,0,b);
        Plan.own(q,"solo");
        lead.addBuild(q);
        return q;
    }

    private static int assignments(){
        int n = 0;
        for(Player p : People.crew) if(!p.unit().plans.isEmpty()) n++;
        return n;
    }

    private static void dispatch(){
        state.tick++;
        Events.fire(Trigger.beforeGameUpdate);
    }

    private static void check(){
        SeatYieldCheck.host();
        Swarm.begin(6);
        for(int i = 0; i < 8; i++) Seat.tick();
        expect(Swarm.count() == 6,"fixture seats");
        lead = pilot(Seat.player,8,8);
        for(Player p : People.crew) pilot(p,12,12);
        Unit near = People.crew.peek().unit();

        // A busy lead and four single-tick orders. The last seat covers the entire run.
        BuildPlan heavy = order(15,9,Blocks.cyclone);
        for(int dy = 0; dy < 4; dy++) order(65,55+dy,Blocks.conveyor);
        near.set(60 * tilesize,50 * tilesize);
        dispatch();
        expect(assignments() == 1 && near.buildPlan() != null,"distant seats raced a local worker");
        expect(lead.plans.size == 5 && lead.buildPlan() == heavy,"lead queue changed");
        for(int i = 0; i < 8; i++) logic.update();
        for(int dy = 0; dy < 4; dy++) expect(world.tile(65,55+dy).block() == Blocks.conveyor,"local run stalled");
        expect(near.plans.isEmpty(),"finished copy retained");

        // No local pilot this time. Send a single pioneer, then make a late local pilot available.
        for(Player p : People.crew) p.unit().set(12 * tilesize,12 * tilesize);
        lead.plans.clear();
        order(15,16,Blocks.cyclone);
        BuildPlan remote = order(70,50,Blocks.conveyor);
        for(int i = 1; i < 4; i++) order(70,50+i,Blocks.conveyor);
        dispatch();
        expect(assignments() == 1,"unattended short run needs one flight");
        Unit previous = People.crew.find(p -> !p.unit().plans.isEmpty()).unit();
        near = People.crew.find(p -> p.unit() != previous).unit();
        near.set(68 * tilesize,50 * tilesize);
        dispatch();
        expect(assignments() == 2 && previous.buildPlan().y == remote.y && near.buildPlan().y != remote.y,
            "diverted a flight while independent work was available");
        // Only the travelling pilot's order remains. The freed local pilot can now take it.
        while(lead.plans.size > 2) lead.plans.removeLast();
        dispatch();
        expect(assignments() == 1 && previous.plans.isEmpty() && near.buildPlan().x == remote.x &&
            near.buildPlan().y == remote.y && lead.plans.indexOf(remote,true) >= 0,"local handoff failed");
        lead.plans.clear();
        dispatch();
        expect(assignments() == 0,"cancel left copies");

        // Independent long jobs must still run in parallel. No configured or manual copies.
        order(15,22,Blocks.cyclone);
        order(67,15,Blocks.cyclone);
        order(67,22,Blocks.cyclone);
        order(52,50,Blocks.sorter).config = Items.copper;
        lead.addBuild(new BuildPlan(51,50,0,Blocks.conveyor));
        dispatch();
        expect(assignments() == 2,"parallel jobs or permission checks");
        for(Player p : People.crew){
            BuildPlan q = p.unit().buildPlan();
            expect(q == null || q.block == Blocks.cyclone,"unsafe copy");
        }
        lead.plans.clear();
        dispatch();

        // A started, expensive site really receives spare hands under the dispatch policy.
        for(Player p : People.crew) p.unit().set(12 * tilesize,12 * tilesize);
        order(19,9,Blocks.cyclone);
        lead.updateBuilding(true);
        logic.update();
        dispatch();
        expect(assignments() == People.crew.size,"lost in-range shared construction");
        for(int i = 0; i < 400 && world.tile(19,9).block() != Blocks.cyclone; i++) logic.update();
        expect(world.tile(19,9).block() == Blocks.cyclone,"shared work stalled");
        dispatch();
        expect(assignments() == 0 && Swarm.count() == 6,"stale helper after completion");
    }

    public static void main(String[] args){
        start(SwarmDispatchCheck::check);
    }
}
