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
    private static Seq<Slot> layout = new Seq<>();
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
        layout = new Seq<>();
        if(c.block.size == 5){
            chooseRing(c);
            return;
        }
        int l = Plan.lo(c.block, c.tile.x), r = Plan.hi(c.block, c.tile.x), d = Plan.lo(c.block, c.tile.y), u = Plan.hi(c.block, c.tile.y);
        Tile from = spawner.getSpawns().isEmpty() ? null : spawner.getSpawns().min(t -> t.dst2(c));
        float best = 0;
        for(int sx = -1; sx <= 1; sx += 2) for(int sy = -1; sy <= 1; sy += 2) for(int side = 0; side < 2; side++){
            //beside the core at its corner and past it, or above it and past it
            int ax = sx > 0 ? side == 0 ? r + 1 : r : side == 0 ? l - 4 : l - 3, ay = sy > 0 ? side == 0 ? u : u + 1 : side == 0 ? d - 3 : d - 4;
            int bx = sx > 0 ? ax : ax + 2, by = sy > 0 ? ay : ay + 2;
            float v = 10;
            for(int tx = ax; tx < ax + 4; tx++) for(int ty = ay; ty < ay + 4; ty++){
                Tile t = world.tile(tx, ty);
                boolean box = tx >= bx && tx < bx + 2 && ty >= by && ty < by + 2, can = SiteClearance.space(t) && t.floor().placeableOn && !t.floor().isDeep();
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
            x1 = ax + 3;
            y1 = ay + 3;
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
        if(CoreHub.on) return CoreHub.store(c,b);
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

        boolean installed(CoreBuild c){
            Building b=world.build(x,y);
            return b!=null && b.block==block && b.tile.x==x && b.tile.y==y && linked(c,b);
        }

        /** Geometry only. Never infer ownership here. CoreExpansion must separately
         * prove that the entire belt tail can be shortened before touching it. */
        int fit(CoreBuild c){
            if(installed(c)) return 100;
            boolean tail=false;
            for(int i=Plan.lo(block,x);i<=Plan.hi(block,x);i++) for(int j=Plan.lo(block,y);j<=Plan.hi(block,y);j++){
                Tile t=world.tile(i,j);
                if(t==null || valuable(t) || !t.floor().placeableOn || t.floor().isDeep()) return 0;
                if(SiteClearance.space(t)) continue;
                if(block==Blocks.vault && t.team()==c.team && (t.block()==Blocks.conveyor || t.block()==Blocks.titaniumConveyor)){
                    tail=true;
                }else return 0;
            }
            return tail ? 3 : 4;
        }

        boolean clear(){
            return free(false);
        }

        boolean free(boolean terminal){
            // The game allows a vault to replace several smaller player buildings in one step.
            // Check every cell even if the engine, the order book and our ownership all agree.
            for(int i=Plan.lo(block,x);i<=Plan.hi(block,x);i++) for(int j=Plan.lo(block,y);j<=Plan.hi(block,y);j++){
                Tile t=world.tile(i,j);
                if(t==null || !terminal && t.build!=null || valuable(t) || CoreSide.holds(i,j) || Neck.exposed(i,j) ||
                    CoreHub.on && Auto.board.managed && Auto.board.reserved(i,j)) return false;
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
                if(!mouth(c,i,j) && (CoreHub.on && Auto.board.managed ? CoreHub.projected(i,j,x,y,block) :
                    Plan.whyNot(Blocks.conveyor,i,j,0,null)==null)) gain++;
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

    /** One orientation per core, independent of the stock available this tick.
     * Existing exact matches dominate all ten potential empty or shorten-able sites. */
    private static void chooseRing(CoreBuild c){
        int best=-1;
        for(int turn=0;turn<4;turn++){
            Seq<Slot> candidate=ring(c,turn);
            int score=0;
            for(Slot s:candidate) score+=s.fit(c);
            if(score>best){
                best=score;
                layout=candidate;
            }
        }
        Slot first=layout.find(s->s.block==Blocks.container && s.installed(c));
        if(first==null) first=layout.find(s->s.block==Blocks.container && s.fit(c)>0);
        if(first==null) return;
        x=x0=first.x;
        y=y0=first.y;
        x1=x+1;
        y1=y+1;
        if(first.installed(c)) return;
        // Only the outlet of one permanent container is reserved. The other
        // nine footprints remain accessible to the core until actually built.
        if(x>c.tile.x+2) x1+=2;
        else if(x<c.tile.x-2) x0-=2;
        else if(y>c.tile.y+2) y1+=2;
        else y0-=2;
    }

    static Seq<Slot> layout(CoreBuild c){
        look();
        return core==c ? layout : new Seq<>();
    }

    /** One affordable piece per visit, always within the same ten footprints. */
    static @Nullable String expand(CoreBuild c){
        if(!on || c==null || c.block.size!=5) return null;
        look();
        boolean vault=funded(Blocks.vault), small=funded(Blocks.container);
        if(!vault && !small) return null;
        Slot next=null;
        int best=Integer.MIN_VALUE;
        for(Slot s:layout(c)){
            if(s.block==Blocks.vault ? !vault : !small) continue;
            if(!s.clear()) continue;
            int gain=s.gain(c);
            if(gain==Integer.MIN_VALUE) continue;
            int value=4*gain+(s.block==Blocks.vault ? 3 : 0);
            if(value>best){
                best=value;
                next=s;
            }
        }
        return next==null ? null : next.order();
    }
}
