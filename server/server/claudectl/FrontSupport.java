package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.consumers.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** Small, independent jobs for a defended sector. No scripted coordinates or map assumptions. */
final class FrontSupport{
    private double survey;
    private Building gun, plant;
    private int attempts;
    private boolean drilling;
    private int drillX, drillY;
    private boolean producing;
    private double works;
    private double coverAt;
    private double miningAt;
    private double watchAt, pairAt, bankAt;
    private int nextBank;
    private Building hangar, second, third;

    void reset(){
        gun = plant = null;
        survey = attempts = 0;
        producing = drilling = false;
        bankAt = pairAt = watchAt = miningAt = coverAt = works = 0;
        nextBank=0;
        hangar = second = third = null;
    }

    void fire(){
        for(Algo a : Auto.algos) if(!a.on && (a.name.equals("fire") || a.name.equals("crew") || a.name.equals("lifeline"))){
            a.on = true;
            Auto.log("solo", "fire", "enabled " + a.name);
        }
    }

    static int incoming(int x,int y,float range){
        return Neck.faces(x,y,range,4).primary();
    }

    /** Pick an under-defended firing position on the actual final approach. A ship may
     * start bombarding a core long before reaching the shore, outside a land guard's arc.
     * Leave mixed fronts alone when the main danger is still on land. */
    static Tile intercept(CoreBuild core){
        if(!Neck.found().contains(n -> (n.kinds & 4) != 0 && !n.water.isEmpty())) return null;
        if(Leaks.now>0 && Leaks.x>=0){
            Tile leak=world.tileWorld(Leaks.x,Leaks.y);
            if(leak!=null && leak.floor().isLiquid && Solo.turrets().count(g -> g.hasAmmo() &&
                ((ItemTurret)g.block).targetGround && g.within(leak.worldx(),leak.worldy(),g.range()-tilesize))<3) return leak;
        }
        float naval = 0, land = 0, reach = 0;
        for(var e : Solo.coming()) if(e.value > 0 && !e.key.flying && e.key.canAttack){
            float health = e.key.health * e.value;
            if(Neck.kind(e.key) == 4){
                naval += health;
                reach = Math.max(reach,e.key.maxRange);
            }else land += health;
        }
        if(naval <= land) return null;
        return intercept(core,reach/tilesize);
    }

    static Tile intercept(CoreBuild core, float reach){
        float danger = Math.min(42,Math.max(12,reach+core.block.size/2f));
        var guns = Solo.turrets();
        Tile chosen = null;
        float best = Float.MAX_VALUE;
        for(Neck n : Neck.found()) if((n.kinds & 4) != 0 && !n.water.isEmpty()){
            Tile target = null;
            float offset = Float.MAX_VALUE;
            for(int k = 0; k < n.water.size; k++){
                int v = n.water.get(k);
                Tile tile = world.tile(v%world.width(),v/world.width());
                if(tile == null || !tile.floor().isLiquid) continue;
                float d = core.dst(tile.worldx(),tile.worldy())/tilesize;
                if(d < 6 || d > danger+9 || Math.abs(d-danger) >= offset) continue;
                offset = Math.abs(d-danger);
                target = tile;
            }
            if(target == null) continue;
            float score = offset*0.2f;
            for(var g : guns) if(((ItemTurret)g.block).targetGround && g.hasAmmo() &&
                g.within(target.worldx(),target.worldy(),g.range()-tilesize)) score += g.block.size;
            if(score < best){
                best = score;
                chosen = target;
            }
        }
        return chosen;
    }

    boolean pair(ItemTurret gun,Tile spot,CoreBuild core,Tile target){
        if(state.tick<pairAt || gun.size<2 || !Plan.pays(gun,2)) return false;
        int dir=incoming(spot.x,spot.y,gun.range/tilesize);
        if(dir<0 && target!=null) dir=facing(spot,target);
        if(dir<0) return false;
        pairAt=state.tick+900;
        return GunRow.pair(gun,spot,dir,core,target);
    }

    private static int facing(Tile at,Tile target){
        return new Neck.Bearing(target.x-at.x,target.y-at.y).direction();
    }

    /** A leak on a remote bank has to be intercepted there. The near-core
     * search has a different job and never leaves its 22-tile radius. */
    static Tile remotePost(CoreBuild core,ItemTurret gun,Tile target){
        return remotePost(core,gun,target,null);
    }

    private static Tile remotePost(CoreBuild core,ItemTurret gun,Tile target,Tile mine){
        if(core.within(target,40*tilesize) || !indexer.hasOre(Items.copper)) return null;
        int reach=(int)(gun.range/tilesize)-5;
        Tile best=null;
        float score=Float.MAX_VALUE;
        for(int dx=-reach;dx<=reach;dx++) for(int dy=-reach;dy<=reach;dy++){
            int d=dx*dx+dy*dy;
            if(d<36 || d>reach*reach) continue;
            Tile t=world.tile(target.x+dx,target.y+dy);
            if(t==null || t.build!=null || t.floor().isDeep() || t.drop()!=null || Neck.outside(t.x,t.y)) continue;
            if(mine!=null && (!t.within(mine,14*tilesize) || core.within(t,40*tilesize))) continue;
            Tile ore=indexer.findClosestOre(t.worldx(),t.worldy(),Items.copper);
            if(ore==null || !t.within(ore,27*tilesize)) continue;
            // Rank by the part that actually has to be built. A distant
            // post's ammunition never travels all the way from the core.
            float cost=t.dst2(ore);
            if(cost>=score || Plan.whyNot(gun,t.x,t.y,0,null)!=null) continue;
            if(cost<score){score=cost;best=t;}
        }
        return best;
    }

    private record Damage(int x,int y,boolean drill,float loss){}
    record RaidSite(Tile mine,Tile target){}

    /** The surviving drills and the rebuild queue describe one district even
     * after its original four-drill cluster has been cut in half. Protection
     * can include allies; ownership of their buildings never changes. */
    static RaidSite damagedPost(CoreBuild core,Seq<ItemTurret.ItemTurretBuild> guns){
        Seq<Building> mines=new Seq<>();
        Seq<Damage> hits=new Seq<>();
        for(Building b:core.team.data().buildings){
            if(b.within(core,40*tilesize)) continue;
            boolean drill=b.block instanceof Drill;
            if(drill) mines.add(b);
            if(b.damaged() && (drill || Flow.carrier(b.block)))
                hits.add(new Damage(b.tile.x,b.tile.y,drill,1-b.healthf()));
        }
        for(var p:core.team.data().plans) if(p.block instanceof Drill || Flow.carrier(p.block))
            hits.add(new Damage(p.x,p.y,p.block instanceof Drill,1));
        if(hits.size<3) return null;
        float best=0,dx=0,dy=0;
        Building chosen=null;
        for(Building b:mines){
            if(GunRow.posted(b.tile.x,b.tile.y)>0 || guns.contains(g -> g.hasAmmo() &&
                ((ItemTurret)g.block).targetGround && g.within(b,g.range()-4*tilesize))) continue;
            int count=0, drills=0;
            float score=0,sx=0,sy=0;
            for(Damage h:hits){
                int x=h.x-b.tile.x,y=h.y-b.tile.y,d=x*x+y*y;
                if(d>12*12) continue;
                count++;
                if(h.drill) drills++;
                float weight=(h.drill?2:1)*h.loss/(1+d/144f);
                score+=weight;
                sx+=weight*x;
                sy+=weight*y;
            }
            if(count<3 || drills==0 || score<2 || score<=best) continue;
            best=score;
            chosen=b;
            dx=sx/score;
            dy=sy/score;
        }
        if(chosen==null) return null;
        Tile mine=chosen.tile;
        // Prefer a visible attacker in range. Between waves, look for water
        // on the side that took the losses, not a radial line from the core.
        Unit foe=null;
        for(Unit u:Groups.unit) if(u.team==state.rules.waveTeam && u.type.canAttack && u.type.targetGround &&
            u.tileOn()!=null && !u.inFogTo(core.team) &&
            u.within(mine,u.range()+6*tilesize) && (foe==null || u.dst2(mine)<foe.dst2(mine))) foe=u;
        if(foe!=null) return new RaidSite(mine,foe.tileOn());
        if(dx*dx+dy*dy<0.25f){dx=mine.x-core.tile.x;dy=mine.y-core.tile.y;}
        float reach=((ItemTurret)Blocks.salvo).range/tilesize;
        double scale=reach/Math.max(1,Math.hypot(dx,dy)),cost=Double.MAX_VALUE;
        Tile target=null;
        int r=(int)reach+3;
        for(int x=-r;x<=r;x++) for(int y=-r;y<=r;y++){
            if(x*x+y*y<(reach-4)*(reach-4) || x*x+y*y>r*r) continue;
            Tile t=world.tile(mine.x+x,mine.y+y);
            if(t==null || !t.floor().isLiquid) continue;
            double d=Math.hypot(x-dx*scale,y-dy*scale);
            if(d<cost){cost=d;target=t;}
        }
        return target==null?null:new RaidSite(mine,target);
    }

    /** Do not wait for a ship to enter the base. Land cuts and the shortest
     * currently active path do not describe every navigable approach. */
    boolean banks(CoreBuild core){
        if(state.tick<bankAt || SeaLanes.approaches().isEmpty() || !Pilot.queueEmpty()) return false;
        bankAt=state.tick+300;
        var guns=Solo.turrets();
        if(guns.size<4 || core.healthf()<0.85f || core.items.get(Items.copper)<500 ||
            core.items.get(Items.lead)<200) return false;
        Seq<Tile> gaps=new Seq<>();
        var scores=new ObjectFloatMap<Tile>();
        Seq<Tile> approaches=SeaLanes.approaches().copy();
        for(var s:DefenseSectors.active()) if(s.mode==Mobility.ship && s.failures>0){
            approaches.addUnique(s.breach);
            if(s.failures>=2) approaches.addUnique(s.entry);
        }
        for(Tile t:approaches){
            float distance=core.dst(t)/tilesize;
            if(distance>39) continue;
            int strength=0, empty=0;
            for(var g:guns) if(g.enabled && ((ItemTurret)g.block).targetGround &&
                g.within(t,g.range()-2*tilesize)){
                if(g.hasAmmo() && g.peekAmmo().collidesGround) strength+=g.block.size;
                else empty++;
            }
            // An empty battery needs its feeder restored, not a duplicate.
            int pressure=DefenseSectors.pressure(Mobility.ship,t);
            if(empty>=2 || strength>=(state.wave<10 && pressure==0 ? 4 : 8)+Math.max(0,pressure-1)*2) continue;
            gaps.add(t);
            scores.put(t,distance+strength*1.5f-20*pressure);
        }
        gaps.sort(t->scores.get(t,0));
        int attempts=0, round=nextBank++;
        for(Tile target:gaps){
            for(Block block:new Block[]{Blocks.cyclone,Blocks.salvo}){
                if(block==Blocks.cyclone && (state.wave<10 || core.items.get(Items.metaglass)<500)) continue;
                ItemTurret gun=(ItemTurret)block;
                if(Plan.available(gun)!=null || !Plan.pays(gun,2)) continue;
                // The first pair guards the last stretch. A second pair
                // should open fire earlier, with a separate supply lane.
                boolean reinforce=guns.contains(g->g.hasAmmo() && g.block.size>=2 &&
                    g.peekAmmo().collidesGround && g.within(target,g.range()-2*tilesize));
                // The nearest buildable tile might not fit a whole pair, a
                // wall and a feeder. Retry a different depth and either flank
                // on later passes without searching the whole bank per tick.
                for(int trial=0;trial<2;trial++){
                    int shift=trial==0 ? 0 : switch(round%3){case 0 -> 0; case 1 -> 6; default -> -6;};
                    Tile anchor=Solo.bankSpot(gun,core,new Seq<>(),target,trial==0?reinforce:!reinforce,shift);
                    if(anchor==null) continue;
                    if(GunRow.pair(gun,anchor,facing(anchor,target),core,target)){
                        Auto.log("solo","naval approach","ordered from bank near "+anchor.x+","+anchor.y+
                            " facing "+target.x+","+target.y+" with "+gun.name);
                        bankAt=state.tick+900;
                        return true;
                    }
                    if(++attempts>=6) return false;
                }
            }
        }
        return false;
    }

    /** Mining districts inside a coarse land perimeter can still be reached by ships or aircraft. */
    boolean watch(Solo solo,CoreBuild core){
        if(state.tick<watchAt || !solo.may("shore post") || !Neck.found().contains(n->(n.kinds&4)!=0)) return false;
        watchAt=state.tick+900;
        var guns=Solo.turrets();
        if(guns.size<8 || core.items.get(Items.copper)<700) return false;
        Tile target=null, anchor=null;
        if(Leaks.now>0 && Leaks.x>=0){
            target=world.tileWorld(Leaks.x,Leaks.y);
            if(target!=null && target.floor().isLiquid && guns.count(g->g.hasAmmo() &&
                ((ItemTurret)g.block).targetGround && g.within(Leaks.x,Leaks.y,g.range()-tilesize))<2){
                anchor=Solo.bankSpot((ItemTurret)Blocks.salvo,core,new Seq<>(),target);
                if(anchor==null && guns.size>=12 && Plan.pays(Blocks.salvo,3))
                    anchor=remotePost(core,(ItemTurret)Blocks.salvo,target);
            }
        }
        if(anchor==null){
            // Do not spend the opening budget on distant posts before the front is supplied.
            if(Leaks.now>0 || core.healthf()<0.9f || guns.size<22 || core.items.get(Items.graphite)<400 || core.team.data().plans.size>12 ||
                guns.count(g->g.hasAmmo() && ((ItemTurret)g.block).targetGround)<12) return false;
            RaidSite raid=damagedPost(core,guns);
            if(raid!=null){
                ItemTurret salvo=(ItemTurret)Blocks.salvo;
                if(Plan.available(salvo)!=null || !Plan.pays(salvo,3)) return false;
                anchor=remotePost(core,salvo,raid.target,raid.mine);
                // No emergency hand-fed fallback far away from the core.
                return anchor!=null && GunRow.posted(anchor.x,anchor.y)==0 &&
                    GunRow.pair(salvo,anchor,facing(anchor,raid.target),core,raid.target);
            }
            target=null;
            var mines=core.team.data().buildings.select(b -> b instanceof Drill.DrillBuild && Deed.holds(b) && !b.within(core,32*tilesize));
            for(Building b:mines){
                if(GunRow.posted(b.tile.x,b.tile.y)>0 || guns.contains(g -> g.hasAmmo() && g.within(b,g.range()-4*tilesize)) ||
                    mines.count(o -> o.within(b,14*tilesize))<4) continue;
                anchor=b.tile;
                break;
            }
        }
        if(anchor==null) return false;
        int dir=target==null?facing(core.tile,anchor):facing(anchor,target);
        if(Plan.available(Blocks.salvo)==null && GunRow.pair((ItemTurret)Blocks.salvo,anchor,dir,core,target)) return true;
        // A remote outpost can use short-range local ammunition, without a belt across the map.
        if(target==null && !GunRow.established(core) && GunRow.posted(anchor.x,anchor.y)==0 && Plan.pays(Blocks.duo,6)){
            watchAt=state.tick+2700;
            return solo.order("shore post","battery duo 4 post="+anchor.x+","+anchor.y);
        }
        return false;
    }

    /** Rows move or fill up, and a gun bought on its own never belonged to a row. Protect both. */
    boolean shore(Solo solo, CoreBuild core){
        if(state.tick < coverAt || !solo.may("shore")) return false;
        coverAt = state.tick + 600;
        if(core.items.get(Items.copper) < 450 || !Neck.found().contains(n -> (n.kinds & 4) != 0)) return false;
        Seq<BuildPlan> walls = new Seq<>();
        Block wall = core.items.get(Items.titanium) > 1500 && Plan.available(Blocks.titaniumWall) == null
            ? Blocks.titaniumWall : Blocks.copperWall;
        if(Plan.available(wall) != null) return false;
        var guns = Solo.turrets();
        // Establish firepower and working supply first. A rear gun must not take
        // the building site of another gun in front of it.
        if(guns.count(g -> g.hasAmmo() && ((ItemTurret)g.block).targetGround) < 6) return false;
        guns.sort(t -> t.healthf() - t.dst(core) / (tilesize * 100f));
        for(var gun : guns){
            if(!Deed.holds(gun) || gun.team != core.team) continue;
            // The row reserves its cooling and feed strips. A second planner
            // facing a nearby lane must not close them off from the rear.
            GunRow row=GunRow.of(gun);
            if(row!=null && row.neck!=null && (row.neck.kinds&1)==0) continue;
            int side = incoming(gun.tile.x,gun.tile.y,gun.range()/tilesize);
            if(side < 0) continue;
            int start = walls.size;
            protect(gun, side, wall, walls);
            GunRow.thicken(walls,start,side,core);
            // Only close a second face once a working inlet is actually present.
            if(walls.size<8 && gun.hasAmmo() && gun.proximity.contains(b -> b.team==gun.team &&
                b.block instanceof mindustry.world.blocks.distribution.Conveyor && b.front()==gun)){
                int sides=Neck.faces(gun.tile.x,gun.tile.y,gun.range()/tilesize,Mobility.surface).mask();
                for(int k=0;k<4;k++) if(k!=side && (sides&(1<<k))!=0){
                    int first=walls.size;
                    protect(gun,k,wall,walls);
                    GunRow.thicken(walls,first,k,core);
                    if(walls.size>first) break;
                }
            }
            if(walls.size >= 8) break;
        }
        GunRow.funded(walls, 20);
        if(walls.isEmpty()) return false;
        coverAt = state.tick + 1200;
        Cmd.handed = walls;
        return solo.order("shore", "handed cover exposed shore guns");
    }

    static void protect(Building gun, int dir, Block wall, Seq<BuildPlan> plans){
        int dx = Geometry.d4x(dir), dy = Geometry.d4y(dir), size = gun.block.size;
        int edge = (dx + dy > 0 ? size / 2 : (size - 1) / 2) + 1;
        for(int a = -(size - 1) / 2; a <= size / 2; a++){
            int px = gun.tile.x + a * Math.abs(dy), py = gun.tile.y + a * Math.abs(dx);
            int pick = 0;
            for(int r = edge; r <= edge + 3; r++){
                int x = px + dx * r, y = py + dy * r;
                Tile t = world.tile(x, y);
                if(t == null) break;
                if(plans.contains(p -> Plan.overlap(p.block,p.x,p.y,wall,x,y)) ||
                    t.team() == gun.team && t.block() instanceof mindustry.world.blocks.defense.Wall){
                    pick = 0;
                    break;
                }
                if(t.build instanceof Turret.TurretBuild || t.solid() && t.build == null) break;
                if(pick == 0 && t.build == null && t.drop() == null && !t.floor().isDeep() && !GunRow.holds(x, y)
                    && Plan.whyNot(wall, x, y, 0, plans) == null) pick = r;
            }
            if(pick > 0) plans.add(new BuildPlan(px + dx * pick, py + dy * pick, 0, wall));
        }
    }

    /** Keep a fallback turret in range of the same approach. Test a small neighbourhood
     * before committing any of the guns so they cannot consume each other's wall sites. */
    static Seq<BuildPlan> singles(ItemTurret gun, Seq<Tile> sites, CoreBuild core, Tile target){
        Block wall = core.items.get(Items.titanium) > 1500 && Plan.available(Blocks.titaniumWall) == null
            ? Blocks.titaniumWall : Blocks.copperWall;
        Seq<BuildPlan> order = new Seq<>();
        for(Tile tile : sites) order.add(new BuildPlan(tile.x,tile.y,0,gun));
        if(Plan.available(wall) != null) return order;
        for(int idx = 0; idx < sites.size; idx++){
            Tile tile = sites.get(idx);
            int dir = incoming(tile.x,tile.y,gun.range/tilesize);
            if(dir < 0) continue;
            BuildPlan original = order.remove(idx);
            GunRow.Screen screen = new GunRow.Screen(wall,order);
            BuildPlan best = original;
            float cost = Float.MAX_VALUE;
            for(int i = -2; i <= 2; i++) for(int j = -2; j <= 2; j++){
                int x = tile.x+i, y = tile.y+j;
                float shift = arc.math.Mathf.dst(i,j);
                if(shift > 2 || shift >= cost || incoming(x,y,gun.range/tilesize) != dir) continue;
                if(target != null && arc.math.Mathf.dst(tile.x,tile.y,target.x,target.y) <= gun.range/tilesize-1
                    && arc.math.Mathf.dst(x,y,target.x,target.y) > gun.range/tilesize-1) continue;
                if(core.within(x*tilesize,y*tilesize,(core.block.size/2f+2.5f+gun.size/2f)*tilesize)
                    || Plan.whyNot(gun,x,y,0,order) != null) continue;
                boolean occupied = false;
                for(int a = Plan.lo(gun,x); a <= Plan.hi(gun,x); a++) for(int b = Plan.lo(gun,y); b <= Plan.hi(gun,y); b++){
                    Tile t = world.tile(a,b);
                    if(t.build != null || t.drop() != null && t.drop() != Items.sand
                        || t.floor().attributes.get(mindustry.world.meta.Attribute.heat) > 0) occupied = true;
                }
                if(occupied) continue;
                float value = shift + 2.5f * screen.single(gun,x,y,dir,null);
                if(value < cost){
                    cost = value;
                    best = new BuildPlan(x,y,0,gun);
                }
            }
            Seq<BuildPlan> shield = new Seq<>();
            if(cost < Float.MAX_VALUE) screen.single(gun,best.x,best.y,dir,shield);
            order.insert(idx,best);
            int start = order.size;
            order.addAll(shield);
            GunRow.thicken(order,start,dir,core);
        }
        // Reserve the cost of all weapons first. Never queue a wall that would strand a gun.
        if(!state.rules.infiniteResources && !core.team.rules().infiniteResources){
            Seq<BuildPlan> weapons = order.copy();
            weapons.truncate(sites.size);
            int left = core.items.get(wall.requirements[0].item) - Plan.cost(weapons).get(wall.requirements[0].item);
            for(int k=sites.size;k<order.size;k++){
                left -= Math.round(order.get(k).block.requirements[0].amount * state.rules.buildCostMultiplier);
                if(left<40){ order.truncate(k); break; }
            }
        }
        return order;
    }

    /** A second site needs an actual material or workload shortage. Never consume the last mono. */
    boolean reinforce(Solo solo, CoreBuild core){
        if(state.tick < works || !solo.may("support")) return false;
        works = state.tick + 900;
        var team = core.team.data();
        if(team.countType(UnitTypes.mono) < 3 || core.items.get(Items.copper) < 800 || core.items.get(Items.lead) < 400) return false;
        int backlog = team.plans.size;
        if(backlog >= 12 && core.items.get(Items.silicon) >= 300 && core.items.get(Items.graphite) >= 140){
            if(hangar == null || !hangar.isValid()) hangar = team.buildings.find(b -> b.block == Blocks.airFactory && Deed.holds(b));
            if(hangar != null && hangar.team == core.team && Deed.holds(hangar)){
                Building f = hangar.front();
                if(f != null && f.block == Blocks.additiveReconstructor && f.team == core.team && Deed.holds(f)){
                    second = f;
                    Building next = f.front();
                    if(next != null && next.block == Blocks.multiplicativeReconstructor && next.team == core.team && Deed.holds(next)) third = next;
                    if(team.countType(UnitTypes.poly) >= 2 && third == null && next == null && backlog >= 30
                        && upgrade(solo, core, f, Blocks.multiplicativeReconstructor, UnitTypes.mega)) return true;
                    if(team.countType(UnitTypes.poly) + team.countType(UnitTypes.mega) < 5){
                        Pilot.supplies.put(hangar, Seq.with(Items.silicon, Items.lead));
                        feedFactory(second);
                        if(third != null && third.isValid() && Deed.holds(third)) feedFactory(third);
                    }
                }else if(f == null && upgrade(solo, core, hangar, Blocks.additiveReconstructor, UnitTypes.poly)) return true;
            }
        }
        boolean glassBattery=team.buildings.contains(b -> b.block==Blocks.cyclone);
        if(solo.starter(core,Items.metaglass) && !Auto.board.planned(Blocks.kiln) && core.items.get(Items.metaglass) < (glassBattery?900:360) && core.items.get(Items.graphite) >= 80 &&
            !team.buildings.contains(b -> b.block == Blocks.kiln) && (glassBattery || team.buildings.contains(b -> b.block == Blocks.scatter))){
            Tile lead = indexer.findClosestOre(core.x, core.y, Items.lead);
            if(lead != null && lead.within(core, 48 * tilesize)){
                works = state.tick + 5400;
                try{
                    return buy(solo, core, glass(core,lead), "local glass for scatter");
                }catch(CmdError e){
                    Auto.log("solo", "glass", e.getMessage());
                }
            }
        }
        return false;
    }

    static Seq<BuildPlan> glass(CoreBuild core, Tile lead){
        Brew line = new Brew((GenericCrafter)Blocks.kiln,null,lead.x,lead.y,12,core.tile.x,core.tile.y,true);
        Seq<BuildPlan> plans = line.plans;
        BuildPlan kiln = plans.find(p -> p.block == Blocks.kiln);
        if(kiln == null) throw new CmdError("missing kiln");
        float power = kiln.block.consPower.usage;
        Building source = null;
        for(Building b : core.team.data().buildings){
            if(!(b.block instanceof mindustry.world.blocks.power.PowerGenerator) || !Deed.holds(b) ||
                !b.within(kiln, 36*tilesize) || Power.spare(b) < power*1.5f) continue;
            if(source == null || b.dst2(kiln) < source.dst2(kiln)) source = b;
        }
        if(source != null) try{
            Spot.connect(source,kiln,plans);
            return plans;
        }catch(CmdError ignored){}
        Tile coal = indexer.findClosestOre(kiln.drawx(),kiln.drawy(),Items.coal);
        if(coal != null && coal.within(lead,40*tilesize)) try{
            Seq<BuildPlan> clear = plans.copy();
            clear.remove(kiln,true);
            return Spot.lit(kiln,power*60,coal.x,coal.y,core.items::get,clear).addAll(clear);
        }catch(CmdError ignored){}
        if(core.items.get(Items.silicon) < 450) throw new CmdError("save silicon for defence");
        return plans.addAll(Spot.panels(kiln,plans,core.items::get));
    }

    private static void feedFactory(Building b){
        Seq<Item> items = new Seq<>();
        for(Consume c : b.block.consumers) if(c instanceof ConsumeItems req)
            for(ItemStack stack : req.items) items.add(stack.item);
        if(items.any()) Pilot.supplies.put(b, items);
    }

    private boolean upgrade(Solo solo, CoreBuild core, Building from, Block to, UnitType type){
        if(type.isBanned() || !type.unlockedNowHost() || Plan.available(to) != null || !Plan.pays(to, 2)) return false;
        BuildPlan pad=solo.industry.nextStage(from,to);
        if(pad==null) return false;
        int d=pad.rotation,dx=Geometry.d4x(d),dy=Geometry.d4y(d);
        int x=pad.x,y=pad.y;
        int ox = x + dx * (to.size / 2 + 1), oy = y + dy * (to.size / 2 + 1);
        if(Plan.whyNot(to, x, y, d, null) != null || Plan.whyNot(Blocks.copperWall, ox, oy, 0, null) != null) return false;
        Building source=core.team.data().buildings.select(b->b.block instanceof mindustry.world.blocks.power.PowerGenerator &&
            Deed.holds(b) && b.within(from,36*tilesize) && Power.spare(b)>=1.25f*to.consPower.usage).min(b->b.dst2(from));
        if(source==null) return false;
        works = state.tick + 3600;
        try{
            BuildPlan exit=new BuildPlan(ox,oy,0,Blocks.copperWall);
            Seq<BuildPlan> orders=Seq.with(pad,exit);
            Spot.connect(source,pad,orders);
            orders.remove(exit,true);
            if(!buy(solo, core, orders, "construction help from " + type.name)) return false;
            Pilot.supplies.put(hangar, Seq.with(Items.silicon, Items.lead));
            return true;
        }catch(CmdError e){
            Auto.log("solo", "builders", e.getMessage());
            return false;
        }
    }

    private static boolean buy(Solo solo, CoreBuild core, Seq<BuildPlan> orders, String purpose){
        if(orders.size > 90) return false;
        for(ItemStack price : Plan.cost(orders).toSeq()) if(core.items.get(price.item) < price.amount * 1.5f) return false;
        if(Gives.meets(orders, true) != null) return false;
        Cmd.handed = orders;
        return solo.order("support", "handed " + purpose);
    }

    static boolean onDeposit(Building b){
        if(b.team != Team.derelict || !b.isValid() ||
            !(b.block instanceof mindustry.world.blocks.defense.Wall || b.block instanceof mindustry.world.blocks.distribution.Conveyor)
            || b.items != null && b.items.total() != 0) return false;
        for(int x = Plan.lo(b.block, b.tile.x); x <= Plan.hi(b.block, b.tile.x); x++)
            for(int y = Plan.lo(b.block, b.tile.y); y <= Plan.hi(b.block, b.tile.y); y++){
                Item item = world.tile(x, y).drop();
                if(item != null && !item.lowPriority && item != Items.scrap) return true;
            }
        return false;
    }

    /** Idle reclamation still gets first choice of productive drill sites. */
    boolean mines(CoreBuild core){
        if(state.tick < miningAt || Team.derelict.data().buildings.isEmpty()) return false;
        miningAt = state.tick + 1800;
        Seq<Building> near = Team.derelict.data().buildings.select(b -> b.within(core, 32 * tilesize));
        near.sort(b -> b.dst2(core));
        if(core.items.get(Items.copper) < 500) return false;
        near.sort(b -> -b.block.size);
        for(Building b : near){
            if(!(b.block instanceof Drill drill) || !claimable(b) || Neck.exposed(b.tile.x, b.tile.y, 0)) continue;
            Building source = null;
            if(drill.consPower != null){
                for(Building s : core.team.data().buildings){
                    if(s.block != Blocks.steamGenerator || !Deed.holds(s) ||
                        Power.spare(s) < drill.consPower.usage + 4) continue;
                    if(source == null || s.dst2(b) < source.dst2(b)) source = s;
                }
                if(source == null) continue;
            }
            for(Item item : new Item[]{Items.thorium, Items.coal, Items.titanium, Items.lead, Items.copper}){
                if(core.items.get(item) > core.storageCapacity * 0.65f ||
                    Plan.oreCount(drill, b.tile.x, b.tile.y, item) < drill.size || Plan.spills(drill, b.tile.x, b.tile.y, item)) continue;
                Seq<BuildPlan> order = Seq.with(claim(b));
                var edges = Seq.with(Edges.getEdges(drill.size));
                edges.sort(e -> core.dst2((b.tile.x + e.x) * tilesize, (b.tile.y + e.y) * tilesize));
                for(Point2 e : edges) try{
                    int x = b.tile.x + e.x, y = b.tile.y + e.y;
                    if(world.build(x, y) != null || Plan.whyNot(Blocks.conveyor, x, y, 0, order) != null) continue;
                    Plan.Route route = Plan.route(Blocks.conveyor, x, y, core.tile.x, core.tile.y, order, item, 100);
                    if(route.plans.isEmpty() || route.length > 1.5f * b.dst(core) / tilesize + 6) continue;
                    Seq<BuildPlan> l = order.copy().addAll(route.plans);
                    if(source != null) Spot.connect(source, l.first(), l);
                    if(l.size > 50 || Gives.meets(l, true) != null || !claimable(b) || !Pilot.queueEmpty()) break;
                    for(ItemStack s : Plan.cost(l).toSeq()) if(core.items.get(s.item) < s.amount * 2) return false;
                    String err = Plan.order(l, false, "cmd", "salvage");
                    if(err == null){
                        Auto.log("solo", "salvage", "reclaim " + drill.name + " for " + item.name);
                        return true;
                    }
                    break;
                }catch(CmdError ignored){}
            }
        }
        return false;
    }

    private static boolean claimable(Building b){
        return b.team == Team.derelict && b.isValid() && b.tile != null
            && new BuildPlan(b.tile.x, b.tile.y, b.rotation, b.block).isDerelictRepair()
            && Plan.whyNot(b.block, b.tile.x, b.tile.y, b.rotation, null) == null;
    }

    private static BuildPlan claim(Building b){
        return new BuildPlan(b.tile.x, b.tile.y, b.rotation, b.block);
    }

    private static boolean nearFront(Building b, CoreBuild core){
        float reach = ((ItemTurret)b.block).range;
        if(b.within(core, reach)) return true;
        for(Neck n : Neck.all(core)) if(b.within(n.x * tilesize, n.y * tilesize, reach - tilesize)) return true;
        return false;
    }

    boolean restore(Solo solo, CoreBuild core){
        if(state.tick < survey || !solo.may("salvage") || core.items.get(Items.thorium) < 80) return false;
        survey = state.tick + 1800;
        if(gun != null && (!gun.isValid() || gun.team != core.team)) gun = null;
        if(gun == null){
            for(Building b : Team.derelict.data().buildings){
                if(b.block != Blocks.spectre || !nearFront(b, core) || !claimable(b)) continue;
                //Only a same-block derelict repair is free. Re-check ownership before planning the mine.
                gun = b;
                attempts = 0;
                producing = drilling = false;
                plant = null;
                Seq<BuildPlan> plans = Seq.with(claim(b));
                if(indexer.hasOre(Items.thorium) && Plan.available(Blocks.laserDrill) == null){
                    for(Building r : Team.derelict.data().buildings){
                        if(r.block != Blocks.rtgGenerator || !r.within(gun, 40 * tilesize) || !claimable(r)) continue;
                        if(plant == null || r.dst2(gun) < plant.dst2(gun)) plant = r;
                    }
                    if(plant != null) plans.add(claim(plant));
                }
                Cmd.handed = plans;
                return solo.order("salvage", "handed reclaim derelict spectre" + (plant != null ? " and RTG" : ""));
            }
            return false;
        }
        if(plant == null || !plant.isValid() || plant.team != core.team) return false;
        if(drilling){
            Building site = world.build(drillX, drillY);
            if(site == null || site.team != core.team || site.block != Blocks.laserDrill || site.power.graph != plant.power.graph){
                Pilot.supplies.remove(plant);
            }else if(site.efficiency > 0 && !producing){
                producing = true;
                Auto.log("solo", "local thorium", "laser drill operating at " + drillX + "," + drillY);
            }
            return false;
        }
        if(attempts >= 4 || !(gun instanceof ItemTurret.ItemTurretBuild battery) || !battery.hasAmmo()) return false;
        attempts++;
        survey = state.tick + 60 * 100;
        try{
            return Neck.coveredBy(battery, () -> {
                Seq<BuildPlan> route = supply(core, gun, plant);
                if(route == null) throw new CmdError("no affordable and clean route");
                if(!Pilot.queueEmpty() || !plant.isValid() || plant.team != core.team) return false;
                for(BuildPlan p : route){
                    //Leave a full tile around anchors. The outer cells of a large block may touch the limit.
                    for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++)
                        for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++)
                            if(Neck.exposed(x, y, 0) || world.build(x, y) != null)
                                throw new CmdError("exposed or occupied tile " + x + "," + y);
                    if(p.block == Blocks.laserDrill){
                        drillX = p.x;
                        drillY = p.y;
                    }
                }
                String error = Plan.order(route, false, "cmd", null);
                if(error != null) throw new CmdError(error);
                drilling = true;
                Pilot.supplies.put(plant, Seq.with(Items.thorium));
                Auto.log("solo", "local thorium", "ordered laser drill to spectre with RTG, " + Plan.costText(route));
                return true;
            });
        }catch(CmdError e){
            Tile ore = indexer.findClosestOre(gun.x, gun.y, Items.thorium);
            boolean beyond = ore != null && Neck.outside(ore.x, ore.y);
            Auto.log("solo", "local thorium", e.getMessage() + (beyond ? " outside the line" : ""));
            return false;
        }
    }

    static Seq<BuildPlan> supply(CoreBuild core, Building gun, Building plant){
        if(Plan.available(Blocks.powerNode) != null || !Plan.pays(Blocks.laserDrill, 2)) return null;
        //Choose an open intake facing the deposit. Neither ammo nor fuel shares a mixed belt.
        Tile ore = indexer.findClosestOre(gun.x, gun.y, Items.thorium);
        if(ore == null || !ore.within(gun, 44 * tilesize)) return null;
        int dx = ore.x - gun.tile.x, dy = ore.y - gun.tile.y;
        int side = Math.abs(dx) > Math.abs(dy) ? dx > 0 ? 0 : 2 : dy > 0 ? 1 : 3;
        for(int turn : new int[]{0, 1, 3, 2}){
            int d = (side + turn) & 3;
            int tx = gun.tile.x + Geometry.d4x(d) * (gun.block.size / 2 + 1);
            int ty = gun.tile.y + Geometry.d4y(d) * (gun.block.size / 2 + 1);
            if(world.build(tx, ty) != null || Plan.whyNot(Blocks.conveyor, tx, ty, d ^ 2, null) != null) continue;
            Plan.Mine m = Plan.mine(Items.thorium, (Drill)Blocks.laserDrill, Blocks.conveyor, 1, ore.x, ore.y, 20, tx, ty);
            Seq<BuildPlan> plans = new Seq<>(m.drills);
            plans.addAll(m.belt);
            plans.addAll(m.route.plans);
            for(BuildPlan p : plans) if(p.x == tx && p.y == ty && p.block == Blocks.conveyor) p.rotation = d ^ 2;
            if(m.drills.size != 1 || plans.size > 60) continue;
            Spot.connect(plant, m.drills.first(), plans);
            for(ItemStack price : Plan.cost(plans).toSeq()) if(core.items.get(price.item) < price.amount) return null;
            if(Gives.meets(plans, true) != null) continue;
            Flow.Node target = new Flow(plans, null).at(gun.tile.x, gun.tile.y);
            if(target != null && (Flow.gets(target) & Flow.bit(Items.thorium)) != 0) return plans;
        }
        return null;
    }
}
