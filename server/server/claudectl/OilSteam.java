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

/** Small, local cold-start modules. Only the anchor, orientation and intake
 * depend on the site. Never copy a processor or infer a fuel from the file name. */
final class OilSteam{
    private final Seq<Schematic> patterns=new Seq<>();
    private boolean loaded;
    private double retry;
    private EconGround inspected;
    private Unit inspectedBy;

    private static Unit pilot(){
        Player seat=Seat.player;
        return seat==null || seat.dead()?null:seat.unit();
    }
    private final Seq<EconSite.Row> outlets=new Seq<>();

    /** Reuse just the validated, directly coupled pump and centrifuge from
     * a local fuel blueprint. The factory router provides the grid and belt.
     * Nothing is synthesized when the corresponding module isn't present. */
    void feedstock(EconSite.Dig dig){
        Unit owner=pilot();
        if(owner==null || owner.team.core()==null || dig.item!=Items.coal || Plan.available(Blocks.mechanicalPump)!=null ||
            Plan.available(Blocks.coalCentrifuge)!=null || !Plan.pays(Blocks.coalCentrifuge,1)) return;
        if(!loaded) load();
        if(patterns.isEmpty()) return;
        if(inspected!=dig.g || inspectedBy!=owner){
            inspected=null;
            inspectedBy=null;
            outlets.clear();
            CoreBuild origin=owner.team.core();
            findOutlets(dig,owner,origin);
            // A sliced survey can lose its pilot. Never publish or cache
            // the old pilot's partial list for the replacement.
            if(pilot()!=owner || owner.team.core()!=origin) return;
            inspected=dig.g;
            inspectedBy=owner;
        }
        dig.rows.addAll(outlets);
    }

    private void findOutlets(EconSite.Dig dig,Unit owner,CoreBuild core){
        var g=dig.g;
        var offsets=new IntSet();
        for(var s:patterns){
            var c=s.tiles.find(t->t.block==Blocks.coalCentrifuge);
            for(var p:s.tiles) if(p.block==Blocks.mechanicalPump &&
                touches(new BuildPlan(c.x,c.y,0,c.block),new BuildPlan(p.x,p.y,0,p.block)))
                offsets.add(Point2.pack(c.x-p.x,c.y-p.y));
        }
        var oil=new Seq<Integer>();
        for(int j=0;j<g.liquids.size;j++){
            int k=g.liquids.get(j);
            if(world.tile(k%g.w,k/g.w).floor().liquidDrop==Liquids.oil) oil.add(k);
        }
        oil.sort(k->core.dst2(world.tile(k%g.w,k/g.w)));
        var machine=(GenericCrafter)Blocks.coalCentrifuge;
        float rate=EconRate.of(machine,1,null,0,false).item[Items.coal.id];
        if(!(rate>0)) return;
        for(int i=0;i<Math.min(128,oil.size);i++){
            Slice.breathe();
            if(pilot()!=owner || owner.team.core()!=core) return;
            int pos=oil.get(i), x=pos%g.w, y=pos/g.w;
            var pump=new BuildPlan(x,y,0,Blocks.mechanicalPump);
            if(!enough(world.tile(x,y),Liquids.oil,machine) || !isolated(pump) || !fits(pump,new Seq<>())) continue;
            var it=offsets.iterator();
            while(it.hasNext){
                int offset=it.next();
                var mill=new BuildPlan(x+Point2.x(offset),y+Point2.y(offset),0,machine);
                if(!EconSite.safe(dig.dangers,mill.x,mill.y,2) || !fits(mill,Seq.with(pump))) continue;
                boolean clear=true;
                for(int u=Plan.lo(machine,mill.x);u<=Plan.hi(machine,mill.x);u++)
                    for(int v=Plan.lo(machine,mill.y);v<=Plan.hi(machine,mill.y);v++)
                        if(!g.free[u+g.w*v] || g.beside[u+g.w*v]!=0) clear=false;
                if(!clear) continue;
                for(Point2 edge:Edges.getEdges(machine.size)){
                    int u=mill.x+edge.x, v=mill.y+edge.y, k=u+g.w*v;
                    if(!g.in(u,v) || !g.free[k] || g.beside[k]!=0 || g.dumps[k]!=0 || g.wet[k]!=0) continue;
                    var row=new EconSite.Row();
                    row.plans.add(pump,mill);
                    row.drills=1;
                    row.rate=rate;
                    row.ax=row.bx=u;
                    row.ay=row.by=v;
                    row.vertical=u>=Plan.lo(machine,mill.x) && u<=Plan.hi(machine,mill.x);
                    outlets.add(row);
                    if(outlets.size>=48) return;
                }
            }
        }
    }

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

    static boolean fits(BuildPlan p, Seq<BuildPlan> plans){
        for(int x=Plan.lo(p.block,p.x);x<=Plan.hi(p.block,p.x);x++)
            for(int y=Plan.lo(p.block,p.y);y<=Plan.hi(p.block,p.y);y++){
                Tile t=world.tile(x,y);
                if(t==null || !SiteClearance.space(t) || t.drop()!=null && !t.drop().lowPriority ||
                    t.floor().attributes.get(Attribute.heat)>0 || Neck.exposed(x,y,0) ||
                    DefenseSafety.blocked(DefenseSafety.use(p.block),x,y)) return false;
                if(p.block!=Blocks.mechanicalPump && t.floor().liquidDrop==Liquids.oil) return false;
            }
        return Plan.survey(p.block,p.x,p.y,p.rotation,plans)==null;
    }

    static boolean touches(BuildPlan a,BuildPlan b){
        int dx=Math.max(Plan.lo(a.block,a.x)-Plan.hi(b.block,b.x),Plan.lo(b.block,b.x)-Plan.hi(a.block,a.x));
        int dy=Math.max(Plan.lo(a.block,a.y)-Plan.hi(b.block,b.y),Plan.lo(b.block,b.y)-Plan.hi(a.block,a.y));
        return dx==1 && dy<=0 || dy==1 && dx<=0;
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

    static boolean isolated(BuildPlan p){
        var unit=pilot();
        if(unit==null) return false;
        for(BuildPlan queued:unit.plans)
            if(!queued.breaking && queued.block!=null && queued.block.hasLiquids && touches(queued,p)) return false;
        for(Point2 e:Edges.getEdges(p.block.size)){
            Building b=world.build(p.x+e.x,p.y+e.y);
            if(b!=null && b.team==unit.team && b.block.hasLiquids) return false;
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
                if(t!=null && SiteClearance.space(t) && enough(t,Liquids.water,gen.block)) return true;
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
                if(t==null || !SiteClearance.space(t) || !seen.add(t.pos())) continue;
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

    // Evaluate the power blueprint without any demand for a unit factory.
    Seq<BuildPlan> station(CoreBuild c){
        Unit owner=pilot();
        if(owner==null || c==null || !c.isValid() || owner.team!=c.team || !state.rules.schematicsAllowed || state.rules.solarMultiplier*(1+Attribute.light.env()-
            (state.rules.lighting?state.rules.ambientLight.a:0))<0.35f || !Plan.pays(Blocks.coalCentrifuge,1)) return null;
        if(state.tick<retry) return null;
        if(!loaded) load();
        if(patterns.isEmpty()) return null;
        Seq<Tile> oil=new Seq<>();
        for(int dx=-36;dx<=36;dx++) for(int dy=-36;dy<=36;dy++){
            Tile t=world.tile(c.tile.x+dx,c.tile.y+dy);
            if(t!=null && t.floor().liquidDrop==Liquids.oil && SiteClearance.space(t) && dx*dx+dy*dy<=1296) oil.add(t);
        }
        oil.sort(t -> t.dst2(c));
        oil.truncate(48);
        int matches=0,limit=maxPipes;
        Seq<BuildPlan> best=null;
        // The same module often appears with several different intake positions.
        ObjectSet<Site> checked=new ObjectSet<>();
        for(Schematic s:patterns){
            Slice.breathe();
            if(pilot()!=owner || !c.isValid() || c.team!=owner.team) return null;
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
                        if(starter(fresh,solar,centrifuge,gen) && connect(fresh,gen,c) && affordable(fresh,c)){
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
                if(starter(l,solar,centrifuge,gen) && connect(l,gen,c) && affordable(l,c)) best=l;
            }
        }
        if(best!=null) return best;
        retry=state.tick+600;
        if(oil.any()) Auto.log("solo","fuel","oil sites "+oil.size+", candidate modules "+matches);
        return null;
    }

    /** An actual grid connection, even with no power consumers yet. */
    private static boolean connect(Seq<BuildPlan> plans,BuildPlan gen,CoreBuild core){
        var cent=plans.find(p->p.block==Blocks.coalCentrifuge);
        var start=plans.find(p->p.block==Blocks.solarPanel);
        for(int r=1;r<=4;r++) for(int dx=-r;dx<=r;dx++) for(int dy=-r;dy<=r;dy++){
            if(Math.max(Math.abs(dx),Math.abs(dy))!=r) continue;
            int x=gen.x+dx,y=gen.y+dy;
            var pole=new BuildPlan(x,y,0,Blocks.powerNode);
            if(!fits(pole,plans) || Neck.exposedRelay(pole.block,x,y)) continue;
            var links=new Seq<Point2>();
            var node=(mindustry.world.blocks.power.PowerNode)pole.block;
            for(BuildPlan p:plans){
                if(p!=cent && p!=gen && p!=start && p.block.consPower==null) continue;
                if(Math.hypot(p.drawx()-pole.drawx(),p.drawy()-pole.drawy())>node.laserRange*tilesize ||
                    mindustry.world.blocks.power.PowerNode.insulated(x,y,p.x,p.y)){ links.clear(); break; }
                links.add(new Point2(p.x-x,p.y-y));
            }
            if(links.isEmpty()) continue;
            for(var b:core.team.data().buildings){
                if(!(b.block instanceof mindustry.world.blocks.power.PowerNode n) || b.power==null ||
                    b.power.links.size>=n.maxNodes || !b.enabled || !b.within(pole.drawx(),pole.drawy(),node.laserRange*tilesize) ||
                    mindustry.world.blocks.power.PowerNode.insulated(x,y,b.tileX(),b.tileY())) continue;
                links.add(new Point2(b.tileX()-x,b.tileY()-y));
                break;
            }
            pole.config=links.toArray(Point2.class);
            plans.add(pole);
            return true;
        }
        return false;
    }
}
