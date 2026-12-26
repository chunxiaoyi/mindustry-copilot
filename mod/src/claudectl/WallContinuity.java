package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.liquid.Conduit;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;

/** Inspect real wall thickness from the guns, after individual rows have been planned.
 * A corner shared by two separate rows is often invisible to both of their straight screens. */
final class WallContinuity{
    private final Block wall;
    private final Seq<BuildPlan> plans=new Seq<>();
    private record Piece(BuildPlan plan,Building gun,int dir,boolean urgent,GunRow feeder){}
    private Piece best;
    private int score;

    private WallContinuity(Block wall){
        this.wall=wall;
    }

    static final class Proposal{
        private final CoreBuild core;
        private final Block wall;
        private final Seq<Piece> selected=new Seq<>();
        private final Seq<Building> wrecks=new Seq<>();
        private boolean used;

        private Proposal(CoreBuild core,Block wall){
            this.core=core;
            this.wall=wall;
        }

        boolean urgent(){ return selected.contains(p->p.urgent); }
        int planCount(){ return selected.size; }

        private boolean add(Piece piece){
            BuildPlan p=piece.plan;
            for(int x=p.x;x<=p.x+1;x++) for(int y=p.y;y<=p.y+1;y++){
                Building b=world.build(x,y);
                if(b==null) continue;
                if(selected.any()) return false;
                wrecks.addUnique(b);
            }
            selected.add(piece);
            return true;
        }

        /** The coordinator approved these locations only. Recheck the original
         * gun, sector, missing cover, reservations and budget before any work. */
        Seq<BuildPlan> commit(){
            if(used) return new Seq<>();
            used=true;
            if(!core.isValid() || player.dead() || player.team()!=core.team ||
                Plan.available(wall)!=null || !Plan.pays(wall,selected.size)) return new Seq<>();
            var pass=new WallContinuity(wall);
            for(Piece p:selected){
                if(!p.gun.isValid() || p.gun.team!=core.team) return new Seq<>();
                pass.best=null;
                pass.score=0;
                if(p.feeder!=null){
                    if(GunRow.of(p.gun)!=p.feeder) return new Seq<>();
                    pass.flank(p.gun,p.feeder);
                }else{
                    if((directions(p.gun)&(1<<p.dir))==0) return new Seq<>();
                    pass.face(p.gun,p.dir);
                }
                Piece fresh=pass.best;
                if(fresh==null || fresh.plan.x!=p.plan.x || fresh.plan.y!=p.plan.y ||
                    fresh.urgent!=p.urgent) return new Seq<>();
                // This vote cannot authorize a *new* demolition at the same coordinates.
                for(int x=p.plan.x;x<=p.plan.x+1;x++) for(int y=p.plan.y;y<=p.plan.y+1;y++){
                    Building b=world.build(x,y);
                    if(b!=null && !wrecks.contains(b,true)) return new Seq<>();
                }
                pass.plans.add(fresh.plan);
            }
            if(GunRow.mine(()->Auto.board.clearance.defer(pass.plans))) return new Seq<>();
            Seq<BuildPlan> approved=new Seq<>();
            for(BuildPlan p:pass.plans){
                if(!clear(wall,p.x,p.y) || !GunRow.cap(wall,p.x,p.y,approved,true)) break;
                approved.add(p);
            }
            return approved;
        }
    }

    static Seq<BuildPlan> repair(CoreBuild core){
        Proposal proposal=propose(core);
        return proposal==null ? new Seq<>() : proposal.commit();
    }

    static Proposal propose(CoreBuild core){
        if(core==null || !core.isValid() || player.dead() || player.team()!=core.team) return null;
        Block large=largeWall(core);
        if(Plan.available(large)!=null || !Plan.pays(large,1)) return null;
        var offer=new Proposal(core,large);
        var pass=new WallContinuity(large);
        // The normal row planner owns first construction. Never spend this pass on
        // a ring around an interior gun or use a small wall just to save resources.
        for(int piece=0;piece<2 && Plan.pays(large,piece+1);piece++){
            pass.best=null;
            pass.score=0;
            for(Building b:core.team.data().buildings){
                if(b instanceof ItemTurret.ItemTurretBuild && Deed.holds(b)){
                    GunRow row=GunRow.of(b);
                    if(row!=null) pass.flank(b,row);
                }
                int mask=directions(b);
                if(mask==0) continue;
                for(int d=0;d<4;d++) if((mask&(1<<d))!=0) pass.face(b,d);
            }
            var p=pass.best;
            if(p==null) break;
            // A second, deeper piece must not delay an immediately buildable
            // first layer. Reassess the rest after this order has landed.
            if(!offer.add(p)) break;
            pass.plans.add(p.plan);
            if(offer.wrecks.any()) break;
        }
        return offer.selected.isEmpty() ? null : offer;
    }

    /** A shared belt in the open needs cover even when no wall at all
     * exists on that face. Direct breaches in front of a gun still win. */
    private void flank(Building gun,GunRow row){
        if(score>=170 || row.item==null || !gun.enabled || !Deed.holds(gun)) return;
        BuildPlan p=row.feedWall(wall,plans);
        if(p==null) return;
        best=new Piece(p,gun,-1,true,row);
        score=170;
    }

    private static int directions(Building b){
        if(!(b instanceof Turret.TurretBuild gun) || !Deed.holds(b) || !(b.block instanceof Turret k)
            || !k.targetGround || !b.enabled) return 0;
        int mask=Neck.faces(b.tile.x,b.tile.y,gun.range()/tilesize,Mobility.surface).mask();
        return mask==0 && SeaLanes.exposed(b.tile.x,b.tile.y) ? bank(b) : mask;
    }

    /** Only an actual connected deep channel may stand in for a route. */
    private static int bank(Building b){
        for(int r=b.block.size/2+1;r<=9;r++) for(int d=0;d<4;d++){
            int x=b.tile.x+r*Geometry.d4x(d),y=b.tile.y+r*Geometry.d4y(d);
            if(SeaLanes.connected(x,y) && world.tile(x,y).floor().isDeep()) return 1<<d;
        }
        return 0;
    }

    private boolean solid(int x,int y){
        Building b=world.build(x,y);
        if(b!=null && b.team==player.team() && b.block instanceof Wall) return true;
        for(BuildPlan p:plans) if(x>=p.x && x<=p.x+1 && y>=p.y && y<=p.y+1) return true;
        return false;
    }

    /** Count cells, not building anchors. One large wall gives two cells in every lane it spans. */
    private void face(Building gun,int dir){
        int dx=Geometry.d4x(dir),dy=Geometry.d4y(dir),ax=Math.abs(dy),ay=Math.abs(dx);
        int size=gun.block.size;
        int ox=(dx>0 ? Plan.hi(gun.block,gun.tile.x) : Plan.lo(gun.block,gun.tile.x))+dx;
        int oy=(dy>0 ? Plan.hi(gun.block,gun.tile.y) : Plan.lo(gun.block,gun.tile.y))+dy;
        int[] thick=new int[size+6], deficit=new int[size];
        boolean existing=false;
        for(int a=-3;a<size+3;a++) for(int r=0;r<6;r++){
            int x=ox+a*ax+r*dx,y=oy+a*ay+r*dy;
            if(solid(x,y)){
                thick[a+3]++;
                existing=true;
            }else if(world.build(x,y) instanceof Turret.TurretBuild g && g.team==gun.team){
                // This is the back row looking through another gun.
                thick[a+3]=-1;
                break;
            }
        }
        if(!existing) return;
        for(int i=0;i<size;i++){
            int mid=i+3, here=thick[mid];
            if(here<0) continue;
            int left=Math.max(thick[mid-1],Math.max(thick[mid-2],thick[mid-3]));
            int right=Math.max(thick[mid+1],Math.max(thick[mid+2],thick[mid+3]));
            // Do not propagate a single unusually thick segment down the whole line.
            int target=Math.max(2,Math.min(4,Math.min(left,right)));
            if(here==0) deficit[i]=180;
            else if(here<target) deficit[i]=here==1 ? 80 : 30;
        }
        for(int a=-2;a<=size;a++) for(int r=-1;r<=4;r++){
            int x=ox+a*ax+r*dx+Math.min(dx,0),y=oy+a*ay+r*dy+Math.min(dy,0);
            int value=0;
            boolean breach=false;
            if(r>=0) for(int j=Math.max(0,a);j<=Math.min(a+1,size-1);j++){
                value+=deficit[j];
                if(thick[j+3]==0) breach=true;
            }
            boolean end=a<0 || a+1>=size;
            if(value==0 && !end) continue;
            int links=contacts(x,y);
            if(links==0) continue;
            if(end && Integer.bitCount(links)>=2 && r<=2){
                int sign=a<0 ? -1 : 1;
                int cx=ox-dx+(sign<0 ? 0 : size-1)*ax,cy=oy-dy+(sign<0 ? 0 : size-1)*ay;
                if(exposed(cx,cy,dx,dy,ax*sign,ay*sign,x,y)){
                    value+=500;
                    breach=true;
                }
            }
            if(value==0) continue;
            value+=8*Integer.bitCount(links)-Math.max(0,r);
            if(value<=score || !clear(wall,x,y) || !GunRow.cap(wall,x,y,plans,false)) continue;
            best=new Piece(new BuildPlan(x,y,0,wall),gun,dir,breach,null);
            score=value;
        }
    }

    /** A diagonal seam matters only when the proposed square really interrupts
     * an open shot at the corner, or at either one of its two adjoining tiles. */
    private boolean exposed(int cx,int cy,int dx,int dy,int ax,int ay,int x,int y){
        for(int offset=0;offset<3;offset++){
            int sx=cx-(offset==1?dx:offset==2?ax:0),sy=cy-(offset==1?dy:offset==2?ay:0);
            boolean crosses=false;
            for(int i=1;i<=5;i++){
                int tx=sx+i*(dx+ax),ty=sy+i*(dy+ay);
                if(solid(tx,ty)){ crosses=false; break; }
                if(tx>=x && tx<=x+1 && ty>=y && ty<=y+1) crosses=true;
            }
            if(crosses) return true;
        }
        return false;
    }

    private int contacts(int x,int y){
        int mask=0;
        for(int j=0;j<2;j++){
            if(solid(x+2,y+j)) mask|=1;
            if(solid(x+j,y+2)) mask|=2;
            if(solid(x-1,y+j)) mask|=4;
            if(solid(x+j,y-1)) mask|=8;
        }
        return mask;
    }

    static Block largeWall(CoreBuild core){
        Block small=GunRow.wallOf(core);
        return small==Blocks.thoriumWall ? Blocks.thoriumWallLarge :
            small==Blocks.titaniumWall ? Blocks.titaniumWallLarge : Blocks.copperWallLarge;
    }

    static boolean clear(Block wall,int x,int y){
        for(int i=x;i<=x+1;i++) for(int j=y;j<=y+1;j++){
            Tile t=world.tile(i,j);
            if(!SiteClearance.space(t) || t.floor().isDeep() || AuraSite.rich(t)
                || t.drop()!=null && t.floor()!=Blocks.sand) return false;
            for(int d=0;d<4;d++){
                Building b=world.build(i-Geometry.d4x(d),j-Geometry.d4y(d));
                if(b!=null && b.rotation==d && (b.block instanceof Conveyor || b.block instanceof Conduit)
                    && SiteClearance.standing(b)!=null) return false;
            }
        }
        return !reserved(wall,x,y);
    }

    static boolean reserved(Block k,int x,int y){
        if(Role.busy(k,x,y) || Auto.board.claimed(k,x,y,"continuity")!=null) return true;
        arc.func.Boolf<BuildPlan> clash=p->p!=null && !p.breaking && p.block!=null && Plan.overlap(k,x,y,p.block,p.x,p.y);
        if(Pilot.held.contains(clash) || Pilot.waiting.contains(clash)) return true;
        for(var part:Pilot.last) if(part.join.contains(clash)) return true;
        for(var p:player.team().data().plans) if(p.block!=null && Plan.overlap(k,x,y,p.block,p.x,p.y)) return true;
        for(Unit u:Groups.unit) if(u.team==player.team() && u.plans!=null && u.plans.indexOf(clash)>=0) return true;
        if(net.active()) for(Player p:Groups.player) if(p.team()==player.team() && p!=player)
            for(BuildPlan q:p.getPreviewPlans()) if(clash.get(q)) return true;
        return false;
    }
}
