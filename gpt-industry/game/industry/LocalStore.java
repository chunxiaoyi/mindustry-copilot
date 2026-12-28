package industry;

import java.io.IOException;
import java.util.*;
import mindustry.game.Team;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;
import mindustry.world.blocks.production.AttributeCrafter;
import mindustry.world.blocks.production.Drill;
import mindustry.world.blocks.storage.StorageBlock.StorageBuild;
import mindustry.world.blocks.storage.Unloader.UnloaderBuild;
import mindustry.world.consumers.ConsumeLiquid;
import mindustry.world.modules.ItemModule;

import static mindustry.content.Blocks.*;
import static mindustry.content.Items.sand;
import static mindustry.Vars.world;

/** One reviewed, freestanding store with belt inputs and a filtered output.
 * Its internal mine is a source for this factory only, never a core supply. */
record LocalStore(int width,int height,FactoryLibrary.Part pit,double demand) {
    private static FactoryLibrary.Part single(List<FactoryLibrary.Part> parts, Block block) throws IOException {
        var all=parts.stream().filter(p->p.block()==block).toList();
        if (all.size()!=1) throw new IOException("expected one "+block);
        return all.get(0);
    }

    private static boolean contains(FactoryLibrary.Part p,int x,int y) {
        return x>=p.x() && y>=p.y() && x<p.x()+p.block().size && y<p.y()+p.block().size;
    }

    static LocalStore attach(List<FactoryLibrary.Part> parts,List<FactoryLibrary.Port> ports,
                             int width,int height,int ox,int oy,int x,int y,Item output,
                             double demand) throws IOException {
        var store=single(parts,container);
        var pit=single(parts,blastDrill);
        var well=single(parts,waterExtractor);
        // One well immediately above one drill. No other liquid consumer
        // may assume the same water, including in a rotated placement.
        if (demand<=0 || well.y()!=pit.y()+blastDrill.size ||
                well.x()>=pit.x()+blastDrill.size || well.x()+waterExtractor.size<=pit.x() ||
                parts.stream().mapToInt(p->p.block().size*p.block().size).sum()!=width*height)
            throw new IOException("incomplete mining layout");
        if (y!=height || ox!=x || oy!=y+1 || !contains(store,x,y-1))
            throw new IOException("isolated store outlet");
        var seen=new HashSet<Integer>();
        for (var p:ports) {
            if (p.x()!=-1 || p.dir()!=0 || !seen.add(p.y()) || !contains(store,0,p.y()) ||
                    parts.stream().noneMatch(q->q.block()==unloader && q.x()==store.block().size &&
                            q.y()==p.y() && q.config()==p.item()))
                throw new IOException("store feed does not match its unloader");
        }
        if (seen.size()!=store.block().size) throw new IOException("incomplete store inputs");
        parts.add(new FactoryLibrary.Part(unloader,x,y,0,output));
        return new LocalStore(width,height,pit,demand);
    }

    private int coverage(Tile t) {
        var drill=(Drill)blastDrill;
        int n=0;
        int low=-(drill.size-1)/2;
        for (int x=low;x<low+drill.size;x++) for (int y=low;y<low+drill.size;y++) {
            var cell=world.tile(t.x+x,t.y+y);
            if (!drill.canMine(cell)) continue;
            if (drill.getDrop(cell)!=sand) return 0;
            n++;
        }
        return n;
    }

    // The well is built into the original. Use its local floor efficiency.
    double extraction(FactorySurvey.Origin pos,double water) {
        var drill=(Drill)blastDrill;
        ConsumeLiquid coolant=drill.findConsumer(c->c instanceof ConsumeLiquid);
        double boost=1+(drill.liquidBoostIntensity-1)*Math.min(1,water/(60d*coolant.amount));
        return 60d*coverage(pos.tile(pit.x(),pit.y(),drill.size))/drill.getDrillTime(sand)*boost*boost;
    }

    // No credit for above-base furnace boosts without more upstream capacity.
    static double efficiency(AttributeCrafter machine,Tile t) {
        double local=machine.sumAttribute(machine.attribute,t.x,t.y);
        return machine.baseEfficiency+Math.min(machine.maxBoost,machine.boostScale*local)+machine.attribute.env();
    }

    List<FactoryGround.Pick> places(FactoryLibrary.Module m,ReturnRoutes routes,FactoryGround ground,
                                    List<int[]> distance) {
        int w=world.width(),h=world.height(),cols=(w+7)/8;
        var picks=new FactoryGround.Pick[4*cols*((h+7)/8)];
        var space=ground.new Space();
        for (int d=0;d<4;d++) {
            int a=d%2==0?width:height,b=d%2==0?height:width;
            for (int x=0;x<=w-a;x++) for (int y=0;y<=h-b;y++) {
                if (!space.fits(x,y,a,b)) continue;
                var pos=new FactorySurvey.Origin(x+(d==1 || d==2 ? a-1:0),y+(d>=2 ? b-1:0),d);
                int cover=coverage(pos.tile(pit.x(),pit.y(),blastDrill.size));
                if (cover==0) continue;
                var end=pos.tile(m.outletX(),m.outletY(),1);
                if (end==null || routes.direction(end)<0 ||
                        routes.direction(end)==((3+d)&3)) continue;
                double cost=routes.cost(end)*.07+ground.heatCost(end);
                for (int i=0;i<distance.size();i++) {
                    var port=m.ports().get(i);
                    var tile=pos.tile(port.x(),port.y(),1);
                    if (tile==null || tile.block()!=air) { cost=Double.POSITIVE_INFINITY; break; }
                    int dist=distance.get(i)[tile.x+w*tile.y];
                    cost+=1.6*dist+6*Math.max(0,dist-30);
                }
                if (cost>=1000000) continue;
                cost*=blastDrill.size*blastDrill.size/(double)cover;
                int slot=4*(x/8+cols*(y/8))+d;
                if (picks[slot]==null || cost<picks[slot].score()) picks[slot]=new FactoryGround.Pick(end,cost,d);
            }
        }
        return Arrays.stream(picks).filter(Objects::nonNull)
                .sorted(Comparator.comparingDouble(FactoryGround.Pick::score)).toList();
    }

    // The regular route perimeter can admit friendly lanes and receivers.
    // Never apply those exceptions to the store or any unloading face.
    static final class Guard {
        private final Set<Tile> contacts=new HashSet<>();
        private final Map<Tile,Site> expected=new HashMap<>();

        Guard(List<Site> sites) {
            for (var s:sites) if (s.block()==container || s.block()==vault || s.block()==unloader) {
                var cells=new HashSet<Tile>();
                s.occupy(cells);
                contacts.addAll(cells);
                for (var cell:cells) for (int d=0;d<4;d++) {
                    var t=cell.nearby(d);
                    if (t!=null) contacts.add(t);
                }
            }
            var occupied=new HashSet<Tile>();
            for (var s:sites) {
                occupied.clear();
                s.occupy(occupied);
                for (var cell:occupied) if (contacts.contains(cell)) expected.put(cell,s);
            }
        }

        boolean clear(Team team,ItemModule pool) {
            for (var cell:contacts) {
                var b=cell.build;
                if (b==null) continue;
                var s=expected.get(cell);
                if (s==null || b.team!=team || b.tile!=s.tile()) return false;
                if (b instanceof ConstructBuild work) {
                    if (work.current!=s.block() || work.activeDeconstruct) return false;
                    continue;
                }
                if (b.block!=s.block()) return false;
                if (b instanceof StorageBuild store && (store.linkedCore!=null || store.items==pool)) return false;
                if (b instanceof UnloaderBuild port && port.sortItem!=s.config()) return false;
            }
            return true;
        }
    }
}
