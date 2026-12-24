package claudectl;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.core.*;
import mindustry.gen.*;

import java.util.regex.*;

import static mindustry.Vars.*;

/**
 * Understands a few words in the game chat without Claude, so that friends can steer what runs by itself. Anybody may stop it;
 * what moves units or spends materials is only taken from the one person named in the settings.
 */
public class Talk{
    /** Takes wishes like "short of metaglass" or "no more building". @return false when it can't make anything of it */
    public interface Wish{
        boolean hear(String who, String words, boolean chief);
    }

    public static @Nullable Wish steward;

    static final Pattern call = Pattern.compile("(?i)claude|克劳德|小克");
    static final Pattern swarm = Pattern.compile("(?i)swarm\\s*it");
    private static final Pattern place = Pattern.compile("(\\d{1,4})\\s*[,，]\\s*(\\d{1,4})");
    /** the one connection that speaks as the boss: a name can be taken by somebody else once its owner has left */
    private static int bossId = -1;
    private static long saidAt, awayAt;
    private static String last = "";
    private static @Nullable String calling;
    private static long callingAt;

    static void init(){
        Army.say = Talk::say;
    }

    static void reset(){
        calling = null;
    }

    static String boss(){
        return Core.settings.getString("claudectl-boss", "");
    }

    static void boss(String name){
        Core.settings.put("claudectl-boss", name);
        bossId = -1;
    }

    static boolean open(){
        return Core.settings.getBool("claudectl-boss-all", false);
    }

    /** Chinese when the game runs in Chinese, English otherwise. */
    static String tr(String zh, String en){
        return Core.bundle.getLocale().getLanguage().equals("zh") ? zh : en;
    }

    /** Says something on its own account: never twice the same, never in a row. */
    public static void say(String text){
        if(!net.active() || text.equals(last) && Time.timeSinceMillis(saidAt) < 60000) return;
        last = text;
        saidAt = Time.millis();
        Chat.add(text.length() > maxTextLength ? text.substring(0, maxTextLength - 1) + "…" : text, "auto");
    }

    /** Claude is there when a command came in lately or somebody listens for it. */
    static boolean claudeHere(){
        return Listen.waiting.any() || Time.timeSinceMillis(Ctl.heardFrom) < 60000;
    }

    static void heard(String who, String text, Player from){
        if(from == player) return;
        Slice.finish();
        String t = text.trim();
        boolean named = call.matcher(t).find() || t.contains(NetCtl.name(player));
        String words = call.matcher(t.replace(NetCtl.name(player), " ")).replaceAll(" ").replaceAll("[@!！。.~～?？,，、:：]+(?!\\d)", " ").trim().toLowerCase();
        boolean chief = chief(who, from);
        String answer = null;
        if(swarm.matcher(t).find()) answer = !chief ? only() : !Auto.on ? off() : Army.instance.swarm(null, who);
        else if(named || recent() && words.matches("停|停下|停手|stop")) answer = order(words, who, chief);
        if(answer != null){
            say(answer);
            calling = null;
        }else if(steward != null && steward.hear(who, t, chief)){
            //it answers for itself
            calling = null;
        }else if(named){
            calling = who;
            callingAt = Time.millis();
        }
    }

    /** One of our own announcements was just made, so a bare "stop" means us. */
    private static boolean recent(){
        return Time.timeSinceMillis(saidAt) < 60000;
    }

    private static boolean chief(String who, Player from){
        if(open()) return true;
        if(boss().isEmpty() || !who.equalsIgnoreCase(boss())) return false;
        if(bossId != from.id && bossId >= 0 && Groups.player.contains(p -> p.id == bossId)) return false;
        bossId = from.id;
        return true;
    }

    private static String only(){
        return boss().isEmpty() ? tr("我还不知道该听谁的，等 Claude 回来设一下", "I haven't been told whose word counts yet") : tr("这个我只听 " + boss() + " 的", "I only take that from " + boss());
    }

    private static String off(){
        return tr("自动模式没开", "nothing automatic is switched on");
    }

    /** @return the answer, null when it isn't one of the words it knows */
    private static @Nullable String order(String w, String who, boolean chief){
        Vec2 to = null;
        Matcher m = place.matcher(w);
        if(m.find()){
            to = new Vec2(Integer.parseInt(m.group(1)) * 8f, Integer.parseInt(m.group(2)) * 8f);
            w = m.replaceAll("").trim();
        }
        if(w.matches("(请|快|先|都)*(停|停下|停手|停止|住手|别动|别打了|撤|撤退|回来)(一下|吧|了|来)*|stop|halt|come back|retreat")){
            if(!Auto.on) return off();
            if(w.matches(".*(撤|回来|别打|back|retreat).*")){
                Army.instance.stopAll();
                return tr("好，都回家", "all right, everybody comes home");
            }
            Auto.halt(who);
            return tr("好，自动的都停了。要接着来，喊「Claude 继续」", "stopped everything automatic. To go on: Claude continue");
        }
        if(w.matches("(在)?(干嘛|干什么|干啥|做什么|忙什么|忙啥|状态)(呢|啊|呀)?|(在吗|在不在)|status|what are you doing|you there")){
            if(claudeHere() && w.matches("在吗|在不在|you there")) return null;
            return doing();
        }
        if(w.matches("(继续|接着来|开始|动起来)(吧|干活)?|continue|go on|resume")){
            if(!chief) return only();
            if(Auto.halted == null) return Auto.on ? tr("没停着呢，", "I never stopped, ") + doing() : off();
            Auto.resume(who);
            return tr("好，接着来", "going on");
        }
        if(w.matches("(都)?(交给你|归你|你来|你自己打)(了|吧)*|it's yours|its yours|take over")){
            if(!chief) return only();
            if(!Auto.on) return off();
            Role.handed = true;
            Army.instance.mode("auto", null, who);
            return tr("好，交给我，我自己定：守家优先，打得动就出击。喊「我来」就还给你", "it's mine: defence first, attack when it pays. Say I'm back to take it again");
        }
        if(w.matches("(我|我们)(来|回来)(了|吧)?|陪玩|i'm back|im back")){
            if(!chief) return only();
            Role.handed = false;
            Army.instance.mode("mine", null, who);
            return tr("好，听你们的，我打下手", "all yours, I lend a hand");
        }
        String mode = w.matches("(去|都去|全去)?(挖矿|采矿|种田|发育)(吧|去)?|mine|economy") ? "mine" : w.matches("(全体|都|来|回来)?(防守|防御|守家|回防|守住)(吧|了)?|defend|guard") ? "defend"
            : w.matches("(全体|都|去)?(进攻|攻击|打|开打|冲)(吧|了|他们)?|attack") ? "attack" : w.matches("(随便|自动|你看着办|自己看着办)(吧|模式)?|auto") ? "auto" : null;
        if(mode != null){
            if(!chief) return only();
            if(!Auto.on) return off();
            String r = Army.instance.mode(mode, mode.equals("attack") ? to : null, who);
            if(!r.startsWith("army:")) return tr("那里没有敌方建筑", r);
            return switch(mode){
                case "mine" -> tr("好，先发育：能挖的去挖矿，能打的守家", "digging, fighters stay at home");
                case "defend" -> tr("好，全体防守", "everybody defends");
                case "attack" -> tr("好，集合，算过打得动就一起上", "gathering, we go together when the odds are good");
                default -> tr("好，我自己看着办：先守家，打得动再出击", "I decide myself: defence first, attack when it pays");
            };
        }
        if(w.matches("听大家的|听所有人的|listen to everybody") && who.equalsIgnoreCase(boss()) && chief){
            Core.settings.put("claudectl-boss-all", true);
            return tr("好，这局大家说的都算", "everybody's word counts now");
        }
        if(w.matches("只听我的|listen only to me") && who.equalsIgnoreCase(boss())){
            Core.settings.put("claudectl-boss-all", false);
            return tr("好，只听你的", "only yours again");
        }
        return null;
    }

    private static String doing(){
        if(Auto.halted != null) return tr("停着呢，" + Auto.halted + " 让我停的", "stopped by " + Auto.halted);
        if(!Auto.on) return off();
        ObjectIntMap<String> what = new ObjectIntMap<>();
        for(Unit u : player.team().data().units){
            String k = Herd.holds(u, "mine") ? tr("挖矿", "digging") : Herd.holds(u, "fix") ? tr("修补", "repairing") : Herd.holds(u, "army") ? tr("守家打仗", "fighting") : Herd.holds(u, "heal") ? tr("养伤", "healing") : null;
            if(k != null) what.increment(k);
        }
        Seq<String> l = new Seq<>();
        for(var e : what) l.add(e.value + tr(" 个在", " ") + e.key);
        var top = Auto.board.all(null);
        return (l.isEmpty() ? tr("没有闲兵可用", "no units to lead") : l.toString(tr("，", ", "))) + (top.isEmpty() ? "" : tr("；最急的：", "; most urgent: ") + top.first().what);
    }

    static void frame(){
        if(calling == null || Time.timeSinceMillis(callingAt) < 15000) return;
        if(!claudeHere() && Auto.on && Time.timeSinceMillis(awayAt) > 180000){
            awayAt = Time.millis();
            say(tr("我现在不在线，自动模式开着。听得懂：停、继续、挖矿、防守、进攻、自动、在干嘛", "I'm away, the automatic mode is on. I understand: stop, continue, mine, defend, attack, auto, status"));
        }
        calling = null;
    }
}
