package claudectl;

import arc.struct.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.meta.*;
import static mindustry.Vars.*;

/** Industry requests space. Defence sets the perimeter and confirms that
 * new ground is actually protected. A mining exception is not a factory permit. */
final class TerritoryPlan{
    private Object map;
    private final java.util.BitSet pending=new java.util.BitSet();
    private int requested, width, height, level;
    private double expires, checked;
    private Bits frontage;

    // A candidate for the full terrain solver. Never a safety certificate.
    boolean shortFront(int p){ return frontage!=null && frontage.get(p); }
    void retreat(){ frontage=null; }
    boolean consider(SpawnContainment.Assessment proposal){
        if(!proposal.worthwhile() || frontage!=null || commissioning()) return false;
        frontage=proposal.frontage();
        return true;
    }

    void reset(){
        map=world.tiles;
        retreat();
        pending.clear();
        requested=level=width=height=0;
        expires=checked=-1;
    }

    void wantSite(int width,int height){
        if(map!=world.tiles) reset();
        if(state.tick>expires || width*height>requested){
            this.width=width;
            this.height=height;
            requested=width*height;
        }
        expires=state.tick+60*120;
    }

    boolean landNeeded(){ return map==world.tiles && requested>0 && state.tick<=expires; }

    /** A single survey considers the full reachable belt of land, even
     * when the request came from one small production bottleneck. */
    boolean advance(){
        if(map!=world.tiles) reset();
        if(!pending.isEmpty() || level>0 && (!landNeeded() || level==2)) return false;
        level=landNeeded()?2:1;
        requested=0;
        return true;
    }

    /** O(map area), including both orientations. Value coherent plant
     * footprints and the approaches to them, not isolated bare tiles.
     * A score is not a build permit. EconSite checks the actual design. */
    byte[] plots(int[] index){
        int w=world.width(),h=world.height(),stride=w+1;
        int[] sum=new int[stride*(h+1)];
        byte[] score=new byte[w*h];
        for(int y=0;y<h;y++){
            if((y&31)==0) Slice.breathe();
            int row=0;
            for(int x=0;x<w;x++){
                int p=x+y*w,q=x+1+(y+1)*stride;
                if(index[p]>=0){
                    Tile t=world.rawTile(x,y);
                    if(t.floor().placeableOn && !t.floor().isLiquid && !t.floor().isDeep() &&
                        t.overlay().itemDrop==null && t.floor().attributes.get(Attribute.heat)<=0 &&
                        SiteClearance.space(t) && world.getDarkness(x,y)<3) row++;
                }
                sum[q]=sum[q-stride]+row;
            }
        }
        int a=level==2 && width>0?width:9, b=level==2 && height>0?height:9;
        for(int p=0;p<w*h;p++) if(index[p]>=0){
            int x=p%w,y=p/w;
            if(full(sum,stride,h,x,y,a,b) || a!=b && full(sum,stride,h,x,y,b,a)) score[p]=(byte)(5+level*3);
            else if(full(sum,stride,h,x,y,5,5)) score[p]=2;
        }
        return score;
    }

    private static boolean full(int[] sum,int stride,int h,int x,int y,int a,int b){
        int l=x-a/2,t=y-b/2;
        if(l<0 || t<0 || l+a>=stride || t+b>h) return false;
        int p=l+t*stride,q=p+b*stride;
        return sum[q+a]-sum[q]-sum[p+a]+sum[p]==a*b;
    }

    /** Distance is a secondary construction burden. Keep the previous
     * line when equivalent, avoid paying to shift it by a few tiles. */
    int wallCost(int distance,boolean existing){
        return (int)(Seal.unit*(1f+distance/(level>0?240f:120f))*(existing?.25f:1f));
    }

    boolean commissioning(){ return !pending.isEmpty(); }

    static boolean affordable(float integrity,int copper,int capacity,float ground,float air,boolean breach,boolean busy){
        return !breach && !busy && integrity>=.95f && copper>=Math.min(1200,capacity*.35f) &&
            ground>=1.25f && air>=1f;
    }

    /** Same currency as Seal's wall cut. Prefer usable interiors to isolated
     * cells. Do not count deep water or every tile of sand as an ore patch. */
    int value(Tile t,int ore,float scarcity){
        if(!t.floor().placeableOn || t.floor().isDeep() || !SiteClearance.space(t)) return 1;
        int site=2+level;
        if(t.overlay().itemDrop!=null){
            Item i=t.overlay().itemDrop;
            return Math.max(site,(int)((i.hardness>3 || i==mindustry.content.Items.scrap ? 5 : ore)*scarcity));
        }
        if(t.floor().attributes.get(Attribute.heat)>0) return site+ore;
        if(t.floor().liquidDrop!=null) return site+2;
        for(int d=0;d<4;d++){
            Tile o=t.nearby(d);
            if(o==null || !o.floor().placeableOn || o.floor().isDeep() || o.solid() && o.build==null) return site;
        }
        return site+1+level;
    }

    void boundary(Bits before,Bits after){
        if(map!=world.tiles){ reset(); return; }
        if(before==null || after==null) return;
        for(int p=0,n=world.width()*world.height();p<n;p++){
            if(after.get(p)) pending.clear(p);
            else if(before.get(p)) pending.set(p);
        }
        checked=-1;
    }

    boolean waiting(int x,int y){
        return map==world.tiles && x>=0 && y>=0 && x<world.width() && y<world.height() &&
            pending.get(x+y*world.width());
    }

    /** Only release the part facing a defended land gate. Naval and aerial
     * danger are checked independently by DefenseSafety on every survey. */
    void confirm(Seq<Neck> fronts){
        if(map!=world.tiles || pending.isEmpty() || state.tick<checked) return;
        checked=state.tick+120;
        var gates=fronts.select(n->(n.kinds & Mobility.foot.bit)!=0);
        if(gates.isEmpty()) return;
        var ready=new ObjectSet<Neck>();
        var guns=Firepower.installed();
        for(Neck n:gates){
            int depth=Seal.stands(n,2);
            if(depth==2 && guns.contains(g->Firepower.ground(g) &&
                Firepower.reaches(g,n.x*tilesize,n.y*tilesize,0))) ready.add(n);
        }
        release(gates,ready);
    }

    void release(Seq<Neck> gates,ObjectSet<Neck> ready){
        if(ready.isEmpty()) return;
        if(ready.size==gates.size){ pending.clear(); return; }
        int w=world.width();
        for(int p=pending.nextSetBit(0);p>=0;p=pending.nextSetBit(p+1)){
            int x=p%w,y=p/w;
            if(ready.contains(gates.min(n->arc.math.Mathf.dst2(n.x,n.y,x,y)))) pending.clear(p);
        }
    }
}
