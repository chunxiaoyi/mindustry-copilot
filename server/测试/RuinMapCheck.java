package claudectl;

import arc.files.Fi;
import arc.struct.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.entities.units.BuildPlan;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Compare a physical tile scan with managed industrial clearance. Pass
 * copies of local saves. -Druins.tiles=true includes a row per occupied
 * derelict tile, even where an anchor is missing from the team index. */
public class RuinMapCheck{
    public static void main(String[] args){
        start(()->{
            if(args.length==0) throw new IllegalArgumentException("pass one or more local .msav copies");
            for(String file:args) check(new Fi(file));
        });
    }

    static void check(Fi file){
        logic.reset();
        mindustry.io.SaveIO.load(file);
        state.set(GameState.State.playing);
        seat();
        Gives.forget();
        GunRow.reset();
        Pilot.reset();
        Auto.board.clear();
        Auto.board.managed=true;
        var core=us.core();
        Neck.all(core);
        var area=Auto.board.clearance;
        var chosen=area.survey(core);
        var index=new ObjectSet<Building>();
        index.addAll(Team.derelict.data().buildings);
        ObjectSet<Building> counted=new ObjectSet<>();
        var reasons=new ObjectIntMap<String>();
        var repair=new ObjectIntMap<String>();
        var missing=new ObjectIntMap<String>();
        var unbuilt=new ObjectIntMap<String>();
        boolean verbose=Boolean.getBoolean("ruins.tiles");
        var ground=new EconGround(new EconFlow(null,null),Seq.with((Building)core));
        while(!ground.step(Long.MAX_VALUE)){}
        var grid=Grid.survey();
        var excluded=new ObjectIntMap<String>();
        var recheck=new Seq<Building>();
        int terrainOpen=0,neutral=0,legal=0,unique=0,indexed=0,removable=0,blocker=0,eligible=0,survey=0;
        for(Tile t:world.tiles){
            if(t.team()!=Team.derelict || t.block()==Blocks.air) continue;
            Building b=t.build;
            boolean valid=Build.validBreak(us,t.x,t.y);
            if(b==null){
                if(valid){
                    unbuilt.increment(t.block().name);
                    if(SiteClearance.space(t)) terrainOpen++;
                    if(verbose) System.out.println(file.name()+" "+t.x+","+t.y+" "+t.block()+" engine-only terrain, no Building");
                }
                continue;
            }
            neutral++;
            if(valid) legal++;
            boolean listed=index.contains(b),remove=area.removable(b),project=area.blocker(b)==b,allow=area.eligible(b),found=chosen.contains(b,true);
            boolean danger=Neck.exposed(b.tile.x,b.tile.y,0),near=area.nearby(b),close=b.within(core,32*tilesize);
            boolean preserve=b.block==Blocks.meltdown || b.block==Blocks.spectre || b.block==Blocks.foreshadow;
            String reason=!valid?"engine":!listed?"unindexed":preserve?"repair":!remove?"protected":!project?"notProjected":
                danger?"danger":!allow?"ineligible":!found && !near && !close?"distant":!found?"missed":"ok";
            if(valid){
                expect(listed && SiteClearance.repairable(b)==preserve,"wrong ruin index or repair class "+b);
                expect(remove==!preserve && project==remove && SiteClearance.space(t)==remove &&
                    (grid.at(t.x,t.y)==null)==remove,"wrong projected footprint "+b+" at "+t.x+","+t.y+" "+reason);
                expect(allow==(remove && !danger) && found==(allow && (near || close)),"wrong survey "+b+" "+reason);
            }
            if(valid && !ground.free[t.x+t.y*world.width()]){
                String why=preserve?"repair":!SiteClearance.space(t)?"occupied":Auto.board.reserved(t.x,t.y)?"reserved":
                    t.floor().isDeep()?"deep":!t.floor().placeableOn?"floor":world.getDarkness(t.x,t.y)>=3?"edge":"fog or planned";
                excluded.increment(why);
            }
            boolean once=counted.add(b);
            if(verbose || once && (b.block instanceof Turret || (!allow || !listed || !project) && valid))
                System.out.printf("%s %d,%d %s@%d,%d break=%b index=%b removable=%b blocker=%b eligible=%b survey=%b near=%b close=%b reason=%s%n",
                    file.name(),t.x,t.y,b.block,b.tile.x,b.tile.y,valid,listed,remove,project,allow,found,near,close,reason);
            if(!once || !valid) continue;
            unique++;
            if(preserve) repair.increment(b.block.name);
            if(listed) indexed++;
            if(remove) removable++;
            if(project) blocker++;
            if(allow) eligible++;
            if(found) survey++;
            reasons.increment(reason);
            if(!listed) missing.increment(b.block.name);
            if(project && (!allow || b.block instanceof Turret)) recheck.add(b);
        }
        System.out.printf("%s wave=%d neutralTiles=%d legalTiles=%d buildings=%d valid=%d indexed=%d removable=%d blocker=%d eligible=%d survey=%d reasons=%s missing=%s noBuilding=%s%n",
            file.name(),state.wave,neutral,legal,counted.size,unique,indexed,removable,blocker,eligible,survey,reasons,missing,unbuilt);
        System.out.println("preserved for repair="+repair+", non-buildings already replaceable="+terrainOpen+", blocked industrial footprint tiles="+excluded);
        // Check a straight belt across each eligible turret, including
        // the endpoints. Each request gets its own reservations.
        for(Building b:recheck){
            area.reset();
            int left=Plan.lo(b.block,b.tile.x),right=Plan.hi(b.block,b.tile.x),y=b.tile.y;
            var footprint=new Seq<BuildPlan>();
            for(int x=left;x<=right;x++) footprint.add(new BuildPlan(x,y,0,Blocks.conveyor));
            String failed=area.inspect(footprint,new Seq<>());
            boolean routed=failed==null && !dangerous(left,right,y);
            if(routed){
                var route=Plan.route(Blocks.conveyor,left,y,right,y,null,Items.copper);
                expect(route.length==right-left+1 && route.bridges==0 && route.junctions==0 &&
                    !route.plans.contains(p->world.build(p.x,p.y)!=b),"unnecessary detour over "+b);
                footprint=route.plans;
            }
            boolean requested=area.request(footprint,core);
            boolean assigned=area.survey(core).contains(b,true);
            System.out.println("requested over "+b.block+"@"+b.tile.x+","+b.tile.y+" routed="+routed+" request="+requested+" survey="+assigned+
                (failed==null?"":" reason="+failed));
            if(failed==null) expect(requested && area.needed(b) && assigned,"missed an accepted industrial site "+b);
        }
        area.reset();
    }

    static boolean dangerous(int left,int right,int y){
        for(int x=left;x<=right;x++) if(Neck.exposed(x,y)) return true;
        return false;
    }
}
