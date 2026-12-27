//观战席
package claudectl;

import arc.*;
import arc.files.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.net.Administration.*;
import mindustry.type.*;
import mindustry.core.World;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import java.io.*;
import java.nio.charset.*;
import java.util.zip.*;

import static mindustry.Vars.*;

/**
 * Seats for people who watch the algorithms play. The ordinary client lets the camera fly freely as long as its player has
 * no unit, so whoever comes in never gets one: nothing they do reaches the match. What a picture of the screen should say
 * stands at the top all the time, and a press on the ping key keeps the moment: the place, the wave and the whole map go
 * into one file, the match waits until the sentence for it is written.
 * Only there with -Dclaudectl.booth=true. The gears belong to the server around it, they talk through system properties:
 * watch.speed is the gear, watch.want asks for another one.
 */
final class Booth{
    static final boolean on = Boolean.getBoolean("claudectl.booth");
    private static final BoothTrace trace = on ? new BoothTrace() : null;

    private static final Seq<Player> guests = new Seq<>();
    /** number, name, English name, file, remark */
    private static final Seq<String[]> maps = new Seq<>();
    private static final ObjectMap<String, String> signs = new ObjectMap<>();
    private static long told, marked, arrived;
    private static boolean marks = true, slow;
    private static String title = "", notes = "";

    private static int let, guns, others, wave, gate;

    /** the moment that waits for its sentence */
    private static @Nullable Fi open;
    private static WatchMark pending;
    private static String before = "1";
    private static @Nullable Player who;
    private static int shots;

    private Booth(){
    }

    static String runId(){
        return trace.match();
    }

    static void init(){
        if(!on) return;
        trace.listen();
        Fi list = new Fi("maps.txt");
        if(list.exists()) for(String l : list.readString("UTF-8").split("\n")) if(!l.isBlank() && !l.startsWith("#")) maps.add(l.replace("\uFEFF", "").trim().split("\\s*\\|\\s*"));
        try(var in = Booth.class.getResourceAsStream("/icons/icons.properties")){
            var p = new java.util.Properties();
            if(in != null) p.load(in);
            for(String k : p.stringPropertyNames()) signs.put(p.getProperty(k).split("\\|")[0], new String(Character.toChars(Integer.parseInt(k))));
        }catch(IOException none){
            //then by their names
        }
        Events.on(PlayerJoin.class, e -> {
            if(People.ours(e.player) || e.player.con == null) return;
            guests.addUnique(e.player);
            //a player with a core gets a unit in the same moment, one without a core doesn't
            e.player.team(Team.derelict);
            Core.app.post(() -> seat(e.player));
            arrived = Time.millis() + 1500;
            e.player.sendMessage("[accent]观战席  WASD 飞，滚轮缩放。不对劲就鼠标指着按 P，抓拍加暂停，再打一句话\n[lightgray]/swarm it 自动调人数  /swarm 4 四人协作  /swarm 1 单人  /speed 8 换挡  /map 7 换图  /gate 看外口  /leak 看漏点  /help 全部命令");
        });
        Events.on(PlayerLeave.class, e -> {
            guests.remove(e.player);
            if(who == e.player) close("");
        });
        Events.on(WorldLoadEvent.class, e -> {
            let = guns = others = gate = 0;
            wave = 0;
            if(open != null) close("");
            System.clearProperty("watch.annotating");
            arrived = Time.millis() + 2500;
            Core.app.post(Booth::name);
        });
        Events.on(WaveEvent.class, e -> wave());
        netServer.admins.addActionFilter(a -> {
            if(a.player == null || !guests.contains(a.player)) return true;
            if(a.type != ActionType.pingLocation) return false;
            float x = a.pingX, y = a.pingY;
            String t = a.pingText;
            Player p = a.player;
            Core.app.post(() -> shoot(p, x, y, t));
            return true;
        });
        //whatever is written while a moment waits belongs to it
        netServer.admins.addChatFilter((p, t) -> {
            if(open == null || who != p) return t;
            Fi target = open;
            Core.app.post(() -> { if(open == target) close(t); });
            return null;
        });
        var c = netServer.clientCommands;
        c.<Player>register("bug", "[text...]", "记一条问题：图号、波数、坐标、整张地图都存下来", (a, p) -> {
            if(open == null) shoot(p, p.con.viewX, p.con.viewY, a.length == 0 ? null : a[0]);
            else if(who == p) close(a.length == 0 ? "" : a[0]);
        });
        c.<Player>register("gate", "[number]", "看外口，再打一次看下一个", (a, p) -> {
            Seq<Neck> l = Neck.found();
            if(l.isEmpty()){
                p.sendMessage("现在没有要守的外口");
                return;
            }
            gate = a.length == 0 ? gate % l.size : Mathf.clamp(Strings.parseInt(a[0], 1) - 1, 0, l.size - 1);
            look(p, l.get(gate).x * tilesize, l.get(gate).y * tilesize, "外口 " + (gate + 1));
            gate++;
        });
        c.<Player>register("leak", "", "看最近一次漏进圈的地方", (a, p) -> {
            if(Leaks.x < 0) p.sendMessage("这局还没漏过");
            else look(p, Leaks.x, Leaks.y, "漏进来的地方");
        });
        c.<Player>register("core", "", "看核心", (a, p) -> {
            CoreBuild k = state.rules.defaultTeam.core();
            if(k != null) look(p, k.x, k.y, "核心");
        });
        c.<Player>register("look", "<x> <y>", "看一个坐标", (a, p) -> look(p, Strings.parseInt(a[0], 0) * tilesize, Strings.parseInt(a[1], 0) * tilesize, null));
        c.<Player>register("slow", "", "有人漏进圈就自动降到 1 倍，再打一次关掉", (a, p) -> {
            slow = !slow;
            Call.sendMessage(slow ? "[accent]有人漏进圈会自动降到 1 倍" : "[accent]漏人不再自动降速");
        });
        c.<Player>register("marks", "", "开关地图上的字", (a, p) -> {
            marks = !marks;
            if(!marks) for(int i = 0; i < 24; i++) Call.label(null, 7100 + i, 0f, 0f, 0f);
        });
        Events.run(Trigger.update, Booth::update);
    }

    private static void seat(Player p){
        if(p.con == null || !p.con.isConnected()) return;
        p.team(state.rules.defaultTeam);
        p.deathTimer = -1e12f;
        if(!p.dead()) p.clearUnit();
    }

    private static void look(Player p, float x, float y, @Nullable String what){
        Call.setCameraPosition(p.con, x, y);
        p.sendMessage("[accent]" + (what == null ? "" : what + " ") + "(" + World.toTile(x) + "," + World.toTile(y) + ")");
    }

    private static void name(){
        title = state.map == null ? "" : state.map.plainName();
        for(String[] m : maps){
            if(m.length>5){
                if(m[5].equals(System.getProperty("watch.task"))) title=m[0]+" 号";
            }else if(m.length > 3 && state.map != null && (state.map.plainName().replace('_', ' ').equalsIgnoreCase(m[2].replace('_', ' ')) || state.map.file != null && state.map.file.nameWithoutExtension().equals(m[3]))) title = m[0] + " 号 " + m[1];
        }
    }

    private static String sign(String name){
        return signs.get(name, name);
    }

    private static void update(){
        for(int i = guests.size - 1; i >= 0; i--){
            Player p = guests.get(i);
            if(p.con == null || !p.con.isConnected()){
                guests.remove(i);
                continue;
            }
            p.deathTimer = -1e12f;
            if(!p.dead()) p.clearUnit();
            if(p.team() == Team.derelict && p.con.hasConnected) p.team(state.rules.defaultTeam);
        }
        if(guests.isEmpty() || !state.isGame()) return;
        long now = Time.millis();
        if(arrived > 0 && now >= arrived){
            arrived = 0;
            CoreBuild k = state.rules.defaultTeam.core();
            if(k != null) for(Player p : guests) Call.setCameraPosition(p.con, k.x, k.y);
        }
        if(now - told >= 500){
            told = now;
            String s = head();
            for(Player p : guests) Call.setHudText(p.con, s);
        }
        if(marks && now - marked >= 2000){
            marked = now;
            mark();
        }
    }

    /** What every picture should say. */
    private static String head(){
        CoreBuild k = state.rules.defaultTeam.core();
        int all = 0, empty = 0;
        for(var t : Solo.turrets()){
            all++;
            if(!t.hasAmmo()) empty++;
        }
        int hand = Solo.now == null ? 0 : Math.min(all, Solo.now.byHand());
        String gear = System.getProperty("watch.speed", "1");
        var s = new StringBuilder("[accent]").append(title).append("[white]  第 [accent]").append(state.wave).append("[white] 波  ")
            .append((int)(state.tick / 3600)).append(" 分 ").append((int)(state.tick / 60 % 60)).append(" 秒  ").append(state.isPaused() ? "[scarlet]暂停[white]" : gear + " 倍");
        s.append(Swarm.automatic ? "  Copilot 自动 ×" : "  Copilot ×").append(Swarm.count());
        s.append("\n核心 ").append(k == null ? 0 : Math.round(k.healthf() * 100)).append("%  敌人 ").append(state.enemies)
            .append("  炮 ").append(all).append("（带子送 ").append(all - hand).append("，人肉补 ").append(hand).append(empty == 0 ? "" : "[scarlet]，没弹 " + empty + "[white]").append("）");
        s.append("\n掉炮 ").append(Shelled.gunsLost).append("  掉建筑 ").append(Shelled.othersLost).append("  陆海漏入 ").append(Leaks.now == 0 ? "0" : "[scarlet]" + Leaks.now + "[white]");
        if(RearGuard.engaged()) s.append("  [accent]正在回防[white]");
        if(open != null) s.append("\n[scarlet]抓拍好了，现在打一句话说明，回车后接着跑");
        return s.toString();
    }

    /** The first one of a wave that walked through the line. */
    static void leak(@Nullable Unit u){
        if(!on || u == null) return;
        Seq<Neck> l = Neck.found();
        Neck n = Leaks.nearest(u,l);
        if(n==null) return;
        Call.sendMessage("[scarlet]第 " + state.wave + " 波漏进圈了[white]，第一只是 " + sign(u.type.name) + "，在外口 " + (l.indexOf(n) + 1) + " (" + u.tileX() + "," + u.tileY() + ")。打 /leak 去看");
        if(slow && !System.getProperty("watch.speed", "1").equals("0")) System.setProperty("watch.slow", "1");
    }

    private static void wave(){
        if(!on) return;
        //what the last one did, before the book of the arena wipes it
        var by = new Seq<String>();
        for(var e : Shelled.by) by.add(e.key);
        by.sort((a, b) -> Shelled.by.get(b) - Shelled.by.get(a));
        by.truncate(3);
        String broke = by.toString("  ", k -> {
            boolean out = k.endsWith(" outside");
            String n = out ? k.substring(0, k.length() - 8) : k;
            return (n.equals("else") ? "其他" : sign(n)) + (out ? "(圈外)" : "") + " " + Shelled.by.get(k);
        });
        int g = Shelled.gunsLost - guns, o = Shelled.othersLost - others;
        String last = wave == 0 ? "" : "\n[lightgray]上一波掉炮 " + g + "，掉建筑 " + o + "，漏 " + (Leaks.all - let) + " 只" + (broke.isEmpty() ? "" : "，拆家的是 " + broke);
        guns = Shelled.gunsLost;
        others = Shelled.othersLost;
        let = Leaks.all;
        wave = state.wave;
        var come = new ObjectIntMap<String>();
        for(Unit u : Groups.unit) if(u.team == state.rules.waveTeam) come.increment(u.type.name, 0, 1);
        var who = new Seq<String>();
        for(var e : come) who.add(sign(e.key) + " " + e.value);
        String s = "[accent]" + title + "  第 " + state.wave + " 波[white]，场上敌人 " + (who.isEmpty() ? "0" : who.toString("  "));
        if(guests.any()) Call.sendMessage(s + last);
        //at high gears they would only cover the picture
        if(guests.any() && Strings.parseFloat(System.getProperty("watch.speed", "1"), 1f) <= 8f) Call.infoToast("[accent]第 " + state.wave + " 波", 2f);
    }

    private static void mark(){
        int id = 7100;
        Seq<Neck> l = Neck.found();
        var guns = Firepower.installed();
        for(int i = 0; i < l.size && i < 12; i++){
            Neck n = l.get(i);
            int ready = 0;
            for(var gun : guns) if(Firepower.ground(gun) &&
                (n.reaches(gun) || (n.kinds & Mobility.foot.bit) != 0 && Firepower.reaches(gun, n.x * tilesize, n.y * tilesize, 0))) ready++;
            int depth = Seal.stands(n, 30);
            String wall = (n.kinds & Mobility.foot.bit) == 0 ? "" : "\n墙最薄 " + (depth == 99 ? "未测" : depth + " 格");
            Call.label("[accent]外口 " + (i + 1) + "[white]  宽 " + n.width + "\n可对地射击 " + ready + " 门" + wall + (n.extra > 1.02f ? "\n[scarlet]漏过，要求 " + Mathf.round(n.extra * 10) / 10f + " 倍" : ""), id++, 2.6f, n.x * tilesize, n.y * tilesize);
        }
        for(Tile t : spawner.getSpawns()) if(id < 7120) Call.label("[scarlet]敌人出生点", id++, 2.6f, t.worldx(), t.worldy());
        if(Leaks.x >= 0 && Leaks.now > 0) Call.label("[scarlet]漏 " + Leaks.now + " 只", 7121, 2.6f, Leaks.x, Leaks.y - 4 * tilesize);
    }

    // ---- the moments ----

    /** Everything about this moment into the file, and the match waits for what there is to say about it. */
    private static void shoot(Player p, float x, float y, @Nullable String text){
        if(!state.isGame()) return;
        String resume = open == null ? System.getProperty("watch.speed", "1") : before;
        if(open != null) close("");
        try{
            Fi dir = new Fi(System.getProperty("claudectl.bugs", "../../问题"));
            dir.mkdirs();
            String edition = captureEdition(System.getProperty("watch.edition", ""));
            shots = WatchMark.reserve(dir, edition, shots);
            int tx = World.toTile(x), ty = World.toTile(y);
            String name = edition + num() + "-" + title.replaceAll("[^\\p{L}\\p{N}]+", "") + "-第" + state.wave + "波";
            before = resume;
            pending = new WatchMark(trace.match(), edition, shots, tx, ty, resume);
            try{ pending.request(dir); }
            catch(RuntimeException ex){
                p.sendMessage("[scarlet]截图请求写入失败，仍可留言。");
            }
            try{ SaveIO.save(dir.child(name + ".msav")); }
            catch(Exception ex){
                pending.saveFailed = true;
                p.sendMessage("[scarlet]存档失败，仍可留言。");
                Log.warn("[booth] save failed: @", ex.toString());
            }
            Fi log = Core.settings.getDataDirectory().child("claude-control").child("auto.log"), web = new Fi("web/log-"+Bench.matchId()+".txt");
            var s = new StringBuilder();
            s.append(title).append(" · ").append(state.map == null ? "" : state.map.plainName()).append(" · seed ").append(Bench.seed()).append(" · version ").append(Bench.build()).append(" · wave ").append(state.wave).append(" · tick ").append((long)state.tick)
                .append(" · match ").append(trace.match())
                .append("\npointed at ").append(tx).append(',').append(ty).append(" · view ").append(World.toTile(p.con.viewX)).append(',').append(World.toTile(p.con.viewY)).append(" size ").append((int)(p.con.viewWidth / tilesize)).append('x').append((int)(p.con.viewHeight / tilesize));
            Building b = world.build(tx, ty);
            Tile at = world.tile(tx, ty);
            s.append("\nthere: ").append(b != null ? b.block.name + " of " + b.team.name + ", health " + Math.round(b.healthf() * 100) + "%, items " + (b.items == null ? "none" : b.items.toString()) : at == null ? "nothing" : at.floor().name + " " + at.overlay().name + " " + at.block().name)
                .append(" · ").append(BoothTrace.risk(tx,ty));
            var near = new ObjectIntMap<String>();
            for(Building o : state.rules.defaultTeam.data().buildings) if(o.within(x, y, 15 * tilesize)) near.increment(o.block.name, 0, 1);
            s.append("\nwithin 15 tiles: ").append(near);
            s.append("\nline: ").append(Neck.found().toString(" | ")).append('\n').append(Seal.text());
            s.append("\nrows: ").append(GunRow.all.toString(" | "));
            s.append("\nleaks this wave ").append(Leaks.now).append(", in the match ").append(Leaks.all).append(Leaks.x < 0 ? "" : ", the last at " + World.toTile(Leaks.x) + "," + World.toTile(Leaks.y));
            for(var sector:DefenseSectors.active()) if(sector.failures>0){
                s.append("\nsector ").append(sector.mode).append(" entry ").append(sector.entry.x).append(',').append(sector.entry.y)
                    .append(" breach ").append(sector.breach.x).append(',').append(sector.breach.y)
                    .append(" pressure ").append(sector.failures).append(" last wave ").append(sector.lastFailed);
                if(sector.firstHit!=null) s.append(" first impact ").append(sector.firstHit.x).append(',').append(sector.firstHit.y);
            }
            s.append("\n\n== screen\n").append(Strings.stripColors(head()));
            s.append("\n\n== trace\n").append(trace.report(tx,ty));
            s.append("\n\n== waves\n").append(tail(web, 60_000)).append("\n\n== diary\n").append(tail(log, 60_000)).append('\n');
            open = dir.child(name + ".txt");
            open.writeString(s.toString(), false, "UTF-8");
            notes = "";
            who = p;
            if(text != null && !text.isBlank()){
                close(text);
                return;
            }
            System.setProperty("watch.annotating", "true");
            System.setProperty("watch.want", "0");
            p.sendMessage("[accent]第 " + shots + " 条抓拍好了，(" + tx + "," + ty + ")，已暂停。打一句话说明，回车后接着跑，没什么要说就打个 1");
        }catch(Throwable t){
            open = null;
            pending = null;
            who = null;
            System.clearProperty("watch.annotating");
            Log.err("[booth]", t);
            p.sendMessage("[scarlet]这条没存下来：" + t);
        }
    }

    // Screenshot requests use opaque ASCII identifiers, independent of edition and map.
    static String captureEdition(String label){
        var m = java.util.regex.Pattern.compile("(协作|守波)\\s*([0-9]{1,6}(?:\\.[0-9]{1,3})?)(?![.0-9])").matcher(label);
        return m.find() ? m.group(1) + m.group(2) + "-" : "";
    }

    private static String num(){
        return (shots < 10 ? "0" : "") + shots;
    }

    private static String tail(Fi f, int most){
        if(!f.exists()) return "";
        String s = f.readString("UTF-8");
        return s.length() <= most ? s : s.substring(s.indexOf('\n', s.length() - most) + 1);
    }

    private static void close(String text){
        if(open == null) return;
        Fi f = open;
        open = null;
        System.clearProperty("watch.annotating");
        try{
            WatchMark mark = pending;
            who = null;
            pending = null;
            boolean bare = text.isBlank() || text.trim().equals("1");
            f.writeString((bare ? "(no words)" : text) + "\n\n" + f.readString("UTF-8"), false, "UTF-8");
            mark.write(f, text);
            String no = mark.token;
            //the picture may still be on its way
            Timer.schedule(() -> {
                try{
                    pack(f, no);
                }catch(Throwable t){
                    Log.err("[booth]", t);
                    Call.sendMessage("[scarlet]这条没打成包：" + t);
                }
            }, 1.5f);
            Call.sendMessage("[accent]第 " + mark.number + " 条已记录，正在归档 [white]" + (bare ? "（无说明）" : text));
        }catch(Throwable t){
            Log.err("[booth]", t);
            Call.sendMessage("[scarlet]这条没存全：" + t);
        }
        System.setProperty("watch.want", before);
    }

    /** One moment, one file: the words, the map and the picture. It is put in place only when it is whole. */
    private static void pack(Fi text, String no) throws IOException{
        if(!text.exists()) return;
        Fi dir = text.parent(), to = dir.child(text.nameWithoutExtension() + ".zip"), part = dir.child(no + ".part"), map = dir.child(text.nameWithoutExtension() + ".msav"), shot = dir.child(no + ".png");
        Fi manifest = dir.child(text.nameWithoutExtension() + ".json");
        boolean pictured = shot.exists();
        try(var z = new ZipOutputStream(part.write(false), StandardCharsets.UTF_8)){
            for(Fi f : new Fi[]{text, map, manifest, shot}){
                if(f == shot && !pictured) continue;
                if(!f.exists()) continue;
                z.putNextEntry(new ZipEntry(f == shot ? text.nameWithoutExtension() + ".png" : f == manifest ? "mark.json" : f.name()));
                z.write(f.readBytes());
                z.closeEntry();
            }
        }
        java.nio.file.Files.move(part.file().toPath(), to.file().toPath());
        Call.sendMessage("[lightgray]" + dir.name() + "\\" + to.name() + (pictured ? "" : "（缺截图，迟到可补）"));
        for(Fi f : new Fi[]{text, map, manifest, dir.child(no + ".shot")}) f.delete();
        if(pictured) shot.delete();
    }
}
