import arc.*;
import arc.backend.headless.HeadlessApplication;
import arc.files.Fi;
import arc.math.Mathf;
import arc.util.Time;
import industry.*;
import java.util.*;
import java.nio.file.Files;
import java.nio.file.Path;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.core.*;
import mindustry.core.GameState.State;
import mindustry.game.EventType.*;
import mindustry.game.Gamemode;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.io.MapIO;
import mindustry.net.*;
import mindustry.net.Administration.Config;
import mindustry.world.Tile;
import static mindustry.Vars.*;

/** One authoritative world. Web reads snapshots, only a native spectator can start the first round. */
public final class SpectatorHost implements ApplicationListener {
    static boolean smoke;
    static final MemoryTransport memory=new MemoryTransport();
    static int port, webPort, originalSeats;
    static long seed, physics;
    static String version;
    record Fixture(int number,String sha,boolean special,String name) {}
    final Map<Integer,Fixture> maps=new LinkedHashMap<>();
    final Map<Player,Integer> mapPages=new IdentityHashMap<>();
    static final int pageSize=8;
    int picker;
    final List<Player> pilots=new ArrayList<>();
    final LinkedHashSet<Player> guests=new LinkedHashSet<>();
    final List<Tile> blasts=new ArrayList<>(), factories=new ArrayList<>();
    final ArrayDeque<String> orders=new ArrayDeque<>();
    final LiveDesk desk=new LiveDesk();
    final WatchNotes notes=new WatchNotes();
    private Net localRoster;
    private static final int[] gears={0,1,2,3,4,6,8,10,12,16,32,64};
    Swarm swarm;
    int slot, round, frames, pending=-1, completed, lastFinish=-1, speed, target=-1;
    int requested, rewind=-1, seats, goal, lastPulse;
    long sampleTime, sampleTick;
    double actual;
    boolean joinedOnce, auto;
    String latest="等待开工";
    public static void main(String[] args) {
        smoke=args[0].equals("smoke");
        check(smoke || args[0].equals("host"),"mode");
        port=Integer.parseInt(args[1]);originalSeats=Integer.parseInt(args[3]);
        seed=Long.parseLong(args[4]);webPort=Integer.parseInt(args[5]);version=args[6];physics=Long.parseLong(args[7]);
        check(port>0 && port<=65535 && originalSeats>=1 && originalSeats<=28,"invalid configuration");
        platform=new Platform(){};
        net=new Net(smoke ? memory : new LocalWatch());
        var app=new SpectatorHost();
        app.slot=Integer.parseInt(args[2]);
        new HeadlessApplication(app,smoke?0f:1f/60f,t->{t.printStackTrace();System.exit(1);});
    }
    static void check(boolean b,String why){if(!b)throw new IllegalStateException(why);}
    public void init(){
        try {
            Core.settings.setDataDirectory(Core.files.local("config"));
            Core.settings.setAutosave(false);
            headless=true;loadLocales=false;
            Vars.loadSettings();Vars.init();UI.loadColors();mindustry.ui.Fonts.loadContentIconsHeadless();
            content.createBaseContent();mods.loadScripts();content.createModContent();
            content.init();mods.loadModPatches();bases.load();
            logic=new Logic();netServer=new NetServer();
            Config.port.set(port);netServer.admins.setPlayerLimit(30);
            Time.setDeltaProvider(()->1f);
            Core.graphics=new arc.mock.MockGraphics(){
                @Override public float getDeltaTime(){return 1f/60f;}
                @Override public int getFramesPerSecond(){return 60;}
            };
            for(String line:Files.readAllLines(Path.of("../maps.tsv"))){
                String[] f=line.split("\t",4);
                int n=Integer.parseInt(f[0]);
                check(maps.put(n,new Fixture(n,f[1],f[2].equals("1"),f[3]))==null,"duplicate slot");
            }
            Events.run(Trigger.beforeGameUpdate,()->swarm.tick(Map.of()));
            Events.run(Trigger.afterGameUpdate,()->swarm.settle());
            Events.on(BlockBuildEndEvent.class,e->{
                if(!e.breaking && e.unit!=null && pilots.contains(e.unit.getPlayer())){
                    completed++;lastFinish=(int)state.tick;
                    if(e.tile.block()==Blocks.blastDrill)blasts.add(e.tile);
                    if(LiveDesk.product(e.tile.block())!=null)factories.add(e.tile);
                }
            });
            registerViewers();
            Events.fire(new ServerLoadEvent());
            load(slot);
            net.host(port);
            if(!smoke)desk.listen(this);
            System.out.println("READY "+(smoke?"memory":"127.0.0.1:"+port+" web=127.0.0.1:"+webPort)
                +" slot="+slot+" paused="+state.isPaused()+" tick="+state.tick+" maps="+maps.size()+" game="+version);
        }catch(Exception e){throw new RuntimeException(e);}
    }
    // Same per-layer seed as LibraryTrial. Re-simulation is not a saved replay.
    private void seedPhysics() throws ReflectiveOperationException {
        if(physics<0)return;
        var field=mindustry.async.PhysicsProcess.class.getDeclaredField("physics");
        field.setAccessible(true);
        var layers=(Object[])field.get(unitPhysics);
        check(layers.length==mindustry.async.PhysicsProcess.layers && layers.length>0,"physics layers");
        for(int i=0;i<layers.length;i++){
            var random=layers[i].getClass().getDeclaredField("rand");
            random.setAccessible(true);
            ((arc.math.Rand)random.get(layers[i])).setSeed(physics+i);
        }
    }
    private void load(int n) throws Exception {
        Fixture m=maps.get(n);
        var file=new Fi("../maps/"+n+".msav");
        check(HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes())).equals(m.sha),"fixture");
        var reload=new WorldReloader();
        if(round>0){
            notes.finish(this,"");
            swarm.stop();
            for(Player p:pilots)OfflineCrew.release(p);
            pilots.clear();
            // Only real players may be retained by the engine for world re-send.
            reload.begin();
        }else logic.reset();
        round++;slot=n;completed=lastPulse=0;lastFinish=-1;speed=0;target=-1;pending=-1;auto=false;
        requested=0;goal=seats=originalSeats;joinedOnce=false;
        actual=0;sampleTime=System.nanoTime();sampleTick=0;
        blasts.clear();factories.clear();orders.clear();mapPages.clear();latest="等待开工";
        Config.serverName.set("工业观战 · "+slot+" · 仅观战");
        Mathf.rand.setSeed(seed);
        var map=MapIO.createMap(file,true);
        world.loadMap(map,map.applyRules(Gamemode.survival));
        var r=state.rules=map.applyRules(Gamemode.survival);
        logic.play();seedPhysics();
        Team t=r.defaultTeam;
        check(!world.isInvalidMap() && state.map==map && t.cores().size>0 && t.cores().allMatch(b->b.items==t.core().items)
            && !r.attackMode && !r.waves && !r.waveTimer && !r.waveSending && !r.canGameOver && !r.pvp
            && r.disableWorldProcessors && !r.objectives.any() && !r.isInfiniteResources(t) && !r.instantBuild
            && !t.rules().cheat && !t.rules().fillItems && r.buildCostMultiplier>0 && state.tick==0
            && !Groups.unit.contains(u->u.team!=t && u.team!=Team.derelict)
            && !Groups.build.contains(b->b.team!=t && b.team!=Team.derelict),"world");
        state.set(State.paused);
        int initial=Groups.unit.size();
        grow(seats);
        check(Groups.player.size()==seats && Groups.unit.size()==initial+seats,"roster");
        swarm=new Swarm(List.copyOf(pilots),tile->Access.OPEN,this::record);
        if(round>1){
            for(Player p:guests)seat(p);
            reload.end();
            for(Player p:guests)seat(p);
        }
        desk.reset(this);
        System.out.println("ROUND "+round+" slot="+n+" sha="+m.sha+" seed="+seed+" physics="+physics
            +" seats="+seats+" tick="+state.tick+" cores="+t.cores().size+" stock="+t.core().items);
    }
    // Only the game thread commissions new in-process helpers. No client obtains
    // an owner, an admin flag, or a unit. Restore the real transport before sync.
    private void grow(int total){
        check(player==null && !net.client(),"dedicated watcher required");
        var live=net;
        if(live.active()){
            if(localRoster==null)localRoster=new Net(new MemoryTransport());
            net=localRoster;
        }
        player=Player.create();player.team(state.rules.defaultTeam);player.name="local host";player.add();
        try {
            while(pilots.size()<total)pilots.add(OfflineCrew.spawn(player,pilots.size()+1));
        }finally{player.remove();player=null;net=live;}
    }
    private void resize(){
        int wanted=Math.max(1,Math.min(auto?29:goal,29-guests.size()));
        if(wanted==seats)return;
        if(wanted>seats)grow(wanted);
        swarm.resize(List.copyOf(pilots.subList(0,wanted)));
        while(pilots.size()>wanted)OfflineCrew.release(pilots.remove(pilots.size()-1));
        seats=wanted;
        System.out.println("RESIZE round="+round+" tick="+state.tick+" seats="+seats+" auto="+auto);
        Call.sendMessage("[accent]本局蜂群 "+seats+" 台"+(auto?" · 自动":""));
    }
    void record(String msg){
        System.out.println("AI "+(long)state.tick+" "+msg);
        if(msg.contains(" mine item=") || msg.contains(" factory order=")){
            String text=(long)(state.tick/60)+"s "+msg.split(" (?:bill|estimate|receiver)=")[0];
            if(msg.contains(" factory order="))latest=text;
            if(orders.size()>=12)orders.removeFirst();
            orders.addLast(text);
        }
    }
    int next(){
        var ids=new ArrayList<>(maps.keySet());
        return ids.get((ids.indexOf(slot)+1)%ids.size());
    }
    private int pages(){return (maps.size()+pageSize-1)/pageSize;}
    private void pickMap(Player p,int page){
        var list=new ArrayList<>(maps.values());
        int start=page*pageSize,end=Math.min(list.size(),start+pageSize);
        String[][] options=new String[end-start+1][];
        for(int i=start;i<end;i++){
            Fixture m=list.get(i);
            String label=m.name.codePointCount(0,m.name.length())>28?
                    m.name.substring(0,m.name.offsetByCodePoints(0,27))+"…":m.name;
            options[i-start]=new String[]{(m.number==slot?"[accent]当前 · ":"")+
                    m.number+(m.special?" *  ":"   ")+label};
        }
        options[end-start]=new String[]{"上一页","关闭","下一页"};
        mapPages.put(p,page);
        Call.menu(p.con,picker,"工业观战 · 选图   "+(page+1)+" / "+pages(),
            "点击编号从头开局，重置蜂群人数。星号表示特殊机制图。\n也可以输入 /map 编号 直接切图。",options);
    }
    private void selected(Player p,int choice){
        Integer page=mapPages.remove(p);
        if(page==null || !guests.contains(p) || choice<0)return;
        int start=page*pageSize,count=Math.min(pageSize,maps.size()-start);
        if(choice<count){
            int n=new ArrayList<>(maps.keySet()).get(start+choice);
            p.sendMessage(control("map "+n));
        }else if(choice==count || choice==count+2){
            pickMap(p,Math.floorMod(page+(choice==count?-1:1),pages()));
        }
    }
    private void registerViewers(){
        Events.on(PlayerConnectionConfirmed.class,e->{
            var p=e.player;
            if(p.con==null || pilots.contains(p))return;
            // Fires on first join and after WorldReloader, even if hasConnected was set.
            p.team(Team.derelict);p.deathTimer=-1e12f;
            guests.add(p);
            Core.app.post(()->{
                if(!guests.contains(p))return;
                seat(p);
                var core=state.rules.defaultTeam.core();
                Call.setCameraPosition(p.con,core.x,core.y);
                if(!joinedOnce){
                    pending=180;joinedOnce=true;
                }
                p.sendMessage("[accent]第 "+round+" 局 · "+slot+" 号 · 仅观战 · WASD 移动，滚轮缩放。"+
                    (pending>0?"3 秒后开工。":state.isPaused()?"输入 /speed 1 继续。":"")+
                    "\n[lightgray]/map 选图 · /map 编号 切图 · /again 重开 · /next 下一张 · /speed 0 暂停 · /swarm 查进度"+
                    "\n[lightgray]/factory 看工厂 · /drill 爆钻 · /core 回家 · P 标记反馈 · /help 帮助");
                System.out.println("VIEWER join tick="+state.tick+" dead="+p.dead()+" admin="+p.admin);
            });
        });
        Events.on(PlayerLeave.class,e->{
            mapPages.remove(e.player);
            if(notes.author==e.player)notes.finish(this,"");
            if(guests.remove(e.player) && guests.isEmpty()){
                gear(0);rewind=-1;
                System.out.println("EMPTY paused tick="+state.tick+" pilots="+count());
            }
        });
        netServer.admins.addActionFilter(a->{
            if(a.player==null || !guests.contains(a.player))return true;
            if(a.type!=Administration.ActionType.pingLocation)return false;
            Player p=a.player; float x=a.pingX,y=a.pingY; String text=a.pingText;
            int current=round;
            Core.app.post(()->{if(round==current && guests.contains(p))notes.begin(this,p,x,y,text);});
            return true;
        });
        netServer.admins.addChatFilter((p,t)->{
            if(notes.author==p){notes.finish(this,t);return null;}
            if(guests.contains(p) && t.trim().matches("[+]{1,3}|[-]{1,3}")){
                p.sendMessage(control("speed "+t.trim()));return null;
            }
            return t;
        });
        var cmd=netServer.clientCommands;
        cmd.<Player>register("bug","[text...]","保存现场并留言",(a,p)->{
            String s=a.length>0?a[0]:"";
            if(notes.author==p)notes.finish(this,s);
            else notes.begin(this,p,p.con.viewX,p.con.viewY,s);
        });
        picker=mindustry.ui.Menus.registerMenu(this::selected);
        cmd.<Player>register("map","[number]","打开选图菜单，或直接输入编号切图",(a,p)->{
            if(!guests.contains(p))return;
            if(a.length==0)pickMap(p,new ArrayList<>(maps.keySet()).indexOf(slot)/pageSize);
            else p.sendMessage(control("map "+a[0]));
        });
        cmd.<Player>register("maps","[page]","查看无敌军地图，星号为机制图",(a,p)->{
            int page=a.length==0?1:arc.util.Strings.parseInt(a[0],-1);
            int pages=pages();
            if(page<1||page>pages){p.sendMessage("/maps 1 至 "+pages);return;}
            StringBuilder s=new StringBuilder("[accent]/map 编号 · /maps 页码 · "+page+"/"+pages+"[]");
            maps.values().stream().skip((page-1)*pageSize).limit(pageSize).forEach(m->s.append("\n")
                .append(m.number==slot?"> ":"").append(m.number).append(m.special?" * ":"  ").append(m.name));
            p.sendMessage(s.toString());
        });
        for(String[] spec:new String[][]{
            {"again","","同图同种子重开"},{"next","","下一张图"},
            {"speed","[x]","暂停 0、继续 1，最高 64，支持 ++ 和 --"},
            {"swarm","[n]","查进度、设助手数，it 自动留一席"},
            {"to","<seconds>","快进到第几秒，抵达暂停"},{"back","<seconds>","从头重跑到第几秒并暂停"},
            {"why","","最近加工派工和当前库存"}}){
            cmd.<Player>register(spec[0],spec[1],spec[2],(a,p)->{
                if(guests.contains(p))p.sendMessage(control(spec[0]+(a.length==0?"":" "+a[0])));
            });
        }
        cmd.<Player>register("core","","回到核心",(a,p)->{
            var b=state.rules.defaultTeam.core();Call.setCameraPosition(p.con,b.x,b.y);
        });
        cmd.<Player>register("drill","[n]","第 n 台已完工爆钻，默认最新",(a,p)->locate(p,blasts,a,"爆钻"));
        cmd.<Player>register("factory","[n]","第 n 台已完工加工设备，默认最新",(a,p)->locate(p,factories,a,"加工设备"));
        cmd.<Player>register("look","<x> <y>","定位地图格",(a,p)->{
            var b=world.tile(arc.util.Strings.parseInt(a[0],-1),arc.util.Strings.parseInt(a[1],-1));
            if(b!=null)Call.setCameraPosition(p.con,b.worldx(),b.worldy());
        });
    }
    void locate(Player p,List<Tile> list,String[] a,String name){
        int n=a.length==0?list.size():arc.util.Strings.parseInt(a[0],-1);
        if(n<1||n>list.size()){p.sendMessage("本局已完工"+name+" "+list.size()+" 台");return;}
        var b=list.get(n-1);
        Call.setCameraPosition(p.con,b.worldx(),b.worldy());
        p.sendMessage("第 "+n+" 台"+name+" · "+b.block().name+" · "+b.x+", "+b.y);
    }
    void gear(int value){
        pending=-1;target=-1;speed=value;
        state.set(value==0?State.paused:State.playing);
    }
    String control(String line){
        String[] part=line.trim().split(" ",2);
        String arg=part.length==2?part[1]:"";
        int number=arc.util.Strings.parseInt(arg,-1);
        if(guests.isEmpty() || !joinedOnce)return "请先在游戏加入观战";
        if(requested!=0)return "正在切换地图";
        if(notes.author!=null)return "请先完成标记留言";
        switch(part[0]){
            case "again","next","map","back" -> {
                int dest=part[0].equals("map")?number:part[0].equals("next")?next():slot;
                if(!maps.containsKey(dest))return "无此编号，请输入 /map 打开选图菜单";
                if(part[0].equals("back")){
                    if(number<0 || number>86400)return "/back 目标秒数（0–86400）";
                    rewind=number*60;
                }else rewind=-1;
                requested=dest;
                return "重载 "+dest+" 号地图，恢复默认席位";
            }
            case "to" -> {
                if(number<1 || number>86400 || number*60<=state.tick)return "目标应在当前时间之后，向前回看请用 /back 秒数";
                gear(64);target=number*60;return "快进到 "+number+" 秒后暂停";
            }
            case "speed" -> {
                if(arg.matches("[+]{1,3}|[-]{1,3}")){
                    int g=0;
                    while(g<gears.length-1 && gears[g]<speed)g++;
                    if(gears[g]>speed && arg.startsWith("+"))g--;
                    number=gears[Mathf.clamp(g+(arg.startsWith("+")?1:-1)*arg.length(),0,gears.length-1)];
                }
                if(!arg.isEmpty()){
                    if(number<0||number>64)return "/speed 0 至 64";
                    gear(number);
                }
                return "目标 "+speed+"×，近一秒实测 "+arc.util.Strings.fixed((float)actual,1)+"× · 第 "+(int)(state.tick/60)+" 秒";
            }
            case "swarm" -> {
                if(!arg.isEmpty()){
                    if(!arg.equals("it") && (number<1||number>28))return "/swarm 1 至 28 或 /swarm it";
                    auto=arg.equals("it");goal=auto?28:number;
                    return auto?"自动调整，预留一席":"已申请 "+goal+" 台，预留一席";
                }
                return "在岗 "+count()+"，有工位 "+pilots.stream().filter(swarm::busy).count()+
                    "，手采 "+pilots.stream().filter(q->q.unit().mineTile!=null).count()+"，完工 "+completed+
                    "，爆钻 "+blasts.size()+"，加工设备 "+factories.size()+
                    (lastFinish<0?"":"，距上次完工 "+(long)((state.tick-lastFinish)/60)+" 秒");
            }
            case "why" -> {
                var it=state.rules.defaultTeam.core().items;
                return "最近加工派工："+latest+"\n当前硅 "+it.get(mindustry.content.Items.silicon)+
                    "  石墨 "+it.get(mindustry.content.Items.graphite)+"  玻璃 "+it.get(mindustry.content.Items.metaglass)+
                    "  塑钢 "+it.get(mindustry.content.Items.plastanium);
            }
            default -> {return "未知命令";}
        }
    }
    private void seat(Player p){
        if(smoke)check(p.dead(),"viewer acquired a unit");
        if(!p.dead())p.clearUnit();
        p.deathTimer=-1e12f;
        if(p.team()!=state.rules.defaultTeam)p.team(state.rules.defaultTeam);
    }
    private int count(){return Groups.player.count(OfflineCrew::owns);}
    public void update(){
        frames++;
        if(smoke && frames==65){
            check(state.tick==0 && state.isPaused() && completed==0,"premature launch");
            memory.join();
        }
        if(requested!=0){
            try{load(requested);}catch(Exception ex){throw new RuntimeException(ex);}
            if(smoke)for(var c:memory.peers)NetServer.connectConfirm(c.player);
        }
        for(Player p:guests)seat(p);
        if(guests.isEmpty())gear(0);
        if(joinedOnce)resize();
        if(pending>0 && --pending==0){
            if(rewind>=0){
                int until=rewind;rewind=-1;
                gear(until>0?64:0);target=until>0?until:-1;
            }else gear(1);
        }
        long start=System.nanoTime();
        for(int i=0;i<Math.max(1,speed);i++){
            asyncCore.begin();logic.update();netServer.update();asyncCore.end();
            desk.sample();
            if(target>=0 && state.tick>=target){
                gear(0);Call.sendMessage("[accent]已到 "+(int)(state.tick/60)+" 秒，/speed 1 继续");break;
            }
            if(!smoke && System.nanoTime()-start>18_000_000L)break;
        }
        long now=System.nanoTime();
        if(now-sampleTime>=1_000_000_000L){
            actual=(state.tick-sampleTick)*1e9/(60*(now-sampleTime));
            sampleTime=now;sampleTick=(long)state.tick;
        }
        if(smoke)WatchChecks.verify(this);
        if(frames==1 || frames%(guests.isEmpty()?60:15)==0)desk.publish(this);
        if(frames==60 || frames%600==0 || state.tick>=lastPulse+300){
            lastPulse=(int)state.tick;
            var buildings=state.rules.defaultTeam.data().buildings;
            System.out.println("PULSE tick="+state.tick+" paused="+state.isPaused()+" pilots="+count()+
                " viewers="+guests.size()+" withUnit="+guests.stream().filter(p->!p.dead()).count()+
                " complete="+completed+" blast="+blasts.size()+" heat="+buildings.count(b->b.block==Blocks.thermalGenerator)+
                " pumps="+buildings.count(b->b.block==Blocks.mechanicalPump)+" processing="+factories.size()+" round="+round);
        }
        if(frames%60==0 && Files.exists(Path.of("stop.signal"))){
            notes.finish(this,"");desk.stop();net.closeServer();System.exit(0);
        }
    }
}
