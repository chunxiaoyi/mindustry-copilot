package claudectl;

import arc.*;
import arc.graphics.*;
import arc.scene.*;
import arc.scene.ui.*;
import arc.struct.*;
import arc.util.*;
import mindustry.core.GameState.*;
import mindustry.game.EventType.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.*;

import java.text.*;
import java.util.*;

import static mindustry.Vars.*;

/** Joining a server as an ordinary client: connect, leave, chat, who is there, and why a connection ended. */
public class NetCtl{
    static final Seq<String> chat = new Seq<>();
    /** who said the line, or null when it came from the server or from this client itself */
    static final Seq<String> speaker = new Seq<>();
    static int chatSeen, chatTotal;
    static String address = "", lastEnd;
    static boolean wasClient, leaving;
    static int endFrames = -1;
    static @Nullable String pendingKick;

    static void init(){
        //the packets are handled exactly as before, this only listens in
        net.handleClient(SendMessageCallPacket.class, p -> {
            p.handleClient();
            heard("server", p.message, quoted(p.message));
        });
        net.handleClient(SendMessageCallPacket2.class, p -> {
            p.handleClient();
            if(p.playersender != null && p.unformatted != null) heard(name(p.playersender), p.unformatted, p.playersender);
            else heard("server", p.message, quoted(p.message));
        });
        net.handleClient(KickCallPacket.class, p -> {
            pendingKick = clean(reflect(p));
            p.handleClient();
        });
        net.handleClient(KickCallPacket2.class, p -> {
            pendingKick = clean(reflect(p));
            p.handleClient();
        });
        net.handleClient(InfoMessageCallPacket.class, p -> {
            p.handleClient();
            heard("server popup", p.message, null);
            if(!comesOrGoes(clean(p.message))) Listen.event("the server shows a message", false);
        });
        net.handleClient(AnnounceCallPacket.class, p -> {
            p.handleClient();
            heard("server notice", p.message, null);
        });
        Events.on(PlayerJoin.class, e -> {
            if(net.server()) heard("server", name(e.player) + " joined", null);
        });
        //when this game hosts, chat comes through the event instead
        Events.on(PlayerChatEvent.class, e -> {
            if(net.server() && e.player != null) heard(name(e.player), e.message, e.player);
        });
    }

    private static String reflect(Object p){
        for(var f : p.getClass().getDeclaredFields()){
            if(java.lang.reflect.Modifier.isStatic(f.getModifiers()) || f.getName().equals("DATA")) continue;
            try{
                f.setAccessible(true);
                Object v = f.get(p);
                if(v != null) return v.toString();
            }catch(Throwable ignored){
            }
        }
        return "kicked";
    }

    static String clean(String s){
        return s == null ? "" : Strings.stripColors(s).replaceAll("\\s+", " ").trim();
    }

    static String name(Player p){
        return clean(p.name);
    }

    /** Servers with their own chat format send plain lines: "[rank] name: text". */
    private static @Nullable Player quoted(@Nullable String message){
        String t = clean(message);
        Player hit = null;
        int at = Integer.MAX_VALUE;
        for(Player p : Groups.player){
            String n = name(p);
            int k = n.isEmpty() ? -1 : t.indexOf(n);
            //the name has to stand in front, right before the sign that opens the text; "name: joined" is the server speaking
            if(k >= 0 && !comesOrGoes(t) && k < at && t.substring(k + n.length()).matches("[\\s\\])>]*[:：»>].*")){
                hit = p;
                at = k;
            }
        }
        return hit;
    }

    /** A line that only says that somebody came or went. Nobody has to be woken for it. */
    static boolean comesOrGoes(String t){
        String rest = t;
        for(Player p : Groups.player) if(!name(p).isEmpty()) rest = rest.replace(name(p), " ");
        return moves(rest);
    }

    static boolean moves(String rest){
        if(rest.matches(".*[?？吗么].*")) return false;
        rest = rest.replaceAll("[\\p{Punct}\\s，。！：；、…·»«→←]+", " ").trim().toLowerCase(Locale.ROOT);
        if(rest.matches("(.{0,24} )?(has |have |player |玩家 ?)*((re|dis)?connected|joined|left|quit|logged (in|out))( (the|this|our))?( (game|server|match))?( .{0,12})?")) return true;
        return rest.length() <= 40 && rest.matches(".*(加入|进入|离开|退出|断开|回到|返回)了?(连接|游戏|服务器|本服|房间|对局|战局)|.{0,20}(已|刚刚)?(上线|下线|掉线|离线|断线|进服|退服)了?|.{0,20}(已加入|已离开|已退出|已断开|加入了|离开了|退出了).{0,6}");
    }

    static void heard(String who, String text, @Nullable Player from){
        String t = clean(text);
        if(t.isEmpty()) return;
        boolean own = from == player || who.equals(name(player));
        chat.add("[" + new SimpleDateFormat("HH:mm:ss").format(new Date()) + "] " + who + ": " + t);
        speaker.add(own ? "" : from != null ? name(from) : null);
        chatTotal++;
        if(chat.size > 300){
            chat.remove(0);
            speaker.remove(0);
        }
        if(from == null && t.contains("interacting with blocks too quickly")) Gate.slower();
        if(from != null && !own){
            People.acted(from);
            Ctl.alarmChat(name(from));
            Talk.heard(name(from), t, from);
        }
    }

    /** New lines since the last look. What people write there is only what they say. */
    static String unread(){
        String s = since(chatSeen);
        chatSeen = chatTotal;
        return s;
    }

    /** Lines from this number on, without what this client said itself. */
    static String since(int from){
        StringBuilder s = new StringBuilder();
        for(int i = Math.max(0, chat.size - (chatTotal - from)); i < chat.size; i++) if(!"".equals(speaker.get(i))) s.append("   💬 ").append(chat.get(i)).append('\n');
        return s.toString();
    }

    static @Nullable String spokenSince(int from){
        for(int i = Math.max(0, chat.size - (chatTotal - from)); i < chat.size; i++) if(speaker.get(i) != null && !speaker.get(i).isEmpty()) return speaker.get(i);
        return null;
    }

    // ---- every frame ----

    static void frame(){
        boolean now = net.client();
        if(wasClient && !now) endFrames = 12;
        wasClient = now;
        if(endFrames > 0 && --endFrames == 0){
            endFrames = -1;
            String d = pendingKick != null ? "kicked: " + pendingKick : dialogText();
            pendingKick = null;
            lastEnd = leaving ? "left " + address : d.isEmpty() ? "the connection to " + address + " ended" : d;
            leaving = false;
            Ctl.note("connection ended: " + lastEnd);
        }
    }

    static String dialogText(){
        Dialog d = Core.scene.getDialog();
        if(d == null) return "";
        Seq<String> l = new Seq<>();
        collect(d, l);
        return clean(l.toString(" "));
    }

    private static void collect(Group g, Seq<String> out){
        for(Element e : g.getChildren()){
            if(!e.visible) continue;
            if(e instanceof Label b){
                String t = clean(b.getText().toString());
                if(!t.isEmpty() && !out.contains(t) && !t.equalsIgnoreCase("ok") && !t.equals(clean(Core.bundle.get("ok")))) out.add(t);
            }else if(e instanceof Group k) collect(k, out);
        }
    }

    // ---- commands ----

    static void join(Ctl.Batch b, String addr, @Nullable String name, @Nullable String color){
        if(net.active()) throw new CmdError("already in a multiplayer match, use: leave");
        if(state.isGame()) throw new CmdError("a local match is open. save it if you want to keep it, then: quit");
        String ip = addr;
        int port = mindustry.Vars.port;
        int k = addr.lastIndexOf(':');
        if(k > 0 && addr.indexOf(':') == k){
            ip = addr.substring(0, k);
            port = Strings.parseInt(addr.substring(k + 1), -1);
            if(port <= 0 || port > 65535) throw new CmdError("bad port in " + addr);
        }
        if(!ip.matches("[A-Za-z0-9._-]+")) throw new CmdError("not an address: " + addr);
        if(name != null){
            if(name.length() > maxNameLength) throw new CmdError("a name can have at most " + maxNameLength + " characters");
            Core.settings.put("name", name);
            player.name = name;
        }
        if(player.name == null || player.name.isBlank()) throw new CmdError("no player name yet, use: join " + addr + " <name>");
        if(color != null){
            Color c = Color.valueOf(color);
            c.a = 1f;
            Core.settings.put("color-0", c.rgba());
            player.color.set(c);
        }
        address = ip + ":" + port;
        lastEnd = null;
        pendingKick = null;
        Cmd.hideDialogs();
        String fip = ip;
        int fport = port;

        String[] ping = {null};
        net.pingHost(fip, fport, h -> ping[0] = "server " + clean(h.name) + " · map " + clean(h.mapname) + " · wave " + h.wave + " · " + h.players + (h.playerLimit > 0 ? "/" + h.playerLimit : "") + " players · version " + h.version + " " + h.versionType + " · ping " + h.ping + " ms" + (h.version != mindustry.core.Version.build && h.version > 0 ? " · THIS GAME IS VERSION " + mindustry.core.Version.build : ""),
        e -> ping[0] = "no answer to a ping (" + e.getClass().getSimpleName() + ")");

        int[] f = {0};
        int[] stage = {0};
        long begin = Time.millis();
        b.blocker = () -> {
            f[0]++;
            if(stage[0] == 0){
                if(ping[0] == null && Time.timeSinceMillis(begin) < 4000) return false;
                b.print(ping[0] == null ? "no answer to a ping" : ping[0]);
                stage[0] = 1;
                f[0] = 0;
                ui.join.connect(fip, fport);
                return false;
            }
            if(net.client() && state.isGame() && !netClient.isConnecting()){
                if(stage[0] == 1){
                    stage[0] = 2;
                    f[0] = 0;
                }
                //give the unit a moment to spawn
                if(f[0] < 90 && player.dead()) return false;
                Ctl.digest.reset();
                Ctl.liveSince = Time.millis();
                b.print("joined " + address + " as " + name(player) + ", team " + player.team().name);
                b.print(View.status());
                b.print(unread());
                return true;
            }
            boolean gaveUp = Time.timeSinceMillis(begin) > 45000;
            if(stage[0] == 1 && f[0] > 30 && !net.active() && (!dialogText().isEmpty() || pendingKick != null || lastEnd != null || gaveUp) || gaveUp){
                String why = pendingKick != null ? "kicked: " + pendingKick : lastEnd != null ? lastEnd : dialogText();
                netClient.disconnectQuietly();
                ui.loadfrag.hide();
                Cmd.hideDialogs();
                b.failed = true;
                lastEnd = "could not join " + address + ": " + (why.isEmpty() ? "no answer within 45 s" : why);
                b.print("✗ " + lastEnd);
                return true;
            }
            return false;
        };
    }

    static void leave(Ctl.Batch b){
        if(!net.active()) throw new CmdError("not in a multiplayer match" + (lastEnd != null ? ", last one ended: " + lastEnd : ""));
        Auto.leaving();
        long begin = Time.millis();
        //what was said and given back has to get out first
        b.blocker = () -> {
            if(net.active() && Time.timeSinceMillis(begin) < 8000 && (Chat.waiting() > 0 || Gate.waiting() > 0 || Time.timeSinceMillis(begin) < 400)) return false;
            leaving = true;
            netClient.disconnectQuietly();
            logic.reset();
            Cmd.hideDialogs();
            lastEnd = "left " + address;
            b.print(lastEnd);
            return true;
        };
    }

    static void say(Ctl.Batch b, String text){
        if(!net.active()) throw new CmdError("chat only works in multiplayer");
        text = text.trim();
        if(text.isEmpty()) throw new CmdError("say what?");
        int parts = (text.length() + maxTextLength - 1) / maxTextLength;
        if(parts > Chat.most) throw new CmdError("too long for the chat: " + text.length() + " characters, " + Chat.most * maxTextLength + " fit. Nothing was said");
        if(Chat.waiting() + parts > Chat.room) throw new CmdError("still saying the last " + Chat.waiting() + " messages, nothing was added. Say less, others have to read it");
        for(int i = 0; i < text.length(); i += maxTextLength) Chat.add(text.substring(i, Math.min(text.length(), i + maxTextLength)), null);
        b.print((Chat.waiting() > 0 ? "saying, one part after the other: " : "said: ") + text);
    }

    static String players(){
        StringBuilder s = new StringBuilder();
        for(Player p : Groups.player){
            s.append("  ").append(name(p)).append(p == player ? " (you)" : "").append(p.admin ? " admin" : "").append(" · ").append(p.team().name);
            if(p.dead()) s.append(" · dead");
            else{
                Unit u = p.unit();
                s.append(" · ").append(u.type.name).append('@').append(u.tileX()).append(',').append(u.tileY()).append(" hp ").append((int)u.health).append('/').append((int)u.maxHealth);
                if(u.activelyBuilding() && u.buildPlan() != null){
                    var q = u.buildPlan();
                    s.append(q.breaking ? " removing something" : " building " + (q.block == null ? "?" : q.block.name)).append('@').append(q.x).append(',').append(q.y);
                }else if(u.mineTile != null && u.mineTile.drop() != null) s.append(" digging ").append(u.mineTile.drop().name);
            }
            s.append('\n');
        }
        return s.toString();
    }

    static Player findPlayer(String n){
        String q = n.toLowerCase();
        Player hit = null;
        int c = 0;
        for(Player p : Groups.player){
            if(p == player) continue;
            String m = name(p).toLowerCase();
            if(m.equals(q)) return p;
            if(m.contains(q)){
                hit = p;
                c++;
            }
        }
        if(c == 1) return hit;
        throw new CmdError((c == 0 ? "nobody called " : "more than one player fits ") + n + ". Here: " + others());
    }

    static String others(){
        Seq<String> l = new Seq<>();
        for(Player p : Groups.player) if(p != player) l.add(name(p));
        return l.isEmpty() ? "nobody else" : l.toString(", ");
    }

    static String line(){
        if(net.client()) return "multiplayer: connected to " + address + " as " + name(player) + " · " + Groups.player.size() + " players · ping " + netClient.getPing() + " ms" + (state.isPaused() ? " · the server is paused" : "") + "\n";
        if(net.server()) return "multiplayer: this game hosts · " + Groups.player.size() + " players\n";
        return lastEnd != null ? "multiplayer: " + lastEnd + "\n" : "";
    }
}
