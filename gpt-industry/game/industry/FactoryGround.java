package industry;

import java.util.*;
import mindustry.type.Item;
import mindustry.world.Tile;
import mindustry.world.meta.Attribute;
import static mindustry.Vars.world;
import static mindustry.content.Items.*;
import static mindustry.content.Blocks.air;

/** Distances are optimistic bounds for choosing where to try a real connection.
 * No permissions, costs or physical links are cached here. */
final class FactoryGround {
    private final int width = world.width(), height = world.height();
    private final Map<Item,int[]> distance = new HashMap<>();
    private final int[] heat = distances(null);
    private static final int FAR = 1000000;
    record Pick(Tile tile, double score, int turn) {
        Pick(Tile tile, double score) { this(tile,score,-1); }
    }

    private int[] distances(Item item) {
        var d = new int[width * height];
        for (int y=0,k=0; y<height; y++) for (int x=0; x<width; x++, k++) {
            Tile t = world.tile(x,y);
            int val = (item==null ? t.floor().attributes.get(Attribute.heat)>0 : t.drop()==item) ? 0 : FAR;
            if (x>0) val = Math.min(val, d[k-1]+1);
            if (y>0) val = Math.min(val, d[k-width]+1);
            d[k]=val;
        }
        for (int y=height-1,k=d.length-1; y>=0; y--) for (int x=width-1; x>=0; x--, k--) {
            if (x+1<width) d[k]=Math.min(d[k], d[k+1]+1);
            if (y+1<height) d[k]=Math.min(d[k], d[k+width]+1);
        }
        return d;
    }

    // Match SolidPumpBuild on a legal footprint. Shallow liquid cells
    // can support construction without contributing base extraction.
    static double wellEfficiency(mindustry.world.blocks.production.SolidPump well,Tile t) {
        int x=t.x-(well.size-1)/2, y=t.y-(well.size-1)/2, area=well.size*well.size;
        int dry=0;
        for (int i=x;i<x+well.size;i++) for (int j=y;j<well.size+y;j++)
            if (!world.tile(i,j).floor().isLiquid) dry++;
        return Math.max(0,well.baseEfficiency*dry/area+
                well.sumAttribute(well.attribute,t.x,t.y)/area+well.attribute.env());
    }

    double heatCost(Tile t) { return heat() ? Math.min(60,heat[t.x+t.y*width])*.5 : 0; }
    boolean heat() { return heat[0]<FAR; }
    int[] distanceTo(Item item) { return distance.computeIfAbsent(item,this::distances); }

    // A pump fixes the position of a connected liquid inlet. Sample the shoreline
    // first, then rank reachable outlets by the other material and the return line.
    private List<Pick> shore(FactoryLibrary.Module m, ReturnRoutes routes, List<int[]> targets) {
        var p=m.oil();
        var options=new ArrayList<Pick>();
        var oil=mindustry.content.Liquids.oil;
        var unique=new HashSet<Integer>();
        for (var wet:world.tiles) {
            if (wet.floor().liquidDrop!=oil || wet.block()!=air) continue;
            for (int turn=0;turn<4;turn++) {
                int d=(p.dir()+turn)&3;
                Tile coast=wet.nearby(d);
                if (coast==null || coast.floor().liquidDrop==oil) continue;
                int dx=arc.math.geom.Geometry.d4x(turn), dy=arc.math.geom.Geometry.d4y(turn);
                int a=m.outletX()-p.x(), b=m.outletY()-p.y();
                Tile pipe=coast;
                for (int n=1;n<=OilIntake.MAX_PIPES && pipe!=null && pipe.block()==air;n++,pipe=pipe.nearby(d)) {
                    Tile t=world.tile(pipe.x+dx*a-dy*b,pipe.y+dy*a+dx*b);
                    if (t==null || routes.direction(t)<0 || t.block()!=air) continue;
                    int k=t.x+t.y*width;
                    if (!unique.add(4*k+turn)) continue;
                    double score=routes.cost(t)*.065 + n;
                    for (int[] dist:targets) score+=dist[k]*1.6;
                    if (score<FAR) options.add(new Pick(t,score,turn));
                }
            }
        }
        options.sort(Comparator.comparingDouble(Pick::score));
        return options;
    }

    // Fresh occupancy and exposed sides for one placement search. Actual
    // permission and terrain are checked again at each proposed building.
    final class Space {
        private final int[][] open=new int[width+1][height+1];
        Space() {
            for (int x=0;x<width;x++) for (int y=0;y<height;y++) {
                var t=world.tile(x,y);
                boolean clear=t.block()==air && (t.drop()==null || t.drop().lowPriority) &&
                        t.floor().attributes.get(Attribute.heat)<=0 && !ReturnRoutes.adjacentBuilding(t,null);
                open[x+1][y+1]=open[x][y+1]+open[x+1][y]-open[x][y]+(clear?1:0);
            }
        }
        boolean fits(int x,int y,int w,int h) {
            return x>=0 && y>=0 && x+w<=width && y+h<=height &&
                    open[x+w][y+h]-open[x][y+h]-open[x+w][y]+open[x][y]==w*h;
        }
    }

    // Independent input lanes on a wide plant compete for ore patches.
    // Score the actual inlet positions, keeping different districts.
    private List<Pick> ports(FactoryLibrary.Module m,ReturnRoutes routes,List<int[]> targets) {
        int cols=(width+5)/6;
        var regions=new Pick[4*cols*((height+5)/6)];
        var other=m.second();
        int minX=m.parts().stream().mapToInt(FactoryLibrary.Part::x).min().orElseThrow();
        int minY=m.parts().stream().mapToInt(FactoryLibrary.Part::y).min().orElseThrow();
        int w=m.parts().stream().mapToInt(p->p.x()+p.block().size).max().orElseThrow()-minX;
        int h=m.parts().stream().mapToInt(p->p.y()+p.block().size).max().orElseThrow()-minY;
        var space=new Space();
        for (Tile t:world.tiles) {
            int d=routes.direction(t);
            if (d<0 || t.block()!=air) continue;
            // Paired outlets leave east. The column and pump-fed mill leave north.
            if (other==null) d=(d+3)&3;
            int dx=arc.math.geom.Geometry.d4x(d),dy=arc.math.geom.Geometry.d4y(d);
            int ox=t.x-dx*m.outletX()+dy*m.outletY(),oy=t.y-dy*m.outletX()-dx*m.outletY();
            var second=other==null ? t : world.tile(ox+dx*other.x()-dy*other.y(),oy+dy*other.x()+dx*other.y());
            if (second==null || second.block()!=air || routes.direction(second)<0) continue;
            int x=ox+dx*minX-dy*minY+(d==1 ? 1-h : d==2 ? 1-w : 0);
            int y=oy+dy*minX+dx*minY+(d==2 ? 1-h : d==3 ? 1-w : 0);
            if (!space.fits(x,y,d%2==0?w:h,d%2==0?h:w)) continue;
            if (m.aquatic() && Aquatic.load(m,new FactorySurvey.Origin(ox,oy,d))<=0) continue;
            double score=(routes.cost(t)+routes.cost(second))*.035;
            boolean valid=true;
            for (int i=0;i<m.ports().size();i++) {
                var port=m.ports().get(i);
                var entry=world.tile(ox+dx*port.x()-dy*port.y(),oy+dy*port.x()+dx*port.y());
                if (entry==null || entry.block()!=air) {valid=false;break;}
                var approach=entry.nearby((d+port.dir()+2)&3);
                if (approach==null || approach.block()!=air) {valid=false;break;}
                int dist=targets.get(i)[approach.x+width*approach.y];
                score+=dist*1.6+Math.max(0,dist-30)*6;
            }
            if (!valid || score>=FAR) continue;
            if (m.powered() && heat()) score+=Math.min(60,heat[t.x+t.y*width])*.5;
            int r=4*(t.x/6+cols*(t.y/6))+d;
            if (regions[r]!=null && score>=regions[r].score()) continue;
            regions[r]=new Pick(t,score,d);
        }
        var choices=new ArrayList<Pick>();
        for (var p:regions) if (p!=null) choices.add(p);
        choices.sort(Comparator.comparingDouble(Pick::score));
        return choices;
    }

    // Keep different districts in the shortlist even on broad fields of sand.
    List<Pick> places(FactoryLibrary.Module m, ReturnRoutes routes) {
        var targets = new ArrayList<int[]>();
        for (var in : m.ports()) targets.add(distance.computeIfAbsent(in.item(), this::distances));
        if (m.store()!=null) return m.store().places(m,routes,this,targets);
        if (m.oil()!=null) return shore(m,routes,targets);
        if (m.integrated()!=null || m.aquatic()) return ports(m,routes,targets);
        if (m.second()!=null && m.second().x()==m.outletX() && m.outletX()>0 &&
                m.parts().stream().allMatch(p->p.x()>=0 && p.y()>=0 && p.x()+p.block().size<=m.outletX()))
            return ports(m,routes,targets);
        int cols=(width+5)/6;
        var regions = new Pick[cols*((height+5)/6)];
        for (Tile t:world.tiles) {
            if (routes.direction(t)<0 || t.block()!=air || t.x<2 || t.y<2 ||
                    t.x>=width-2 || t.y>=height-2) continue;
            int k=t.x+width*t.y;
            double cost = routes.cost(t)*.065 + Math.max(0,10-routes.steps(t))*1.6;
            if (m.powered() && heat()) cost+=Math.min(60,heat[k])*.5;
            for (int[] d:targets) cost+=d[k]*1.6 + Math.max(0,d[k]-30)*6;
            if (cost>=FAR) continue;
            int r=t.x/6+cols*(t.y/6);
            if (regions[r]==null || regions[r].score>cost) regions[r]=new Pick(t,cost);
        }
        var list=new ArrayList<Pick>();
        for (var p:regions) if (p!=null) list.add(p);
        list.sort(Comparator.comparingDouble(Pick::score));
        return list;
    }
}
