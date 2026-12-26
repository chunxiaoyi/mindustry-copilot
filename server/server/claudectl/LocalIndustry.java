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
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/** Optional local designs. Nothing is put on the shared shelf or exposed to chat. */
final class LocalIndustry{
    /** The arena may read local files. Only the economic planner sees them.
     * Never publish these on the command shelf or enable arbitrary processor code. */
    static void catalog(){
        if(!Boolean.getBoolean("claudectl.localPlanning")) return;
        Seq<Schematic> library=new Seq<>();
        for(Shelf.Print p:Shelf.prints) library.addUnique(p.plan);
        String path=System.getProperty("claudectl.catalog","");
        if(!path.isBlank()){
            var seen=new java.util.HashSet<String>();
            for(var s:library) seen.add(schematics.writeBase64(s));
            Fi[] files=new Fi(path).list();
            java.util.Arrays.sort(files,java.util.Comparator.comparing(Fi::name));
            for(Fi f:files){
                if(!f.extension().equals("msch") || f.length()>65536) continue;
                try{
                    Schematic s=Schematics.read(f);
                    // Dedicated unit lines and reactors require their own startup,
                    // fuel and shutdown checks. Do not dispatch them as material plants.
                    if(s.tiles.size>450 || s.tiles.contains(t -> t.block instanceof mindustry.world.blocks.logic.LogicBlock ||
                        t.block instanceof mindustry.world.blocks.units.UnitFactory ||
                        t.block instanceof mindustry.world.blocks.units.Reconstructor ||
                        t.block instanceof mindustry.world.blocks.storage.CoreBlock ||
                        t.block instanceof mindustry.world.blocks.campaign.LaunchPad ||
                        t.block==Blocks.impactReactor || t.block==Blocks.thoriumReactor)) continue;
                    if(seen.add(schematics.writeBase64(s))) library.add(s);
                }catch(Exception bad){
                    arc.util.Log.warn("[industry] skipped an unreadable design");
                }
            }
        }
        Econ.library=library;
        arc.util.Log.info("[industry] @ production candidates, @ on the shared shelf",library.size,Shelf.prints.size);
    }

    private Schematic station, air;
    private boolean read;
    private final OilSteam oil=new OilSteam();
    private BuildPlan oilPlant;
    private double oilAt, minerAt;
    private double next, supplyAt;
    private BuildPlan generator, factory, second, third;
    final BuilderLine builders=new BuilderLine();
    private final Seq<BuildPlan> cables = new Seq<>();
    private boolean blueprintOnly;
    private final arc.struct.ObjectSet<Item> started=new arc.struct.ObjectSet<>();

    /** The first small workshop may bootstrap a product. Losing a building
     * or spending a stockpile never sends a developed base back to opening. */
    boolean starter(CoreBuild core,@arc.util.Nullable Item product){
        if(blueprintOnly) return false;
        var base=core.team.data();
        if(Development.inspect(core).blueprints()
            || base.buildings.contains(b->b.block==Blocks.multiPress || b.block==Blocks.siliconCrucible || b.block==Blocks.multiplicativeReconstructor)){
            blueprintOnly=true;
            return false;
        }
        if(product==null) return true;
        if(!started.contains(product) && base.buildings.contains(b->b.block instanceof mindustry.world.blocks.production.GenericCrafter g &&
            g.outputItems!=null && arc.util.Structs.contains(g.outputItems,s->s.item==product))) started.add(product);
        return !started.contains(product);
    }

    /** Keep observing during a battle. Only the permission to start a new site expires. */
    void outlook(Board board,CoreBuild core,Solo solo){
        var plan=board.supply;
        if(plan.begin(board,core)){
            plan.sources=oil::feedstock;
            var base=core.team.data().buildings;
            boolean mature=!starter(core,null);
            Item missing=builders.missing(), aircraft=solo.units.shortage();
            if(missing!=null) plan.get(missing).batch=builders.target(core);
            if(aircraft!=null) plan.request(aircraft,core.items.get(aircraft)+100,64,"transport");
            if(missing!=null) plan.request(missing,builders.target(core),70,"units");
            Item protect=null;
            for(Item i:content.items()){
                boolean battery=GunRow.all.contains(r->r.item==i && r.many()>0);
                boolean ammo=AmmoDemand.inUse(i) || battery;
                boolean glass=i==Items.metaglass && (ammo || base.contains(b->b.block==Blocks.scatter || b.block==Blocks.cyclone));
                boolean workshop=i==Items.silicon || i==Items.graphite || glass;
                int reserve=glass?900:i==Items.silicon?SiliconStart.buffer:i==Items.graphite?350:0;
                int refill=glass?600:i==Items.silicon?SiliconStart.refill:i==Items.graphite?450:Math.max(60,plan.get(i).reserve/2);
                plan.evaluate(core,i,reserve,refill,ammo,workshop);
                if(workshop && (SupplyPlan.early || IntakeReserve.enabled)){
                    var stock=plan.get(i);
                    boolean first=battery && !stock.blueprint && stock.verified<0 &&
                        !base.contains(b->b.block instanceof
                            mindustry.world.blocks.production.GenericCrafter g && g.outputItems!=null &&
                            arc.util.Structs.contains(g.outputItems,q->q.item==i));
                    plan.firstSource(core,i,reserve,refill,first);
                    if(first && (protect==null || stock.empty()<plan.get(protect).empty())) protect=i;
                }
                if(mature && workshop && core.items.get(i)<core.storageCapacity/4 && starterCount(base,i)>0 &&
                    !plan.goals.contains(g->g.item()==i) && !plan.get(i).blueprint)
                    plan.request(i,core.storageCapacity/2,10,"upgrade");
            }
            if(!builders.pending() && !board.works.has(Items.silicon)) board.silicon.request(plan);
            plan.finish();
            if(IntakeReserve.enabled) plan.approach.update(core,protect);
        }
        boolean secure=core.items.get(Items.copper)>=450 && core.healthf()>=0.9f &&
            (!state.rules.waves || (Leaks.now==0 && solo.industrySafe(board.window)));
        if(IndustryWindow.enabled && !secure && board.window.open()) board.window.close("core or breach");
        var chosen=plan.goals.find(g->plan.available(g,core) && !board.recovery.waiting(g.item()));
        board.outlook(secure,chosen==null?null:chosen.item(),chosen==null?0:chosen.target());
        if(SupplyPlan.trace && (state.tick>=traceAt || state.tick<traceAt-900)){
            traceAt=state.tick+900;
            Auto.log("industry","outlook","open="+board.canExpand()+" selected="+
                (chosen==null?"none":chosen.item().name)+" mouths="+CoreHub.intakes(core,null,null).size+
                " guns="+Solo.turrets().size+" window="+board.window.status()+" protected="+plan.approach.status()+" goals="+plan.goals.toString(",",q->q.item().name+"/"+q.cause()));
        }
    }

    private double traceAt;

    private static int starterCount(Seq<Building> base,Item item){
        return base.count(b->(b.block==Blocks.graphitePress || b.block==Blocks.siliconSmelter || b.block==Blocks.kiln) &&
            b.block instanceof mindustry.world.blocks.production.GenericCrafter g &&
            g.outputItem!=null && g.outputItem.item==item);
    }

    private void load(){
        read = true;
        String dir = System.getProperty("claudectl.localIndustry", "");
        if(dir.isEmpty() || !state.rules.schematicsAllowed || schematics == null) return;
        for(Fi file : new Fi(dir).list()){
            if(!file.extension().equals("msch") || file.length() > 65536) continue;
            try{
                var s = Schematics.read(file);
                if(s.width > 20 || s.height > 20 || s.tiles.size > 90) continue;
                if(s.tiles.count(t -> t.block == Blocks.airFactory) == 1 &&
                    s.tiles.count(t -> t.block == Blocks.additiveReconstructor) == 1 &&
                    s.tiles.count(t -> t.block == Blocks.multiplicativeReconstructor) == 1) air = s;
                if(s.tiles.contains(t -> !supported(t.block))) continue;
                if(s.tiles.count(t -> t.block == Blocks.powerNode) == 1 &&
                    s.tiles.count(t -> t.block == Blocks.liquidContainer) >= 3 &&
                    s.tiles.count(t -> t.block == Blocks.steamGenerator) >= 6 &&
                    s.tiles.contains(t -> t.block == Blocks.cultivator)) station = s;
            }catch(Exception ignored){
                Auto.log("solo", "industry", "unreadable local design skipped");
            }
        }
    }

    private static boolean supported(Block b){
        return b == Blocks.conveyor || b == Blocks.steamGenerator || b == Blocks.powerNode || b == Blocks.message ||
            b == Blocks.cultivator || b == Blocks.liquidContainer || b == Blocks.conduit || b == Blocks.liquidRouter ||
            b == Blocks.bridgeConduit || b == Blocks.liquidJunction;
    }

    static boolean clear(Block b, int x, int y){
        var use=DefenseSafety.use(b);
        for(int i = Plan.lo(b,x); i <= Plan.hi(b,x); i++) for(int j = Plan.lo(b,y); j <= Plan.hi(b,y); j++){
            Tile t = world.tile(i,j);
            if(!SiteClearance.space(t) || DefenseSafety.blocked(use,i,j) ||
                t.drop() != null && !t.drop().lowPriority ||
                t.floor().attributes.get(mindustry.world.meta.Attribute.heat) > 0) return false;
        }
        return true;
    }

    static boolean canAdd(Block b, int x, int y, int d, Seq<BuildPlan> l){
        return clear(b,x,y) && Plan.whyNot(b,x,y,d,l,"cmd",new Seq<>()) == null;
    }

    // Three clean intakes are preferred. Never connect unlike liquids.
    private static int pumps(Seq<BuildPlan> l){
        int total = 0;
        for(BuildPlan p : l.copy()) if(p.block == Blocks.liquidContainer){
            for(int d = 0; d < 4; d++){
                int x = p.x + (d == 0 ? 3 : d == 2 ? -2 : 0);
                int y = p.y + (d == 1 ? 3 : d == 3 ? -2 : 0);
                if(!canAdd(Blocks.impulsePump,x,y,0,l)) continue;
                int water = 0;
                for(int i = x-1; i <= x+1; i++) for(int j = y-1; j <= y+1; j++)
                    if(world.tile(i,j).floor().liquidDrop == Liquids.water) water++;
                if(water < 5) continue;
                l.add(new BuildPlan(x,y,0,Blocks.impulsePump));
                total += water;
                break;
            }
        }
        return total;
    }

    private StationGrid stationGrid;

    Seq<BuildPlan> steam(CoreBuild c){
        int best = 0;
        Seq<BuildPlan> chosen = null;
        Seq<Building> supply=StationGrid.sources(c);
        var s = station;
        for(int r = 0; r < 4; r++){
            if(r > 0) s = Schematics.rotate(s,1);
            for(int i = -60; i <= 60; i++){
                Slice.breathe();
                outer: for(int j = -60; j <= 60; j++){
                    if((j & 15) == 0) Slice.breathe();
                    int x = c.tile.x+i, y = c.tile.y+j;
                    if(i*i+j*j > 3600 || i*i+j*j < 225 || world.tile(x,y)==null) continue;
                    for(var t : s.tiles){
                        if(t.block == Blocks.message) continue;
                        int a = x+t.x-s.width/2, b = y+t.y-s.height/2;
                        if(!canAdd(t.block,a,b,t.rotation,null)) continue outer;
                    }
                    if(Neck.exposed(x,y,0)) continue;
                    var l = schematics.toPlans(s,x,y);
                    if(l.size != s.tiles.size) continue;
                    l.removeAll(p -> p.block == Blocks.message);
                    int water = pumps(l);
                    int score = Math.min(water,24)*10 - (int)Math.hypot(i,j);
                    if(IntakeReserve.enabled && Auto.board.supply.approach.overlaps(null,l))
                        score-=Math.max(0,Math.round(score*Econ.worth));
                    if(water < 17 || score+StationGrid.maxBonus <= best) continue;
                    StationGrid grid=StationGrid.plan(l,supply);
                    if(grid==null || score+grid.bonus()<=best) continue;
                    grid.append(l);
                    stationGrid=grid;
                    score+=grid.bonus();
                    best = score;
                    chosen = l;
                }
            }
        }
        return chosen;
    }

    private static boolean leads(BuildPlan from, BuildPlan to){
        int d = from.block.size/2+1;
        int x = from.x + Geometry.d4x(from.rotation)*d, y = from.y + Geometry.d4y(from.rotation)*d;
        return x >= Plan.lo(to.block,to.x) && x <= Plan.hi(to.block,to.x) &&
            y >= Plan.lo(to.block,to.y) && y <= Plan.hi(to.block,to.y);
    }

    /** Extend an existing hangar with the next aligned stage of a local
     * unit blueprint. Only the two machine positions and rotations are read. */
    BuildPlan nextStage(Building from,Block to){
        if(!state.rules.schematicsAllowed) return null;
        if(!read) load();
        if(air==null) return null;
        var s=air;
        for(int r=0;r<4;r++){
            if(r>0) s=Schematics.rotate(s,1);
            var a=s.tiles.find(t->t.block==from.block && t.rotation==from.rotation);
            var b=s.tiles.find(t->t.block==to);
            if(a==null || b==null) continue;
            var next=new BuildPlan(from.tile.x+b.x-a.x,from.tile.y+b.y-a.y,b.rotation,to);
            if(leads(new BuildPlan(from.tile.x,from.tile.y,from.rotation,from.block),next)) return next;
        }
        return null;
    }

    // Take only the aligned production machines. No local processor code, unloaders or player messages.
    Seq<BuildPlan> builders(CoreBuild core, Building supply){
        var s = air;
        for(int rot = 0; rot < 4; rot++){
            if(rot > 0) s = Schematics.rotate(s,1);
            for(int r = 7; r <= 23; r++) for(int i = -r; i <= r; i++){
                Slice.breathe();
                outer: for(int j = -r; j <= r; j++){
                    if(Math.max(Math.abs(i), Math.abs(j)) != r) continue;
                    int x = core.tile.x+i, y = core.tile.y+j;
                    if(Neck.exposed(x,y,0)) continue;
                    Seq<BuildPlan> l = new Seq<>();
                    for(var t : s.tiles){
                        if(t.block != Blocks.airFactory && t.block != Blocks.additiveReconstructor && t.block != Blocks.multiplicativeReconstructor) continue;
                        int a = x+t.x-s.width/2, b = y+t.y-s.height/2;
                        if(!canAdd(t.block,a,b,t.rotation,l)) continue outer;
                        l.add(new BuildPlan(a,b,t.rotation,t.block,t.block == Blocks.airFactory ? UnitTypes.mono : null));
                    }
                    BuildPlan f = l.find(p -> p.block == Blocks.airFactory);
                    BuildPlan a = l.find(p -> p.block == Blocks.additiveReconstructor);
                    BuildPlan m = l.find(p -> p.block == Blocks.multiplicativeReconstructor);
                    if(!leads(f,a) || !leads(a,m)) return null;
                    int ox = m.x+3*Geometry.d4x(m.rotation), oy = m.y+3*Geometry.d4y(m.rotation);
                    if(!canAdd(Blocks.copperWall,ox,oy,0,l)) continue;
                    // Reserve the discharge tile while looking for the power connection.
                    BuildPlan exit = new BuildPlan(ox,oy,0,Blocks.copperWall);
                    l.add(exit);
                    // Adjacent consumers do not exchange power. Wire all three explicitly.
                    try{ Spot.connect(supply,a,l); }catch(CmdError ignored){ continue; }
                    l.remove(exit,true);
                    BuildPlan node = l.peek();
                    if(!(node.block instanceof mindustry.world.blocks.power.PowerNode power)) continue;
                    Seq<Point2> links = Seq.with((Point2[])node.config);
                    for(BuildPlan p : new BuildPlan[]{f,m}){
                        if(Math.hypot(node.x-p.x,node.y-p.y) > power.laserRange ||
                            mindustry.world.blocks.power.PowerNode.insulated(node.x,node.y,p.x,p.y)) continue outer;
                        links.add(new Point2(p.x-node.x,p.y-node.y));
                    }
                    node.config = links.toArray(Point2.class);
                    // The builder can finish the chain in either order. Each node must
                    // retain the edge when its own configuration replaces automatic links.
                    for(int k = 3; k+1 < l.size; k++){
                        BuildPlan from = l.get(k), to = l.get(k+1);
                        if(!(from.config instanceof Point2[] previous)) continue;
                        from.config = Seq.with(previous).add(new Point2(to.x-from.x,to.y-from.y)).toArray(Point2.class);
                    }
                    return l;
                }
            }
        }
        return null;
    }

    private static Building ours(BuildPlan p, CoreBuild core){
        if(p == null) return null;
        Building b = world.build(p.x,p.y);
        return b != null && b.team == core.team && b.block == p.block && Deed.holds(b) ? b : null;
    }

    boolean dedicated(Building b){
        return factory != null && factory.x == b.tile.x && factory.y == b.tile.y && Deed.holds(b);
    }

    // Parallel construction can finish a node before the building at the other end exists.
    // Restore only missing connections between two unedited structures that we own.
    private void finishLinks(CoreBuild core){
        for(BuildPlan p : cables){
            Building b = ours(p,core);
            if(b == null || !(b.block instanceof mindustry.world.blocks.power.PowerNode node)) continue;
            for(Point2 link : (Point2[])p.config){
                Building other = world.build(p.x + link.x, p.y + link.y);
                if(other == null || other.power == null || other.team != core.team || !Deed.holds(other)
                    || other.power.graph == b.power.graph || b.power.links.contains(other.pos()) || !node.linkValid(b,other)
                    || b.power.links.size >= node.maxNodes || !Gate.pass(true)) continue;
                Call.tileConfig(Seat.player,b,other.pos());
                return;
            }
        }
    }

    void supply(CoreBuild core){
        if(generator==null && oilPlant==null && cables.isEmpty() || state.tick < supplyAt) return;
        supplyAt = state.tick + 180;
        finishLinks(core);
        if(stationGrid!=null && stationGrid.join(ours(generator,core))) stationGrid=null;
        if(factory == null) return;
        Building f = ours(factory,core), a = ours(second,core), m = ours(third,core);
        builders.supply(core,f,a,m);
        if(!builders.pending() && m==null) Auto.board.discharge=null;
    }

    /** The optional power station and construction fleet take much longer
     * than a single repair. Count loaded guns on each route, not all guns
     * as available at every entrance. Routine material plants use outlook. */
    static boolean covered(){
        if(!state.rules.waves) return true;
        var guns=Solo.turrets();
        for(Neck n:Neck.found()){
            int ready=0;
            for(var gun:guns){
                if(!gun.hasAmmo() || !gun.enabled || !gun.peekAmmo().collidesGround) continue;
                float reach=gun.range()/tilesize-1;
                if(n.from(gun.tile.x,gun.tile.y,n.kinds).distance2()<=reach*reach && ++ready>=2) break;
            }
            if(ready<2) return false;
        }
        return guns.count(g->g.hasAmmo() && g.enabled)>=8;
    }

    /** The cold-start decision belongs to production. It also runs when
     * the team has no legal aircraft or no reason to commission one. */
    boolean power(CoreBuild core){
        var plans=proposal(core,Development.inspect(core));
        return plans!=null && start(core,plans);
    }

    Seq<BuildPlan> proposal(CoreBuild core,Development dev){
        if(state.tick<oilAt || !Pilot.queueEmpty() || !state.rules.schematicsAllowed ||
            Auto.board.planned(Blocks.steamGenerator) || Auto.board.clearance.pending()) return null;
        oilAt=state.tick+600;
        if(oilPlant!=null && ours(oilPlant,core)!=null || !dev.wantsStart()) return null;
        return oil.station(core);
    }

    boolean start(CoreBuild core,Seq<BuildPlan> plans){
        if(!order(core,plans,"oil power",false)) return false;
        oilPlant=plans.find(p->p.block==Blocks.steamGenerator);
        return true;
    }

    boolean extract(CoreBuild core,Seq<BuildPlan> plans){
        return order(core,plans,"powered mine",false);
    }

    static boolean factory(int gx,int gy,Seq<BuildPlan> l,CoreBuild c){
        // Try both flush alignments on all free sides of the turbine.
        for(int d=0;d<4;d++) for(int k=0;k<2;k++){
            int dx=Geometry.d4x(d),dy=Geometry.d4y(d);
            int x=gx+(dx==0?k:dx<0?-2:3),y=gy+(dy==0?k:dy<0?-2:3);
            var f=new BuildPlan(x,y,d,Blocks.airFactory,UnitTypes.mono);
            if(c.within(x*tilesize,y*tilesize,7*tilesize) || !OilSteam.fits(f,l) ||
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
            if(!OilSteam.fits(pole,l)) continue;
            for(int r=3;r<=5;r++) for(int u=-r;u<=r;u++) for(int v=-r;v<=r;v++){
                if(Math.max(Math.abs(u),Math.abs(v))!=r || u*u+v*v>25) continue;
                int x=a+u,y=b+v;
                if(c.within(x*tilesize,y*tilesize,7*tilesize)) continue;
                var f=new BuildPlan(x,y,0,Blocks.airFactory,UnitTypes.mono);
                if(!OilSteam.fits(f,l)) continue;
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

    static Seq<BuildPlan> poweredHangar(CoreBuild c){
        // A running team-owned grid with a usable outlet comes before a second station.
        for(Building b:c.team.data().buildings){
            if(b.block!=Blocks.steamGenerator || !Deed.holds(b) || !b.within(c,36*tilesize) ||
                Power.spare(b)<Blocks.airFactory.consPower.usage*1.5f) continue;
            Seq<BuildPlan> reuse=new Seq<>();
            if(factory(b.tile.x,b.tile.y,reuse,c)) return reuse;
        }
        return null;
    }

    /** Only commission the first stage of an aligned aircraft design.
     * Its payload goes into free space until engineering needs the next stage. */
    boolean miners(CoreBuild core){
        if(state.tick<minerAt || !state.rules.schematicsAllowed || !Pilot.queueEmpty() ||
            Auto.board.planned(Blocks.airFactory) || Auto.board.clearance.pending()) return false;
        minerAt=state.tick+600;
        var dev=Development.inspect(core);
        if(!dev.defended() || dev.miners()>=3 || dev.factory() || dev.spare()<Blocks.airFactory.consPower.usage*1.5f ||
            UnitTypes.mono.isBanned() || !UnitTypes.mono.unlockedNowHost() ||
            !mindustry.entities.Units.canCreate(core.team,UnitTypes.mono) || Plan.available(Blocks.airFactory)!=null) return false;
        if(!read) load();
        if(air==null) return false;
        var plans=poweredHangar(core);
        if(plans==null) return false;
        var site=plans.find(p->p.block==Blocks.airFactory);
        var layout=air;
        for(int r=0;r<4;r++){
            if(r>0) layout=Schematics.rotate(layout,1);
            var a=layout.tiles.find(t->t.block==Blocks.airFactory && t.rotation==site.rotation);
            if(a==null) continue;
            var to=layout.tiles.find(t->t.block==Blocks.additiveReconstructor);
            if(!leads(site,new BuildPlan(site.x+to.x-a.x,site.y+to.y-a.y,to.rotation,to.block))) continue;
            plans.set(plans.indexOf(site,true),new BuildPlan(site.x,site.y,a.rotation,a.block,UnitTypes.mono));
            var need=Plan.cost(plans);
            need.add(BuilderLine.recipe(core.team)[0]);
            for(var k:need.toSeq()) if(Book.forProduction(k.item)<k.amount) return false;
            return order(core,plans,"miner stage",false);
        }
        return false;
    }

    boolean expand(CoreBuild core){
        if(Auto.board.planned(Blocks.airFactory) || Auto.board.planned(Blocks.steamGenerator)) return false;
        if(state.tick < next || factory != null) return false;
        next = state.tick + 1200;
        if(!read) load();
        if(!state.rules.schematicsAllowed || !covered()) return false;
        var dev=Development.inspect(core);
        Seq<BuildPlan> l;
        // A commissioned, owned grid can skip the station entirely. Power
        // measured on an unrelated network cannot run the proposed machines.
        Building source=ours(generator,core);
        if(source==null && generator!=null){
            if(!Pilot.queueEmpty()) return false;
            generator=null;
        }
        if(source==null && dev.spare()>=14){
            source=core.team.data().buildings.find(b->b.block instanceof mindustry.world.blocks.power.PowerGenerator &&
                b.enabled && Deed.holds(b) && b.within(core,60*tilesize) && Power.spare(b)>=14);
            if(source!=null) generator=new BuildPlan(source.tileX(),source.tileY(),source.rotation,source.block);
        }
        if(generator == null){
            if(station==null || !dev.defended() || !dev.reserves() ||
                core.items.get(Items.graphite)<850 || core.items.get(Items.metaglass)<900 || core.items.get(Items.silicon)<1800 ||
                dev.spare()>=14 && dev.builders()>0 && dev.plants()==dev.productive()) return false;
            l = steam(core);
            // With the starter already covering today's load, fund the next
            // line and its first payload before buying another station for it.
            if(l!=null && dev.spare()>=2 && ours(oilPlant,core)!=null && dev.plants()==dev.productive()){
                if(air==null || dev.builders()>0 || buildersBanned()) return false;
                var total=Plan.cost(l);
                for(var t:air.tiles) if(t.block==Blocks.airFactory || t.block==Blocks.additiveReconstructor ||
                    t.block==Blocks.multiplicativeReconstructor)
                    total.add(Plan.cost(Seq.with(new BuildPlan(0,0,t.rotation,t.block))));
                if(!builders.affordable(core,total)) return false;
            }
        }else{
            if(air==null || buildersBanned() || dev.builders()>0) return false;
            if(Power.spare(source)<14) return false;
            l = builders(core,source);
        }
        String step = generator == null ? "steam" : "builders";
        if(l == null){
            Auto.log("solo",step,"no safe site");
            next = state.tick + 7200;
            return false;
        }
        if(!order(core,l,step,generator!=null)) return false;
        if(generator == null) generator = l.find(p -> p.block == Blocks.steamGenerator);
        else{
            builders.ordered(core);
            factory = l.find(p -> p.block == Blocks.airFactory);
            second = l.find(p -> p.block == Blocks.additiveReconstructor);
            third = l.find(p -> p.block == Blocks.multiplicativeReconstructor);
            Auto.board.discharge=exit(third);
        }
        return true;
    }

    static final String investment="industry-invest", expansion="industry-expand";
    private boolean order(CoreBuild core,Seq<BuildPlan> l,String step,boolean commission){
        if(!Auto.board.window.fits(core,l,false)) return false;
        if(commission){
            if(IntakeReserve.enabled && Auto.board.works.get(expansion)==null &&
                    Auto.board.supply.approach.deferOptional(l)){
                next=state.tick+180;
                if(SupplyPlan.trace) Auto.log("industry","defer",step+" overlaps a powered site under review");
                return false;
            }
            var price=Plan.cost(l);
            if(!builders.affordable(core,price)) return false;
            var board=Auto.board;
            if(SiliconStart.enabled && board.managed && Role.handed && Role.now==Role.ALONE &&
                board.works.get(expansion)==null && !board.works.has(Items.silicon)){
                var stock=board.supply.get(Items.silicon);
                int bill=BuilderLine.startup(core,price).get(Items.silicon);
                if(board.silicon.defer(core.items.get(Items.silicon),Book.forProduction(Items.silicon),bill,
                    stock.blueprint || stock.verified>=0 || stock.commissioning>state.tick ||
                    stock.retry>state.tick || board.recovery.waiting(Items.silicon))){
                    next=state.tick+120;
                    return false;
                }
            }
        }else for(ItemStack price : Plan.cost(l).toSeq()) if(Book.free(price.item)<price.amount) return false;
        if(!Pilot.queueEmpty() || Gives.meets(l,true) != null) return false;
        var jobs=Auto.board.works;
        String key=commission || step.equals("steam") ? expansion : investment;
        if(Auto.board.managed){
            var area=Auto.board.clearance;
            Seq<Building> ruins=new Seq<>();
            var footprint=clearanceFootprint(l);
            String why=area.inspect(footprint,ruins,"cmd");
            if(why==null && jobs.enabled() && (ruins.any() || jobs.get(key)!=null)){
                // The production planner has already checked the particular
                // graph. Do not debit a self-starting plant as a grid load.
                float draw=l.contains(p->p.block==Blocks.steamGenerator) ? 0 :
                    l.sumf(p->p.block.consPower==null?0:p.block.consPower.usage*60f);
                if(ruins.any() && area.pending()) return false;
                why=jobs.reserve("cmd",key,null,l,core,draw,Development.inspect(core).spare()*60f,60,0,0);
                if(why==null && footprint!=l && !jobs.access(key,footprint.peek())){
                    jobs.cancel(key,"exit occupied",false);
                    why="payload exit claimed";
                }
            }
            if(why!=null || area.schedule(l,ruins)){
                if(why==null) jobs.clearing(key,area.work);
                Auto.log("solo",step,why==null?"waiting for clearance":why);
                next=state.tick+300;
                oilAt=next;
                return false;
            }
        }
        String err = Plan.order(l,false,"cmd","industry");
        // The pilot queue now owns the materials and cells. A rejected
        // plan is retried through the same strategy with a fresh survey.
        jobs.cancel(key,err==null?"handed to pilot":err,false);
        if(err != null){
            Auto.log("solo",step,err);
            return false;
        }
        Auto.log("solo",step,"ordered local design, "+l.size+" structures");
        for(BuildPlan p : l) if(p.block instanceof mindustry.world.blocks.power.PowerNode && p.config instanceof Point2[]) cables.add(p);
        return true;
    }

    // The payload exit is required empty but never built on. Include its
    // blocker in demolition without letting the placeholder enter the order.
    static Seq<BuildPlan> clearanceFootprint(Seq<BuildPlan> plans){
        BuildPlan end=plans.find(p->p.block==Blocks.multiplicativeReconstructor);
        if(end==null) return plans;
        return plans.copy().add(exit(end));
    }

    static BuildPlan exit(BuildPlan end){
        int r=end.block.size/2+1;
        return new BuildPlan(end.x+r*Geometry.d4x(end.rotation),
            end.y+r*Geometry.d4y(end.rotation),0,Blocks.copperWall);
    }

    private static boolean buildersBanned(){
        for(UnitType u : new UnitType[]{UnitTypes.mono,UnitTypes.poly,UnitTypes.mega})
            if(u.isBanned() || !u.unlockedNowHost()) return true;
        return false;
    }
}
