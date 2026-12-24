package bench;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.graphics.*;
import arc.mock.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.mod.*;
import mindustry.net.Net;
import mindustry.ui.*;

import java.nio.file.*;
import java.util.*;

import static mindustry.Vars.*;

public class Main{
    static String[] args;
    public static void main(String[] a){
        args = a;
        Log.level = Log.LogLevel.err;
        Vars.platform = new Platform(){};
        Vars.net = new Net(platform.getNet());
        ApplicationListener app = new ApplicationListener(){
            @Override public void init(){ boot(); }
            @Override public void update(){
                int code = 0;
                try{ go(); }catch(Throwable t){ t.printStackTrace(); code = 1; }
                System.out.flush(); System.err.flush(); Runtime.getRuntime().halt(code);
            }
        };
        new HeadlessApplication(app, 0f, t -> { t.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); });
    }

    static void boot(){
        Fi dir = new Fi("/tmp/bench-data-" + ProcessHandle.current().pid());
        Core.settings.setDataDirectory(dir);
        loadLocales = false; headless = true;
        Vars.loadSettings(); Vars.init();
        Compat.call(UI.class, null, "loadColors"); Compat.call(Fonts.class, null, "loadContentIconsHeadless");
        content.createBaseContent(); mods.loadScripts();
        Port.block = new Port("bench-port");
        content.createModContent(); content.init(); Compat.call(mods.getClass(), mods, "loadModPatches");
        bases.load();
        logic = new Logic(); netServer = new NetServer();
        Time.setDeltaProvider(() -> 1f);
        Core.graphics = new MockGraphics(){ @Override public float getDeltaTime(){ return 1f / 60f; } };
        dir.deleteDirectory();
    }

    static List<String> files(int from){
        List<String> r = new ArrayList<>();
        for(int i = from; i < args.length; i++){
            if(args[i].startsWith("@")) try{ for(String l : java.nio.file.Files.readAllLines(Path.of(args[i].substring(1)))) if(!l.isBlank()) r.add(l.trim()); }catch(Exception e){ throw new RuntimeException(e); }
            else r.add(args[i]);
        }
        return r;
    }

    static void go() throws Exception{
        switch(args[0]){
            case "info" -> { for(String f : files(1)) try{ System.out.println(Text.info(f)); }catch(Throwable t){ System.out.println("{\"file\":" + J.q(f) + ",\"error\":" + J.q("" + t) + "}"); } }
            case "text" -> { for(String f : files(1)) System.out.println(Text.dump(Text.load(f))); }
            case "map" -> { for(String f : files(1)) System.out.println(Text.map(Text.load(f))); }
            case "make" -> { for(int i = 1; i + 1 < args.length; i += 2) Text.save(Text.parse(java.nio.file.Files.readString(Path.of(args[i]))), args[i + 1]); }
            case "bench" -> { //bench 选项… 文件…   选项写成 key=value
                Map<String, String> opt = new LinkedHashMap<>(); int i = 1;
                while(i < args.length && args[i].contains("=") && !new java.io.File(args[i]).exists()){ int e = args[i].indexOf('='); opt.put(args[i].substring(0, e), args[i].substring(e + 1)); i++; }
                for(String f : files(i)){
                    long t0 = System.nanoTime(); String out;
                    try{ out = new Solver(f, opt).solve(); }catch(Throwable t){ java.io.StringWriter w = new java.io.StringWriter(); t.printStackTrace(new java.io.PrintWriter(w)); out = "{\"file\":" + J.q(f) + ",\"error\":" + J.q(w.toString().substring(0, Math.min(900, w.toString().length()))) + "}"; }
                    System.out.println(out); System.out.flush();
                    System.err.printf("%.1fs %s%n", (System.nanoTime() - t0) / 1e9, f);
                }
            }
            case "serve" -> { //从标准输入一行一个：选项\t…\t文件
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(System.in, "UTF-8")); String l;
                while((l = r.readLine()) != null){ if(l.isBlank()) continue; String[] a = l.split("\t"); Map<String, String> opt = new LinkedHashMap<>(); for(int i = 0; i < a.length - 1; i++) if(a[i].contains("=")) opt.put(a[i].substring(0, a[i].indexOf('=')), a[i].substring(a[i].indexOf('=') + 1)); String f = a[a.length - 1], out; long t0 = System.nanoTime(); Sim.deadline = t0 + Long.parseLong(opt.getOrDefault("limit", "120")) * 1000000000L;
                    try{ out = new Solver(f, opt).solve(); out = out.substring(0, out.length() - 1) + ",\"secs\":" + (System.nanoTime() - t0) / 1000000000L + "}"; }catch(Throwable t){ java.io.StringWriter w = new java.io.StringWriter(); t.printStackTrace(new java.io.PrintWriter(w)); out = "{\"file\":" + J.q(f) + ",\"error\":" + J.q(w.toString().substring(0, Math.min(600, w.toString().length()))) + "}"; }
                    System.out.println(out); System.out.flush(); } }
            case "planets" -> { }
            case "content" -> System.out.println(Text.content());
            default -> System.out.println("info|text|map|make|bench|content");
        }
    }
}
