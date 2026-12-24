package claudectl;

import arc.*;
import arc.struct.*;
import arc.math.*;
import arc.math.geom.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import java.util.*;
import static mindustry.Vars.*;

class Bench extends Lab{
    static int k,seed,cx,cy,sy;
    static UnitType kind;
    static final Seq<Unit> spawned=new Seq<>();
    static final Map<Building,Float> bill=new LinkedHashMap<>();
    static boolean big,attack;
    static int count;
    static float value(Block b){float v=0;for(ItemStack a:b.requirements)v+=a.amount*a.item.cost;return v;}
    static void turret(int x,int y,Item ammo,int n){
        TurretBuild t=(TurretBuild)put(Blocks.duo,x,y,0);
        if(n>0)t.handleStack(ammo,n,null);
        bill.put(t,value(t.block));
    }
    static void make(int level){
        logic.reset();bill.clear();spawned.clear();
        Mathf.rand.setSeed(seed);Rand rand=new Rand(seed);
        Rules r=new Rules();state.rules=r;r.waves=true;r.waveTimer=true;r.canGameOver=false;r.defaultTeam=us;r.waveTeam=Team.crux;
        r.loadout=ItemStack.list();r.fog=false;r.waveSpacing=60000;r.airUseSpawns=k!=1;r.dropZoneRadius=5*tilesize;
        r.attackMode=attack;r.wavesSpawnAtCores=true;
        kind=new UnitType[]{UnitTypes.dagger,UnitTypes.flare,UnitTypes.stell,UnitTypes.risso,UnitTypes.mace,UnitTypes.dagger,UnitTypes.flare,UnitTypes.merui}[k];
        int w=big?512:92,h=big?512:68;cx=w-13;cy=h/2;
        sy=cy+(k==1||k==3?0:k==5||k==6?-16:rand.random(-5,5));
        count=new int[]{6,9,2,4,3,4,6,2}[k]+rand.random(0,1);
        r.spawns=new Seq<>();
        SpawnGroup g=new SpawnGroup(kind);g.unitAmount=count;g.shields=rand.random(0,12);g.shieldScaling=8;g.unitScaling=2;
        r.spawns.add(g);
        SpawnGroup f=new SpawnGroup(UnitTypes.horizon);f.spawn=Point2.pack(9,sy);f.begin=1;f.spacing=2;f.shields=25;f.effect=StatusEffects.overclock;
        if(attack)f.spawn=-1;
        r.spawns.add(f);
        SpawnGroup last=new SpawnGroup(UnitTypes.crawler);last.begin=2;last.end=3;last.unitAmount=2;r.spawns.add(last);
        if(k==4)r.unitHealthMultiplier=1.2f;
        if(k==6)r.blockDamageMultiplier=1.25f;
        world.loadGenerator(w,h,tiles->{
            for(int x=0;x<w;x++)for(int y=0;y<h;y++){
                boolean sea=k==3&&Math.abs(y-cy)<=2&&x<cx-1;
                boolean rock=k!=3&&x>16&&x<cx-35&&rand.chance(.08);
                Tile t=new Tile(x,y,sea?Blocks.water:Blocks.stone,Blocks.air,rock?Blocks.stoneWall:Blocks.air);
                tiles.set(x,y,t);
            }
            tiles.get(cx,cy).setBlock(Blocks.coreShard,us,0);
            if(attack)tiles.get(9,sy).setBlock(Blocks.coreShard,Team.crux,0);
            else{
                tiles.get(9,sy).setOverlayQuiet(Blocks.spawn);
                if(k==5||k==6||big)tiles.get(9,cy+16).setOverlayQuiet(Blocks.spawn);
            }
        });
        state.rules=r;logic.play();r.canGameOver=false;
        bill.put(us.core(),value(us.core().block));
        int n=big?160:new int[]{2,6,8,9,15}[level];
        Item item=level==3||level==4?Items.graphite:Items.copper;
        int q=new int[]{0,1,12,7,7}[level];
        for(int j=0;j<n;j++){
            int x=cx-7-3*((j/2)%8),y=cy+(j%2==0?-1:1)*(4+rand.random(0,2)+(j/16)*3);
            if(world.tile(x,y).block()==Blocks.air)turret(x,y,item,q);
        }
        ticks(20);
    }
    static final ArrayList<Double> times=new ArrayList<>();
    static Waves.Forecast predict(int n){
        // Sparse time advance is confined to the harness. No engine ticks during forecasting.
        double saved=state.tick;
        for(int j=0;j<12000;j++){
            state.tick=saved+j;long started=System.nanoTime();
            var f=Waves.look(us,n);
            times.add((System.nanoTime()-started)/1e6);
            if(f.waves().size==n){state.tick=saved;return f;}
        }
        throw new IllegalStateException("forecast unfinished");
    }
    static void truth(){
        make(2);var f=predict(5);
        if(attack&&!Float.isNaN(f.waves().first().holdChance()))throw new AssertionError("unseen");
        for(var v:f.waves()){
            spawned.clear();
            IntSet actualGround=new IntSet();spawner.eachGroundSpawn((x,y)->actualGround.add(Point2.pack(x,y)));
            logic.runWave();
            Seq<Unit> unmatched=spawned.copy();
            int errors=v.number()!=state.wave-1?1:0,expected=0;
            StringBuilder desc=new StringBuilder();
            for(var s:v.squads()){
                desc.append(s.type().name).append("*").append(s.count()).append("@").append(s.fromX()).append(",").append(s.fromY()).append("+").append(s.shield()).append(" ");
                expected+=s.count();if(!s.type().flying&&!actualGround.contains(Point2.pack(s.fromX(),s.fromY())))errors++;
                for(int j=0;j<s.count();j++){
                    var u=unmatched.find(z->z.type==s.type()&&Math.abs(z.shield-s.shield())<.001f&&
                        (s.effect()==null?z.getDuration(StatusEffects.overclock)==0:z.getDuration(s.effect())>0)&&
                        Mathf.dst(z.x/tilesize,z.y/tilesize,s.fromX(),s.fromY())<=(z.type.flying?.72f:attack?2.72f:2.01f));
                    if(u==null){
                        if(!unmatched.isEmpty())System.out.println("bad "+unmatched.first().type+" at "+unmatched.first().x/tilesize+","+unmatched.first().y/tilesize+" shield "+unmatched.first().shield);
                        errors++;
                    }else unmatched.remove(u);
                }
            }
            errors+=unmatched.size;
            System.out.println("ROW "+String.join("\t","spawn",""+k,""+seed,""+attack,""+v.number(),""+expected,""+spawned.size,""+errors,desc.toString()));
            for(Unit u:spawned)u.remove();
        }
    }
    static Seq<String> fixes(Waves.Wave wave){
        Seq<String> list=new Seq<>();
        for(var l:wave.lanes())for(String s:l.cheapestFix().split("[|]"))if(s.startsWith("duo/"))list.add(s);
        return list;
    }
    static void battle(int level,String variant,Seq<String> plan){
        make(level);
        int n=variant.equals("half")?plan.size/2:plan.size;
        for(int i=0;i<n;i++){
            String[] parts=plan.get(i).split("[/@,]");
            int x=Integer.parseInt(parts[3]),y=Integer.parseInt(parts[4]);
            if(!Build.validPlace(Blocks.duo,us,x,y,0))throw new AssertionError("bad site "+plan.get(i));
            turret(x,y,content.item(parts[1]),Integer.parseInt(parts[2]));
        }
        ticks(5);
        var f=predict(1).waves().first();
        float baseline=Waves.reference(0),model=Waves.model(0);
        StringBuilder details=new StringBuilder();
        for(var l:f.lanes())details.append(Math.round(l.need())).append("/").append(Math.round(l.have())).append(" ").append(l.cheapestFix()).append(" ");
        int before=state.wave;logic.runWave();
        if(spawned.isEmpty()||state.wave!=before+1)throw new AssertionError("no enemies");
        int elapsed=0;
        while(elapsed<5400&&us.core()!=null&&spawned.contains(Unit::isAdded)){ticks(10);elapsed+=10;}
        int survived=us.core()!=null?1:0;
        float lost=0;for(var e:bill.entrySet())if(!e.getKey().isValid())lost+=e.getValue();
        System.out.println("ROW "+String.join("\t","battle",""+k,""+seed,kind.name,""+level,variant,""+n,""+baseline,""+model,
            ""+f.holdChance(),""+survived,""+elapsed,""+f.expectedLoss(),""+lost,""+spawned.count(Unit::isAdded),details.toString()));
        System.out.flush();
        if(variant.equals("start")&&survived==0){
            var extra=fixes(f);
            if(extra.size>0){battle(level,"full",extra);battle(level,"half",extra);}
        }
    }
    static void run(String[] args){
        Events.on(EventType.UnitSpawnEvent.class,e->spawned.add(e.unit));
        k=Integer.parseInt(args[0]);seed=Integer.parseInt(args[1]);
        if(args[2].equals("speed")){
            make(4);predict(5);big=true;
            for(int i=0;i<3;i++){
                seed++;make(4);times.clear();predict(5);Collections.sort(times);
                System.out.println("ROW speed\t"+k+"\t"+seed+"\t"+times.size()+"\t"+times.get(times.size()/2)+"\t"+times.get(times.size()-1));
            }
        }else{
            truth();
            for(int l=0;l<5;l++)battle(l,"start",new Seq<>());
            if(k==0){attack=true;truth();}
        }
    }
}
