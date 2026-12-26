package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.Seq;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.Attribute;

import static mindustry.Vars.*;

/**
 * A corner of the core that is kept free from the start for a container and the unloaders round it. By the time the store is
 * full enough to feed the guns, belts that come in lie on every side of the core, and nothing can be taken out any more.
 * On a nucleus it is one of the two permanent small stores. Never replace a working container in place:
 * while the vault is under construction it loses its connection to the core.
 */
final class Depot{
    static final boolean on = !Boolean.getBoolean("claudectl.nodepot");
    /** the one that asks is who it is kept for */
    static boolean open;
    private static Object map;
    private static CoreBuild core;
    /** lower left of the container, and the ground that is kept, ends included; -1 when no corner is free */
    static int x = -1, y = -1;
    private static int x0, y0, x1, y1;

    private Depot(){
    }

    static void look(){
        CoreBuild c = player.team().core();
        if(!on || c == null || map == world.tiles && core == c) return;
        map = world.tiles;
        core = c;
        x = -1;
        if(c.block.size == 5) for(Building b:c.proximity)
            if(b.block == Blocks.container && linked(c,b)){
                x = x0 = b.tile.x;
                y = y0 = b.tile.y;
                x1 = x + 1;
                y1 = y + 1;
                return;
            }
        int l = Plan.lo(c.block, c.tile.x), r = Plan.hi(c.block, c.tile.x), d = Plan.lo(c.block, c.tile.y), u = Plan.hi(c.block, c.tile.y);
        Tile from = spawner.getSpawns().isEmpty() ? null : spawner.getSpawns().min(t -> t.dst2(c));
        float best = 0;
        for(int sx = -1; sx <= 1; sx += 2) for(int sy = -1; sy <= 1; sy += 2) for(int side = 0; side < 2; side++){
            //beside the core at its corner and past it, or above it and past it
            int ax = sx > 0 ? side == 0 ? r + 1 : r : side == 0 ? l - 4 : l - 3, ay = sy > 0 ? side == 0 ? u : u + 1 : side == 0 ? d - 3 : d - 4;
            int bx = sx > 0 ? ax : ax + 2, by = sy > 0 ? ay : ay + 2;
            if(c.block.size == 5){
                if(side == 0) ay = by = sy > 0 ? u - 1 : d;
                else ax = bx = sx > 0 ? r - 1 : l;
            }
            float v = 10;
            int w = c.block.size == 5 && side == 1 ? 2 : 4, h = c.block.size == 5 && side == 0 ? 2 : 4;
            for(int tx = ax; tx < ax + w; tx++) for(int ty = ay; ty < ay + h; ty++){
                Tile t = world.tile(tx, ty);
                boolean box = tx >= bx && tx < bx + 2 && ty >= by && ty < by + 2, can = t != null && t.build == null && !t.solid() && t.floor().placeableOn && !t.floor().isDeep();
                if(box && (!can || valuable(t))) v = -99;
                else if(!can) v -= 1.2f;
                else if(t.overlay().itemDrop != null) v -= 0.7f;
            }
            if(from != null) v += 2f * Mathf.clamp(((ax + 1.5f - c.tile.x) * (from.x - c.tile.x) + (ay + 1.5f - c.tile.y) * (from.y - c.tile.y)) / Math.max(1f, Mathf.dst(from.x, from.y, c.tile.x, c.tile.y) * 4f), -1f, 1f);
            if(v <= best) continue;
            best = v;
            x = bx;
            y = by;
            x0 = ax;
            y0 = ay;
            x1 = ax + w - 1;
            y1 = ay + h - 1;
        }
    }

    static boolean holds(int tx, int ty){
        if(!on || open) return false;
        look();
        return x >= 0 && tx >= x0 && tx <= x1 && ty >= y0 && ty <= y1;
    }

    /** Whether that is the container the ground is kept for. */
    static boolean meant(Block b, int tx, int ty){
        return on && b == Blocks.container && x >= 0 && Plan.lo(b, tx) == x && Plan.lo(b, ty) == y;
    }

    static boolean stands(){
        Building b = x < 0 ? null : world.build(x, y);
        return b instanceof StorageBlock.StorageBuild s && s.linkedCore != null;
    }

    /** The order for the container, null when it stands, can't be paid or has no place. */
    static @Nullable String wanted(CoreBuild c){
        if(!on) return null;
        look();
        if(x < 0 || stands() || Plan.available(Blocks.container) != null || Plan.available(Blocks.unloader) != null) return null;
        if(!state.rules.infiniteResources && (!Plan.pays(Blocks.container, 1) || c.items.get(Items.titanium) < 200 * state.rules.buildCostMultiplier)) return null;
        Slot first = new Slot(Blocks.container,x,y);
        return first.clear() && first.gain(c)!=Integer.MIN_VALUE && funded(first.block) ? first.order() : null;
    }

    static boolean linked(CoreBuild c,Building b){
        return b == c || b instanceof StorageBlock.StorageBuild s && s.linkedCore == c;
    }

    private static boolean valuable(Tile t){
        return t.overlay().itemDrop != null || t.floor().attributes.get(Attribute.heat) > 0;
    }

    static boolean funded(Block b){
        if(Plan.available(b) != null) return false;
        if(state.rules.infiniteResources || player.team().rules().infiniteResources) return true;
        for(var cost:b.requirements)
            if(Book.free(cost.item) < Mathf.ceil(cost.amount * state.rules.buildCostMultiplier)) return false;
        return true;
    }

    record Slot(Block block,int x,int y){
        String order(){
            return "build "+block.name+" "+x+","+y;
        }

        boolean clashes(BuildPlan p){
            return p != null && !p.breaking && p.block != null && Plan.overlap(block,x,y,p.block,p.x,p.y);
        }

        boolean clear(){
            return free(false);
        }

        boolean free(boolean terminal){
            // The game allows a vault to replace several smaller player buildings in one step.
            // Check every cell even if the engine, the order book and our ownership all agree.
            for(int i=Plan.lo(block,x);i<=Plan.hi(block,x);i++) for(int j=Plan.lo(block,y);j<=Plan.hi(block,y);j++){
                Tile t=world.tile(i,j);
                if(t==null || !terminal && t.build!=null || valuable(t) || CoreSide.holds(i,j) || Neck.exposed(i,j)) return false;
            }
            if(Pilot.waiting.contains(this::clashes) || Pilot.held.contains(this::clashes)
                || Auto.board.claimed(block,x,y,"depot")!=null) return false;
            for(Player p:Groups.player) if(p.team()==player.team()){
                if(!p.dead()) for(BuildPlan q:p.unit().plans) if(clashes(q)) return false;
                if(p!=player && net.active()) for(BuildPlan q:p.getPreviewPlans()) if(clashes(q)) return false;
            }
            if(!player.dead()) for(BuildPlan q:player.unit().plans) if(clashes(q)) return false;
            return Plan.whyNot(block,x,y,0,null,"cmd")==null;
        }

        /** Only count a landing once even at an inside corner shared by two stores. */
        int gain(CoreBuild c){
            int gain=0;
            for(int i=Plan.lo(block,x);i<=Plan.hi(block,x);i++) for(int j=Plan.lo(block,y);j<=Plan.hi(block,y);j++)
                if(mouth(c,i,j)) gain--;
            for(Point2 edge:Edges.getEdges(block.size)){
                int i=x+edge.x, j=y+edge.y;
                Tile t=world.tile(i,j);
                if(t==null || linked(c,t.build)) continue;
                // A store touching an unrelated unloader or splitter can drain another line.
                if(t.build!=null){
                    if(t.block()==Blocks.unloader || t.block()==Blocks.router || t.block()==Blocks.distributor
                        || t.block()==Blocks.overflowGate || t.block()==Blocks.underflowGate) return Integer.MIN_VALUE;
                    continue;
                }
                if(!mouth(c,i,j) && Plan.whyNot(Blocks.conveyor,i,j,0,null)==null) gain++;
            }
            return gain;
        }
    }

    private static boolean mouth(CoreBuild c,int i,int j){
        for(int d=0;d<4;d++) if(linked(c,world.build(i+Geometry.d4x(d),j+Geometry.d4y(d)))) return true;
        return false;
    }

    /** Three vaults along each long side. The two short sides each share five tiles between a vault and a container. */
    static Seq<Slot> ring(CoreBuild c,int turn){
        Seq<Slot> out=new Seq<>();
        for(int sign=-1;sign<=1;sign+=2){
            for(int offset=-3;offset<=3;offset+=3) out.add(rotate(c,turn,Blocks.vault,offset,sign*4));
            out.add(rotate(c,turn,Blocks.vault,sign*4,1));
            out.add(rotate(c,turn,Blocks.container,sign*3.5f,-1.5f));
        }
        return out;
    }

    private static Slot rotate(CoreBuild c,int turn,Block b,float dx,float dy){
        for(int i=0;i<turn;i++){
            float p=dx;
            dx=-dy;
            dy=p;
        }
        return new Slot(b,c.tile.x+Mathf.floor(dx),c.tile.y+Mathf.floor(dy));
    }

    /** One order per visit. Re-evaluate the whole ring after each new belt or building. */
    static @Nullable String expand(CoreBuild c){
        if(!on || c==null || c.block.size!=5) return null;
        look();
        boolean vault=funded(Blocks.vault), small=funded(Blocks.container);
        if(!vault && !small) return null;
        Slot next=null;
        int best=-1;
        for(int turn=0;turn<4;turn++){
            Slot choice=null;
            int score=0, count=0, pick=Integer.MIN_VALUE;
            for(Slot s:ring(c,turn)){
                Building b=world.build(s.x,s.y);
                if(b!=null && b.block==s.block && b.tile.x==s.x && b.tile.y==s.y && linked(c,b)){
                    score+=10;
                    count++;
                    continue;
                }
                if(!s.clear()) continue;
                int gain=s.gain(c);
                if(gain==Integer.MIN_VALUE) continue;
                count++;
                score+=s.block==Blocks.vault ? 3 : 1;
                if(s.block==Blocks.vault ? !vault : !small) continue;
                int value=4*gain+(s.block==Blocks.vault ? 3 : 0);
                if(value>pick){
                    pick=value;
                    choice=s;
                }
            }
            // Closing a temporary gap costs some inside edges. Do so only for a complete ring.
            if(choice!=null && (pick>=0 || count==10) && score>best){
                best=score;
                next=choice;
            }
        }
        if(next!=null) return next.order();
        // Old bases may have only a single, off-centre gap. Don't tear up their existing inputs.
        for(Block b:new Block[]{Blocks.vault,Blocks.container}){
            if(b==Blocks.vault ? !vault : !small || !vault && Plan.available(Blocks.vault)==null) continue;
            for(int i=c.tile.x-4;i<=c.tile.x+4;i++) for(int j=c.tile.y-4;j<=c.tile.y+4;j++){
                if(!CoreSide.touches(c,b,i,j)) continue;
                Slot s=new Slot(b,i,j);
                if(!s.clear()) continue;
                int gain=s.gain(c);
                if(gain>best && gain>0){
                    next=s;
                    best=gain;
                }
            }
            if(next!=null) break;
        }
        return next==null ? null : next.order();
    }
}
