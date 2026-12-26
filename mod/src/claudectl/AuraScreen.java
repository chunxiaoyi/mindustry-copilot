package claudectl;

import arc.math.geom.Geometry;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.content.Blocks;
import mindustry.entities.units.BuildPlan;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;

import static mindustry.Vars.*;

/** A shield can go down. Near an approach its whole face must then be behind physical walls.
 * Use the same route and shore bearings as the guns, never the direction of the nearest core. */
final class AuraScreen{
    private AuraScreen(){}

    static boolean covered(Block block,int x,int y){
        if(!(block instanceof ForceProjector shield)) return true;
        return check(shield,x,y,null,null,null);
    }

    /** A missing lane that cannot be closed with large walls invalidates the entire site.
     * An empty result means that it is already screened or away from the front. */
    static @Nullable Seq<BuildPlan> propose(AuraSite site,ForceProjector shield,int x,int y,Seq<BuildPlan> reserved){
        Seq<BuildPlan> walls=new Seq<>();
        return check(shield,x,y,site,reserved,walls) ? walls : null;
    }

    private static boolean check(ForceProjector shield,int x,int y,@Nullable AuraSite site,
                                 @Nullable Seq<BuildPlan> reserved,@Nullable Seq<BuildPlan> walls){
        if(Neck.found().isEmpty() && state.hasSpawns() && player.team().core()!=null) Neck.all(player.team().core());
        int mask=Neck.faces(x,y,shield.radius/tilesize,Mobility.surface).mask();
        for(int i=Plan.lo(shield,x);i<=Plan.hi(shield,x);i++)
            for(int j=Plan.lo(shield,y);j<=Plan.hi(shield,y);j++) if(Neck.outside(i,j)) return false;
        for(int d=0;d<4;d++) if((mask&(1<<d))!=0){
            int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
            int edge=(dx+dy>0 ? shield.size/2 : (shield.size-1)/2)+1;
            // A wall across a shipping lane on the opposite bank does not protect this bank.
            int depth=8;
            for(Neck n:Neck.found()) for(int kind=1;kind<=Mobility.hover.bit;kind*=2) if((n.kinds&kind)!=0){
                var route=n.from(x,y,kind);
                if(route.direction()==d) depth=Math.min(depth,route.dx()*dx+route.dy()*dy-edge);
            }
            if(depth<=0) return false;
            for(int a=-(shield.size-1)/2;a<=shield.size/2;a++){
                int px=x+dx*edge+Math.abs(dy)*a,py=y+dy*edge+Math.abs(dx)*a;
                if(stopped(px,py,dx,dy,depth,walls)) continue;
                if(walls==null || !close(site,px,py,dx,dy,depth,reserved,walls)) return false;
            }
        }
        return true;
    }

    private static boolean stopped(int x,int y,int dx,int dy,int depth,@Nullable Seq<BuildPlan> walls){
        for(int r=0;r<depth;r++,x+=dx,y+=dy){
            var b=world.build(x,y);
            if(b!=null && b.team==player.team() && b.block instanceof Wall) return true;
            if(walls!=null) for(var p:walls) if(Plan.overlap(p.block,p.x,p.y,Blocks.copperWall,x,y)) return true;
        }
        return false;
    }

    private static boolean close(AuraSite site,int px,int py,int dx,int dy,int limit,Seq<BuildPlan> reserved,Seq<BuildPlan> walls){
        var core=player.team().core();
        if(core==null) return false;
        Block small=GunRow.wallOf(core);
        Block wall=small==Blocks.thoriumWall ? Blocks.thoriumWallLarge :
            small==Blocks.titaniumWall ? Blocks.titaniumWallLarge : Blocks.copperWallLarge;
        if(!Plan.pays(wall,walls.size+1)) return false;
        for(int depth=0;depth<=2 && depth+2<=limit;depth++) for(int shift=0;shift<=1;shift++){
            int x=px+dx*depth+Math.min(dx,0)-shift*Math.abs(dy);
            int y=py+dy*depth+Math.min(dy,0)-shift*Math.abs(dx);
            if(!site.free(wall,x,y,reserved) || Plan.whyNot(wall,x,y,0,walls)!=null || Role.busy(wall,x,y)) continue;
            boolean clear=true;
            for(int i=x;i<=x+1;i++) for(int j=y;j<=y+1;j++){
                Tile t=world.tile(i,j);
                if(t==null || t.build!=null || AuraSite.rich(t) || Neck.outside(i,j)) clear=false;
            }
            if(!clear) continue;
            walls.add(new BuildPlan(x,y,0,wall));
            return true;
        }
        return false;
    }
}
