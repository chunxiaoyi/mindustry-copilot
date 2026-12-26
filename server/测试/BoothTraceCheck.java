package claudectl;

import arc.*;
import arc.files.Fi;
import mindustry.content.*;
import mindustry.core.GameState;
import mindustry.game.EventType.Trigger;
import mindustry.gen.*;
import mindustry.net.NetConnection;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipFile;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** Run with DepotCheck in an isolated v160.9 headless folder and -Dclaudectl.booth=true.
 * Optional argument: a read-only copy of the watch report #02 save. */
public class BoothTraceCheck{
    public static void main(String[] args){
        start(()->{
            try{ check(args); }
            catch(Exception e){ throw new AssertionError(e); }
        });
    }

    static void check(String[] args) throws Exception{
        yard();
        Booth.init();
        var field=Booth.class.getDeclaredField("trace");
        field.setAccessible(true);
        BoothTrace trace=(BoothTrace)field.get(null);
        if(!Booth.on){
            expect(trace==null,"no sampling in benchmarks");
            return;
        }
        String match=trace.match();
        world.tile(50,40).setBlock(Blocks.titaniumWallLarge,us,0);
        world.tile(46,40).setBlock(Blocks.duo,us,0);
        world.tile(46,42).setBlock(Blocks.powerNode,us,0);
        var wall=world.build(50,40);
        var gun=world.build(46,40);
        gun.handleItem(us.core(),Items.copper);
        var enemy=UnitTypes.dagger.spawn(state.rules.waveTeam,60*tilesize,40*tilesize);
        var shot=((ItemTurret)Blocks.duo).ammoTypes.get(Items.copper).create(enemy,enemy.team,52*tilesize,40*tilesize,180);
        for(int sec=0;sec<=36;sec++){
            state.tick=sec*60;
            enemy.set((70-sec/2)*tilesize,40*tilesize);
            if(sec==1 || sec==10 || sec==12) wall.damage(shot,enemy.team,25);
            Events.fire(Trigger.afterGameUpdate);
            Events.fire(Trigger.afterGameUpdate);
        }
        String log=trace.report(50,40);
        expect(log.contains("ticks 360..2160") && !log.contains("\nt300 ") && log.lines().filter(s->s.matches("t[0-9]+ w.*")).count()==31,"30 seconds, once per game second");
        expect(log.contains("damage (near) t600 titanium-wall-large@50,40") && log.contains("from dagger@65,40"),"first actual damage in window");
        expect(log.contains("#1-dagger@67,40") && log.contains("#1-dagger@52,40"),"linked track");
        expect(log.contains("duo@46,40:copper/") && log.contains("P @46,42:") && log.contains("B 0/1"),"ammo, grid and rounds");
        state.set(GameState.State.paused);
        Events.fire(Trigger.afterGameUpdate);
        expect(trace.report(50,40).equals(log),"pause");
        state.set(GameState.State.playing);
        for(int n=0;n<240;n++) UnitTypes.dagger.spawn(enemy.team,60*tilesize,40*tilesize);
        state.tick+=60;
        Events.fire(Trigger.afterGameUpdate);
        expect(trace.report(50,40).contains("partial:") && trace.report(50,40).length()<=64000,"bounded");
        yard();
        expect(!match.equals(trace.match()) && !trace.report(50,40).contains("dagger"),"new match, no previous enemies");
        System.out.println("window, first hit, turret, grid, bullet, pause, overflow and map reset passed");
        if(args.length>0) capture(trace,args[0]);
    }

    static void capture(BoothTrace trace,String path) throws Exception{
        logic.reset();
        mindustry.io.SaveIO.load(new Fi(path));
        state.set(GameState.State.playing);
        seat();
        Neck.reset();
        Neck.all(us.core());
        SeaLanes.survey(us.core());
        trace.sample();
        expect(BoothTrace.risk(253,208).contains("岸边海防预留区"),"reserve the actual marked shore");
        var out=Core.settings.getDataDirectory().child("trace-test");
        System.setProperty("claudectl.bugs",out.absolutePath());
        System.setProperty("watch.edition","协作07");
        if(!Booth.captureEdition("协作08.1").equals("协作08.1-")) throw new AssertionError("minor edition lost");
        var guest=Player.create();
        guest.name="TEST_PRIVATE_NAME";
        guest.con=new NetConnection("TEST_PRIVATE_ADDRESS"){
            public void send(Object packet,boolean reliable){}
            public void close(){}
        };
        var shoot=Booth.class.getDeclaredMethod("shoot",Player.class,float.class,float.class,String.class);
        var close=Booth.class.getDeclaredMethod("close",String.class);
        var pack=Booth.class.getDeclaredMethod("pack",Fi.class,String.class);
        shoot.setAccessible(true);
        close.setAccessible(true);
        pack.setAccessible(true);
        shoot.invoke(null,guest,253f*tilesize,208f*tilesize,null);
        expect("true".equals(System.getProperty("watch.annotating")),"P pauses for the note");
        close.invoke(null,"一条反馈");
        var note=out.list(f->f.getName().endsWith(".txt"))[0];
        out.child("01.png").writeString("screenshot placeholder");
        pack.invoke(null,note,"01");
        try(ZipFile zip=new ZipFile(out.child(note.nameWithoutExtension()+".zip").file())){
            expect(zip.size()==3 && zip.getEntry(note.nameWithoutExtension()+".png")!=null
                && zip.getEntry(note.nameWithoutExtension()+".msav")!=null,"original three files");
            String text=new String(zip.getInputStream(zip.getEntry(note.name())).readAllBytes(),StandardCharsets.UTF_8);
            expect(text.startsWith("一条反馈") && text.contains("== trace\nmatch "+trace.match())
                && text.contains("== diary") && text.contains("岸边海防预留区") && !text.contains("TEST_PRIVATE_"),"anonymous embedded trace");
            System.out.println("P, single sentence and ZIP passed, "+BoothTrace.risk(253,208));
        }
    }
}
