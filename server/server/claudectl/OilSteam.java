package claudectl;

import arc.files.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/** Small, local cold-start modules. Only the anchor, orientation and factory outlet
 * depend on the site. Never copy a processor or infer a fuel from the file name. */
final class OilSteam{
    private final Seq<Schematic> patterns=new Seq<>();
    private boolean loaded;
    private double retry;

    private void load(){
        loaded=true;
        String dir=System.getProperty("claudectl.localFuel","");
        if(dir.isBlank()) return;
        for(Fi file:new Fi(dir).list()){
            if(!file.extension().equals("msch") || file.length()>16384) continue;
            try{
                Schematic s=Schematics.read(file);
                if(s.width>12 || s.height>12 || s.tiles.size!=5 || s.tiles.contains(t -> t.config!=null)
                    || s.tiles.count(t -> t.block==Blocks.steamGenerator)!=1
                    || s.tiles.count(t -> t.block==Blocks.coalCentrifuge)!=1
                    || s.tiles.count(t -> t.block==Blocks.solarPanel)!=1
                    || s.tiles.count(t -> t.block==Blocks.mechanicalPump || t.block==Blocks.waterExtractor)!=2
                    || !s.tiles.contains(t -> t.block==Blocks.mechanicalPump)) continue;
                for(int r=0;r<4;r++){
                    // Schematics.rotate reuses its scratch schematic on subsequent calls.
                    patterns.add(new Schematic(s.tiles.map(Schematic.Stile::copy),new StringMap(),s.width,s.height));
                    s=Schematics.rotate(s,1);
                }
            }catch(Exception ignored){
                Auto.log("solo","fuel","unreadable local module skipped");
            }
        }
        patterns.sort(s -> s.width*s.height);
        Auto.log("solo","fuel","local cold-start placements including rotations: "+patterns.size);
    }

    private static boolean fits(BuildPlan p, Seq<BuildPlan> plans){
        for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
            for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++){
                Tile t=world.tile(x,y);
                if(t==null || t.build!=null || t.drop()!=null && !t.drop().lowPriority ||
                    t.floor().attributes.get(Attribute.heat)>0 || Neck.exposed(x,y,0)) return false;
                if(p.block!=Blocks.mechanicalPump && t.floor().liquidDrop==Liquids.oil) return false;
            }
        return Plan.whyNot(p.block,p.x,p.y,p.rotation,plans)==null;
    }

    static boolean touches(BuildPlan a,BuildPlan b){
        int dx=Math.max(Plan.lo(a.block,a.x)-Plan.hi(b.block,b.x),Plan.lo(b.block,b.x)-Plan.hi(a.block,a.x));
        int dy=Math.max(Plan.lo(a.block,a.y)-Plan.hi(b.block,b.y),Plan.lo(b.block,b.y)-Plan.hi(a.block,a.y));
        return dx==1 && dy<=0 || dy==1 && dx<=0;
    }

    static boolean factory(int gx,int gy,Seq<BuildPlan> l,CoreBuild c){
        // Try both flush alignments on all free sides of the turbine.
        for(int d=0;d<4;d++) for(int k=0;k<2;k++){
            int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
            int x=gx+(dx==0?k:dx<0?-2:3),y=gy+(dy==0?k:dy<0?-2:3);
            var f=new BuildPlan(x,y,d,Blocks.airFactory,UnitTypes.mono);
            if(c.within(x*tilesize,y*tilesize,7*tilesize) || !fits(f,l) ||
                Plan.whyNot(Blocks.copperWall,x+dx*2,y+dy*2,0,l)!=null) continue;
            l.add(f);
            if(Gives.meets(l,true)==null) return true;
            l.pop();
        }
        // If the reservoir is cramped, span a short gap with a single node.
        if(Plan.available(Blocks.powerNode)!=null) return false;
        for(int d=0;d<4;d++) for(int k=0;k<2;k++){
            int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
            int a=gx+(dx==0?k:dx<0?-1:2), b=gy+(dy==0?k:dy<0?-1:2);
            var pole=new BuildPlan(a,b,0,Blocks.powerNode);
            if(!fits(pole,l)) continue;
            for(int r=3;r<=5;r++) for(int u=-r;u<=r;u++) for(int v=-r;v<=r;v++){
                if(Math.max(Math.abs(u),Math.abs(v))!=r || u*u+v*v>25) continue;
                int x=a+u,y=b+v;
                if(c.within(x*tilesize,y*tilesize,7*tilesize)) continue;
                var f=new BuildPlan(x,y,0,Blocks.airFactory,UnitTypes.mono);
                if(!fits(f,l)) continue;
                for(int dir=0;dir<4;dir++){
                    int ox=x+2*Geometry.d4x(dir), oy=y+2*Geometry.d4y(dir);
                    if(ox==a && oy==b || Plan.whyNot(Blocks.copperWall,ox,oy,0,l)!=null) continue;
                    pole.config=new Point2[]{new Point2(u,v)};
                    f.rotation=dir;
                    l.add(f,pole);
                    if(Gives.meets(l,true)==null) return true;
                    l.pop();
                    l.pop();
                    break;
                }
            }
        }
        return false;
    }

    /** One dedicated feed, searched backwards so every conduit faces the turbine.
     * Stop at a local shoreline. Long routes belong to the industrial planner. */
    private static final int maxPipes=10;
    private record Feed(BuildPlan p,Feed next,int pipes){}
    private record Site(int oil,int centrifuge,int generator){}

    private static boolean enough(Tile t,Liquid fluid,Block consumer){
        return t.floor().liquidDrop==fluid &&
            t.floor().liquidMultiplier*((Pump)Blocks.mechanicalPump).pumpAmount*60f>=Print.drinks(consumer,fluid);
    }

    private static boolean isolated(BuildPlan p){
        for(BuildPlan queued:Seat.player.unit().plans)
            if(!queued.breaking && queued.block!=null && queued.block.hasLiquids && touches(queued,p)) return false;
        for(Point2 e:Edges.getEdges(p.block.size)){
            Building b=world.build(p.x+e.x,p.y+e.y);
            if(b!=null && b.team==Seat.player.team() && b.block.hasLiquids) return false;
        }
        return true;
    }

    private static boolean nearWater(BuildPlan gen,int limit){
        // Most inland variants have no source within reach. Reject those before
        // invoking the placement and reservation checks for individual pipes.
        int x0=Plan.lo(gen.block,gen.x),x1=Plan.hi(gen.block,gen.x);
        int y0=Plan.lo(gen.block,gen.y),y1=Plan.hi(gen.block,gen.y);
        int range=limit+1;
        for(int x=x0-range;x<=x1+range;x++){
            int dy=range-Math.max(0,Math.max(x0-x,x-x1));
            for(int y=y0-dy;y<=y1+dy;y++){
                Tile t=world.tile(x,y);
                if(t!=null && t.build==null && enough(t,Liquids.water,gen.block)) return true;
            }
        }
        return false;
    }

    private static Feed surface(BuildPlan gen,Seq<BuildPlan> plans,int limit){
        if(!nearWater(gen,limit)) return null;
        Seq<Feed> q=new Seq<>();
        IntSet seen=new IntSet();
        q.add(new Feed(gen,null,-1));
        for(int i=0;i<q.size;i++){
            Feed f=q.get(i);
            if(f.pipes>=limit) break;
            Block b=f.p.block;
            for(Point2 e:Edges.getEdges(b.size)){
                int x=f.p.x+e.x,y=f.p.y+e.y;
                Tile t=world.tile(x,y);
                if(t==null || t.build!=null || !seen.add(t.pos())) continue;
                int dir=e.x<Plan.lo(b,0)?0:e.x>Plan.hi(b,0)?2:e.y<Plan.lo(b,0)?1:3;
                boolean pump=enough(t,Liquids.water,gen.block);
                BuildPlan p=new BuildPlan(x,y,dir,pump?Blocks.mechanicalPump:Blocks.conduit);
                if(!fits(p,plans) || !isolated(p) ||
                    plans.contains(a->a!=gen && a.block.hasLiquids && touches(a,p))) continue;
                Feed link=new Feed(p,f,f.pipes+1);
                if(pump) return link;
                q.add(link);
            }
        }
        return null;
    }

    private static boolean affordable(Seq<BuildPlan> plans,CoreBuild c){
        for(ItemStack k:Plan.cost(plans).toSeq()) if(c.items.get(k.item)<k.amount+30) return false;
        return true;
    }

    /** Either face feeds the same grid, even before the turbine has fuel. */
    private static boolean starter(Seq<BuildPlan> plans,BuildPlan solar,BuildPlan centrifuge,BuildPlan gen){
        if((touches(centrifuge,solar) || touches(gen,solar)) && fits(solar,plans)){
            plans.add(solar);
            return true;
        }
        for(BuildPlan b:new BuildPlan[]{centrifuge,gen}) for(Point2 e:Edges.getEdges(b.block.size)){
            BuildPlan p=new BuildPlan(b.x+e.x,b.y+e.y,0,Blocks.solarPanel);
            if(fits(p,plans)){
                plans.add(p);
                return true;
            }
        }
        return false;
    }

    Seq<BuildPlan> hangar(CoreBuild c){
        // A running team-owned grid with a usable outlet comes before a second station.
        for(Building b:c.team.data().buildings){
            if(b.block!=Blocks.steamGenerator || !Deed.holds(b) || !b.within(c,36*tilesize) ||
                b.power.graph.getLastPowerProduced()-b.power.graph.getLastPowerNeeded()<Blocks.airFactory.consPower.usage*1.5f) continue;
            Seq<BuildPlan> reuse=new Seq<>();
            if(factory(b.tile.x,b.tile.y,reuse,c)) return reuse;
        }
        if(!state.rules.schematicsAllowed || state.rules.solarMultiplier*(1+Attribute.light.env()-
            (state.rules.lighting?state.rules.ambientLight.a:0))<0.35f || !Plan.pays(Blocks.coalCentrifuge,1)) return null;
        if(state.tick<retry) return null;
        if(!loaded) load();
        if(patterns.isEmpty()) return null;
        Seq<Tile> oil=new Seq<>();
        for(int dx=-36;dx<=36;dx++) for(int dy=-36;dy<=36;dy++){
            Tile t=world.tile(c.tile.x+dx,c.tile.y+dy);
            if(t!=null && t.floor().liquidDrop==Liquids.oil && t.build==null && dx*dx+dy*dy<=1296) oil.add(t);
        }
        oil.sort(t -> t.dst2(c));
        oil.truncate(48);
        int matches=0,limit=maxPipes;
        Seq<BuildPlan> best=null;
        // The same module often appears with several different intake positions.
        ObjectSet<Site> checked=new ObjectSet<>();
        for(Schematic s:patterns){
            Slice.breathe();
            var cent=s.tiles.find(a->a.block==Blocks.coalCentrifuge);
            var intake=s.tiles.find(a->a.block==Blocks.mechanicalPump &&
                touches(new BuildPlan(cent.x,cent.y,0,cent.block),new BuildPlan(a.x,a.y,0,a.block)));
            if(intake==null) continue;
            outer: for(Tile t:oil){
                if(!enough(t,Liquids.oil,cent.block)) continue;
                Seq<BuildPlan> l=new Seq<>();
                BuildPlan pump=null, water=null, centrifuge=null, gen=null, solar=null;
                for(var a:s.tiles){
                    BuildPlan p=new BuildPlan(t.x+a.x-intake.x,t.y+a.y-intake.y,a.rotation,a.block);
                    if(a!=intake && a.block instanceof Pump){
                        water=p;
                        continue;
                    }
                    if(a.block==Blocks.solarPanel){
                        solar=p;
                        continue;
                    }
                    if(!fits(p,l)) continue outer;
                    l.add(p);
                    if(a==intake) pump=p;
                    else if(a.block==Blocks.steamGenerator) gen=p;
                    else centrifuge=p;
                }
                if(water==null || !touches(centrifuge,pump) || !touches(centrifuge,gen) ||
                    !isolated(pump)) continue;
                matches++;
                if(checked.add(new Site(t.pos(),centrifuge.tile().pos(),gen.tile().pos()))){
                    Feed feed=surface(gen,l,limit);
                    if(feed!=null){
                        Seq<BuildPlan> fresh=l.copy();
                        for(Feed f=feed;f.next!=null;f=f.next) fresh.add(f.p);
                        if(starter(fresh,solar,centrifuge,gen) && factory(gen.x,gen.y,fresh,c) && affordable(fresh,c)){
                            best=fresh;
                            if(feed.pipes==0) return best;
                            limit=feed.pipes-1;
                        }
                    }
                }
                if(best!=null || !(water.block instanceof SolidPump well) || !touches(gen,water) ||
                    !fits(water,l) || !isolated(water) || touches(pump,water)) continue;
                float efficiency=well.baseEfficiency+well.sumAttribute(well.attribute,water.x,water.y)/(well.size*well.size)+well.attribute.env();
                if(efficiency*well.pumpAmount*60<Print.drinks(gen.block,Liquids.water)) continue;
                l.add(water);
                if(starter(l,solar,centrifuge,gen) && factory(gen.x,gen.y,l,c) && affordable(l,c)) best=l;
            }
        }
        if(best!=null) return best;
        retry=state.tick+600;
        if(oil.any()) Auto.log("solo","fuel","oil sites "+oil.size+", fitting modules before factory "+matches);
        return null;
    }
}
