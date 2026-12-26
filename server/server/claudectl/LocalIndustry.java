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
    private boolean read, searched;
    private double next, supplyAt;
    private BuildPlan generator, factory, second, third;
    private final Seq<BuildPlan> cables = new Seq<>();
    private boolean established;
    private final arc.struct.ObjectSet<Item> started=new arc.struct.ObjectSet<>();

    /** The first small workshop may bootstrap a product. Losing a building
     * or spending a stockpile never sends a developed base back to opening. */
    boolean starter(CoreBuild core,@arc.util.Nullable Item product){
        if(established) return false;
        var base=core.team.data();
        if((base.countType(UnitTypes.mono)>=3 && base.buildings.contains(b->b.block instanceof mindustry.world.blocks.production.GenericCrafter))
            || (state.wave>=3 && core.items.get(Items.titanium)>=200 && core.items.get(Items.silicon)>=200)
            || base.buildings.contains(b->b.block==Blocks.multiPress || b.block==Blocks.siliconCrucible || b.block==Blocks.multiplicativeReconstructor)){
            established=true;
            return false;
        }
        if(product==null) return true;
        if(!started.contains(product) && base.buildings.contains(b->b.block instanceof mindustry.world.blocks.production.GenericCrafter g &&
            g.outputItems!=null && arc.util.Structs.contains(g.outputItems,s->s.item==product))) started.add(product);
        return !started.contains(product);
    }

    /** One demand at a time. Existing construction and the first battery take
     * precedence over new industry. The economics planner chooses the design. */
    void outlook(Board board,CoreBuild core,Solo solo){
        boolean secure=core.items.get(Items.copper)>=450 && core.healthf()>=0.9f &&
            (!state.rules.waves || (Leaks.now==0 && solo.spare(1f)));
        Item goal=null;
        int target=0;
        if(secure && state.rules.schematicsAllowed){
            var base=core.team.data().buildings;
            if(core.items.get(Items.metaglass)<900 && base.contains(b->b.block==Blocks.cyclone || b.block==Blocks.scatter) &&
                indexer.hasOre(Items.sand)){
                goal=Items.metaglass;
                target=1500;
            }else if(core.items.get(Items.silicon)<700 && indexer.hasOre(Items.sand) && indexer.hasOre(Items.coal)){
                goal=Items.silicon;
                target=1200;
            }else if(core.items.get(Items.graphite)<350 && indexer.hasOre(Items.coal)){
                goal=Items.graphite;
                target=800;
            }else if(!starter(core,null)){
                // Size the next batch for sustained production. A small workshop
                // coming online must not suppress the search for its successor.
                for(Item product:new Item[]{Items.graphite,Items.silicon,Items.metaglass}){
                    if(core.items.get(product)>=core.storageCapacity/4 || starterCount(base,product)==0) continue;
                    goal=product;
                    target=core.storageCapacity/2;
                    break;
                }
            }
        }
        board.outlook(secure,goal,target);
    }

    private static int starterCount(Seq<Building> base,Item item){
        return base.count(b->b.block instanceof mindustry.world.blocks.production.GenericCrafter g &&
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

    private static boolean clear(Block b, int x, int y){
        for(int i = Plan.lo(b,x); i <= Plan.hi(b,x); i++) for(int j = Plan.lo(b,y); j <= Plan.hi(b,y); j++){
            Tile t = world.tile(i,j);
            if(t == null || t.build != null && (!Auto.board.managed || Auto.board.clearance.blocker(t.build)==null) ||
                t.drop() != null && !t.drop().lowPriority ||
                t.floor().attributes.get(mindustry.world.meta.Attribute.heat) > 0) return false;
        }
        return true;
    }

    private static boolean canAdd(Block b, int x, int y, int d, Seq<BuildPlan> l){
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

    private static boolean startPower(Seq<BuildPlan> l){
        BuildPlan root = l.find(p -> p.block == Blocks.powerNode);
        if(root == null) return false;
        root.config = null;
        for(int r = 3; r <= 9; r++) for(int i = -r; i <= r; i++) for(int j = -r; j <= r; j++){
            if(Math.max(Math.abs(i),Math.abs(j)) != r) continue;
            int x = root.x+i, y = root.y+j;
            if(!canAdd(Blocks.powerNodeLarge,x,y,0,l)) continue;
            Seq<Point2> links = Seq.with(new Point2(-i,-j));
            boolean valid = true;
            for(BuildPlan p : l) if(p.block == Blocks.impulsePump){
                if(Math.hypot(p.x-x,p.y-y) > 15) valid = false;
                links.add(new Point2(p.x-x,p.y-y));
            }
            if(!valid) continue;
            int size = l.size;
            BuildPlan hub = new BuildPlan(x,y,0,Blocks.powerNodeLarge);
            l.add(hub);
            for(int a = -3; a <= 3 && l.size < size+9; a++) for(int b = -3; b <= 3 && l.size < size+9; b++){
                if(!canAdd(Blocks.solarPanel,x+a,y+b,0,l)) continue;
                l.add(new BuildPlan(x+a,y+b,0,Blocks.solarPanel));
                links.add(new Point2(a,b));
            }
            if(l.size < size+7){
                l.truncate(size);
                continue;
            }
            l.remove(hub,true);
            hub.config = links.toArray(Point2.class);
            l.add(hub);
            return true;
        }
        return false;
    }

    Seq<BuildPlan> steam(CoreBuild c){
        int best = 0;
        Seq<BuildPlan> chosen = null;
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
                    if(water < 17 || score <= best) continue;
                    if(!startPower(l)) continue;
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
                    if(!canAdd(Blocks.copperWall,ox,oy,0,l) || world.build(ox,oy)!=null) continue;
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
        if(generator == null || state.tick < supplyAt) return;
        supplyAt = state.tick + 180;
        finishLinks(core);
        if(factory == null) return;
        Building f = ours(factory,core), a = ours(second,core), m = ours(third,core);
        if(f == null || a == null || m == null || f.front() != a || a.front() != m || f.power.graph.getLastPowerProduced() < 10) return;
        // Each stage can already hold another unit. Stop filling the first stage
        // as soon as the first Mega leaves. Finish what is already in the line.
        if(core.team.data().countType(UnitTypes.mega) >= 1 || core.items.get(Items.silicon) < 900){
            Pilot.supplies.remove(f);
        }else Pilot.supplies.put(f,Seq.with(Items.silicon,Items.lead));
        for(Building b : new Building[]{a,m}){
            if(core.items.get(Items.silicon) < 600 || core.team.data().countType(UnitTypes.mega) >= 3){
                Pilot.supplies.remove(b);
                continue;
            }
            Seq<Item> items = new Seq<>();
            for(Consume c : b.block.consumers) if(c instanceof ConsumeItems req)
                for(ItemStack stack : req.items) items.add(stack.item);
            if(items.any()) Pilot.supplies.put(b,items);
        }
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

    boolean expand(CoreBuild core){
        if(Auto.board.planned(Blocks.airFactory) || Auto.board.planned(Blocks.steamGenerator)) return false;
        if(state.tick < next || factory != null) return false;
        next = state.tick + 1200;
        if(!read) load();
        if(station == null || air == null || !state.rules.schematicsAllowed || buildersBanned() || !covered() ||
            core.team.data().countType(UnitTypes.mono) < 3 || core.items.get(Items.copper) < 2400 ||
            core.items.get(Items.silicon) < 1100 || core.items.get(Items.lead) < 1800 ||
            core.items.get(Items.thorium) < 900 || core.items.get(Items.titanium) < 800) return false;
        Seq<BuildPlan> l;
        if(generator == null){
            if(searched || core.items.get(Items.graphite) < 850 || core.items.get(Items.metaglass) < 900 ||
                core.items.get(Items.silicon) < 1800 || state.rules.solarMultiplier <= 0 ||
                state.rules.lighting && state.rules.ambientLight.a >= 0.99f) return false;
            searched = true;
            l = steam(core);
        }else{
            Building source = ours(generator,core);
            if(Power.spare(source)<14) return false;
            l = builders(core,source);
        }
        String step = generator == null ? "steam" : "builders";
        if(l == null){
            Auto.log("solo",step,"no safe site");
            next = state.tick + 7200;
            return false;
        }
        for(ItemStack price : Plan.cost(l).toSeq()) if(core.items.get(price.item) < price.amount * 1.3f) return false;
        if(!Pilot.queueEmpty() || Gives.meets(l,true) != null) return false;
        if(Auto.board.managed){
            var area=Auto.board.clearance;
            Seq<Building> ruins=new Seq<>();
            if(area.inspect(l,ruins)!=null || area.schedule(l,ruins)){
                if(generator==null) searched=false;
                next=state.tick+300;
                return false;
            }
        }
        String err = Plan.order(l,false,"cmd","industry");
        if(err != null){
            Auto.log("solo",step,err);
            return false;
        }
        Auto.log("solo",step,"ordered local design, "+l.size+" structures");
        for(BuildPlan p : l) if(p.block instanceof mindustry.world.blocks.power.PowerNode && p.config instanceof Point2[]) cables.add(p);
        if(generator == null) generator = l.find(p -> p.block == Blocks.steamGenerator);
        else{
            factory = l.find(p -> p.block == Blocks.airFactory);
            second = l.find(p -> p.block == Blocks.additiveReconstructor);
            third = l.find(p -> p.block == Blocks.multiplicativeReconstructor);
        }
        return true;
    }

    private static boolean buildersBanned(){
        for(UnitType u : new UnitType[]{UnitTypes.mono,UnitTypes.poly,UnitTypes.mega})
            if(u.isBanned() || !u.unlockedNowHost()) return true;
        return false;
    }
}
