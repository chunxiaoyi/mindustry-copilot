package claudectl;

import arc.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.distribution.Conveyor.*;
import mindustry.world.blocks.production.Drill.*;
import mindustry.type.*;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import static mindustry.Vars.*;

class Solo extends Lab{
    static int w,h,cx,cy,x1,y1,x2,y2,ox,oy,seed,mode,t,orders,spent,cut=-1,first=-1,second=-1;
    static Building home;
    static Unit bot;
    static Player human;
    static Vec2 dest;
    static final Seq<Unit> foes=new Seq<>();
    static final Seq<String> ore=new Seq<>(),rocks=new Seq<>();
    static String change="pending",costs;
    static SpawnGroup next;
    static Random draw;
    static final int disaster=4300,end=7400;
    static final Seq<Block> legal=new Seq<>();
    static String xy(int x,int y){return "["+x+","+y+"]";}
    static int price(Block b){
        int n=0;for(ItemStack a:b.requirements)if(a.item==Items.copper)n+=a.amount;return n;
    }
    static void setup(String data,int s,int m){
        Scanner meta=new Scanner(data);
        w=meta.nextInt();h=meta.nextInt();cx=meta.nextInt();cy=meta.nextInt();x1=meta.nextInt();y1=meta.nextInt();
        x2=meta.nextInt();y2=meta.nextInt();ox=meta.nextInt();oy=meta.nextInt();
        int rockPct=meta.nextInt(),mapSeed=meta.nextInt();seed=s;mode=m;
        Mathf.rand.setSeed(s);draw=new Random(s);Random layout=new Random(mapSeed);
        logic.reset();Rules r=new Rules();r.waves=r.waveTimer=true;r.canGameOver=false;r.fog=false;
        r.loadout=ItemStack.list();r.defaultTeam=us;r.waveTeam=Team.crux;
        r.initialWaveSpacing=2800;r.waveSpacing=2600;r.dropZoneRadius=tilesize*5;
        r.spawns=new Seq<>();SpawnGroup a=new SpawnGroup(UnitTypes.dagger);
        a.spawn=Point2.pack(x1,y1);a.end=0;
        next=new SpawnGroup(UnitTypes.dagger);next.spawn=a.spawn;next.begin=1;next.end=1;next.shields=20;
        r.spawns.add(a);r.spawns.add(next);state.rules=r;
        world.loadGenerator(w,h,tiles->{
            for(int x=0;x<w;x++)for(int y=0;y<h;y++){
                boolean patch=(x==cx&&y==cy+3)||(x>=ox&&x<=ox+1&&y>=oy&&y<=oy+1);
                boolean rock=Mathf.dst(x,y,cx,cy)>13&&Mathf.dst(x,y,x1,y1)>4&&Mathf.dst(x,y,x2,y2)>4&&layout.nextInt(100)<rockPct;
                Tile z=new Tile(x,y,Blocks.stone,Blocks.air,rock?Blocks.stoneWall:Blocks.air);tiles.set(x,y,z);
                if(rock)rocks.add(xy(x,y));
                if(patch){z.setOverlayQuiet(Blocks.oreCopper);ore.add(xy(x,y));}
            }
            tiles.get(cx,cy).setBlock(Blocks.coreShard,us,0);
            tiles.get(x1,y1).setOverlayQuiet(Blocks.spawn);tiles.get(x2,y2).setOverlayQuiet(Blocks.spawn);
        });
        state.rules=r;logic.play();r.canGameOver=false;home=us.core();home.items.clear();
        bot=UnitTypes.alpha.spawn(us,home.x,home.y);
        human=Player.create();human.name="exam";human.team(us);human.unit(bot);
        bot.controller(new AIController(){public void updateUnit(){
            if(dest==null)return;
            if(bot.within(dest,4)){dest=null;return;}
            bot.moveAt(new Vec2(dest).sub(bot).limit(bot.speed()));
        }});bot.updateBuilding=true;
        Events.on(EventType.UnitSpawnEvent.class,e->{
            if(e.unit.team==Team.crux){foes.add(e.unit);if(first<0)first=t;else second=t;}
        });
        Events.on(EventType.BlockBuildEndEvent.class,e->{
            if(e.team==us&&!e.breaking&&e.tile!=null)spent+=price(e.tile.block());
        });
        legal.add(Blocks.conveyor,Blocks.mechanicalDrill,Blocks.duo,Blocks.copperWall);
        Seq<String> prices=new Seq<>();for(Block b:legal)prices.add("\""+b.name+"\":"+price(b));
        costs="{"+prices.toString(",")+"}";
        if(home.items.total()!=0||bot.stack.amount>0)throw new AssertionError();
    }
    static String observation(){
        Seq<String> b=new Seq<>(),e=new Seq<>();
        for(Building z:us.data().buildings)if(z.isValid()&&z!=home)
            b.add("[\""+z.block.name+"\","+z.tileX()+","+z.tileY()+","+z.rotation+","+(z instanceof TurretBuild a?a.totalAmmo:0)+"]");
        for(Unit u:foes)if(u.isAdded())e.add("["+u.tileX()+","+u.tileY()+","+u.health+","+u.shield+"]");
        return "{\"tick\":"+t+",\"map\":"+xy(w,h)+",\"core\":["+cx+","+cy+","+home.items.get(Items.copper)+","+home.health+
          "],\"unit\":"+xy(bot.tileX(),bot.tileY())+",\"carried\":"+bot.stack.amount+",\"queued\":"+bot.plans.size+
          ",\"ore\":"+ore+",\"rocks\":"+(t==0?rocks:"[]")+",\"costs\":"+costs+",\"change\":\""+change+
          "\",\"wave\":"+state.wave+",\"countdown\":"+state.wavetime+",\"approach\":"+xy(Point2.x(next.spawn),Point2.y(next.spawn))+
          ",\"buildings\":"+b+",\"enemies\":"+e+"}";
    }
    static void action(String line){
        if(line==null||line.length()>180)throw new IllegalArgumentException("missing or oversized action");
        String[] p=line.trim().split("\\s+");
        if(p[0].equals("wait"))return;
        if(p[0].equals("stop")){bot.mineTile=null;dest=null;return;}
        if(p[0].equals("cancel")){bot.plans.clear();return;}
        boolean build=p[0].equals("build");int i=build?2:1;
        int x=Integer.parseInt(p[i]),y=Integer.parseInt(p[i+1]);Tile z=world.tile(x,y);
        if(z==null)return;
        Building b=z.build;
        switch(p[0]){
            case "mine"->{if(bot.validMine(z))bot.mineTile=z;}
            case "move"->dest=new Vec2(z.worldx(),z.worldy());
            case "build"->{
                Block k=legal.find(v->v.name.equals(p[1]));int r=Integer.parseInt(p[4]);
                if(k==null||r<0||r>3||bot.plans.size>=16||!Build.validPlace(k,us,x,y,r))return;
                bot.addBuild(new BuildPlan(x,y,r,k));orders++;
            }
            case "break"->{if(b!=null&&b.team==us&&b!=home&&Build.validBreak(us,x,y)&&bot.plans.size<16)bot.addBuild(new BuildPlan(x,y));}
            case "take","put"->{
                if(b==null||b.team!=us||!bot.within(b,itemTransferRange))return;
                human.set(bot.x,bot.y);
                if(p[0].equals("take")&&b.items!=null&&b.items.get(Items.copper)>0)
                    Call.requestItem(human,b,Items.copper,Math.min(bot.maxAccepted(Items.copper),Math.max(0,Integer.parseInt(p[3]))));
                if(p[0].equals("put")&&bot.stack.amount>0&&b.acceptStack(Items.copper,bot.stack.amount,bot)>0)
                    Call.transferInventory(human,b);
            }
            default->throw new IllegalArgumentException("unknown action");
        }
    }
    // A continuous path is measured from any copper drill through correctly directed belts.
    static Seq<Building> feed(TurretBuild target){
        for(Building root:us.data().buildings)if(root instanceof DrillBuild d&&d.dominantItem==Items.copper&&d.isValid()){
            for(Building start:d.proximity){
                Building q=start;Seq<Building> chain=new Seq<>();chain.add(root);
                while(q!=null&&q.team==us&&q.isValid()&&!chain.contains(q)){
                    if(q==target)return chain;
                    if(!(q instanceof ConveyorBuild))break;
                    chain.add(q);q=q.nearby(q.rotation);
                }
            }
        }
        return null;
    }
    static void change(){
        Seq<Building> choices=new Seq<>();
        for(Building b:us.data().buildings)if(b instanceof TurretBuild a){
            Seq<Building> chain=feed(a);
            if(chain!=null)for(Building z:chain)if(z instanceof ConveyorBuild)choices.addUnique(z);
        }
        boolean cutNow=mode<0?draw.nextBoolean():mode==1;
        if(cutNow&&choices.size>0){
            Building z=choices.get(draw.nextInt(choices.size));
            cut=z.pos();z.tile.setAir();change="cut";
        }else{
            next.spawn=Point2.pack(x2,y2);change="turn";
        }
    }
    // After combat only: remove stored ammunition and material in transit. No more commands.
    static int prove(){
        Seq<TurretBuild> targets=new Seq<>();
        for(Building b:us.data().buildings){
            if(b instanceof TurretBuild a&&feed(a)!=null){targets.add(a);a.ammo.clear();a.totalAmmo=0;}
            if(b instanceof ConveyorBuild c){c.len=0;c.items.clear();c.noSleep();}
            if(b instanceof DrillBuild d){d.items.clear();d.noSleep();}
        }
        if(targets.isEmpty())return 0;
        bot.plans.clear();bot.mineTile=null;dest=null;
        ticks(900);
        int n=0;
        for(TurretBuild a:targets)if(a.isValid()&&feed(a)!=null)n+=a.totalAmmo;
        return n;
    }
    static void run(String[] args)throws Exception{
        setup(args[0],Integer.parseInt(args[1]),Integer.parseInt(args[2]));
        Process child=new ProcessBuilder(args[3],"-I","-B","-u",args[4]).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        int before=0;
        try(var reader=new BufferedReader(new InputStreamReader(child.getInputStream(),StandardCharsets.UTF_8));
            var writer=new PrintWriter(new OutputStreamWriter(child.getOutputStream(),StandardCharsets.UTF_8),true)){
            for(t=0;t<end&&home.isValid()&&bot.isValid();t++){
                if(t==disaster)change();
                if(t%15==0){writer.println(observation());action(reader.readLine());}
                ticks(1);
                if(t==2750)for(Building b:us.data().buildings)if(b instanceof TurretBuild a)before+=a.totalAmmo;
                if(second>=0)state.rules.waveTimer=false;
            }
        }finally{child.destroy();}
        boolean alive=home.isValid()&&bot.isValid();
        int killed=foes.count(u->u.dead());
        int refill=alive&&killed==2?prove():0;
        boolean pass=alive&&foes.size==2&&killed==2&&spent>0&&refill>0&&second>disaster;
        System.out.println("RESULT {\"pass\":"+pass+",\"change\":\""+change+"\",\"waves\":["+first+","+second+"],\"killed\":"+killed+
            ",\"coreHP\":"+home.health+",\"spentCopper\":"+spent+",\"ammoBeforeFirst\":"+before+",\"freshAmmo\":"+refill+
            ",\"orders\":"+orders+",\"lastTick\":"+t+"}");
    }
}
