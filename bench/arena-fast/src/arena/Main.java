package arena;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.mock.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.mod.*;
import mindustry.net.*;
import mindustry.net.Net;
import mindustry.ui.*;
import mindustry.async.*;

import java.nio.file.*;
import java.util.*;

import static mindustry.Vars.*;

/** java -cp server.jar:build arena.Main 场景 场景… -v 打法,打法 -n 种子数 [-s 起始种子] [-D 名=值] [-shard i/n] [-trace 秒] */
public class Main{
    static List<String> scns = new ArrayList<>(); static List<String> variants = new ArrayList<>(); static int seeds = 5, seed0 = 1, shard = 0, shards = 1;
    static Map<String, String> over = new HashMap<>(); static double trace = 0;

    public static void main(String[] a){
        for(int i = 0; i < a.length; i++){
            switch(a[i]){
                case "-v" -> variants.addAll(Arrays.asList(a[++i].split(",")));
                case "-n" -> seeds = Integer.parseInt(a[++i]);
                case "-s" -> seed0 = Integer.parseInt(a[++i]);
                case "-D" -> { String[] kv = a[++i].split("=", 2); over.put(kv[0], kv[1]); }
                case "-shard" -> { String[] kv = a[++i].split("/"); shard = Integer.parseInt(kv[0]); shards = Integer.parseInt(kv[1]); }
                case "-trace" -> trace = Double.parseDouble(a[++i]);
                default -> scns.add(a[i]);
            }
        }
        if(variants.isEmpty()) variants.add("default");
        Log.level = Log.LogLevel.err;
        Vars.platform = new Platform(){};
        Vars.net = new Net(platform.getNet());
        ApplicationListener app = new ApplicationListener(){
            @Override public void init(){ boot(); }
            @Override public void update(){ loop(); }
        };
        new HeadlessApplication(app, 0f, t -> { t.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); });
    }

    static void boot(){
        Fi dir = new Fi(System.getProperty("arena.data", "/tmp/arena-data-" + ProcessHandle.current().pid()));
        Core.settings.setDataDirectory(dir);
        loadLocales = false; headless = true;
        Vars.loadSettings(); Vars.init();
        UI.loadColors(); Fonts.loadContentIconsHeadless();
        content.createBaseContent(); mods.loadScripts(); content.createModContent(); content.init(); mods.loadModPatches();
        bases.load();
        logic = new Logic(); netServer = new NetServer();
        Time.setDeltaProvider(() -> 1f);
        Core.graphics = new MockGraphics(){ @Override public float getDeltaTime(){ return 1f / 60f; } };
        if(System.getProperty("arena.data") == null) Runtime.getRuntime().addShutdownHook(new Thread(() -> dir.deleteDirectory()));
        jobs();
    }

    static ArrayDeque<Object[]> queue = new ArrayDeque<>();
    static void jobs(){
        int k = 0;
        //同一种子的几种打法挨着跑，分片时整组走
        for(String f : scns) for(int s = seed0; s < seed0 + seeds; s++){
            if(k++ % shards != shard) continue;
            for(String v : variants) queue.add(new Object[]{f, s, v});
        }
    }

    static Battle cur; static long t0;
    static void loop(){
        try{
            if(cur == null){
                Object[] j = queue.poll();
                if(j == null){ System.out.flush(); System.exit(0); }
                //打法名后面可以带 @名=值+名=值，只对这一种打法改场景里 set 的变量，这样同种子的几种弹挨着跑
                Map<String, String> ov = new HashMap<>(over); String vn = (String)j[2]; int at = vn.indexOf('@');
                if(at >= 0){ for(String q : vn.substring(at + 1).split("\\+")){ String[] kv = q.split("=", 2); ov.put(kv[0], kv[1]); } }
                Scenario sc = Scenario.read(Path.of((String)j[0]), ov);
                cur = new Battle(sc, (Integer)j[1], (String)j[2], Policies.get(at >= 0 ? vn.substring(0, at) : vn));
                t0 = System.nanoTime(); tweak(ov.get("tw"));
                cur.setup();
                return;
            }
            if(!cur.advance()){
                if(trace > 0) System.err.println(frame());
                System.out.println(cur.result()); System.out.flush();
                if(System.getenv("ARENA_TIME") != null) System.err.printf("%.2fs%n", (System.nanoTime() - t0) / 1e9);
                cur = null;
            }else if(trace > 0 && cur.tick % (int)(trace * 60) == 0) System.err.println(frame());
        }catch(Throwable e){ e.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); }
    }

    static List<Runnable> undo = new ArrayList<>();
    /** 诊断：tw=炮.弹.字段:值;…（弹写物品名，字段写 BulletType 的公开字段；unitSort 写 grouped/closest；写 炮.*.字段 改炮本身）打完自动还原 */
    static void tweak(String tw) throws Exception{
        for(Runnable r : undo) r.run(); undo.clear();
        if(tw == null) return;
        for(String q : tw.split(";")){
            String[] kv = q.split(":", 2), n = kv[0].split("\\.");
            var t = (mindustry.world.blocks.defense.turrets.Turret)content.block(n[0]);
            Object o = n[1].equals("*") ? t : ((mindustry.world.blocks.defense.turrets.ItemTurret)t).ammoTypes.get(content.item(n[1]));
            java.lang.reflect.Field f = o.getClass().getField(n[2]); Object old = f.get(o);
            Object v = f.getType() == float.class ? (Object)Float.parseFloat(kv[1]) : f.getType() == int.class ? (Object)Integer.parseInt(kv[1]) : f.getType() == boolean.class ? (Object)Boolean.parseBoolean(kv[1]) : kv[1].equals("null") ? null : mindustry.entities.UnitSorts.class.getField(kv[1]).get(null);
            f.set(o, v); undo.add(() -> { try{ f.set(o, old); }catch(Exception e){ throw new RuntimeException(e); } });
        }
    }

    static String frame(){
        ObjectIntMap<String> n = new ObjectIntMap<>(); float mx = 1e9f; for(var u : mindustry.gen.Groups.unit) if(u.team == mindustry.game.Team.crux){ n.increment(u.type.name); mx = Math.min(mx, u.x / 8f); }
        int tb = 0; for(var t : cur.turrets) if(t.isValid()) tb++;
        return "  t=" + cur.tick / 60 + "s " + cur.variant + " 敌=" + n + " 最近x=" + (int)mx + " 炮=" + tb + "/" + cur.turrets.size + " 核心=" + (cur.core.isValid() ? (int)cur.core.health : 0) + (cur.genWave > 0 ? " wave" : "");
    }
}
