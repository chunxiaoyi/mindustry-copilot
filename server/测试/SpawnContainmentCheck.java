package claudectl;

import arc.struct.Seq;
import mindustry.content.*;
import mindustry.game.SpawnGroup;
import mindustry.type.UnitType;
import mindustry.world.Tile;
import static claudectl.DepotCheck.*;
import static mindustry.Vars.*;

/** All fixtures run on an isolated 80x80 yard. No player saves. */
public final class SpawnContainmentCheck{
    public static void main(String[] args){
        start(SpawnContainmentCheck::check);
    }

    /** Seal's 5/7 distance field on this fixture's unobstructed terrain. */
    static int[] distance(){
        int[] steps=new int[world.width()*world.height()];
        var c=us.core();
        for(Tile t:world.tiles){
            int x=Math.max(0,Math.abs(t.x-c.tile.x)-c.block.size/2);
            int y=Math.max(0,Math.abs(t.y-c.tile.y)-c.block.size/2);
            steps[t.x+t.y*world.width()]=Mobility.foot.terrain(t)?Math.max(x,y)+2*Math.min(x,y)/5:-1;
        }
        return steps;
    }

    static void waves(UnitType... types){
        state.rules.spawns=new Seq<>();
        for(UnitType type:types) state.rules.spawns.add(new SpawnGroup(type));
    }

    static void check(){
        yard();
        Auto.board.clear();
        Auto.board.managed=true;
        state.rules.waves=true;
        state.rules.dropZoneRadius=2.5f*tilesize;
        waves(UnitTypes.dagger);
        var points=spawner.getSpawns();
        points.clear();
        var c=us.core();
        int[] steps=distance();
        int before=c.items.get(Items.copper);
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"no spawn points");
        points.add(world.tile(8,8));
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"dark but walkable map edge is not a barrier");
        for(Tile t:world.tiles) if(t.x<2 || t.y<2 || t.x>=78 || t.y>=78) t.setBlock(Blocks.stoneWall);
        steps=distance();
        var one=SpawnContainment.inspect(c,steps);
        expect(one.worthwhile() && one.walls()>0 && one.guns()>0 && one.copper()>0,"first ring "+one);
        expect(one.missing()==Mobility.foot.bit,"proposed guns are not live");
        points.add(world.tile(71,71));
        var two=SpawnContainment.inspect(c,steps);
        expect(two.worthwhile() && two.spawns()==2 && two.clusters()==2 && two.copper()>one.copper(),"both rings "+two);
        expect(two.walls()==2*one.walls(),"symmetric wall count");
        // The first perimeter is unchanged. An unbuildable second one vetoes
        // the project even if it can be reached and every item is in stock.
        for(int x=48;x<=77;x++) for(int y=48;y<=77;y++) world.tile(x,y).setOverlay(Blocks.oreCopper);
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"second ring crosses a protected ore field");
        for(int x=48;x<=77;x++) for(int y=48;y<=77;y++) world.tile(x,y).setOverlay(Blocks.air);
        state.rules.bannedBlocks.add(Blocks.salvo);
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"no viable firing site");
        state.rules.bannedBlocks.remove(Blocks.salvo);
        points.set(1,world.tile(12,8));
        var merged=SpawnContainment.inspect(c,steps);
        expect(merged.worthwhile() && merged.clusters()==1 && merged.walls()<two.walls(),"adjacent spawns "+merged);
        points.set(1,world.tile(71,71));
        steps[71+71*world.width()]=194;
        var detour=SpawnContainment.inspect(c,steps);
        expect(detour.limit()>=194 && detour.worthwhile(),"price the distant spawn");
        steps[71+71*world.width()]=-1;
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"no partial success for inaccessible spawn");
        steps=distance();
        points.set(1,world.tile(52,40));
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"never sacrifice core space");
        points.set(1,world.tile(71,71));
        c.items.set(Items.copper,one.copper()+1200);
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"cannot afford both rings");
        c.items.set(Items.copper,before);
        c.items.set(Items.graphite,0);
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"no ammunition-compatible battery materials");
        c.items.set(Items.graphite,11000);
        waves(UnitTypes.dagger,UnitTypes.flare,UnitTypes.risso,UnitTypes.toxopid,UnitTypes.elude);
        var mixed=SpawnContainment.inspect(c,steps);
        expect(mixed.missing()==(Mobility.air.bit|Mobility.surface),"walls do not cover other modes");
        waves(UnitTypes.flare,UnitTypes.risso);
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"no land front to expand");
        waves(UnitTypes.dagger);
        state.rules.dropZoneRadius=30*tilesize;
        expect(!SpawnContainment.inspect(c,steps).worthwhile(),"clearance overlaps core reserve");
        expect(c.items.get(Items.copper)==before && Pilot.queueEmpty() && !Auto.board.clearance.pending(),"survey only");
        System.out.println("separate "+two+" merged "+merged);
        state.rules.dropZoneRadius=2.5f*tilesize;
        points.set(0,world.tile(8,24));
        points.set(1,world.tile(8,55));
        for(int x=22;x<24;x++) for(int y=2;y<78;y++)
            if(y<38 || y>41) world.tile(x,y).setBlock(Blocks.stoneWall);
        var shared=SpawnContainment.inspect(c,distance());
        System.out.println("common pass "+shared);
        expect(shared.worthwhile() && shared.spawns()==2 && shared.clusters()==2 &&
            shared.walls()==2 && shared.guns()==1,"four-tile pass between two independent spawns and home");
        var land=Auto.board.territory;
        land.reset();
        int post=shared.frontage().nextSetBit(0);
        expect(post>=0 && post%80>=20 && post%80<=23 && post/80==38,"at the pass "+post);
        expect(Neck.contain(shared) && land.shortFront(post) && !Neck.contain(shared),"one survey, shared pass");
        land.retreat();
        expect(!land.shortFront(post),"no stale incentive on retreat");
        for(int x=22;x<24;x++) for(int y=14;y<18;y++) world.tile(x,y).setBlock(Blocks.air);
        var bypass=SpawnContainment.inspect(c,distance());
        expect(bypass.worthwhile() && bypass.walls()>shared.walls(),"second path must also be held "+bypass);
    }
}
