package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.game.*;
import mindustry.world.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** The pathfinder names today's shortest route. The coastline also has to
 * survive a different spawn, a change of target or a newly opened channel. */
final class SeaLanes{
    private static Object map;
    private static int home;
    private static Bits water,shore;
    private static final Seq<Tile> approaches=new Seq<>();

    static void reset(){
        map=null;
        water=shore=null;
        approaches.clear();
    }

    static boolean connected(int x,int y){
        return map==world.tiles && water!=null && world.tile(x,y)!=null && water.get(x+y*world.width());
    }

    /** Reserve working room on an open bank for defence. Does not prevent
     * pumps, walls, ammunition or cooling lines from using the shore. */
    static boolean exposed(int x,int y){
        return map==world.tiles && shore!=null && world.tile(x,y)!=null && shore.get(x+y*world.width());
    }

    static Seq<Tile> approaches(){
        return approaches;
    }

    static void survey(CoreBuild c){
        if(map==world.tiles && home==c.pos()) return;
        reset();
        if(!state.hasSpawns()) return;
        home=c.pos();
        map=world.tiles;
        Seq<Tile> starts=new Seq<>();
        for(SpawnGroup g:Broods.all()) if(!g.type.flying && Neck.kind(g.type)==4)
            for(Tile t:spawner.getSpawns()) if(t.floor().isLiquid && (g.spawn==-1 || g.spawn==t.pos())) starts.addUnique(t);
        if(starts.isEmpty()) return;
        int w=world.width(), n=w*world.height();
        Bits sea=new Bits(n),bank=new Bits(n);
        IntSeq queue=new IntSeq();
        for(Tile t:starts){
            int p=t.x+t.y*w;
            sea.set(p);
            queue.add(p);
        }
        // Ignore destructible obstacles. A wreck or one wall cannot certify a
        // safe harbour. Do respect islands, natural barriers and inland lakes.
        int[] parent=new int[n];
        for(int i=0;i<queue.size;i++){
            if((i&2047)==0) Slice.breathe();
            int p=queue.get(i);
            for(int d=0;d<4;d++){
                Tile t=world.tile(p%w+Geometry.d4x(d),p/w+Geometry.d4y(d));
                if(!Mobility.ship.terrain(t)) continue;
                int q=t.x+t.y*w;
                if(sea.get(q)) continue;
                parent[q]=p+1;
                sea.set(q);
                queue.add(q);
            }
        }
        // Keep distinct inlets even when several spawns have the same
        // outer gate. Sample their approaches before ships reach the bank.
        Seq<Tile> inner=new Seq<>();
        for(int i=0;i<queue.size;i++){
            int p=queue.get(i),x=p%w,y=p/w;
            Tile t=world.rawTile(x,y);
            if(!c.within(t,44*tilesize)) continue;
            if(!t.floor().isDeep() && !deepBeside(t)) continue;
            inner.add(t);
        }
        inner.sort(t->t.dst2(c));
        Seq<Tile> tips=new Seq<>();
        for(Tile t:inner){
            if(tips.contains(o->o.within(t,17*tilesize))) continue;
            tips.add(t);
            int p=t.x+t.y*w;
            for(int j=0;j<5 && parent[p]!=0;j++) p=parent[p]-1;
            approaches.addUnique(world.rawTile(p%w,p/w));
        }
        // A new plant costs far more than its first shoreline tile. Keep
        // an apron for a two-row battery and its facing wall.
        for(Tile t:inner){
            int x=t.x,y=t.y;
            if(!coast(t)) continue;
            for(int dx=-8;dx<=8;dx++) for(int dy=-8;dy<=8;dy++)
                if(dx*dx+dy*dy<=64 && world.tile(x+dx,y+dy)!=null) bank.set(x+dx+(y+dy)*w);
        }
        water=sea;
        shore=bank;
    }

    private static boolean deepBeside(Tile t){
        for(int d=0;d<4;d++) if(t.nearby(d)!=null && t.nearby(d).floor().isDeep()) return true;
        return false;
    }

    private static boolean coast(Tile t){
        if(!t.floor().isDeep()) return true;
        for(int d=0;d<4;d++) if(t.nearby(d)!=null && !t.nearby(d).floor().isDeep()) return true;
        return false;
    }
}
