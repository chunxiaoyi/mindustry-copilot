import arc.*;
import arc.backend.headless.*;
import arc.util.*;
import mindustry.*;
import mindustry.core.*;
import mindustry.core.GameState.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.net.Net;
import mindustry.server.*;

import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;

/**
 * The ordinary 160.9 server, only that whoever watches may let it run faster: /speed 8, + and - for the next gear, /to 20
 * for the wave to look at; and go to another map: /maps for the list, /map 7, /again.
 */
public class WatchServer extends ServerLauncher{
    static final float most = 64f;
    static final float[] gears = {1, 2, 3, 4, 6, 8, 10, 12, 16, 32, 64};
    /** the wave to run to at full speed, 0 when there is none */
    static int goal;
    static float speed = Float.parseFloat(System.getProperty("speed", "1")), left;
    static long since = System.nanoTime();
    static double tick;
    /** number, name, English name, file, remark */
    static final List<String[]> maps = new ArrayList<>();
    static int here = -1;
    /** the wave to run to once the map stands anew */
    static int again;

    /** ticks a real second over the last few seconds */
    static float rate = 60;
    static boolean announced;

    public static void main(String[] a){
        try{
            var f = ServerLauncher.class.getDeclaredField("args");
            f.setAccessible(true);
            f.set(null, new String[0]);
        }catch(ReflectiveOperationException e){
            throw new RuntimeException(e);
        }
        try{
            for(String l : java.nio.file.Files.readAllLines(Path.of("maps.txt"), StandardCharsets.UTF_8)) if(!l.isBlank() && !l.startsWith("#")) maps.add(l.trim().split("\\s*\\|\\s*"));
        }catch(java.io.IOException none){
            System.out.println("no list of maps");
        }
        Vars.platform = new Platform(){};
        Vars.net = new Net(Vars.platform.getNet());
        new App(new WatchServer());
    }

    /** the same loop as the ordinary server has, with rounds in between */
    static class App extends HeadlessApplication{
        App(ApplicationListener l){
            super(l, 1f / 60f, t -> {
                t.printStackTrace();
                Runtime.getRuntime().halt(1);
            });
        }

        void round(ApplicationListener but){
            defaultUpdate();
            runnables.run();
            for(int i = 0; i < listeners.size; i++) if(listeners.get(i) != but) listeners.get(i).update();
        }
    }

    @Override
    public void init(){
        super.init();
        Time.setDeltaProvider(() -> 1f);
        Core.graphics = new arc.mock.MockGraphics(){
            @Override public float getDeltaTime(){ return 1f / 60f; }
            @Override public int getFramesPerSecond(){ return 60; }
        };
        Vars.netServer.clientCommands.<Player>register("speed", "[times]", "观战换挡 1 2 3 4 6 8 10 12 16 32 64，0 暂停，+ 和 - 每个一挡，+++ 和 --- 跨三挡", (w, p) -> set(w.length == 0 ? "" : w[0], p));
        Vars.netServer.clientCommands.<Player>register("to", "<wave>", "最快速度跑到第几波，到了回到 1 倍", (w, p) -> to(w[0], p));
        Vars.netServer.clientCommands.<Player>register("maps", "", "能换哪些图", (w, p) -> list(p));
        Vars.netServer.clientCommands.<Player>register("map", "<number...>", "换图，编号或者名字", (w, p) -> go(w[0], p));
        Vars.netServer.clientCommands.<Player>register("next", "", "换下一张图", (w, p) -> byIndex(here+1,p));
        Vars.netServer.clientCommands.<Player>register("again", "", "这张图从头再来", (w, p) -> byIndex(here,p));
        Events.on(EventType.WorldLoadEvent.class, e -> Core.app.post(() -> {
            here = -1;
            for(int i = 0; i < maps.size(); i++) if(is(maps.get(i))) here = i;
            if(here>=0 && maps.get(here).length>5)
                System.out.println("WATCH_TASK "+System.getProperty("watch.instance","-")+" "+maps.get(here)[5]);
            goal = again;
            again = 0;
            if(goal > 0) gear(most);
            if(here >= 0) Call.sendMessage("[accent]" + title(here).trim() + "，" + maps.get(here)[4]);
        }));
        //Exact gear keys are controls, not chat. Consume them before the 10 s duplicate-message filter.
        //The annotation prompt still owns the next line, even if it happens to be a plus sign.
        Vars.netServer.admins.chatFilters.insert(0, (p, text) -> {
            String keys = text.trim();
            if(!shifts(keys) || Boolean.getBoolean("watch.annotating")) return text;
            Core.app.post(() -> set(keys, p));
            return null;
        });
        //without the slash it works as well
        Vars.netServer.admins.addChatFilter((p, t) -> {
            if(Boolean.getBoolean("watch.annotating")) return t;
            var m = java.util.regex.Pattern.compile("^\\s*(?:加速|倍速|速度)\\s*([0-9.]+)\\s*[x倍]?\\s*$").matcher(t);
            if(m.matches()){
                String n = m.group(1);
                Core.app.post(() -> set(n, p));
            }
            else if(t.trim().equals("暂停")) Core.app.post(() -> set("0", p));
            else if(t.trim().equals("继续")) Core.app.post(() -> set("1", p));
            m = java.util.regex.Pattern.compile("^\\s*换图\\s*(.*?)\\s*$").matcher(t);
            if(m.matches()){
                String n = m.group(1);
                Core.app.post(() -> {
                    if(n.isEmpty()) list(p);
                    else go(n, p);
                });
            }
            m = java.util.regex.Pattern.compile("^\\s*(?:快进到|到第?)\\s*(\\d+)\\s*波?\\s*$").matcher(t);
            if(m.matches()){
                String n = m.group(1);
                Core.app.post(() -> to(n, p));
            }
            return t;
        });
        Vars.netServer.clientCommands.<Player>register("back", "<wave>", "这张图重来，直接快进到第几波", (w, p) -> back(w[0], p));
    }

    static String title(int i){
        String[] m = maps.get(i);
        if(m.length>5) return " "+m[0]+" 号";
        String e = m[2].replace('_', ' ');
        return " " + m[0] + " 号 " + m[1] + (m[1].equalsIgnoreCase(e) ? "" : " " + e);
    }

    static boolean is(String[] m){
        if(m.length>5) return m[5].equals(System.getProperty("watch.task"));
        var now = Vars.state.map;
        return now != null && (now.plainName().replace('_', ' ').equalsIgnoreCase(m[2].replace('_', ' ')) || now.file != null && now.file.nameWithoutExtension().equals(m[3]));
    }

    static void list(Player p){
        var s = new StringBuilder("[accent]能看的图：[white]");
        for(int i = 0; i < maps.size(); i++) s.append(i == here ? "\n[green]" : "\n[white]").append(title(i).trim()).append("[lightgray]  ").append(maps.get(i)[4]);
        p.sendMessage(s + "\n[accent]换图打 /map 编号");
    }

    static void byIndex(int i, Player p){
        if(!maps.isEmpty() && i>=0) go(maps.get(i%maps.size())[0],p);
    }

    static void go(String w, Player p){
        String n = w.trim().toLowerCase(Locale.ROOT).replace('_', ' ');
        int to = -1;
        for(int i = 0; i < maps.size() && to < 0; i++) if(maps.get(i)[0].equals(n)) to = i;
        for(int i = 0; i < maps.size() && to < 0; i++) if(maps.get(i).length<=5 &&
            (maps.get(i)[1].toLowerCase(Locale.ROOT).contains(n) || maps.get(i)[2].toLowerCase(Locale.ROOT).replace('_', ' ').contains(n))) to = i;
        if(to < 0){
            p.sendMessage("没有这张图，打 /maps 看编号");
            return;
        }
        goal = 0;
        gear(1);
        Call.sendMessage("[accent]换到" + title(to) + "，几秒就好");
        ServerControl.instance.handler.handleMessage("claude bench go " + (to + 1));
    }

    static String say(float v){
        return v == (int)v ? (int)v + "" : v + "";
    }

    static boolean shifts(String s){
        if(s.isEmpty() || s.charAt(0) != '+' && s.charAt(0) != '-') return false;
        for(int i = 1; i < s.length(); i++) if(s.charAt(i) != s.charAt(0)) return false;
        return true;
    }

    static float shift(float current, String keys){
        for(int i = 0; i < Math.min(gears.length, keys.length()); i++){
            int g = 0;
            while(g < gears.length - 1 && gears[g] < current) g++;
            if(keys.charAt(i) == '+') current = gears[current < gears[g] ? g : Math.min(gears.length - 1, g + 1)];
            else current = current <= 1 ? 0 : gears[g - 1];
        }
        return current;
    }

    static void set(String w, Player p){
        float v = speed;
        if(shifts(w)){
            v = shift(speed, w);
        }else try{
            v = Float.parseFloat(w);
        }catch(NumberFormatException e){
            p.sendMessage("现在挂 " + say(speed) + " 倍，实际跑到 " + Strings.fixed(rate / 60f, 1) + " 倍，第 " + Vars.state.wave + " 波。换挡：/speed 8，快进：/to 20");
            return;
        }
        goal = 0;
        gear(v);
        String answer = speed == 0 ? "[accent]暂停了，/speed 1 继续" : "[accent]现在 " + say(speed) + " 倍速";
        if(shifts(w)) p.sendMessage(answer);
        else Call.sendMessage(answer);
    }

    static void gear(float v){
        //between standing still and the clock there is nothing
        speed = !(v >= 0) ? 1 : v == 0 ? 0 : Math.max(1, Math.min(most, v));
        left = 0;
        if(speed == 0 && Vars.state.isPlaying()) Vars.state.set(State.paused);
        else if(speed > 0 && Vars.state.isPaused()) Vars.state.set(State.playing);
    }

    static void back(String w, Player p){
        int n = Strings.parseInt(w, 0);
        if(n < 1 || here < 0){
            p.sendMessage("打 /back 10 这样，倒回第 10 波");
            return;
        }
        byIndex(here,p);
        again = n;
    }

    static void to(String w, Player p){
        int n = Strings.parseInt(w, 0);
        if(n <= Vars.state.wave){
            p.sendMessage("现在已经是第 " + Vars.state.wave + " 波了，往回走不了");
            return;
        }
        goal = n;
        gear(most);
        Call.sendMessage("[accent]快进到第 " + n + " 波，到了自动回到 1 倍");
    }

    /** One round comes from the application by itself, the others are played here. */
    @Override
    public void update(){
        boolean runs = Vars.state.isPlaying();
        frame();
        left = runs ? Math.min(left + speed - 1, most) : 0;
        long from = System.nanoTime();
        while(left >= 1){
            left--;
            ((App)Core.app).round(this);
            frame();
            //what the machine can't do in time is left out, the rest stays smooth
            if(System.nanoTime() - from > 40_000_000L) left = 0;
        }
    }

    private static void frame(){
        if(!announced && Vars.net.server() && Vars.state.isGame() && Vars.state.map != null){
            announced = true;
            System.out.println("WATCH_READY " + System.getProperty("watch.instance", "-") + " " + Administration.Config.port.num());
        }
        //the seats of the watchers ask for a gear as well: a pause for a note, slowly when somebody gets through
        String want = System.clearProperty("watch.want");
        if(want != null){
            goal = 0;
            gear(Strings.parseFloat(want, 1f));
        }
        //whoever is on the way to a wave wants to get there first
        if(System.clearProperty("watch.slow") != null && goal == 0) gear(1);
        System.setProperty("watch.speed", say(speed));
        if(goal > 0 && (Vars.state.wave >= goal || !Vars.state.isGame() || Vars.state.gameOver)){
            boolean there = Vars.state.wave >= goal;
            goal = 0;
            gear(1);
            Call.sendMessage(there ? "[accent]到第 " + Vars.state.wave + " 波了，回到 1 倍速" : "[accent]没撑到那一波就结束了，回到 1 倍速");
        }
        long now = System.nanoTime();
        if(now - since < 3_000_000_000L) return;
        rate = (float)((Vars.state.tick - tick) * 1e9 / (now - since));
        since = now;
        tick = Vars.state.tick;
        if(Boolean.getBoolean("rate")) System.out.println("RATE " + Strings.fixed(rate / 60f, 2) + " tick " + (long)tick + " " + Vars.state.getState());
    }
}
