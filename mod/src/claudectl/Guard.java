package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.bullet.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/**
 * The last one at the door. Wherever the line stands and whatever was reckoned about it, this asks one thing only: does
 * anybody who is on the map right now get through to the core alive? Every enemy is walked ahead along the game's own path,
 * past every gun that has something to shoot; each gun fires at the one that is closest, as they do. Who is still alive at
 * the core gets guns put into his way, as many as are missing, at a place where they stand loaded before he is there. And a
 * few loaded guns always cover the core, even when nobody is coming.
 */
final class Guard extends Algo{
    static final boolean off = Boolean.getBoolean("claudectl.noguard");
    /** seconds ahead, and how long one step of them is */
    static final int horizon = 75;
    static final float step = 1f;
    /** what the reckoning promises is taken for less: shells miss, guns get shot */
    static final float trust = 0.6f;

    /** one that gets through */
    private static final class Leak{
        Unit u;
        float hp;
        /** where he will be, one entry a step, and at which of them he shoots at the core */
        FloatSeq way;
        int at;
    }

    private double wait = -1e9;
    private double review;
    private double postAt,rowAt;
    private record Change(ItemTurretBuild old, ItemTurret gun, int pos, double expires){}
    private @Nullable Change change;
    private int stopped, lastLeaks;
    /** guns that this one put up: they get their shells before all others */
    private final IntSet mine = new IntSet();

    Guard(){
        super("guard", 60, "walks every enemy ahead along the game's own path and puts guns in the way of whoever would reach the core alive");
        on = false;
    }

    @Override
    public void reset(){
        change = null;
        review = 0;
        postAt=rowAt=0;
        wait = -1e9;
        stopped = lastLeaks = 0;
        mine.clear();
        Pilot.urgent.clear();
    }

    @Override
    public String line(){
        return (lastLeaks == 0 ? "nobody gets through" : lastLeaks + " would get through") + ", " + mine.size + " guns put up";
    }

    @Override
    public void run(Board board){
        CoreBuild core = player.team().core();
        if(off || core == null || player.dead()) return;
        for(IntSet.IntSetIterator i = mine.iterator(); i.hasNext;){
            Building b = world.build(i.next());
            if(!(b instanceof ItemTurretBuild t) || !Deed.holds(t,name)) continue;
            Pilot.urgent.add(t);
            Item a = shell((ItemTurret)t.block, core);
            if(a != null && !t.hasAmmo() && !Pilot.supplies.containsKey(t)) Pilot.supplies.put(t, Seq.with(a));
        }
        Pilot.urgent.removeAll(Pilot.urgent.toSeq().select(b -> !b.isValid()));
        Seq<Leak> l = state.enemies == 0 ? new Seq<>() : walk(core, guns(null));
        lastLeaks = l.size;
        // A previous core order must not silence a new distress call far away.
        if(l.isEmpty() && board.managed && Role.handed && Role.now==Role.ALONE && outpost(core)) return;
        if(state.tick < wait) return;
        if(l.any()) meet(core, l);
        else if(state.wave >= 2 && core.items.get(Items.copper) > 150){
            garrison(core);
            if(wait<=state.tick) modernize(core,board);
        }
    }

    /** One lasting guard for a district under sustained fire. Prefer to refill
     * an existing gun. An isolated passing target only needs a flyer. */
    boolean outpost(CoreBuild core){
        var signal=RearGuard.alarm();
        if(signal==null || state.tick<postAt || !player.unit().canBuild()) return false;
        var site=signal.site();
        var enemy=signal.attacker();
        if(site.team!=core.team || Neck.outside(site.tile.x,site.tile.y)) return false;
        if(state.tick-signal.first()<120 && RearGuard.engaged()) return false;
        postAt=state.tick+120;
        boolean air=enemy.isFlying();
        for(Building b:core.team.data().buildings){
            if(!(b instanceof ItemTurretBuild gun) || !b.enabled || !gun.within(site,gun.range()-3*tilesize)) continue;
            ItemTurret type=(ItemTurret)b.block;
            if(air?!type.targetAir:!type.targetGround) continue;
            if(gun.hasAmmo()) return false;
            Item ammo=shell(type,core);
            if(ammo!=null && Deed.holds(gun)){
                Pilot.supplies.put(gun,Seq.with(ammo));
                Pilot.urgent.add(gun);
                return true;
            }
        }
        if(!enemy.isValid() && core.team.data().buildings.count(b->b.damaged() && b.within(site,12*tilesize))<3) return false;
        if(signal.seen()-signal.first()<90 && RearGuard.engaged()) return false;
        for(BuildPlan q:player.unit().plans) if(q.breaking || Plan.owner(q)==null ||
            q.block instanceof ItemTurret && q.tile().within(site,18*tilesize)) return false;
        // Keep the shot on both the victim and the raider. Build on the
        // sheltered side, leaving the mine, its belts and the repair queue clear.
        float best=Float.MAX_VALUE;
        Tile chosen=null;
        ItemTurret kind=null;
        boolean established=GunRow.established(core);
        for(Block b:content.blocks()){
            if(!(b instanceof ItemTurret gun) || established && GunRow.starter(b) || gun.size>2 || gun.consPower!=null ||
                (air?!gun.targetAir:!gun.targetGround) || Plan.available(gun)!=null || !Plan.pays(gun,1)) continue;
            Item ammo=shell(gun,core);
            if(ammo==null || !funded(gun,ammo)) continue;
            var shot=gun.ammoTypes.get(ammo);
            float damage=covers(gun,shot,enemy.type,site.tile,site.x,site.y);
            if(damage<=0 || gun.minRange>0) continue;
            float reach=gun.range+shot.rangeChange-2*tilesize;
            float dx=core.x-site.x,dy=core.y-site.y;
            float shift=Math.min(1,Math.min(9*tilesize,reach*.55f)/Math.max(1,site.dst(core)));
            spot: for(Tile t:free(gun,24,World.toTile(site.x+dx*shift),World.toTile(site.y+dy*shift),core,7)){
                if(!t.within(site,reach) || t.within(site,4*tilesize) || resource(gun,t) ||
                    Neck.outside(t.x,t.y) || enemy.isValid() && !t.within(enemy,reach)) continue;
                for(var q:core.team.data().plans) if(Plan.overlap(gun,t.x,t.y,q.block,q.x,q.y)) continue spot;
                float score=ready(gun,1,player.unit().dst(t)+2*core.dst(t))+
                    enemy.maxHealth/damage+gun.size*.25f;
                if(score<best){
                    best=score;
                    chosen=t;
                    kind=gun;
                }
            }
        }
        if(chosen==null || best>35 || !put(kind,Seq.with(chosen),300)) return false;
        postAt=state.tick+1800;
        Auto.log(name,"rear guard",kind.name+" near "+site.block.name+" against "+enemy.type.name);
        return true;
    }

    // ---- ahead in time ----

    private static Seq<Turret.TurretBuild> guns(@Nullable CoreBuild near){
        var l=Firepower.installed();
        l.removeAll(t->Firepower.shot(t)==null || near!=null && !t.within(near,t.range()+near.hitSize()/2f));
        return l;
    }

    /** Where he goes, a point a second, until he can shoot at the core. */
    private static @Nullable Leak ahead(Unit u, CoreBuild core){
        float speed = Math.max(0.05f, u.speed()) * 60f * step, reach = Math.max(u.type.maxRange, tilesize * 2) * 0.9f + core.hitSize() / 2f;
        Leak k = new Leak();
        k.u = u;
        k.hp = u.health + u.shield;
        k.way = new FloatSeq();
        float x = u.x, y = u.y;
        Pathfinder.Flowfield f = u.isFlying() ? null : pathfinder.getField(u.team, u.type.flowfieldPathType < 0 ? Pathfinder.costGround : u.type.flowfieldPathType, Pathfinder.fieldCore);
        Tile t = u.tileOn();
        for(int i = 0; i < horizon; i++){
            k.way.add(x, y);
            if(core.within(x, y, reach)){
                k.at = i;
                return k;
            }
            float left = speed;
            if(f == null){
                Tmp.v1.set(core.x - x, core.y - y).limit(left);
                x += Tmp.v1.x;
                y += Tmp.v1.y;
                continue;
            }
            while(left > 0){
                Tile n = t == null ? null : pathfinder.getTargetTile(t, f);
                //stands where no way is known: he isn't coming, or the game is still thinking
                if(n == null || n == t) return null;
                left -= Mathf.dst(t.worldx(), t.worldy(), n.worldx(), n.worldy());
                t = n;
            }
            x = t.worldx();
            y = t.worldy();
        }
        return null;
    }

    /** All of them at once past all guns: who is left at the end. */
    private static Seq<Leak> walk(CoreBuild core, Seq<Turret.TurretBuild> guns){
        Seq<Leak> l = new Seq<>();
        for(Unit u : Groups.unit) if(u.team != player.team() && !u.dead && !u.spawnedByCore && u.type.canAttack && u.type.targetGround){
            Leak k = net.client() && !u.isFlying() ? null : ahead(u, core);
            if(k != null) l.add(k);
        }
        if(l.isEmpty()) return l;
        int last = 0;
        for(Leak k : l) last = Math.max(last, k.at);
        for(int i = 0; i <= last; i++) for(Turret.TurretBuild t : guns){
            Turret b = (Turret)t.block;
            BulletType a = Firepower.shot(t);
            if(a==null) continue;
            float range = t.range(), close = range * range;
            Leak pick = null;
            for(Leak k : l){
                if(k.hp <= 0 || i > k.at || !Firepower.targets(b,a,k.u.isFlying())) continue;
                float d = Mathf.dst2(t.x, t.y, k.way.get(i * 2), k.way.get(i * 2 + 1));
                if(d < close && d>=b.minRange*b.minRange){
                    close = d;
                    pick = k;
                }
            }
            if(pick != null) pick.hp -= AmmoWorth.against(b, a, pick.u.type)*Firepower.factor(t,a)*step*trust;
        }
        l.removeAll(k -> k.hp <= 0);
        return l;
    }

    // ---- in his way ----

    static @Nullable Item shell(ItemTurret t, CoreBuild core){
        if(GunRow.glass(core,t)) return Items.metaglass;
        if(GunRow.thorium(core,t)) return Items.thorium;
        Item best = null;
        float top = 0;
        ObjectIntMap<UnitType> foes = AmmoWorth.foes(player.team(), 2);
        for(Item i : t.ammoTypes.keys()) if(core.items.get(i) >= 20){
            float w = 0.01f + AmmoWorth.worth(t, t.ammoTypes.get(i), foes);
            if(w > top){
                top = w;
                best = i;
            }
        }
        return best;
    }

    /** seconds until so many of them stand and the first shells are in */
    private static float ready(ItemTurret t, int n, float far){
        Unit u = player.unit();
        float build = t.buildTime / 60f / Math.max(0.1f, u.type.buildSpeed * state.rules.buildSpeed(player.team()));
        return n * build + far / Math.max(0.5f, u.speed() * 60f) + 3f;
    }

    private void meet(CoreBuild core, Seq<Leak> l){
        //the ones that come first, and all that come the same way soon after
        l.sort(k -> k.at);
        Leak first = l.first();
        float need = 0;
        for(Leak k : l) if(k.at < first.at + 15 && k.u.isFlying() == first.u.isFlying()) need += k.hp;
        boolean air = first.u.isFlying();
        ItemTurret kind = null;
        Item with = null;
        int many = 0;
        float px = 0, py = 0, value = -1;
        boolean established=GunRow.established(core);
        for(Block b : content.blocks()){
            if(!(b instanceof ItemTurret t) || established && GunRow.starter(b) || t.size > (established?3:2) ||
                (air ? !t.targetAir : !t.targetGround) || Plan.available(t) != null) continue;
            Item a = shell(t, core);
            if(a == null) continue;
            BulletType with_ = t.ammoTypes.get(a);
            if(air ? !with_.collidesAir : !with_.collidesGround) continue;
            float dps = AmmoWorth.against(t, with_, first.u.type) * trust;
            if(dps <= 0) continue;
            int can = 12;
            for(ItemStack s : t.requirements) can = Math.min(can, (int)(core.items.get(s.item) / Math.max(1f, s.amount * state.rules.buildCostMultiplier)));
            if(can < 1) continue;
            //from the core outwards: the furthest place where they stand before he is in their range
            for(int i = first.at; i >= 0; i--){
                float x = first.way.get(i * 2), y = first.way.get(i * 2 + 1), far = core.dst(x, y);
                if(far < (core.block.size / 2f + 4) * tilesize) continue;
                if(far > 26 * tilesize) break;
                //the time in their range, on the way in and as long as he is busy with the core
                int in = i;
                while(in > 0 && Mathf.dst(first.way.get(in * 2 - 2), first.way.get(in * 2 - 1), x, y) < t.range) in--;
                float under = (first.at - in) * step + 6f;
                int n = Mathf.clamp(Mathf.ceil(need / (dps * under)), 1, can);
                float late = ready(t, n, player.unit().dst(x, y)) - in * step;
                float v = Math.min(1f, n * dps * under / need) * 100f - Math.max(0, late) * 6f + far / tilesize * 0.4f - n * 0.5f;
                if(v > value){
                    value = v;
                    kind = t;
                    with = a;
                    many = n;
                    px = x;
                    py = y;
                }
            }
        }
        //no time for a place on the way: right beside the core then
        if(kind == null){
            kind = (ItemTurret)(established?Blocks.salvo:Blocks.duo);
            with = shell(kind, core);
            if(with == null || Plan.available(kind)!=null || !Plan.pays(kind,1)) return;
            many = Plan.pays(kind,2)?2:1;
            float a = core.angleTo(first.u);
            px = core.x + Angles.trnsx(a, core.hitSize() / 2f + 5 * tilesize);
            py = core.y + Angles.trnsy(a, core.hitSize() / 2f + 5 * tilesize);
        }
        //a step off the way, towards the core, so that nobody walks into them
        Tmp.v1.set(core.x - px, core.y - py).setLength(3 * tilesize);
        Seq<Tile> at = free(kind, many, World.toTile(px + Tmp.v1.x), World.toTile(py + Tmp.v1.y), core, 9);
        if(at.isEmpty()) return;
        if(!put(kind, at, 60 * 5)) return;
        stopped++;
        Auto.log(name, l.size + " would get through", "first a " + first.u.type.name + " from " + first.u.tileX() + "," + first.u.tileY() + " in " + Math.round(first.at * step) + " s with " + Math.round(need) + " health left: " + at.size + " " + kind.name + " with " + with.name + " at " + at.first().x + "," + at.first().y);
    }

    /** Keep the guard's own build receipts. A command or another job on
     * the same tile must never count as our gun, even after a rebuild. */
    boolean put(ItemTurret kind, Seq<Tile> at, float pause){
        if(player.dead() || !player.unit().canBuild()) return false;
        Seq<BuildPlan> plans=at.map(t->new BuildPlan(t.x,t.y,0,kind));
        if(Plan.order(plans,true,name,"defend")!=null) return false;
        for(Tile t : at) mine.add(t.pos());
        wait = state.tick + pause;
        return true;
    }

    /** Free places for them, close together but not wall to wall. */
    private static Seq<Tile> free(ItemTurret k, int n, int gx, int gy, CoreBuild core, int reach){
        Seq<Tile> at = new Seq<>();
        for(int r = 0; r <= reach && at.size < n; r++) for(int x = gx - r; x <= gx + r; x++) for(int y = gy - r; y <= gy + r; y++){
            if(at.size >= n || Math.max(Math.abs(x - gx), Math.abs(y - gy)) != r) continue;
            Tile t = world.tile(x, y);
            if(t == null || t.build != null || Math.max(Math.abs(x - core.tile.x), Math.abs(y - core.tile.y)) < core.block.size / 2 + 2 + k.size) continue;
            if(!vacant(k,x,y) || at.contains(o -> Math.max(Math.abs(o.x - t.x), Math.abs(o.y - t.y)) < k.size) ||
                Plan.whyNot(k,x,y,0,null,"guard")!=null || Role.busy(k,x,y) || Auto.board.claimed(k,x,y,"guard")!=null) continue;
            at.add(t);
        }
        return at;
    }

    /** The build API permits placing a wider turret over an existing one.
     * The entire replacement must instead stand independently. */
    private static boolean vacant(Block gun,int x,int y){
        for(int cx=Plan.lo(gun,x);cx<=Plan.hi(gun,x);cx++) for(int cy=Plan.lo(gun,y);cy<=Plan.hi(gun,y);cy++)
            if(world.build(cx,cy)!=null) return false;
        return true;
    }

    // ---- the few that are always there ----

    /** A ship can open fire before crossing the shore. Never budget a gun
     * against the middle of the core for an enemy that cannot get there. */
    static @Nullable Tile contact(CoreBuild core, UnitType type){
        if(type.flying || Neck.kind(type)!=4) return core.tile;
        float range=core.hitSize()/2f+type.maxRange;
        Tile best=null;
        float far=-1;
        for(Neck n:Neck.found()) if((n.kinds&4)!=0) for(int i=0;i<n.water.size;i++){
            int p=n.water.get(i);
            Tile t=world.tile(p%world.width(),p/world.width());
            if(t==null || !t.floor().isLiquid) continue;
            float d=core.dst(t);
            if(d<=range && d>far){ best=t; far=d; }
        }
        return best;
    }

    static float covers(Turret gun, @Nullable BulletType ammo, UnitType u, Tile at, float x, float y){
        if(!Firepower.targets(gun,ammo,u.flying)) return 0;
        float d=Mathf.dst(x,y,at.worldx(),at.worldy());
        return d>gun.range+ammo.rangeChange || d<gun.minRange ? 0 : AmmoWorth.against(gun,ammo,u)*trust;
    }

    /** Compare the entire order, including how many mouths have to be fed.
     * Cheap guns are still an option when stronger ones cannot be supplied. */
    record Battery(ItemTurret gun,Seq<Tile> at,float score){}

    static @Nullable Battery battery(CoreBuild core, UnitType u, Tile target, int gx,int gy,float need){
        return battery(core,u,target,gx,gy,need,null);
    }

    private static @Nullable Battery battery(CoreBuild core, UnitType u, Tile target, int gx,int gy,float need,
                                             @Nullable ItemTurretBuild old){
        Battery best=null;
        boolean established=GunRow.established(core);
        for(Block block:content.blocks()){
            if(!(block instanceof ItemTurret gun) || established && GunRow.starter(block) || gun.size>3 || gun.consPower!=null ||
                Plan.available(gun)!=null || !Plan.pays(gun,1)) continue;
            Item item=shell(gun,core);
            if(item==null) continue;
            BulletType shot=gun.ammoTypes.get(item);
            if(old!=null && (!canReplace(old,gun,shot) || !funded(gun,item))) continue;
            Seq<Tile> spots=new Seq<>();
            float damage=0,score=0;
            for(Tile t:free(gun,20,gx,gy,core,8)){
                if(old!=null && (!encloses(old,gun,shot,t.worldx()+gun.offset,t.worldy()+gun.offset) || resource(gun,t))) continue;
                float one=covers(gun,shot,u,target,t.worldx()+gun.offset,t.worldy()+gun.offset);
                if(one<=0 || Neck.outside(t.x,t.y)) continue;
                int count=spots.size+1;
                int ammo=load(gun,shot);
                if(!Plan.pays(gun,count) || core.items.get(item)<count*(ammo+buildShare(gun,item))) break;
                spots.add(t);
                damage+=one;
                float cost=0;
                for(ItemStack s:gun.requirements) cost+=s.amount*state.rules.buildCostMultiplier/Math.max(1,core.items.get(s.item));
                score=100f*Math.min(1f,damage/need)-count*(7f+cost*20f+gun.size*gun.size*0.6f+ammo*0.1f);
                if(old!=null || damage>=need || count==3) break;
            }
            if(spots.any() && (best==null || score>best.score)) best=new Battery(gun,spots,score);
        }
        return best;
    }

    private static int buildShare(Block b,Item ammo){
        for(ItemStack s:b.requirements) if(s.item==ammo) return Mathf.round(s.amount*state.rules.buildCostMultiplier);
        return 0;
    }

    private static boolean resource(Block b,Tile at){
        for(int x=Plan.lo(b,at.x);x<=Plan.hi(b,at.x);x++) for(int y=Plan.lo(b,at.y);y<=Plan.hi(b,at.y);y++){
            Tile t=world.tile(x,y);
            if(t==null || t.overlay().itemDrop!=null || t.floor().attributes.get(mindustry.world.meta.Attribute.heat)>0) return true;
        }
        return false;
    }

    // One six-second engagement. Some guns spend ammo once per burst.
    private static int rounds(ItemTurret gun,BulletType shot){
        int salvo=gun.ammoPerShot*(gun.consumeAmmoOnce?1:gun.shoot.shots);
        return Mathf.ceil(360f*shot.reloadMultiplier/gun.reload)*salvo;
    }

    private static int load(ItemTurret gun,BulletType shot){
        return Mathf.ceil(rounds(gun,shot)/Math.max(0.01f,shot.ammoMultiplier));
    }

    private static boolean funded(ItemTurret gun,Item item){
        for(ItemStack s:gun.requirements) if(Book.free(s.item)<buildShare(gun,s.item)) return false;
        return Book.free(item)>=buildShare(gun,item)+2*load(gun,gun.ammoTypes.get(item));
    }

    /** Only stand-alone, hand-fed starter guns. Never remove a wall, cut a
     * supply line, or replace a position a different planner has adopted. */
    private boolean starter(ItemTurretBuild t,CoreBuild core){
        if(!Deed.holds(t,name) || !mine.contains(t.pos()) || t.block.size!=1 || !t.within(core,16*tilesize) ||
            t.isControlled() || t.logicControlled() || !t.enabled || !t.hasAmmo() || t.peekAmmo()==null ||
            GunRow.holds(t.tile.x,t.tile.y) || GunRow.of(t)!=null || Role.busy(t.block,t.tile.x,t.tile.y) ||
            Auto.board.claimed(t.block,t.tile.x,t.tile.y,name)!=null || !Build.validBreak(t.team,t.tile.x,t.tile.y)) return false;
        for(Building b:t.proximity) if(!(b instanceof Turret.TurretBuild) &&
            (b.block.hasLiquids || b.block.outputsItems() || b instanceof ConstructBuild)) return false;
        return true;
    }

    /** A range upgrade with a blind spot or a missing target class is a downgrade. */
    private static boolean canReplace(ItemTurretBuild old,ItemTurret gun,BulletType shot){
        ItemTurret was=(ItemTurret)old.block;
        BulletType before=old.peekAmmo();
        if(gun.size<=was.size || gun.minRange>0 || before==null) return false;
        ObjectIntMap<UnitType> foes=AmmoWorth.foes(player.team(),3);
        foes.put(UnitTypes.dagger,1);
        foes.put(UnitTypes.flare,1);
        for(UnitType u:foes.keys()){
            if(u.flying?!was.targetAir || !before.collidesAir:!was.targetGround || !before.collidesGround) continue;
            if(u.flying?!gun.targetAir || !shot.collidesAir:!gun.targetGround || !shot.collidesGround) return false;
            if(AmmoWorth.against(gun,shot,u)<1.25f*AmmoWorth.against(was,before,u)) return false;
        }
        return true;
    }

    private static boolean encloses(ItemTurretBuild old,ItemTurret gun,BulletType shot,float x,float y){
        return old.dst(x,y)+old.range()<=gun.range+shot.rangeChange;
    }

    /** Use the normal battery selector. The only authority to retire a gun
     * is a completed, actually loaded successor, never a forecast. */
    void modernize(CoreBuild core,Board board){
        if(!board.managed || !Role.handed || !board.canExpand() || state.enemies!=0 ||
            state.rules.waves && state.wavetime<=60*10 || !Pilot.queueEmpty()) return;
        if(change!=null){
            Change c=change;
            if(state.tick>c.expires || !starter(c.old,core)){
                change=null;
                return;
            }
            if(!(world.build(c.pos) instanceof ItemTurretBuild next) || next.block!=c.gun || next.pos()!=c.pos ||
                !Deed.holds(next,name) || !next.enabled || next.healthf()<0.99f || !next.hasAmmo() ||
                next.isControlled() || next.logicControlled() || next.ammo.isEmpty() ||
                Role.busy(next.block,next.tile.x,next.tile.y)) return;
            ItemEntry stack=(ItemEntry)next.ammo.peek();
            BulletType shot=next.peekAmmo();
            if(shot==null || stack.amount<Math.min(c.gun.maxAmmo,rounds(c.gun,shot)) ||
                Book.free(stack.item)<load(c.gun,shot) || !canReplace(c.old,c.gun,shot) ||
                !encloses(c.old,c.gun,shot,next.x,next.y) || !player.unit().within(c.old,Pilot.buildRange(player.unit())-tilesize)) return;
            if(Deed.remove(c.old,name,"retire")==null){
                Auto.log(name,"home guard",next.block.name+" loaded, retiring "+c.old.block.name+" at "+c.old.tile.x+","+c.old.tile.y);
                change=null;
                review=state.tick+60*45;
            }
            return;
        }
        if(state.tick<review || mine.isEmpty()) return;
        review=state.tick+60*30;
        for(IntSet.IntSetIterator i=mine.iterator();i.hasNext;){
            if(!(world.build(i.next()) instanceof ItemTurretBuild old) || !starter(old,core)) continue;
            Battery choice=battery(core,UnitTypes.dagger,core.tile,old.tile.x,old.tile.y,
                2f*trust*AmmoWorth.against((Turret)old.block,old.peekAmmo(),UnitTypes.dagger),old);
            if(choice==null) continue;
            if(put(choice.gun,choice.at,60*5)){
                change=new Change(old,choice.gun,choice.at.first().pos(),state.tick+60*120);
                Auto.log(name,"home guard","keeping "+old.block.name+" while building "+choice.gun.name);
            }
            return;
        }
    }

    /** One physical site may be present as a construct, a crew plan and a
     * held order at the same time. Disabled or abandoned guns give nothing. */
    float coverage(CoreBuild core,UnitType u,Tile target){
        return coverage(core,u,target,null);
    }

    /** Core defence tests one surface incursion and one air raid. A gun
     * reachable from both contacts only splits time when both occur together. */
    private static float share(Turret gun,BulletType shot,boolean air,float x,float y,Seq<Tile> other){
        if(other!=null && Firepower.targets(gun,shot,!air)) for(Tile at:other){
            float d=Mathf.dst(x,y,at.worldx(),at.worldy());
            if(d>=gun.minRange && d<=gun.range+shot.rangeChange) return .5f;
        }
        return 1;
    }

    float coverage(CoreBuild core,UnitType u,Tile target,Seq<Tile> other){
        float has=0;
        IntSet paid=new IntSet();
        for(Building b:player.team().data().buildings){
            if(b instanceof Turret.TurretBuild t){
                if(!t.isValid() || !paid.add(t.pos()) || !t.enabled) continue;
                if(Firepower.reaches(t,target.worldx(),target.worldy(),0))
                    has+=Firepower.dps(t,u)*trust*share((Turret)t.block,Firepower.shot(t),u.flying,t.x,t.y,other);
            }else if(b instanceof ConstructBuild c && c.wasConstructing && c.current instanceof ItemTurret gun && paid.add(c.pos())){
                Item a=shell(gun,core);
                if(a!=null) has+=covers(gun,gun.ammoTypes.get(a),u,target,c.x,c.y)*
                    share(gun,gun.ammoTypes.get(a),u.flying,c.x,c.y,other);
            }
        }
        Seq<BuildPlan> pending=Pilot.waiting.copy().addAll(Pilot.held);
        for(BuildPlan p:player.unit().plans) pending.add(p);
        for(BuildPlan p:pending) if(!p.breaking && p.block instanceof ItemTurret gun && paid.add(Point2.pack(p.x,p.y))){
            Item a=shell(gun,core);
            if(a!=null) has+=covers(gun,gun.ammoTypes.get(a),u,target,p.drawx(),p.drawy())*
                share(gun,gun.ammoTypes.get(a),u.flying,p.drawx(),p.drawy(),other);
        }
        return has;
    }

    /** A stray of the coming waves: the toughest single one or a sixth of the whole wave, whichever is more, dead within six seconds. */
    private void garrison(CoreBuild core){
        for(boolean air : new boolean[]{false, true}){
            UnitType worst = null;
            float need=0;
            for(int w = state.wave; w <= state.wave + 2; w++){
                Seq<Tile> other=new Seq<>();
                float sum=0, most=0;
                UnitType foe=null;
                for(SpawnGroup g:Broods.all()){
                    int n=WorldTimeline.count(g,w);
                    if(n<=0) continue;
                    Tile at=contact(core,g.type);
                    if(at==null) continue;
                    if(g.type.flying!=air){ other.addUnique(at); continue; }
                    float h=g.type.health+WorldTimeline.shield(g,w);
                    sum+=h*n;
                    if(h>most){ most=h; foe=g.type; }
                }
                if(foe==null) continue;
                float deficit=Math.max(most*1.5f,sum/6f)/6f-coverage(core,foe,contact(core,foe),other);
                if(deficit>need){ need=deficit; worst=foe; }
            }
            if(worst == null) continue;
            UnitType u = worst;
            Tile target=contact(core,u);
            float ang = target!=core.tile ? core.angleTo(target) : air || state.hasSpawns() && spawner.getSpawns().isEmpty()
                ? core.angleTo(world.unitWidth() / 2f, world.unitHeight() / 2f) : side(core);
            float r=core.hitSize()/2f+5*tilesize;
            Battery choice=battery(core,u,target,World.toTile(core.x+Angles.trnsx(ang,r)),World.toTile(core.y+Angles.trnsy(ang,r)),need);
            if(choice==null) continue;
            ItemTurret k=choice.gun;
            Seq<Tile> at=choice.at;
            if(GunRow.established(core) && Role.handed && Auto.board.managed){
                // No live breach here. A permanent order must include its ammunition.
                if(state.tick<rowAt || !Pilot.queueEmpty()) return;
                rowAt=state.tick+600;
                int dir=new Neck.Bearing(at.first().x-core.tile.x,at.first().y-core.tile.y).direction();
                if(GunRow.pair(k,at.first(),dir,core,target)) wait=state.tick+1200;
                return;
            }
            if(!put(k,at,60*20)) continue;
            Auto.log(name, "home guard", at.size + " more " + k.name + " beside the core, against a " + u.name + " that slips through");
            return;
        }
    }

    /** From which side the path of the first spawn reaches the core. */
    private static float side(CoreBuild core){
        for(Tile s : spawner.getSpawns()){
            Pathfinder.Flowfield f = net.client() ? null : pathfinder.getField(state.rules.waveTeam, Pathfinder.costGround, Pathfinder.fieldCore);
            Tile t = s;
            for(int i = 0; f != null && i < 6000 && t != null; i++){
                if(t.within(core, core.hitSize() / 2f + 8 * tilesize)) return core.angleTo(t);
                Tile n = pathfinder.getTargetTile(t, f);
                if(n == t) break;
                t = n;
            }
        }
        return core.angleTo(world.unitWidth() / 2f, world.unitHeight() / 2f);
    }
}
