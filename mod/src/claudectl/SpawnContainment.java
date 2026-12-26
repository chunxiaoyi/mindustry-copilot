package claudectl;

import arc.math.geom.Geometry;
import arc.struct.*;
import mindustry.content.*;
import mindustry.type.Item;
import mindustry.world.*;
import mindustry.world.blocks.defense.Wall;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.*;

/** A price for asking Seal to search as far as every spawn. This survey
 * never moves a frontier, orders a building or certifies safe territory. */
final class SpawnContainment{
    /** walls and guns are additional 2x2 blocks. missing is a Mobility mask
     * of unverified fire coverage. A future battery is not live coverage. */
    record Assessment(boolean worthwhile,int limit,int spawns,int clusters,int walls,int guns,
                      int copper,int missing,String reason,Bits frontage){}

    static int radius(){
        return (int)(state.rules.dropZoneRadius/tilesize)+10;
    }

    /** Reuse the latest core-distance field from Seal.foot, including
     * diagonal costs, terrain detours and unreachable ground. */
    static Assessment inspect(CoreBuild core,int[] steps){
        if(core==null || !core.isValid() || !state.hasSpawns() || spawner.getSpawns().isEmpty())
            return new Assessment(false,0,0,0,0,0,0,0,"no wave spawns",null);
        return new SpawnContainment(core,steps).assess();
    }

    private final CoreBuild core;
    private final int[] steps;
    private final Seq<Tile> starts=spawner.getSpawns().copy();
    private final int w=world.width(),h=world.height(),stride=(w+1)/2;
    private final int near,zone=radius();
    // Each index denotes a non-overlapping 2x2 footprint. Taking the union
    // first avoids paying for walls between nearby spawns.
    private final Bits inside=new Bits(),rim=new Bits(),reserved=new Bits();
    private final IntSeq cells=new IntSeq(),edge=new IntSeq(),guns=new IntSeq();
    private int clusters,walls,limit,missing;
    private final Bits front=new Bits();
    private final Block wall=Blocks.copperWallLarge;
    private final ItemTurret gun=(ItemTurret)Blocks.salvo;

    private SpawnContainment(CoreBuild core,int[] steps){
        this.core=core;
        this.steps=steps;
        near=core.block.size/2+12;
    }

    private Assessment assess(){
        int modes=0;
        for(var g:state.rules.spawns) if(g.end>=state.wave-1 &&
            (g.spawn==-1 || starts.contains(s->s.pos()==g.spawn))) modes|=Mobility.of(g.type).bit;
        missing=modes;
        if((modes&Mobility.foot.bit)==0) return result(false,"no walking wave");
        if(state.rules.attackMode && state.rules.waveTeam.cores().any())
            return result(false,"additional enemy core spawns");
        if(steps==null || steps.length!=w*h || steps[core.tile.x+core.tile.y*w]!=0)
            return result(false,"no current terrain survey");
        for(Tile s:starts){
            int d=steps[s.x+s.y*w];
            if(d<0 || !Mobility.foot.terrain(s)) return result(false,"spawn outside land network");
            if(d<=near+zone) return result(false,"spawn too close to core");
            limit=Math.max(limit,d);
            mark(s);
        }
        countClusters();
        // A winding path can make a spawn look far from the core while
        // its demolition circle or the rounded screen still overlaps home.
        for(int i=0;i<cells.size;i++){
            int p=cells.get(i),x=p%stride*2,y=p/stride*2;
            for(int a=x;a<Math.min(w,x+2);a++) for(int b=y;b<Math.min(h,y+2);b++){
                int d=steps[a+b*w];
                if(d>=0 && d<=near) return result(false,"perimeter overlaps core reserve");
            }
        }
        if(!cut()) return result(false,"no buildable cut across all land exits");
        var live=Firepower.installed();
        for(int i=0;i<edge.size;i++){
            int p=edge.get(i),x=p%stride*2,y=p/stride*2;
            float tx=x*tilesize+wall.offset,ty=y*tilesize+wall.offset;
            if(live.contains(g->Firepower.ground(g) && Firepower.reaches(g,tx,ty,3*tilesize))) continue;
            if(!cover(x,y)) return result(false,"no protected firing position");
        }
        if(guns.isEmpty()) missing&=~Mobility.foot.bit;
        if(!funded()) return result(false,"insufficient construction reserve");
        return result(true,missing==0?"survey ground cut":"survey only, fire coverage unverified");
    }

    private void mark(Tile s){
        int minX=Math.max(0,s.x-zone)&~1,minY=Math.max(0,s.y-zone)&~1;
        for(int y=minY;y<h && y<=s.y+zone;y+=2){
            if((y&63)==0) Slice.breathe();
            for(int x=minX;x<w && x<=s.x+zone;x+=2){
                int dx=Math.max(0,Math.max(x-s.x,s.x-x-1)),dy=Math.max(0,Math.max(y-s.y,s.y-y-1));
                int p=x/2+y/2*stride;
                if(dx*dx+dy*dy<=zone*zone && !inside.getAndSet(p)) cells.add(p);
            }
        }
    }

    private int neighbor(int p,int d){
        int x=p%stride+Geometry.d4x(d),y=p/stride+Geometry.d4y(d);
        return x<0 || y<0 || x*2>=w || y*2>=h ? -1 : x+y*stride;
    }

    private void countClusters(){
        Bits seen=new Bits();
        IntSeq visit=new IntSeq();
        for(int i=0;i<cells.size;i++){
            int start=cells.get(i);
            if(seen.getAndSet(start)) continue;
            clusters++;
            visit.add(start);
            while(!visit.isEmpty()){
                int p=visit.pop();
                for(int d=0;d<4;d++){
                    int q=neighbor(p,d);
                    if(q>=0 && inside.get(q) && !seen.getAndSet(q)) visit.add(q);
                }
            }
        }
    }

    /** A connected spawn basin can have several exits, or share a single
     * pass with another basin. Price each buildable 2x2 site once. Anchor
     * the far side and the core so a small cut around home cannot win.
     * This coarse graph over-connects partial cells. The fine Seal pass
     * still decides the actual line and tests the alternate paths. */
    private boolean cut(){
        int n=stride*((h+1)/2);
        int[] dist=new int[n],cap=new int[n],worth=new int[n],links=new int[n*4];
        java.util.Arrays.fill(dist,-1);
        java.util.Arrays.fill(links,-1);
        boolean[] seed=new boolean[n];
        int reach=Math.max(10,Math.min(24,zone));
        IntSeq queue=new IntSeq();
        for(int i=0;i<cells.size;i++){
            int p=cells.get(i);
            dist[p]=0;
            seed[p]=true;
            queue.add(p);
        }
        for(int i=0;i<queue.size;i++){
            if((i&255)==0) Slice.breathe();
            int p=queue.get(i),x=p%stride*2,y=p/stride*2;
            boolean pass=false,home=false;
            int value=1;
            for(int a=x;a<Math.min(w,x+2);a++) for(int b=y;b<Math.min(h,y+2);b++){
                int step=steps[a+b*w];
                if(step<0) continue;
                pass=true;
                home|=step<=near;
                Tile t=world.rawTile(a,b);
                if(t.overlay().itemDrop!=null || t.floor().attributes.get(Attribute.heat)>0) value+=12;
                if(t.build!=null && t.team()==core.team && !(t.block() instanceof Wall)) value+=90;
            }
            if(!pass) continue;
            boolean anchor=home || dist[p]>=reach;
            var old=world.build(x,y);
            boolean reuse=old!=null && old.team==core.team && old.block instanceof Wall && old.block.size==2 &&
                old.tile.x==x && old.tile.y==y && old.isValid();
            cap[p]=seed[p] || anchor ? Seal.never : reuse ? 1 : fits(wall,x,y) ? 160 : Seal.never;
            worth[p]=anchor ? Seal.all : seed[p] ? 0 : value;
            for(int d=0;d<4;d++){
                int q=neighbor(p,d);
                if(q<0) continue;
                if(dist[q]<0){
                    if(anchor) continue;
                    dist[q]=dist[p]+1;
                    queue.add(q);
                }
            }
        }
        for(int i=0;i<queue.size;i++){
            int p=queue.get(i);
            if(cap[p]==0) continue;
            for(int d=0;d<4;d++){
                int q=neighbor(p,d);
                if(q>=0 && cap[q]>0) links[p*4+d]=q;
            }
        }
        var cut=new Seal.Cut(n,links,cap,worth,seed);
        if(cut.flow>=Seal.never) return false;
        for(int i=0;i<queue.size;i++){
            int p=queue.get(i);
            if(cap[p]==0 || cut.level[2*p]<0) continue;
            if(cut.level[2*p+1]>=0){ inside.set(p); continue; }
            rim.set(p);
            edge.add(p);
            if(cap[p]>1) walls++;
            int x=p%stride*2,y=p/stride*2;
            for(int a=x;a<x+2;a++) for(int b=y;b<y+2;b++){
                front.set(a+b*w);
                limit=Math.max(limit,steps[a+b*w]);
            }
        }
        return !edge.isEmpty();
    }

    private boolean fits(Block block,int x,int y){
        if(x+1>=w || y+1>=h) return false;
        for(int i=x;i<x+2;i++) for(int j=y;j<y+2;j++){
            Tile t=world.rawTile(i,j);
            if(steps[i+j*w]<0 || !SiteClearance.space(t) || t.overlay().itemDrop!=null ||
                t.floor().attributes.get(Attribute.heat)>0) return false;
        }
        return Plan.survey(block,x,y,0,null)==null;
    }

    /** Allow for the incoming approach as well as the wall cell itself.
     * Find a real pitch on the outside of the ring and a free rear port.
     * A port is not evidence of a functioning ammunition supply. */
    private boolean cover(int x,int y){
        float range=gun.range/tilesize-3;
        for(int i=0;i<guns.size;i++){
            int p=guns.get(i),dx=p%stride*2-x,dy=p/stride*2-y;
            if(dx*dx+dy*dy<=range*range) return true;
        }
        for(int gap=2;gap<=6;gap+=2) for(int d=0;d<4;d++){
            int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
            int a=x+dx*gap,b=y+dy*gap;
            int p=a/2+b/2*stride;
            if(a<0 || b<0 || a+1>=w || b+1>=h || inside.get(p) || rim.get(p) || reserved.get(p) || !fits(gun,a,b)) continue;
            int rear=neighbor(p,d);
            if(rear<0 || inside.get(rear) || rim.get(rear) || reserved.get(rear)) continue;
            int tx=a+(dx>0?2:dx),ty=b+(dy>0?2:dy);
            if(!SiteClearance.space(world.tile(tx,ty)) || steps[tx+ty*w]<0 ||
                Plan.survey(Blocks.conveyor,tx,ty,(d+2)&3,null)!=null) continue;
            reserved.set(p);
            reserved.set(rear);
            guns.add(p);
            limit=Math.max(limit,steps[tx+ty*w]);
            for(int i=a;i<a+2;i++) for(int j=b;j<b+2;j++) limit=Math.max(limit,steps[i+j*w]);
            return true;
        }
        return false;
    }

    private int cost(Item item){
        int total=0;
        for(var q:wall.requirements) if(q.item==item) total+=walls*Math.round(q.amount*state.rules.buildCostMultiplier);
        for(var q:gun.requirements) if(q.item==item) total+=guns.size*Math.round(q.amount*state.rules.buildCostMultiplier);
        return total;
    }

    private boolean funded(){
        if(core.cheating()) return true;
        int reserve=Math.min(1200,(int)(core.storageCapacity*.35f));
        if(core.items.get(Items.copper)<reserve+cost(Items.copper)) return false;
        for(var q:gun.requirements) if(core.items.get(q.item)<cost(q.item)) return false;
        return true;
    }

    private Assessment result(boolean worth,String reason){
        return new Assessment(worth,limit,starts.size,clusters,walls,guns.size,cost(Items.copper),missing,reason,worth?front:null);
    }
}
