package claudectl;

import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.ai.Pathfinder;
import mindustry.content.*;
import mindustry.core.World;
import mindustry.entities.Damage;
import mindustry.entities.bullet.BulletType;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.meta.BlockFlag;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.storage.CoreBlock;
import mindustry.world.blocks.units.*;
import java.util.*;
import static mindustry.Vars.*;

/** v160.9. Call on the game thread. Do not mutate the returned sequences.
 * Empty while warming up. Times are measured from madeAt. NaN means unknown.
 * Each lane corresponds to the squad at the same index, in effective HP per encounter.
 */
public class Waves{
    public record Forecast(int madeAt, Seq<Wave> waves){}
    public record Wave(int number,float secondsLeft,Seq<Squad> squads,Seq<Lane> lanes,
                       float holdChance,float expectedLoss,String say){}
    public record Squad(UnitType type,int count,float shield,StatusEffect effect,int fromX,int fromY){}
    public record Lane(Seq<Point2> path,boolean air,float need,float have,int gapX,int gapY,String cheapestFix){}
    private static final Forecast empty=new Forecast(-1,new Seq<>());
    private static Job job;
    private static Forecast last=empty;
    private static long frame=Long.MIN_VALUE;
    private static final long slice=900_000L;
    public static Forecast look(Team us,int ahead){
        if(us==null||ahead<=0||state==null||state.isMenu()||!state.rules.waves){
            job=null;last=empty;return empty;
        }
        long start=System.nanoTime();
        if(job==null||!job.matches(us,ahead)){
            last=empty;job=new Job(us,ahead);frame=Long.MIN_VALUE;
        }
        long tick=Double.doubleToLongBits(state.tick);
        if(frame==tick)return last;
        frame=tick;
        if(job.done){
            if(state.tick-job.finished<90 && job.changes==world.tileChanges)return last;
            job=new Job(us,ahead);
        }
        // Do not starve on busy maps. Recheck changes when this generation finishes.
        do{
            job.step();
            if(job.done){
                job.finished=(long)state.tick;
                last=new Forecast(job.at,job.out);
                break;
            }
        }while(System.nanoTime()-start<slice);
        return last;
    }
    private static int x(float f){return World.toTile(f);}
    private static float dist(int a,int b,int c,int d){return Mathf.dst(a,b,c,d);}
    private static int clip(int v,int n){return Math.max(0,Math.min(n-1,v));}
    private static int units(SpawnGroup g,int i){
        // SpawnGroup.getSpawned repairs zero spacing in-place. Keep the client read-only.
        int n=g.spacing!=0?g.getSpawned(i):i<g.begin||i>g.end?0:Math.min(g.unitAmount+(int)((i-g.begin)/g.unitScaling),g.max);
        if(n>0&&state.isCampaign()){
            float a=n*state.getPlanet().campaignRules.difficulty.enemySpawnMultiplier;
            n=Math.max(1,g.effect==StatusEffects.boss?(int)a:Mathf.round(a));
        }
        return n;
    }
    // WaveSpawner 125–199. No call to eachGroundSpawn (it mutates shared state).
    private static Point2 origin(Tile t,boolean air,boolean base,Rules r){
        int w=world.width(),h=world.height();
        if(!base){
            if(!air&&!state.hasSpawns())return null;
            if(!air||r.airUseSpawns)return new Point2(t.x,t.y);
            float a=Angles.angle(w/2f,h/2f,t.x,t.y),len=Math.max(w,h)*Mathf.sqrt2*tilesize;
            return new Point2(x(Mathf.clamp(w*tilesize/2f+Angles.trnsx(a,len),0,w*tilesize)),
                              x(Mathf.clamp(h*tilesize/2f+Angles.trnsy(a,len),0,h*tilesize)));
        }
        var b=(CoreBlock.CoreBuild)t.build;
        if(air)return new Point2(x(b.x),x(b.y));
        if(state.teams.playerCores().isEmpty())return null;
        if(b.commandPos!=null)return new Point2(x(b.commandPos.x),x(b.commandPos.y));
        Vec2 v=new Vec2().set(state.teams.playerCores().first()).sub(b)
            .limit(tilesize*(2f+b.block.size*Mathf.sqrt2/2f));
        for(int k=0;k<30;k++){
            int a=x(b.x+v.x),z=x(b.y+v.y);boolean ok=true;
            for(int i=-3;i<=3&&ok;i++)for(int j=-3;j<=3;j++){
                if(Mathf.within(a+i,z+j,a,z,3f)&&world.tile(a+i,z+j)!=null&&world.solid(a+i,z+j)){ok=false;break;}
            }
            if(ok)return new Point2(a,z);
            v.setLength(v.len()+tilesize*1.1f);
        }
        return null;
    }
    // Replicate only the pure part of Pathfinder.packTile. The original ORs bits into neighbouring tiles.
    private static int bits(Tile t){
        boolean liquid=false,ground=false,solid=false,leg=false,deep=t.isDeep(),all=deep,near=deep;
        for(int i=0;i<4;i++){
            Tile q=t.nearby(i);if(q==null)continue;
            liquid|=q.floor().isLiquid&&q.isDeep();ground|=!q.floor().isLiquid;
            solid|=q.solid()&&!q.block().teamPassable;leg|=q.legSolid();
            all&=q.isDeep();near|=q.isDeep();
        }
        for(int i=0;i<4&&all;i++){
            Tile q=t.nearby(Geometry.d8edge[i]);if(q!=null&&!q.isDeep())all=false;
        }
        int id=t.getTeamID();
        return PathTile.get(t.build==null||!t.solid()||t.block() instanceof CoreBlock?0:Math.min((int)(t.build.health/40),80),
            id==0&&t.build!=null&&state.rules.coreCapture?255:id,t.solid(),t.floor().isLiquid&&!t.block().solid,
            t.legSolid(),liquid,ground,solid,leg,deep,t.floor().damages(),all,near,t.block().teamPassable);
    }
    private record Node(int i,int g,int f) implements Comparable<Node>{
        public int compareTo(Node o){int n=Integer.compare(f,o.f);return n!=0?n:Integer.compare(o.g,g);}
    }
    /** Sparse A*, no engine field, client or server. */
    private static class Search{
        final int w=world.width(),h=world.height(),tx,ty,style,enemy;
        final PriorityQueue<Node> q=new PriorityQueue<>();
        // Pages avoid rehashing the entire search in one frame.
        static class Cells{
            final int[][] pages;
            Cells(int n){pages=new int[(n+1023)/1024][];}
            int get(int i,int fallback){int[] a=pages[i>>10];return a==null||a[i&1023]==0?fallback:a[i&1023]-1;}
            void put(int i,int value){if(pages[i>>10]==null)pages[i>>10]=new int[1024];pages[i>>10][i&1023]=value+1;}
        }
        final Cells seen=new Cells(w*h),prev=new Cells(w*h);
        final Seq<Point2> path=new Seq<>();
        final boolean air;
        int sx,sy,trace=-1,expanded;
        boolean done,unknown;
        Search(Squad s,Building dest,int id){
            tx=dest.tileX();ty=dest.tileY();enemy=id;
            sx=clip(s.fromX,w);sy=clip(s.fromY,h);air=s.type.flying;
            style=s.type.flowfieldPathType;
            if(!air){int i=sx+sy*w;seen.put(i,0);q.add(new Node(i,0,0));}
            else path.add(new Point2(s.fromX,s.fromY));
        }
        void step(){
            if(air){
                Point2 a=path.peek();
                int len=Math.max(Math.abs(tx-a.x),Math.abs(ty-a.y));
                if(len==0){done=true;return;}
                int n=Math.max(1,len);
                for(int j=1;j<=Math.min(64,n);j++)
                    path.add(new Point2(Math.round(a.x+(tx-a.x)*j/(float)n),Math.round(a.y+(ty-a.y)*j/(float)n)));
                if(n<=64)done=true;
                return;
            }
            if(trace>=0){
                for(int n=0;n<64&&trace>=0;n++){
                    path.add(new Point2(trace%w,trace/w));trace=prev.get(trace,-1);
                }
                if(trace<0){path.reverse();done=true;}
                return;
            }
            for(int n=0;n<16;n++){
                if(q.isEmpty()||expanded++>180000){unknown=done=true;return;}
                Node v=q.poll();if(seen.get(v.i,-1)!=v.g)continue;
                int a=v.i%w,b=v.i/w;
                if(a==tx&&b==ty){trace=v.i;return;}
                for(int d=0;d<4;d++){
                    int u=a+Geometry.d4x(d),y=b+Geometry.d4y(d);
                    Tile t=world.tile(u,y);if(t==null)continue;
                    int i=u+y*w;
                    if(seen.get(i,Integer.MAX_VALUE)<=v.g+1)continue;
                    int cost=Pathfinder.costTypes.get(style).getCost(enemy,bits(t));
                    if(cost<0)continue;
                    int g=v.g+cost;
                    if(seen.get(i,Integer.MAX_VALUE)<=g)continue;
                    prev.put(i,v.i);seen.put(i,g);q.add(new Node(i,g,g+Math.abs(tx-u)+Math.abs(ty-y)));
                }
            }
        }
    }
    private static float hp(Squad s,Team enemy){
        return (s.type.health+s.shield)*s.count*state.rules.unitHealth(enemy)*(s.effect==null?1:s.effect.healthMultiplier);
    }
    private static float speed(Squad s){
        return Math.max(.03f,s.type.speed*(s.effect==null?1:s.effect.speedMultiplier));
    }
    private static float hit(BulletType b,UnitType t,Team us){
        float mul=state.rules.blockDamage(us);
        float d=Math.max(0,b.damage)*mul;
        if(!b.pierceArmor)d=Damage.applyArmor(d,t.armor*b.armorMultiplier);
        d+=Math.max(0,b.splashDamage)*mul*.75f;
        if(b.fragBullet!=null)d+=Math.max(0,b.fragBullet.damage)*b.fragBullets*mul*.35f;
        return Math.max(0,d);
    }
    private static float cost(Block b){
        float n=0;for(ItemStack s:b.requirements)n+=s.amount*s.item.cost;return n*state.rules.buildCostMultiplier;
    }
    private record Shot(BulletType bullet,float range,float burst,float frequency,float cap,float efficiency){}
    private static Shot gun(TurretBuild a,boolean air){
        Turret t=(Turret)a.block;
        if(air?!t.targetAir:!t.targetGround)return null;
        BulletType b=null;float cap=Float.MAX_VALUE;
        if(t instanceof ItemTurret it){
            // Read without hasAmmo(), which can reorder the stack.
            if(a.ammo.size>0){
                AmmoEntry e=a.ammo.peek();
                if(e.amount<t.ammoPerShot)for(AmmoEntry z:a.ammo)if(z.amount>=t.ammoPerShot){e=z;break;}
                b=e.type();cap=e.amount/(float)t.ammoPerShot;
            }else{
                // Nominal round for the cheap comparison only.
                b=it.ammoTypes.get(Items.copper);
                if(b==null)for(BulletType v:it.ammoTypes.values()){b=v;break;}
                cap=0;
            }
        }else if(t instanceof PowerTurret p)b=p.shootType;
        else if(t instanceof LiquidTurret l&&a.liquids!=null){
            b=l.ammoTypes.get(a.liquids.current());
            if(b!=null)cap=a.liquids.currentAmount()*b.ammoMultiplier;
        }else return null;
        if(b==null||(air?!b.collidesAir:!b.collidesGround))return null;
        float eff=a.enabled?Math.min(1,a.potentialEfficiency):0;
        if(a.power!=null)eff=Math.min(eff,a.power.status);
        if(t.coolant!=null&&a.liquids!=null&&a.liquids.currentAmount()>0&&t.coolant.consumes(a.liquids.current())){
            float rate=Math.min(t.coolant.amount,a.liquids.currentAmount()/180f);
            eff*=1f+rate*t.coolantMultiplier*a.liquids.current().heatCapacity;
        }
        float burst=Math.max(1,t.shoot.shots);
        if(!t.consumeAmmoOnce)cap/=burst;
        return new Shot(b,t.range+b.rangeChange,burst,b.reloadMultiplier/Math.max(t.reload,1f),Math.max(0,(int)cap),eff*a.timeScale());
    }
    private static class Track{
        final Squad s;
        final float need;
        Building target;
        Search search;
        float have,nominal,loss,score=-1;
        int gx,gy;
        final Seq<String> fixes=new Seq<>();
        final Seq<Cover> covers=new Seq<>();
        Track(Squad s,Team enemy){this.s=s;need=hp(s,enemy);gx=s.fromX;gy=s.fromY;}
    }
    private record Cover(TurretBuild gun,float damage,float nominal,float value){}
    private record RouteKey(int x,int y,int style,int dest){}
    private static class Job{
        final Team us,enemy;
        final int at=(int)state.tick,start=state.wave,changes=world.tileChanges,ahead;
        int number=start;
        final Tiles tiles=world.tiles;
        final Rules r=state.rules;
        final float delay=state.wavetime,spacing=r.waveSpacing*(state.isCampaign()?state.getPlanet().campaignRules.difficulty.waveTimeMultiplier:1f);
        final Seq<Wave> out=new Seq<>();
        final Seq<Float> simple=new Seq<>(),advanced=new Seq<>();
        final Seq<TurretBuild> guns=new Seq<>();
        final Map<RouteKey,Search> routes=new HashMap<>();
        final Seq<Track> tracks=new Seq<>();
        final Map<Building,Float> load=new HashMap<>();
        final IntSet occupied=new IntSet();
        final Seq<Squad> arrivals=new Seq<>();
        
        int phase,idx,group,port,cur,gidx,pidx,building,flag,candidate,gunidx;
        float nearest=Float.MAX_VALUE,contact;
        Shot shot;
        boolean done,unseen,unsafe,ready,hitOnce;
        long finished;
        Job(Team us,int ahead){this.us=us;this.ahead=ahead;enemy=r.waveTeam;}
        boolean matches(Team t,int n){return us==t&&n==ahead&&world.tiles==tiles&&r==state.rules&&state.wave==start&&state.tick>=at;}
        void step(){
            switch(phase){
                case 0->{
                    if(idx<us.data().buildings.size){
                        Building b=us.data().buildings.get(idx++);
                        if(b instanceof TurretBuild t&&t.isValid())guns.add(t);
                    }else{phase=1;idx=0;}
                }
                case 1->{
                    if(idx<enemy.data().buildings.size){
                        Block b=enemy.data().buildings.get(idx++).block;
                        if(b instanceof UnitFactory||b instanceof UnitAssembler||b instanceof Reconstructor)unseen=true;
                    }else{unseen|=r.attackMode||r.fog;phase=2;idx=0;}
                }
                case 2->spawn();
                case 3->target();
                case 4->cover();
                case 5->allocate();
                case 6->fix();
                case 7->finish();
            }
        }
        void spawn(){
            if(r.winWave>0&&number>r.winWave&&!r.attackMode){done=true;return;}
            if(group>=r.spawns.size){phase=3;return;}
            SpawnGroup g=r.spawns.get(group);
            int n=g.type==null?0:units(g,number-1);
            Seq<Tile> sp=spawner.getSpawns();
            int lim=sp.size+(r.wavesSpawnAtCores&&r.attackMode&&state.teams.isActive(enemy)?enemy.cores().size:0);
            if(n<=0||port>=lim){group++;port=0;return;}
            int i=port++;
            Tile t=i<sp.size?sp.get(i):enemy.cores().get(i-sp.size).tile;
            if(g.spawn!=-1&&g.spawn!=t.pos())return;
            Point2 p=origin(t,g.type.flying,i>=sp.size,r);
            if(p==null)return;
            Squad s=new Squad(g.type,n,g.getShield(number-1),g.effect,p.x,p.y);
            if(g.team!=null&&g.team!=enemy)unsafe=true;
            arrivals.add(s);tracks.add(new Track(s,enemy));
        }
        void target(){
            if(cur>=tracks.size){phase=4;cur=0;return;}
            Track a=tracks.get(cur);Squad s=a.s;
            if(a.search==null){
                if(us.cores().isEmpty()){unsafe=true;cur++;return;}
                if(s.type.flying&&r.randomWaveAI)unsafe=true;
                if(s.type.flying&&flag<s.type.targetFlags.length){
                    BlockFlag f=s.type.targetFlags[flag];
                    Seq<Building> list=us.data().buildings;
                    if(building<list.size){
                        Building b=list.get(building++);
                        if(!b.isValid())return;
                        float d=dist(s.fromX,s.fromY,b.tileX(),b.tileY());
                        if(d<nearest&&(f==null?d*tilesize<=s.type.range:b.block.flags.contains(f)&&b.enabled)){
                            nearest=d;a.target=b;
                        }
                        return;
                    }
                    flag++;building=0;
                    if(a.target==null)return;
                    flag=s.type.targetFlags.length;
                }
                for(Building b:us.cores()){
                    float d=dist(s.fromX,s.fromY,b.tileX(),b.tileY());
                    if(a.target==null||b.block instanceof CoreBlock&&(a.target.block instanceof CoreBlock&&d<nearest||s.type.flying&&d*tilesize<=s.type.range)){
                        nearest=d;a.target=b;
                    }
                }
                var k=new RouteKey(s.fromX,s.fromY,s.type.flying?-1:s.type.flowfieldPathType,a.target.pos());
                a.search=routes.get(k);
                if(a.search==null){a.search=new Search(s,a.target,enemy.id);routes.put(k,a.search);}
            }
            if(!a.search.done){a.search.step();return;}
            unsafe|=a.search.unknown;
            if(a.search.path.size>0){
                Point2 p=a.search.path.get(Math.max(0,a.search.path.size-15));a.gx=p.x;a.gy=p.y;
            }
            flag=building=0;nearest=Float.MAX_VALUE;cur++;
        }
        void cover(){
            if(cur>=tracks.size){phase=5;cur=gunidx=0;return;}
            Track a=tracks.get(cur);
            if(gidx>=guns.size||a.search==null||a.search.unknown){cur++;gidx=0;return;}
            TurretBuild gun=guns.get(gidx);
            Turret t=(Turret)gun.block;
            if(shot==null){
                shot=gun(gun,a.s.type.flying);
                if(shot==null||!gun.isValid()){shot=null;gidx++;return;}
                contact=0;pidx=0;hitOnce=false;
            }
            var path=a.search.path;
            int end=Math.min(pidx+80,path.size);
            for(;pidx<end;pidx++){
                Point2 p=path.get(pidx);
                float d=Mathf.dst(p.x*tilesize,p.y*tilesize,gun.x,gun.y);
                if(d>shot.range||d<t.minRange)continue;
                float len=pidx==0?1:dist(p.x,p.y,path.get(pidx-1).x,path.get(pidx-1).y);
                contact+=tilesize*len/speed(a.s);
                if(!hitOnce){hitOnce=true;float q=pidx/(float)Math.max(1,path.size);
                    if(q>a.score){a.score=q;a.gx=p.x;a.gy=p.y;}}
            }
            if(pidx<path.size)return;
            if(contact>0){
                float cheap=contact*shot.frequency*shot.burst*(Math.max(0,shot.bullet.damage)+Math.max(0,shot.bullet.splashDamage)*.75f)*r.blockDamage(us);
                // When units stop to engage or circle in range they remain exposed. Cap the extra
                // window by a short exchange, and by the life of the gun under concentrated fire.
                float incoming=Math.max(1,a.s.type.dpsEstimate*a.s.count*r.unitDamage(enemy)*
                    (a.s.effect==null?1:a.s.effect.damageMultiplier));
                float stay=gun.within(a.target,shot.range)?Math.min(60*gun.health*r.blockHealth(us)/incoming,
                    a.s.type.circleTarget?60f:135f):0;
                float window=Math.max(0,contact+stay-t.shoot.firstShotDelay);
                float fire=Math.min(shot.cap,window*shot.frequency*shot.efficiency);
                float each=hit(shot.bullet,a.s.type,us)*shot.burst;
                float damage=fire*each*(a.s.type.flying?.84f:.90f);
                a.covers.add(new Cover(gun,damage,cheap,cost(t)));
                load.merge(gun,a.need,Float::sum);
            }
            shot=null;gidx++;
        }
        void allocate(){
            if(cur>=tracks.size){phase=6;cur=0;return;}
            Track a=tracks.get(cur);
            if(gunidx>=a.covers.size){cur++;gunidx=0;return;}
            Cover c=a.covers.get(gunidx++);
            float share=a.need/Math.max(.001f,load.get(c.gun));
            a.have+=c.damage*share;a.nominal+=c.nominal*share;
            float attack=a.s.type.dpsEstimate*a.s.count*r.unitDamage(enemy)*(a.s.effect==null?1:a.s.effect.damageMultiplier);
            a.loss+=share*c.value*Mathf.clamp(attack*2f/Math.max(1,c.gun.health*r.blockHealth(us)));
        }
        Item ammo;int rounds,wanted;
        void select(Track a){
            float best=Float.MAX_VALUE;
            ItemTurret t=(ItemTurret)Blocks.duo;
            float deficit=Math.max(0,a.need-used(a));
            wanted=0;ammo=null;
            if(deficit==0||r.isBanned(t)||!t.environmentBuildable()||!t.unlockedNowHost())return;
            for(Item item:new Item[]{Items.copper,Items.graphite,Items.silicon}){
                BulletType b=t.ammoTypes.get(item);if(b==null)continue;
                if(!item.unlockedNowHost())continue;
                int n=(int)(t.maxAmmo/b.ammoMultiplier);
                if(n<=0)continue;
                float contact=(t.range+b.rangeChange)*1.65f/speed(a.s)+(a.s.type.circleTarget?30:50);
                float volley=Math.min(n*b.ammoMultiplier,contact*b.reloadMultiplier/t.reload);
                float dmg=hit(b,a.s.type,us)*volley*(a.s.type.flying?.84f:.90f);
                if(dmg<=0)continue;
                int count=Math.max(1,Mathf.ceil(deficit/dmg));
                float price=count*(cost(t)+item.cost*n);
                if(price<best){best=price;wanted=count;rounds=n;ammo=item;}
            }
        }
        void fix(){
            if(cur>=tracks.size){phase=7;cur=0;return;}
            Track a=tracks.get(cur);
            if(!ready){ready=true;select(a);candidate=0;}
            if(a.search==null||a.search.unknown||wanted==0||a.fixes.size>=wanted||candidate>=192){
                ready=false;cur++;return;
            }
            int i=candidate++,off=3+(i/2)%12,back=6+i/24*3;
            Seq<Point2> path=a.search.path;
            Point2 p=path.get(Math.max(0,path.size-1-back));
            int x=p.x,y=p.y;
            if(Math.abs(a.target.tileX()-a.s.fromX)>=Math.abs(a.target.tileY()-a.s.fromY))y+=(i%2==0?off:-off);
            else x+=(i%2==0?off:-off);
            Tile t=world.tile(x,y);
            if(t==null||t.block()!=Blocks.air||!t.floor().placeableOn||t.floor().isDeep()||t.floor().isLiquid||occupied.contains(t.pos()))return;
            for(Tile z:spawner.getSpawns())if(dist(z.x,z.y,x,y)*tilesize<=r.dropZoneRadius+tilesize)return;
            if(!mindustry.world.Build.validPlace(Blocks.duo,us,x,y,0))return;
            occupied.add(t.pos());a.fixes.add("duo/"+ammo.name+"/"+rounds+"@"+x+","+y);
        }
        float used(Track a){return cheapOnly?a.nominal:a.have;}
        float prob(Track a,boolean cheap){
            if(a.need<=0)return 1f;
            float ratio=(cheap?a.nominal:a.have)/a.need;
            if(cheap)return ratio/(1+ratio);
            return 1f/(1f+(float)Math.exp(-5f*(ratio-.82f)));
        }
        final Seq<Lane> lanes=new Seq<>();
        float cheapP=1,fullP=1,loss,gap;
        int worst=-1,count;
        void finish(){
            if(cur<tracks.size){
                Track a=tracks.get(cur);
                cheapP=Math.min(cheapP,prob(a,true));fullP=Math.min(fullP,prob(a,false));
                loss+=a.loss*(1-prob(a,cheapOnly));
                count+=a.s.count;
                if(a.need-used(a)>gap){worst=cur;gap=a.need-used(a);}
                String fix=unsafe||unseen?"unknown":used(a)>=a.need?"none":
                    a.fixes.isEmpty()?"unavailable":a.fixes.toString("|")+(a.fixes.size<wanted?"|insufficient":"");
                lanes.add(new Lane(a.search==null?new Seq<>():a.search.path,a.s.type.flying,a.need,used(a),a.gx,a.gy,fix));
                cur++;return;
            }
            float p=cheapOnly?cheapP:fullP;
            boolean unknown=unseen||unsafe;
            if(!us.cores().isEmpty()){
                float cheapest=Float.MAX_VALUE;
                for(Building b:us.cores())cheapest=Math.min(cheapest,cost(b.block));
                loss+=cheapest*(1-p);
            }
            String say="第"+number+"波，"+count+"个单位，";
            if(unknown)say+=unseen?"敌方生产或视野不明，守住概率未知":"路线或队伍不明，无法估算";
            else if(worst<0)say+="各路估算火力够用";
            else{
                Track a=tracks.get(worst);
                say+="从("+a.s.fromX+","+a.s.fromY+")来的"+a.s.type.name+"一路约缺"+Mathf.ceil(gap)+"点有效伤害";
            }
            simple.add(cheapP);advanced.add(fullP);
            out.add(new Wave(number,r.waveTimer?(delay+(number-start)*spacing)/60f:Float.NaN,
                arrivals.copy(),lanes.copy(),unknown?Float.NaN:p,unknown?Float.NaN:loss,say));
            if(out.size>=ahead){done=true;return;}
            phase=2;cur=group=port=0;number++;count=0;unsafe=false;
            arrivals.clear();tracks.clear();lanes.clear();load.clear();occupied.clear();
            cheapP=fullP=1;gap=loss=0;worst=-1;
        }
    }
    // Only this selector may change after the pre-registered 8-map run.
    private static final boolean cheapOnly=false;
    static float reference(int i){return job.simple.get(i);}
    static float model(int i){return job.advanced.get(i);}
}
