package claudectl;

import arc.*;
import arc.files.*;
import arc.func.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.content.TechTree.*;
import mindustry.ctype.*;
import mindustry.core.*;
import mindustry.core.GameState.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.game.*;
import mindustry.game.Saves.*;
import mindustry.gen.*;
import mindustry.maps.Map;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.power.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** The command language. */
public class Cmd{
    static final String help = """
        One command per line (or separated by ;). Positions are tiles: 50,60 · core · core+5,-3 · me · spawn. Rotation: 0-3 or > ^ < v.
        Put ? in front of an order to check it without placing anything: also shows what would mix or jam, what the core lacks, what the drills stand on.
        LOOK  status [all] (what to look at first comes numbered) | map [pos] [r] [path] | map all | at pos | ores [item] [pos] | builds [name] [idle] [pos r] | units [mine|enemy|type] | waves [n] | path | power | queue | log [n]
              builds enemy [name|turrets] [pos r] | threat pos [pos] [air|ground] (enemy turrets that reach a place, or a straight way there)
              odds <units> <building|#unit|pos> [direct] (go or don't: way with the least fire, health left, seconds, what decides it; sends nobody)
              mix [pos r] (belts with more than one kind of item: which ones jam, where the other kind gets in, what will mix later)
              blocks [category] | info <name> | maps | saves | research
        BUILD build <block> pos… [rot] [set=item, unit, or for bridges and drivers the place they point at] | line <block> pos pos… | rect <block> pos pos | belt <conveyor|conduit…> from to [carry=item]
              mine <item> [drills] [near=pos] [r=n] [drill=name] [belt=name] [to=pos] | remove pos [pos] | rotate pos rot | copy pos pos to [rot] | schem list|info|reload|save|place
              config pos <value|none> | link pos pos… | unlink pos pos | rebuild | cancel [pos|all] | first pos
        PLANT plant <blueprint> [item=core|mine|x,y…] [out=core|x,y|none] [near=pos] [r=n] [edge=ok] [by=driver] [pick=n]: finds the place, lays every belt, pipe and node, builds it, repairs it and reports when it runs. ?plant … only shows the best places
              plant status | plant check (looks at the machines once more) | plant stop | plant go | water <pos [pos]|block> [from=pos] [liquid=oil] (pipes for drills and machines) | ammo <pos [pos]|turret name> [item=…] [from=pos] (one belt for all of them)
        SELF  go pos [stay] | dig <item>|stop | take <item> [n] [pos] | put pos | drop | feed <item> [block|pos] | supply pos… [items] | supply [pos] off (keep stocked by hand) | shoot auto|off|pos
        UNITS cmd <all|type|#id,#id|pos:r> move pos… [attack pos] | attack pos|#id | <command name> | stop | stance <name> [off]
        AUTO  auto (what works by itself, and the board of what is needed) | auto on|off | auto <job> on|off | auto <job> … (its settings) | auto log [n] (what it did and why) | auto boss <name> (whose words count in the game chat) | auto lessons (what people changed about our buildings) | auto times
        TIME  step|wait <ticks|10s|2m> [!] | until <cond>[,cond] [max=time] [!] | wave (send the next one now) | speed max|1|4… | resume | pause
              conds: built · planted (every plant, water and ammo order runs or says why not) · wave · wave=5 · clear · jobs · idle · copper>=500 · dagger>=3 · core<80 · near=pos:r (enemy units there)
              arrived or arrived=dagger (commanded units are there) · lost=5 (units of yours). ! = don't stop on losses.
        GAME  start <map> [survival|attack|sandbox|pvp] [winwave=n] | sector <name> | save <name> | load <name> | import <path of a save file> | quit
        PLAY TOGETHER  join <address[:port]> [name] [color=d97757] | leave | say <text> | chat [n] | players | news (what changed since the last look)
              follow <player>|off | help <player> (follow and build along) | retreat on|off (go home when badly hurt, on by default)
              background on|off|blind (mute and 30 fps, for a second window beside somebody's own game; blind: draws nothing at all, for the fastest stepping)
              listen [20m] [losses]: sent alone. Returns when somebody speaks, the server shows a message, the match ends or you are disconnected (losses: also when something of yours is hit).
              Other commands go on beside it, so leave it running in the background to stay reachable. What was said before is not missed.
              On a server the clock can't be stopped: step and until wait in real time and end early when somebody speaks or something is lost.
        SEE   shot [name] [pos] [zoom=px per tile] [grid] [ui]
        STOP  mdt --stop ends the step, wait or batch that is running. A wait on a server also ends by itself when the next command comes in.
        TEST  cheat give|fill|set|spawn|kill|heal|ammo|free|clear|storm|tally|wave|rule|unlock … (counted and shown in status)
        """;

    static class Args{
        final Seq<String> words = new Seq<>();
        final ObjectMap<String, String> opts = new ObjectMap<>();
        int i;

        Args(String line, boolean keepConds){
            for(String w : line.trim().split("\\s+")){
                int e = w.indexOf('=');
                if(!keepConds && e > 0 && w.substring(0, e).matches("[a-z]+")) opts.put(w.substring(0, e), w.substring(e + 1));
                else words.add(w);
            }
        }

        boolean has(){
            return i < words.size;
        }

        String next(String what){
            if(i >= words.size) throw new CmdError("missing: " + what);
            return words.get(i++);
        }

        String peek(){
            return i < words.size ? words.get(i) : "";
        }

        boolean flag(String f){
            int k = words.indexOf(f);
            if(k < i) return false;
            words.remove(k);
            return true;
        }

        int integer(String what){
            String s = next(what);
            try{
                return Integer.parseInt(s);
            }catch(NumberFormatException e){
                throw new CmdError(what + " should be a number, got " + s);
            }
        }

        int opt(String k, int def){
            String s = opts.get(k);
            return s == null ? def : Strings.parseInt(s, def);
        }
    }

    // ---- names and places ----

    static int[] pos(String s){
        int bx = 0, by = 0;
        //50,60 · core · core+5,-3 · core,10 (same column) · core-4 (same row)
        var m = java.util.regex.Pattern.compile("^(?:(core|me|spawn|enemy)([+-]\\d+)?(?:,([+-]?\\d+))?|(-?\\d+),(-?\\d+))$").matcher(s);
        if(!m.matches()) throw new CmdError("not a position: " + s + " (use 50,60 · core+5,-3 · me · spawn · enemy)");
        String base = m.group(1);
        if(base != null) switch(base){
            case "core" -> {
                CoreBuild c = player.team().core();
                if(c == null) throw new CmdError("you have no core");
                bx = c.tile.x;
                by = c.tile.y;
            }
            case "me" -> {
                if(player.dead()) throw new CmdError("your unit is dead right now");
                bx = player.unit().tileX();
                by = player.unit().tileY();
            }
            case "spawn" -> {
                Tile t = spawner.getFirstSpawn();
                if(t == null) throw new CmdError("this map has no ground spawn");
                bx = t.x;
                by = t.y;
            }
            case "enemy" -> {
                CoreBuild c = null;
                for(var d : state.teams.active) if(d.team != player.team() && d.hasCore()) c = d.core();
                if(c == null) throw new CmdError("there is no enemy core");
                bx = c.tile.x;
                by = c.tile.y;
            }
        }
        if(base == null) return new int[]{num(m.group(4)), num(m.group(5))};
        return new int[]{bx + num(m.group(2)), by + num(m.group(3))};
    }

    private static int num(String s){
        if(s == null) return 0;
        if(s.startsWith("+")) s = s.substring(1);
        return Integer.parseInt(s);
    }

    static boolean isPos(String s){
        return s.matches("(core|me|spawn|enemy)([+-]\\d+)?(,.*)?|-?\\d+,.*");
    }

    static Integer rotOrNull(String s){
        return switch(s){
            case "0", ">", "r", "right" -> 0;
            case "1", "^", "u", "up" -> 1;
            case "2", "<", "l", "left" -> 2;
            case "3", "v", "d", "down" -> 3;
            default -> null;
        };
    }

    static <T extends MappableContent> T find(Seq<T> all, String name, String kind){
        String n = name.toLowerCase();
        T exact = all.find(c -> c.name.equalsIgnoreCase(n));
        if(exact != null) return exact;
        Seq<T> hit = all.select(c -> c.name.toLowerCase().startsWith(n));
        if(hit.isEmpty()) hit = all.select(c -> c.name.toLowerCase().contains(n));
        if(hit.size == 1) return hit.first();
        if(hit.isEmpty()) throw new CmdError("no " + kind + " called " + name);
        hit.truncate(12);
        throw new CmdError(name + " could be: " + hit.toString(", ", c -> c.name));
    }

    static Block block(String s){
        return find(content.blocks().select(b -> b.buildVisibility != mindustry.world.meta.BuildVisibility.hidden && !(b instanceof ConstructBlock)), s, "block");
    }

    static Item item(String s){
        return find(content.items(), s, "item");
    }

    static UnitType unit(String s){
        return find(content.units().select(u -> !u.internal), s, "unit");
    }

    static UnlockableContent anyContent(String s){
        Seq<UnlockableContent> l = new Seq<>();
        l.addAll(content.blocks().select(b -> b.buildVisibility != mindustry.world.meta.BuildVisibility.hidden || b.itemDrop != null));
        l.addAll(content.units().select(u -> !u.internal));
        l.addAll(content.items());
        l.addAll(content.liquids());
        l.addAll(content.sectors());
        return find(l, s, "thing");
    }

    static int ticks(String s){
        var m = java.util.regex.Pattern.compile("^(\\d+(?:\\.\\d+)?)(s|m|t)?$").matcher(s);
        if(!m.matches()) throw new CmdError("not a time: " + s + " (600 ticks, 10s, 2m)");
        float v = Float.parseFloat(m.group(1));
        String u = m.group(2);
        return Math.max(1, Math.round("s".equals(u) ? v * 60 : "m".equals(u) ? v * 3600 : v));
    }

    static void local(){
        if(net.active()) throw new CmdError("not while connected to a server, use leave first");
    }

    static void follow(Ctl.Batch b, String who, boolean assist){
        needGame();
        if(who.isEmpty()) throw new CmdError("missing: player name, or off");
        if(who.equals("off")){
            Pilot.friend = null;
            Pilot.assist = false;
            b.print("not following anyone");
            return;
        }
        Pilot.friend = NetCtl.findPlayer(who);
        Pilot.assist = assist;
        Pilot.goal = null;
        b.print((assist ? "following and building along with " : "following ") + NetCtl.name(Pilot.friend) + "; own build orders come first");
    }

    static void needGame(){
        if(state.isMenu()) throw new CmdError("no match is running, use: start <map> <mode>");
    }

    // ---- dispatch ----

    static void run(Ctl.Batch b, String line){
        boolean dry = line.startsWith("?");
        if(dry) line = line.substring(1).trim();
        else if(line.endsWith(" ?") && !line.startsWith("say ")){
            dry = true;
            line = line.substring(0, line.length() - 2).trim();
        }
        String verb = line.split("\\s+")[0];
        String rest = line.substring(verb.length());
        Args a = new Args(rest, verb.equals("until"));
        if(rest.isBlank()) a.words.clear();

        switch(verb){
            case "help" -> {
                if(a.has()) follow(b, String.join(" ", a.words), true);
                else b.print(help);
            }
            case "follow" -> follow(b, String.join(" ", a.words), false);
            case "assist" -> follow(b, String.join(" ", a.words), true);
            case "background" -> {
                String w = a.next("on, off or blind");
                if(w.equals("blind")){
                    b.print(Ctl.blind(true) ? "nothing is drawn any more, stepping is much faster: background off draws again" : "can't stop drawing in this version");
                    Core.settings.put("fpscap", 30);
                    //another window that takes the focus would stop this one for good
                    Core.settings.put("backgroundpause", false);
                    return;
                }
                Ctl.blind(false);
                boolean on = w.equals("on");
                for(String k : new String[]{"musicvol", "sfxvol", "ambientvol"}) Core.settings.put(k, on ? 0 : 100);
                Core.settings.put("fpscap", on ? 30 : 120);
                b.print(on ? "muted and limited to 30 frames per second, for a window that nobody looks at" : "sound on, up to 120 frames per second");
            }
            case "retreat" -> {
                Pilot.retreat = a.next("on or off").equals("on");
                b.print("falling back when badly hurt: " + (Pilot.retreat ? "on" : "off"));
            }
            case "join" -> {
                String addr = a.next("address");
                Seq<String> n = new Seq<>();
                while(a.has()) n.add(a.next(""));
                NetCtl.join(b, addr, n.isEmpty() ? null : n.toString(" "), a.opts.get("color"));
            }
            case "leave" -> NetCtl.leave(b);
            case "say" -> NetCtl.say(b, rest);
            case "chat" -> {
                int n = a.has() ? a.integer("how many") : 15;
                for(int i = Math.max(0, NetCtl.chat.size - n); i < NetCtl.chat.size; i++) b.print("   💬 " + NetCtl.chat.get(i));
                if(NetCtl.chat.isEmpty()) b.print("nobody said anything yet");
                NetCtl.chatSeen = NetCtl.chatTotal;
            }
            case "players" -> {
                needGame();
                b.print(NetCtl.players());
            }
            case "listen" -> throw new CmdError("listen is sent alone, so that other commands go on beside it: mdt listen 20m");
            case "news", "n" -> b.print(Ctl.news());
            case "status", "s" -> b.print(View.status(a.flag("all")));
            case "map" -> {
                needGame();
                if(a.flag("all")){
                    b.print(View.overview());
                    return;
                }
                boolean path = a.flag("path");
                int[] c = a.has() && isPos(a.peek()) ? pos(a.next("")) : pos("core");
                int hw = 22, hh = 16;
                if(a.has()){
                    String r = a.next("");
                    if(r.contains("x")){
                        hw = Strings.parseInt(r.split("x")[0], 44) / 2;
                        hh = Strings.parseInt(r.split("x")[1], 32) / 2;
                    }else hw = hh = Strings.parseInt(r, 20);
                }
                b.print(View.map(c[0], c[1], Mathf.clamp(hw, 1, 75), Mathf.clamp(hh, 1, 60), path));
            }
            case "at" -> {
                needGame();
                do{
                    int[] p = pos(a.next("position"));
                    b.print(View.at(p[0], p[1]));
                }while(a.has());
            }
            case "ores" -> {
                needGame();
                Item only = a.has() && !isPos(a.peek()) ? item(a.next("")) : null;
                int[] c = a.has() ? pos(a.next("")) : player.team().core() != null ? pos("core") : new int[]{world.width() / 2, world.height() / 2};
                b.print(View.ores(only, c[0], c[1], only == null ? 3 : 8));
            }
            case "builds" -> {
                needGame();
                boolean idle = a.flag("idle"), foe = a.flag("enemy");
                String f = a.has() && !isPos(a.peek()) ? a.next("") : null;
                Point2 near = null;
                int r = 10;
                if(a.has()){
                    int[] p = pos(a.next(""));
                    near = new Point2(p[0], p[1]);
                    if(a.has()) r = a.integer("radius");
                }
                String s = foe ? View.enemyBuilds(f, near, r) : View.builds(f, idle, near, r);
                b.print(s.isEmpty() ? (idle ? "everything is working" : "none") : s);
            }
            case "mix" -> {
                needGame();
                Point2 near = null;
                int r = 15;
                if(a.has()){
                    int[] p = pos(a.next(""));
                    near = new Point2(p[0], p[1]);
                    if(a.has()) r = a.integer("radius");
                }
                b.print(Flow.mix(near, r));
            }
            case "threat" -> {
                needGame();
                boolean ground = a.flag("ground");
                a.flag("air");
                int[] p = pos(a.next("position"));
                b.print(View.threat(p, a.has() ? pos(a.next("")) : null, !ground));
            }
            case "units" -> {
                needGame();
                b.print(View.units(a.has() ? a.next("") : "all"));
            }
            case "odds" -> {
                needGame();
                b.print(odds(a));
            }
            case "waves" -> {
                needGame();
                b.print(View.waves(a.has() ? Mathf.clamp(a.integer("how many"), 1, 60) : 8));
            }
            case "path" -> {
                needGame();
                b.print(View.pathText());
            }
            case "power" -> {
                needGame();
                String s = View.power(true);
                b.print(s.isEmpty() ? "no power grid" : s);
            }
            case "queue" -> {
                needGame();
                queue(b);
            }
            case "log" -> {
                int n = a.has() ? a.integer("how many") : 20;
                for(int i = Math.max(0, Ctl.log.size - n); i < Ctl.log.size; i++) b.print(Ctl.log.get(i));
                if(Ctl.log.isEmpty()) b.print("nothing yet");
            }
            case "blocks" -> {
                needGame();
                b.print(View.blocks(a.has() ? a.next("") : null));
            }
            case "info" -> {
                do b.print(View.info(anyContent(a.next("name"))));
                while(a.has());
            }
            case "maps" -> maps(b);
            case "saves" -> {
                for(SaveSlot s : control.saves.getSaveSlots()) b.print("  " + s.getName() + " · " + s.getDate() + " · wave " + s.getWave() + (s.isSector() ? " · campaign" : ""));
                if(control.saves.getSaveSlots().isEmpty()) b.print("no saves");
            }

            case "build", "line", "rect", "belt", "mine", "battery", "onsite", "station", "handed", "side", "copy", "schem", "remove", "rotate", "rebuild" -> {
                Plan.over = a.flag("over");
                try{
                    order(b, verb, a, dry, (dry ? "?" : "") + line);
                }finally{
                    Plan.over = false;
                }
            }
            case "plant" -> Plant.command(b, rest, dry);
            case "water" -> Serve.water(b, a, dry);
            case "ammo" -> Serve.ammo(b, a, dry);
            case "cancel" -> {
                needGame();
                if(!a.has() || a.peek().equals("all")){
                    int n = Pilot.waiting.size + Pilot.held.size + (player.dead() ? 0 : player.unit().plans.size);
                    Pilot.waiting.clear();
                    Pilot.held.clear();
                    Pilot.last.clear();
                    if(!player.dead()) player.unit().plans.clear();
                    control.input.lastPlans.clear();
                    Pilot.jobs.clear();
                    Pilot.supplies.clear();
                    Plant.drop();
                    b.print("dropped " + n + " plans and all errands");
                }else{
                    int[] p = pos(a.next(""));
                    int n = 0;
                    if(!player.dead()){
                        var it = player.unit().plans.iterator();
                        while(it.hasNext()){
                            BuildPlan q = it.next();
                            Block k = q.block == null ? Blocks.air : q.block;
                            if(Plan.lo(k, q.x) <= p[0] && Plan.hi(k, q.x) >= p[0] && Plan.lo(k, q.y) <= p[1] && Plan.hi(k, q.y) >= p[1]){
                                it.remove();
                                n++;
                            }
                        }
                    }
                    b.print("dropped " + n + " plans");
                }
            }
            case "first" -> {
                needGame();
                int[] p = pos(a.next("position"));
                if(player.dead()) throw new CmdError("your unit is dead right now");
                var plans = player.unit().plans;
                int idx = plans.indexOf(q -> q.x == p[0] && q.y == p[1]);
                if(idx < 0) throw new CmdError("nothing queued at " + p[0] + "," + p[1]);
                BuildPlan q = plans.removeIndex(idx);
                plans.addFirst(q);
                b.print("first in the queue: " + (q.breaking ? "remove" : q.block.name));
            }
            case "config" -> config(b, a);
            case "link", "unlink" -> link(b, a, verb.equals("link"));

            case "go" -> {
                needGame();
                boolean stay = a.flag("stay");
                int[] p = pos(a.next("position"));
                Pilot.goal = new Vec2(p[0] * 8, p[1] * 8);
                Pilot.hold = stay;
                b.print("flying to " + p[0] + "," + p[1] + (stay ? " and staying there" : ""));
            }
            case "dig" -> {
                needGame();
                String w = a.next("item or stop");
                if(w.equals("stop")){
                    Pilot.digItem = null;
                    Pilot.digTile = null;
                    if(!player.dead()) player.unit().mineTile = null;
                    b.print("stopped digging");
                }else{
                    Item it = item(w);
                    if(player.dead()) throw new CmdError("your unit is dead right now");
                    Unit u = player.unit();
                    if(!u.canMine() || !u.canMine(it)) throw new CmdError(u.type.name + " can't dig " + it.name);
                    Tile t = Pilot.findDig(u, it);
                    if(t == null) throw new CmdError("no " + it.name + " that this unit can reach");
                    Pilot.digItem = it;
                    Pilot.digTile = t;
                    CoreBuild c = player.team().core();
                    b.print("digging " + it.name + " at " + t.x + "," + t.y + (c != null && !t.within(c, mineTransferRange) ? ", too far for the core to pull it in, so it is carried home in loads" : "") + "; pauses while building");
                }
            }
            case "take" -> {
                needGame();
                Item it = item(a.next("item"));
                int n = a.has() && !isPos(a.peek()) ? a.integer("amount") : 999;
                int[] p = pos(a.has() ? a.next("") : "core");
                Pilot.jobs.add(Pilot.take(own(p), it, n));
                b.print("will take " + it.name + " from " + own(p).block.name);
            }
            case "put" -> {
                needGame();
                Building t = own(pos(a.next("position")));
                Pilot.jobs.add(Pilot.put(t));
                b.print("will put the carried items into " + t.block.name);
            }
            case "drop" -> {
                needGame();
                if(!player.dead()) Call.dropItem(0f);
                b.print("dropped what was carried");
            }
            case "feed" -> {
                needGame();
                Item it = item(a.next("ammo item"));
                Seq<Building> l = new Seq<>();
                if(a.has() && isPos(a.peek())) while(a.has()) l.add(own(pos(a.next(""))));
                else{
                    String f = a.has() ? a.next("") : "";
                    for(Building x : player.team().data().buildings) if(x.block instanceof ItemTurret t && t.name.contains(f) && t.ammoTypes.containsKey(it)) l.add(x);
                }
                l.removeAll(x -> !(x.block instanceof ItemTurret t) || !t.ammoTypes.containsKey(it));
                if(l.isEmpty()) throw new CmdError("no turret of yours takes " + it.name);
                Pilot.jobs.add(Pilot.feed(l, it));
                b.print("will carry " + it.name + " to " + l.size + " turrets");
            }
            case "supply" -> {
                needGame();
                if(!a.has()){
                    for(var e : Pilot.supplies) b.print("  " + e.key.block.name + "@" + e.key.tile.x + "," + e.key.tile.y + ": " + e.value.toString(" ", i -> i.name));
                    if(Pilot.supplies.isEmpty()) b.print("nothing is being supplied by hand");
                    return;
                }
                if(a.peek().equals("off")){
                    Pilot.supplies.clear();
                    b.print("no longer supplying anything by hand");
                    return;
                }
                Seq<Building> l = new Seq<>();
                while(a.has() && isPos(a.peek())) l.add(own(pos(a.next(""))));
                if(l.isEmpty()) throw new CmdError("missing: position of the building to keep stocked");
                if(a.flag("off")){
                    for(Building x : l) Pilot.supplies.remove(x);
                    b.print("stopped supplying " + l.toString(", ", x -> x.block.name));
                    return;
                }
                Seq<Item> items = new Seq<>();
                while(a.has()) items.add(item(a.next("")));
                for(Building x : l){
                    Seq<Item> k = items.isEmpty() ? content.items().select(i -> x.block.consumesItem(i) || x.acceptStack(i, 1, player.dead() ? null : player.unit()) > 0) : items;
                    if(x.block instanceof ItemTurret t && items.isEmpty()) k = new Seq<Item>().add(t.ammoTypes.keys().toSeq().first());
                    if(k.isEmpty()) throw new CmdError(x.block.name + " takes no items right now, name them: supply " + x.tile.x + "," + x.tile.y + " <item>…");
                    Pilot.supplies.put(x, k);
                    b.print("keeping " + x.block.name + "@" + x.tile.x + "," + x.tile.y + " stocked by hand with " + k.toString(", ", i -> i.name));
                }
            }
            case "shoot" -> {
                needGame();
                String w = a.next("auto, off or a position");
                Pilot.shootAt = null;
                Pilot.autoShoot = w.equals("auto");
                if(!w.equals("auto") && !w.equals("off")){
                    int[] p = pos(w);
                    Pilot.shootAt = new Vec2(p[0] * 8, p[1] * 8);
                }
                b.print("shooting: " + w);
            }
            case "cmd" -> command(b, a);
            case "auto" -> auto(b, a);

            case "step", "wait" -> {
                boolean q = a.flag("!");
                blockIfFailed(b, q);
                Ctl.step(b, Mathf.clamp(ticks(a.next("how long")), 1, 216000), null, null, q);
            }
            case "until" -> {
                boolean q = a.flag("!");
                blockIfFailed(b, q);
                until(b, a, q);
            }
            case "wave" -> {
                needGame();
                if(net.client()){
                    if(!player.admin) throw new CmdError("only the server's admins can send a wave early");
                    Call.adminRequest(player, mindustry.net.Packets.AdminAction.wave, null);
                    b.print("asked the server for the next wave");
                    return;
                }
                if(!state.rules.waves) throw new CmdError("this match has no waves");
                if(!state.rules.waveSending) throw new CmdError("this map doesn't let players send waves early");
                logic.skipWave();
                b.print("sent the next wave now, " + View.waveLine());
            }
            case "speed" -> {
                String w = a.next("max or a multiple of real time");
                Ctl.pace = w.equals("max") ? 0 : Mathf.clamp(Strings.parseFloat(w, 1f), 0.1f, 200f);
                b.print("steps run " + (Ctl.pace == 0 ? "as fast as possible" : "at " + w + "× real time"));
            }
            case "resume" -> {
                needGame();
                local();
                state.set(State.playing);
                b.print("the match now runs in real time until: pause");
            }
            case "pause" -> {
                needGame();
                local();
                state.set(State.paused);
                b.print("paused at t" + (long)state.tick);
            }

            case "start" -> {
                local();
                start(b, a);
            }
            case "sector" -> {
                local();
                sector(b, a);
            }
            case "save" -> {
                needGame();
                local();
                String n = a.next("name");
                SaveSlot old = control.saves.getSaveSlots().find(s -> s.getName().equals(n) && !s.isSector());
                Pilot.remember();
                if(state.rules.sector != null){
                    control.saves.saveSector(state.rules.sector);
                    b.print("saved the campaign sector (campaign saves have no name of their own)");
                }else{
                    if(old != null) old.save();
                    else control.saves.addSave(n).setAutosave(false);
                    b.print("saved as " + n);
                }
            }
            case "load" -> {
                local();
                String n = String.join(" ", a.words);
                SaveSlot s = control.saves.getSaveSlots().find(x -> x.getName().equals(n));
                if(s == null) throw new CmdError("no save called " + n + ", see: saves");
                hideDialogs();
                if(s.isSector() && s.getSector() != null && s.getSector().save == s){
                    control.playSector(s.getSector());
                    waitWorld(b, "loaded " + n);
                    return;
                }
                ui.loadAnd(() -> {
                    try{
                        net.reset();
                        s.load();
                        //the game would write its own progress into it every minute, and the next load would start from there
                        s.setAutosave(false);
                        state.rules.editor = false;
                        state.rules.sector = null;
                        state.set(State.paused);
                    }catch(Throwable t){
                        Log.err(t);
                        logic.reset();
                    }
                });
                waitWorld(b, "loaded " + n);
            }
            case "import" -> {
                local();
                if(state.isGame()) throw new CmdError("a match is open, use: quit");
                Seq<String> n = new Seq<>();
                while(a.has()) n.add(a.next(""));
                arc.files.Fi f = new arc.files.Fi(n.toString(" "), arc.Files.FileType.absolute);
                if(!f.exists() || !mindustry.io.SaveIO.isSaveValid(f)) throw new CmdError("no save file at " + n.toString(" "));
                try{
                    SaveSlot s = control.saves.importSave(f);
                    s.setAutosave(false);
                    s.setName(f.nameWithoutExtension());
                    b.print("imported, now: load " + s.getName());
                }catch(java.io.IOException e){
                    throw new CmdError("can't read it: " + e.getMessage());
                }
            }
            case "quit" -> {
                needGame();
                local();
                hideDialogs();
                logic.reset();
                b.print("back in the menu, unsaved progress is gone");
            }
            case "research" -> {
                local();
                research(b, a);
            }
            case "shot" -> {
                boolean g = a.flag("grid"), u = a.flag("ui");
                String n = a.has() && !isPos(a.peek()) ? a.next("") : "shot";
                float x = Core.camera.position.x, y = Core.camera.position.y;
                if(a.has()){
                    int[] p = pos(a.next(""));
                    x = p[0] * 8;
                    y = p[1] * 8;
                }
                Shot.take(b, n, x, y, Mathf.clamp(Strings.parseFloat(a.opts.get("zoom", "0"), 0f), 0f, 64f), g, u);
            }
            case "cheat" -> {
                needGame();
                Cheat.run(b, a);
            }
            case "js" -> {
                if(net.active()) throw new CmdError("no scripts in multiplayer");
                if(!Core.settings.getBool("claudectl-js", false)) throw new CmdError("running scripts is off. It can only be switched on in the game: Settings, Claude 操控");
                String r = mods.getScripts().runConsole(rest);
                if(state.isGame()) state.rules.tags.put(Cheat.key, "" + (Cheat.count() + 1));
                b.print("[CHEAT] js: " + r);
            }
            default -> {
                //the class is only there in builds made for the tests
                if(verb.equals("test") && !net.active()) try{
                    b.print(String.valueOf(Class.forName("claudectl.Tests").getDeclaredMethod("run", String.class).invoke(null, a.next("which"))));
                    return;
                }catch(ClassNotFoundException ignored){
                }catch(java.lang.reflect.InvocationTargetException e){
                    if(e.getCause() instanceof CmdError c) throw c;
                    throw new RuntimeException(e.getCause());
                }catch(ReflectiveOperationException e){
                    throw new RuntimeException(e);
                }
                throw new CmdError("unknown command " + verb + ", see: help");
            }
        }
    }

    /** Time only moves on when the orders before it went through, so a typo doesn't cost a wave. */
    static void blockIfFailed(Ctl.Batch b, boolean force){
        if(b.failed && !force){
            b.index = b.lines.length;
            throw new CmdError("time not advanced and the rest not run, because something above was refused. Fix it, or add ! to go on anyway");
        }
        b.failed = false;
    }

    /** Whether something of ours stands where that was: it was put back or something else took its place. */
    private static boolean taken(Block b, int x, int y){
        for(int cx = Plan.lo(b, x); cx <= Plan.hi(b, x); cx++) for(int cy = Plan.lo(b, y); cy <= Plan.hi(b, y); cy++){
            Building o = world.build(cx, cy);
            if(o != null && o.team == player.team() && !(o instanceof ConstructBuild)) return true;
        }
        return false;
    }

    static Building own(int[] p){
        Building x = world.build(p[0], p[1]);
        if(x == null || x.team != player.team()) throw new CmdError("no building of yours at " + p[0] + "," + p[1]);
        return x;
    }

    // ---- orders ----

    static void order(Ctl.Batch b, String verb, Args a, boolean dry, String line){
        needGame();
        if(!state.rules.editor && player.team().core() == null && !state.rules.infiniteResources) throw new CmdError("you have no core to build from");
        Seq<BuildPlan> want = new Seq<>(), ok = new Seq<>();
        String head = null;
        boolean front = a.flag("first");
        boolean funded = verb.equals("rebuild") && a.flag("funded");
        boolean checked = false, mixed = a.flag("mixed");
        if(a.flag("anyway")) b.anyway = true;

        switch(verb){
            case "build" -> {
                Block k = block(a.next("block"));
                Seq<int[]> at = new Seq<>();
                int rot = 0;
                while(a.has()){
                    String w = a.next("");
                    Integer r = isPos(w) ? null : rotOrNull(w);
                    if(r != null) rot = r;
                    else at.add(pos(w));
                }
                if(at.isEmpty()) throw new CmdError("missing: position");
                Object cfg = a.opts.containsKey("set") ? value(a.opts.get("set")) : null;
                for(int[] p : at){
                    //what a bridge, driver or node points at is written as a place on the map
                    boolean points = cfg instanceof String t && isPos(t) && (k instanceof ItemBridge || k instanceof MassDriver);
                    int[] to = points ? pos((String)cfg) : null;
                    want.add(new BuildPlan(p[0], p[1], rot, k, points ? new Point2(to[0] - p[0], to[1] - p[1]) : cfg));
                }
            }
            case "line" -> {
                Block k = block(a.next("block"));
                Seq<int[]> at = new Seq<>();
                Integer rot = null;
                while(a.has()){
                    String w = a.next("");
                    Integer r = isPos(w) ? null : rotOrNull(w);
                    if(r != null) rot = r;
                    else at.add(pos(w));
                }
                if(at.size < 2) throw new CmdError("a line needs at least two positions");
                line(k, at, rot, want);
            }
            case "rect" -> {
                Block k = block(a.next("block"));
                int[] p = pos(a.next("corner")), q = pos(a.next("other corner"));
                boolean hollow = a.flag("hollow");
                int x0 = Math.min(p[0], q[0]), x1 = Math.max(p[0], q[0]), y0 = Math.min(p[1], q[1]), y1 = Math.max(p[1], q[1]);
                for(int x = x0; x + k.size - 1 <= x1; x += k.size) for(int y = y0; y + k.size - 1 <= y1; y += k.size){
                    if(hollow && x > x0 && y > y0 && x + 2 * k.size - 1 <= x1 && y + 2 * k.size - 1 <= y1) continue;
                    want.add(new BuildPlan(x + (k.size - 1) / 2, y + (k.size - 1) / 2, 0, k));
                }
            }
            case "belt" -> {
                Block k = block(a.next("belt block"));
                int[] p = pos(a.next("from")), q = pos(a.next("to"));
                Item goods = a.opts.containsKey("carry") ? item(a.opts.get("carry")) : null;
                Plan.Route r = Plan.neat(k, p[0], p[1], q[0], q[1], null, goods, Plan.route(k, p[0], p[1], q[0], q[1], null, goods));
                want.addAll(r.plans);
                checked = true;
                BuildPlan f = r.plans.first(), l = r.plans.peek();
                head = k.name + " route " + f.x + "," + f.y + " → " + l.x + "," + l.y + ": " + r.length + " pieces" + (r.bridges > 0 ? ", " + r.bridges + " bridges" : "") + (r.junctions > 0 ? ", " + r.junctions + " crossings" : "");
            }
            case "side" -> {
                if(CoreSide.next == null) throw new CmdError("no machine is waiting for its place at the core");
                want.addAll(CoreSide.all(CoreSide.next));
                head = CoreSide.next.block.name + " at the core";
            }
            case "station" -> {
                //generators between the drills that dig their coal: `station 60 [near=x,y]`
                float need = a.integer("power per second");
                int[] near = pos(a.opts.get("near", "core"));
                want.addAll(Spot.station(need, near[0], near[1], i -> state.rules.infiniteResources ? Integer.MAX_VALUE / 4 : player.team().core().items.get(i)));
                checked = true;
                head = want.count(p -> p.block instanceof ConsumeGenerator) + " generators between their coal drills";
            }
            case "handed" -> {
                //worked out by an algorithm that has no words for it, checked like everything else
                if(handed == null || handed.isEmpty()) throw new CmdError("nothing was handed over");
                want.addAll(handed);
                handed = null;
                head = words(a);
            }
            case "onsite" -> {
                //a small plant beside its ore, balanced: `onsite graphite-press near=x,y [drill=..] [r=9] [to=core|x,y]`
                if(!(block(a.next("machine")) instanceof GenericCrafter m)) throw new CmdError("that isn't a machine that makes something out of an ore");
                int[] to = pos(a.opts.get("to", "core")), near = pos(a.opts.get("near", "core"));
                Drill d = a.opts.containsKey("drill") && block(a.opts.get("drill")) instanceof Drill dd ? dd : null;
                int r = Mathf.clamp(a.opt("r", 12), 3, 40);
                if(Brew.ores(m) != null){
                    Brew o = new Brew(m, d, near[0], near[1], r, to[0], to[1]);
                    want.addAll(o.plans);
                    head = o.toString();
                }else{
                    Onsite o = new Onsite(m, d, near[0], near[1], r, to[0], to[1], Mathf.clamp(Strings.parseFloat(a.opts.get("least", "0.45"), 0.45f), 0f, 1f));
                    want.addAll(o.plans);
                    head = o.toString();
                }
                checked = true;
            }
            case "battery" -> {
                CoreBuild c = player.team().core();
                if(c == null) throw new CmdError("no core");
                String w = a.next("turret, or feed");
                if(w.equals("where")){
                    Seq<Neck> l = Neck.all(c);
                    b.print(l.isEmpty() ? "no way in to shut, the turrets go to the core" : l.toString("\n") + "\n" + Seal.text());
                    return;
                }
                if(w.equals("seal")){
                    Neck.all(c);
                    Seq<BuildPlan> l = Seal.missing(c, false);
                    if(l.isEmpty()) throw new CmdError("every other way in is shut");
                    ItemStack price = l.first().block.requirements[0];
                    int n = l.size;
                    if(WorldTimeline.trace) WorldForecast.seal(c,l,price);
                    l.truncate(Seal.batchSize(n,c.items.get(price.item),price.amount));
                    want.addAll(l);
                    head = "wall where nobody shall come in, " + l.size + " of " + n + " tiles";
                }else if(w.equals("thick")){
                    Neck.all(c);
                    Seq<BuildPlan> l = Seal.thick(c, a.has() ? a.integer("rows") : 2, a.flag("weak"));
                    if(l.isEmpty()) throw new CmdError("the walls are as thick as that");
                    int n = l.size;
                    ObjectIntMap<Item> goes = new ObjectIntMap<>();
                    for(BuildPlan p : l){
                        boolean pays = want.size < 60;
                        for(ItemStack i : p.block.requirements) pays &= state.rules.infiniteResources || goes.increment(i.item, 0, i.amount) + i.amount <= c.items.get(i.item) * 0.6f;
                        if(!pays && want.size >= 2) break;
                        want.add(p);
                    }
                    l = want.copy();
                    head = "more wall where they come in, " + l.size + " of " + n + " tiles";
                }else if(w.equals("better")){
                    Neck.all(c);
                    want.addAll(Seal.better(c, a.has() ? a.integer("how many") : 4));
                    if(want.isEmpty()) throw new CmdError("no wall that could be a better one now");
                    head = "better walls in the line";
                }else if(w.equals("feed")){
                    GunRow r = GunRow.hungry();
                    if(r == null) throw new CmdError("every row of turrets has its belt");
                    want.addAll(r.feed(c));
                    head = "belt for the " + r;
                }else if(w.equals("wall")){
                    GunRow r = GunRow.bare();
                    if(r == null) throw new CmdError("no row of turrets at a narrow way in needs a wall");
                    //as many as can be paid now, the middle first
                    Seq<BuildPlan> l = r.wall();
                    GunRow.funded(l,40);
                    want.addAll(l);
                    head = "wall for the " + r;
                }else{
                    if(!(block(w) instanceof ItemTurret t)) throw new CmdError(w + " is no turret that takes shells");
                    int[] by = a.opts.containsKey("post") ? pos(a.opts.get("post")) : null;
                    GunRow r = by == null ? GunRow.room(t, c, a.flag("air")) : GunRow.post(t, by[0], by[1], c);
                    if(r == null) throw new CmdError("no free ground for a row of " + t.name + " near the way of the enemy");
                    want.addAll(r.grow(t, a.has() ? a.integer("number of turrets") : 2));
                    if(want.isEmpty()) throw new CmdError("the " + r + " has no place left");
                    head = t.name + " in the " + r;
                }
                checked = true;
            }
            case "mine" -> {
                Item it = item(a.next("item"));
                int n = a.has() ? a.integer("number of drills") : 6;
                int[] to = pos(a.opts.get("to", "core"));
                Drill d;
                if(a.opts.containsKey("drill")){
                    if(!(block(a.opts.get("drill")) instanceof Drill dd)) throw new CmdError(a.opts.get("drill") + " isn't a drill");
                    d = dd;
                }else{
                    d = null;
                    for(Block x : content.blocks()) if(x instanceof Drill dd && dd.consPower == null && dd.tier >= it.hardness && Plan.available(dd) == null && (d == null || dd.tier > d.tier)) d = dd;
                    //the better drill only when its price is there
                    if(d != null && !state.rules.infiniteResources && player.team().core() != null && !player.team().core().items.has(d.requirements, Math.max(1, n))){
                        var have = player.team().core().items;
                        for(Block x : content.blocks()) if(x instanceof Drill dd && dd.consPower == null && dd.tier >= it.hardness && Plan.available(dd) == null && dd.tier < d.tier && !Structs.contains(dd.requirements, q -> have.get(q.item) == 0 && q.item != Items.copper)) d = dd;
                    }
                    if(d == null) throw new CmdError("none of your drills can dig " + it.name);
                }
                Block belt = a.opts.containsKey("belt") ? block(a.opts.get("belt")) : state.getPlanet() == Planets.erekir ? Blocks.duct : Blocks.conveyor;
                int[] near;
                if(a.opts.containsKey("near")) near = pos(a.opts.get("near"));
                else{
                    int bx = -1, by = -1;
                    float bd = Float.MAX_VALUE;
                    for(Tile t : world.tiles){
                        if(t.build != null || t.block() != Blocks.air && !t.block().alwaysReplace) continue;
                        if(t.overlay().itemDrop != it && !(t.overlay().itemDrop == null && t.floor().itemDrop == it)) continue;
                        if(!Plan.over && Shelled.reached(t.x, t.y)) continue;
                        float ds = Mathf.dst2(t.x, t.y, to[0], to[1]);
                        if(ds < bd){
                            bd = ds;
                            bx = t.x;
                            by = t.y;
                        }
                    }
                    if(bx < 0) throw new CmdError("there is no free " + it.name + " on this map");
                    near = new int[]{bx, by};
                }
                Plan.Mine m = Plan.mine(it, d, belt, Mathf.clamp(n, 1, 40), near[0], near[1], Mathf.clamp(a.opt("r", 14), 3, 40), to[0], to[1]);
                float rate = 60f / d.getDrillTime(it) * m.ore * 60f;
                //pays=<minutes>: a hundred belts for three tiles of ore are never earned back
                if(a.opts.containsKey("pays")){
                    float price = m.route.plans.size + m.belt.size + m.drills.size * (float)Structs.find(d.requirements, q -> q.item == Items.copper).amount;
                    if(price > rate * a.opt("pays", 5)) throw new CmdError("no spot within reach that pays: " + Math.round(rate) + " a minute for " + Math.round(price) + " copper");
                }
                want.addAll(m.route.plans);
                want.addAll(m.belt);
                want.addAll(m.drills);
                checked = true;
                head = m.drills.size + (m.drills.size < n ? " (of " + n + " wanted, the field holds no more beside one belt)" : "") + " " + d.name + " on " + it.name + " along " + m.bx1 + "," + m.by1 + " – " + m.bx2 + "," + m.by2 + ", " + m.ore + " ore tiles, about " + Math.round(rate) + "/min, belt to " + (world.build(to[0], to[1]) == null ? to[0] + "," + to[1] : world.build(to[0], to[1]).block.name) + " " + m.route.length + " pieces" + (m.route.bridges > 0 ? ", " + m.route.bridges + " bridges" : "");
            }
            case "remove" -> {
                int[] p = pos(a.next("position")), q = a.has() ? pos(a.next("")) : p;
                ObjectSet<Tile> seen = new ObjectSet<>();
                Seq<String> others = new Seq<>();
                for(int x = Math.min(p[0], q[0]); x <= Math.max(p[0], q[0]); x++) for(int y = Math.min(p[1], q[1]); y <= Math.max(p[1], q[1]); y++){
                    Tile t = world.tileBuilding(x, y);
                    if(t == null || !seen.add(t) || !Build.validBreak(player.team(), t.x, t.y) || t.build instanceof CoreBuild) continue;
                    //rocks belong to nobody
                    if(t.build != null && !Plan.ours(t.build, "cmd")) others.add(t.block().name);
                    else ok.add(new BuildPlan(t.x, t.y));
                }
                leftovers(a);
                String left = others.isEmpty() ? "" : "left alone, not known to be ours: " + names(others) + ". `over` at the end of the line takes them down too, when their owner agreed";
                if(ok.isEmpty()) throw new CmdError(left.isEmpty() ? "nothing there that you can remove" : left);
                String what = names(ok.map(z -> z.tile().block().name));
                if(!dry) for(BuildPlan z : ok) if(z.build() == null || Deed.remove(z.build(), "cmd") != null) Plan.commit(Seq.with(z), front);
                b.print((dry ? "would remove " : "queued for removal: ") + ok.size + " (" + what + ")" + (left.isEmpty() ? "" : "\n   " + left));
                return;
            }
            case "rotate" -> {
                Building x = own(pos(a.next("position")));
                Integer r = rotOrNull(a.next("rotation"));
                if(r == null) throw new CmdError("rotation is 0-3 or > ^ < v");
                if(!x.block.rotate) throw new CmdError(x.block.name + " has no direction");
                want.add(new BuildPlan(x.tile.x, x.tile.y, r, x.block, x.config()));
            }
            case "rebuild" -> {
                int left = 0;
                if(a.has() && a.next("").equals("line")){
                    want.addAll(GunRow.gaps());
                    if(want.isEmpty()) throw new CmdError("the line has no gap");
                    checked = true;
                    break;
                }
                for(var p : player.team().data().plans) if(Plan.over || Shelled.why(p.block, p.x, p.y) == null) want.add(new BuildPlan(p.x, p.y, p.rotation, p.block, p.config));
                else left++;
                if(want.isEmpty()) throw new CmdError(left > 0 ? left + " lost buildings lie where they would only be shot down again; `rebuild over` puts them back all the same" : "nothing was destroyed");
            }
            case "copy" -> {
                int[] p = pos(a.next("corner")), q = pos(a.next("other corner")), t = pos(a.next("centre of the copy"));
                Schematic s = schematics.create(p[0], p[1], q[0], q[1]);
                if(s.tiles.isEmpty()) throw new CmdError("nothing to copy there");
                Integer r = a.has() ? rotOrNull(a.next("")) : null;
                if(r != null && r > 0) s = Schematics.rotate(s, r);
                want.addAll(schematics.toPlans(s, t[0], t[1]));
            }
            case "schem" -> {
                String w = a.next("list, save or place");
                if(w.equals("list")){
                    b.print(schematics.all().isEmpty() ? "no schematics" : schematics.all().toString("\n", s -> "  " + s.name() + " " + s.width + "x" + s.height + " " + s.tiles.size + " blocks"));
                    return;
                }else if(w.equals("reload")){
                    schematics.load();
                    b.print("read the schematics folder again: " + schematics.all().size + " schematics");
                    return;
                }else if(w.equals("info")){
                    Schematic s = named(words(a));
                    Seq<BuildPlan> all = schematics.toPlans(s, world.width() / 2, world.height() / 2);
                    ObjectIntMap<String> m = new ObjectIntMap<>();
                    for(BuildPlan p : all) m.increment(p.block.name);
                    b.print(s.name() + " " + s.width + "x" + s.height + ": " + Ctl.counts(m));
                    b.print("costs " + Plan.costText(all));
                    Budget g = new Budget(all, false);
                    String t = Budget.shortage(Plan.cost(all)) + g.runs();
                    Seq<String> av = new Seq<>();
                    for(BuildPlan p : all) if(Plan.available(p.block) != null) av.addUnique(Plan.available(p.block));
                    if(av.any()) t += "⚠ " + av.toString(", ") + "\n";
                    for(String l : t.trim().split("\n")) if(!l.isEmpty()) b.print("   " + l);
                    return;
                }else if(w.equals("save")){
                    String n = words(a);
                    int[] p = pos(a.next("corner")), q = pos(a.next("other corner"));
                    Schematic s = schematics.create(p[0], p[1], q[0], q[1]);
                    if(s.tiles.isEmpty()) throw new CmdError("nothing there");
                    s.tags.put("name", n);
                    if(!dry) schematics.add(s);
                    b.print((dry ? "would save " : "saved schematic ") + n + " " + s.width + "x" + s.height + ", " + s.tiles.size + " blocks");
                    return;
                }else if(w.equals("place")){
                    Schematic s = named(words(a));
                    if(!state.rules.schematicsAllowed) throw new CmdError("this map doesn't allow schematics");
                    int[] t = pos(a.next("centre"));
                    Integer r = a.has() ? rotOrNull(a.next("")) : null;
                    if(r != null && r > 0) s = Schematics.rotate(s, r);
                    want.addAll(schematics.toPlans(s, t[0], t[1]));
                }else throw new CmdError("schem list | info <name> | reload | save <name> pos pos | place <name|code> pos [rot]");
            }
        }

        leftovers(a, "set", "carry", "near", "r", "drill", "pays", "belt", "to", "least", "post");
        boolean urgent=!dry && Auto.board.works.enabled() && !Auto.board.canExpand() &&
            (verb.equals("battery") || verb.equals("rebuild"));
        if(!dry && !urgent) Auto.board.works.check(want,"cmd");
        if(!dry && !verb.equals("rebuild") && (verb.equals("battery") ?
            GunRow.defer(want) : Auto.board.clearance.defer(want))){
            b.waitForSite();
            return;
        }
        OrderedMap<String, Seq<String>> no = new OrderedMap<>();
        Seq<BuildPlan> later = new Seq<>();
        ObjectSet<Building> going = Plan.going();
        for(BuildPlan p : want){
            String w = checked ? null : Plan.whyNot(p.block,p.x,p.y,p.rotation,ok,"cmd",null,urgent);
            if(w == null) ok.add(p);
            else if(Plan.fitsLater(p.block, p.x, p.y, going, later)) later.add(p);
            else no.get(want.size > 1 ? w.replaceAll(" at \\d+,\\d+$", "") : w, Seq::new).add(p.x + "," + p.y);
        }
        if(verb.equals("rebuild") && !checked){
            if(funded) GunRow.funded(ok, 40);
            //something else stands there now: that loss is over
            if(!dry) for(var it = player.team().data().plans.iterator(); it.hasNext(); ){
                var p = it.next();
                if(taken(p.block, p.x, p.y)) it.remove();
            }
            if(Plan.pure && !mixed && !state.rules.editor && Gives.prune(ok) > 0) no.get("it would mix now", Seq::new).add("some");
        }
        if(Plan.pure && !dry && !mixed && !state.rules.editor){
            //a blueprint may mix inside itself, the rest never
            String met = Gives.meets(ok, !verb.equals("schem") && !verb.equals("plant") && !verb.equals("copy") && !verb.equals("build"));
            if(met != null) throw new CmdError(met + " (say mixed if that is meant)");
        }
        StringBuilder s = new StringBuilder();
        if(ok.size > 0){
            s.append(dry ? "would place " : "+ ").append(head != null ? head : names(ok.map(p -> p.block.name))).append(" · costs ").append(Plan.costText(ok));
            if(!checked && ok.size <= 3 && ok.first().block.size > 1) s.append(" · covers ").append(ok.toString(" ", p -> "x" + Plan.lo(p.block, p.x) + ".." + Plan.hi(p.block, p.x) + " y" + Plan.lo(p.block, p.y) + ".." + Plan.hi(p.block, p.y)));
            Seq<String> over = new Seq<>();
            ObjectSet<Building> seen = new ObjectSet<>();
            for(BuildPlan p : ok) for(int x = Plan.lo(p.block, p.x); x <= Plan.hi(p.block, p.x); x++) for(int y = Plan.lo(p.block, p.y); y <= Plan.hi(p.block, p.y); y++){
                Building o = world.build(x, y);
                if(o != null && o.team == player.team() && !(o instanceof ConstructBuild) && o.block != p.block && seen.add(o)) over.add(o.block.name);
            }
            if(over.size > 0) s.append(" · replaces your ").append(names(over));
            for(BuildPlan p : ok) if(Plan.unitsInWay(p.block, p.x, p.y) != null){
                s.append(" · a unit stands at ").append(p.x).append(',').append(p.y).append(", that piece waits");
                break;
            }
            if(!dry){
                if(urgent) Auto.board.works.preempt(ok,"cmd");
                else Auto.board.works.check(ok,"cmd");
                Plan.commit(ok, front);
            }
        }
        if(later.size > 0){
            s.append(ok.size > 0 ? "\n" : "").append(dry ? "would wait" : "waits").append(" until what stands there is removed: ").append(names(later.map(p -> p.block.name)));
            if(!dry) for(BuildPlan p : later){
                Plan.own(p, "cmd");
                Pilot.held.add(p);
            }
        }
        Seq<BuildPlan> all = new Seq<>(ok);
        all.addAll(later);
        String more = "";
        if(all.size > 0 && (dry || all.size > 3)){
            ItemSeq cost = Plan.cost(all);
            more += Budget.shortage(cost);
            boolean set = verb.equals("schem") || verb.equals("copy");
            if(dry && set || all.contains(p -> p.block instanceof Drill)){
                Budget g = new Budget(all, true);
                if(!verb.equals("mine")) more += g.drills();
                if(set) more += g.runs();
            }
        }
        if(dry) more += Flow.check(all, false);
        else b.placed.addAll(all);
        if(no.size > 0){
            int n = 0;
            for(var e : no) n += e.value.size;
            if(all.size > 0) s.append('\n');
            s.append("✗ ").append(line);
            if(want.size > 1) s.append(" · ").append(n).append(" of ").append(want.size).append(" pieces refused");
            Seq<String> reasons = no.keys().toSeq();
            if(reasons.size > 6){
                reasons.sort(r -> -no.get(r).size);
                int more2 = 0;
                for(int i = 5; i < reasons.size; i++) more2 += no.get(reasons.get(i)).size;
                s.append("\n   ").append(reasons.size).append(" different reasons, the last ").append(more2).append(" pieces are left out here");
                reasons.truncate(5);
            }
            for(var e : no) if(reasons.contains(e.key)) s.append("\n   ").append(e.value.size > 6 ? e.value.toString(" ").substring(0, 40) + "… (" + e.value.size + ")" : e.value.toString(" ")).append(": ").append(e.key);
            if(all.isEmpty()) b.failed = true;
        }
        b.print(s.toString());
        for(String l : more.trim().split("\n")) if(!l.isEmpty()) b.print("   " + l);
    }

    /** Anything on the line that wasn't used means it was misunderstood, so nothing is ordered. */
    static void leftovers(Args a, String... opts){
        if(a.has()) throw new CmdError("don't know what to do with: " + a.peek() + ", nothing was ordered");
        for(String k : a.opts.keys()) if(!Structs.contains(opts, k)) throw new CmdError("no option called " + k + "= here, nothing was ordered");
    }

    /** what `handed` builds */
    static @Nullable Seq<BuildPlan> handed;

    static Schematic named(String n){
        //a server has no schematics folder, there the shelf is all there is
        if(headless){
            Shelf.Print p = Shelf.prints.find(x -> x.name.equals(n) || x.name.toLowerCase().contains(n.toLowerCase()));
            if(p == null) throw new CmdError("no blueprint called " + n + " on the shelf");
            return p.plan;
        }
        Schematic s = schematics.all().select(x -> x.name().trim().replaceAll("\\s+", " ").equals(n)).max(x -> x.file == null ? 0 : x.file.lastModified());
        if(s == null && n.startsWith("bXNja")) s = Schematics.readBase64(n);
        if(s != null) return s;
        Seq<Schematic> l = schematics.all().select(x -> x.name().toLowerCase().contains(n.toLowerCase()));
        //the same blueprint saved twice is no question, the newest counts
        if(l.any() && !l.contains(x -> !x.name().equals(l.first().name()))) return l.max(x -> x.file == null ? 0 : x.file.lastModified());
        l.truncate(12);
        throw new CmdError("no schematic called " + n + (l.isEmpty() ? "" : ", but: " + l.toString(", ", x -> x.name())));
    }

    /** A name may have spaces, it goes on until the first position. */
    static String words(Args a){
        StringBuilder n = new StringBuilder(a.next("name"));
        while(a.has() && !isPos(a.peek())) n.append(' ').append(a.next(""));
        return n.toString();
    }

    static String names(Seq<String> l){
        ObjectIntMap<String> m = new ObjectIntMap<>();
        for(String s : l) m.increment(s);
        return Ctl.counts(m);
    }

    /** Straight segments like the game's own drag placement: belts face along the line, cross others with junctions. */
    static void line(Block k, Seq<int[]> at, @Nullable Integer rot, Seq<BuildPlan> out){
        Seq<Point2> pts = new Seq<>();
        for(int i = 0; i + 1 < at.size; i++){
            int[] p = at.get(i), q = at.get(i + 1);
            if(p[0] != q[0] && p[1] != q[1]) throw new CmdError("a line runs straight: " + p[0] + "," + p[1] + " to " + q[0] + "," + q[1] + " is diagonal. Add a corner, or use belt to have it routed");
            int dx = Integer.signum(q[0] - p[0]), dy = Integer.signum(q[1] - p[1]), n = Math.max(Math.abs(q[0] - p[0]), Math.abs(q[1] - p[1]));
            for(int j = i == 0 ? 0 : 1; j <= n; j++) pts.add(new Point2(p[0] + dx * j, p[1] + dy * j));
        }
        boolean belt = Plan.isBelt(k);
        Point2 last = null;
        for(int i = 0; i < pts.size; i++){
            Point2 p = pts.get(i);
            if(last != null && k.size > 1 && Math.max(Math.abs(p.x - last.x), Math.abs(p.y - last.y)) < k.size) continue;
            int r = rot != null ? rot : 0;
            if(rot == null && k.rotate && pts.size > 1){
                Point2 u = i + 1 < pts.size ? p : pts.get(i - 1), v = i + 1 < pts.size ? pts.get(i + 1) : p;
                r = Tile.relativeTo(u.x, u.y, v.x, v.y);
            }
            Block use = k;
            Block junction = Plan.junctionOf(k);
            Building there = world.build(p.x, p.y);
            if(belt && junction != null && Plan.available(junction) == null && there != null && there.team == player.team() && i > 0 && i + 1 < pts.size){
                if(there.block == junction) {
                    last = p;
                    continue;
                }
                if(Plan.isBelt(there.block) && (there.rotation - r) % 2 != 0) use = junction;
            }else if(belt && junction != null && Plan.available(junction) == null && there == null && i > 0 && i + 1 < pts.size){
                BuildPlan q = Plan.queuedBelt(p.x, p.y);
                if(q != null && (q.rotation - r) % 2 != 0) use = junction;
            }
            out.add(new BuildPlan(p.x, p.y, use.rotate ? r : 0, use));
            last = p;
        }
        if(k instanceof ItemBridge ib) for(int i = 0; i < out.size; i++){
            //bridges in a line link up
            if(i + 1 < out.size && ib.positionsValid(out.get(i).x, out.get(i).y, out.get(i + 1).x, out.get(i + 1).y)) out.get(i).config = new Point2(out.get(i + 1).x - out.get(i).x, out.get(i + 1).y - out.get(i).y);
        }
    }

    static void queue(Ctl.Batch b){
        if(player.dead()){
            b.print("your unit is dead, " + (Pilot.waiting.size + control.input.lastPlans.size) + " plans wait for the respawn");
            return;
        }
        var pl = player.unit().plans;
        if(pl.size == 0) b.print("nothing queued");
        int n = 0;
        for(BuildPlan p : pl){
            if(n++ >= 30){
                b.print("  … +" + (pl.size - 30));
                break;
            }
            b.print("  " + (p.breaking ? "remove " + (p.tile() == null ? "" : p.tile().block().name) : p.block.name) + "@" + p.x + "," + p.y + (p.progress > 0 ? " " + (int)(p.progress * 100) + "%" : "") + (Pilot.cantAfford(p, player.team().core()) ? " waiting for materials" : ""));
        }
        for(Pilot.Job j : Pilot.jobs) b.print("  errand: " + j.name);
    }

    static Object value(String w){
        if(w.equals("none") || w.equals("null")) return null;
        if(w.equals("true") || w.equals("on")) return true;
        if(w.equals("false") || w.equals("off")) return false;
        if(w.matches("-?\\d+")) return Integer.parseInt(w);
        for(ContentType t : new ContentType[]{ContentType.item, ContentType.liquid, ContentType.unit, ContentType.block}){
            var c = content.getByName(t, w);
            if(c != null) return c;
        }
        return w;
    }

    static void config(Ctl.Batch b, Args a){
        needGame();
        Building x = own(pos(a.next("position")));
        String w = a.next("value or none");
        if(!x.block.configurable && !(x instanceof mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild)) throw new CmdError(x.block.name + " has nothing to set");
        Object v;
        if(w.contains(",") && !w.contains(" ")){
            int[] p = pos(w);
            v = Point2.pack(p[0], p[1]);
        }else v = value(w);
        if(x instanceof mindustry.world.blocks.units.UnitFactory.UnitFactoryBuild f){
            var fb = (mindustry.world.blocks.units.UnitFactory)x.block;
            if(v instanceof UnitType u){
                if(!fb.plans.contains(p -> p.unit == u)) throw new CmdError(x.block.name + " makes " + fb.plans.toString(", ", p -> p.unit.name));
                if(!u.unlockedNowHost()) throw new CmdError(u.name + " isn't researched yet");
                if(u.isBanned()) throw new CmdError(u.name + " is banned by this map's rules");
            }else if(v != null) throw new CmdError(x.block.name + " makes " + fb.plans.toString(", ", p -> p.unit.name));
            else v = -1;
        }
        Object to = v;
        Gate.run(() -> x.configure(to));
        if(Gate.waiting() > 0){
            b.print(x.block.name + "@" + x.tile.x + "," + x.tile.y + " will be set in a few seconds, the server takes only so many settings at once");
            return;
        }
        Object now = x.config();
        b.print(x.block.name + "@" + x.tile.x + "," + x.tile.y + " set to " + (now == null ? "nothing" : now instanceof MappableContent c ? c.name : now instanceof Integer i && x.block instanceof mindustry.world.blocks.units.UnitFactory ? (i < 0 ? "none" : ((mindustry.world.blocks.units.UnitFactory)x.block).plans.get(i).unit.name) : now instanceof Point2[] ? w : String.valueOf(now)));
    }

    static void link(Ctl.Batch b, Args a, boolean on){
        needGame();
        Building x = own(pos(a.next("from")));
        do{
            Building y = own(pos(a.next("to")));
            if(x.block instanceof ItemBridge ib){
                if(!on){
                    Gate.run(() -> x.configure(-1));
                    b.print("bridge unlinked");
                    continue;
                }
                if(!ib.linkValid(x.tile, y.tile)) throw new CmdError("the bridge at " + x.tile.x + "," + x.tile.y + " can't reach " + y.tile.x + "," + y.tile.y + " (straight line, up to " + ib.range + " tiles, same kind of bridge)");
                Gate.run(() -> x.configure(y.pos()));
                b.print("bridge " + x.tile.x + "," + x.tile.y + " → " + y.tile.x + "," + y.tile.y);
                continue;
            }
            Building node = x.block instanceof PowerNode ? x : y, other = node == x ? y : x;
            if(!(node.block instanceof PowerNode pn)) throw new CmdError("neither end is a power node or a bridge");
            boolean linked = node.power.links.contains(other.pos());
            if(linked == on){
                b.print("already " + (on ? "linked" : "unlinked"));
                continue;
            }
            if(on && !Wire.linked(node, other) && !pn.linkValid(node, other, false)) throw new CmdError(pn.name + " reaches " + pn.laserRange + " tiles, " + other.block.name + " is too far");
            if(on && !pn.linkValid(node, other, true)) throw new CmdError("that link isn't possible: out of range, node full (" + pn.maxNodes + " links) or the building uses no power");
            if(!Wire.want(node, other, on)){
                b.print("already asked for, the server hasn't answered yet");
                continue;
            }
            boolean now = node.power.links.contains(other.pos());
            if(now != on && Gate.waiting() > 0){
                b.print("will be " + (on ? "linked" : "unlinked") + " in a few seconds, the server takes only so many settings at once");
                continue;
            }
            if(now != on && !net.client()) throw new CmdError("the game refused the link" + (on ? ": they are probably on the same grid already, or the node is full" : ""));
            b.print((on ? "linked " : "unlinked ") + node.block.name + "@" + node.tile.x + "," + node.tile.y + " – " + other.block.name + "@" + other.tile.x + "," + other.tile.y);
        }while(a.has());
    }

    // ---- units ----

    static Seq<Unit> select(String w){
        Seq<Unit> l = new Seq<>();
        Team team = player.team();
        for(Unit u : team.data().units) if(u != player.unit() && u.controller() instanceof CommandAI) l.add(u);
        if(w.equals("all")) return l;
        if(w.startsWith("#")){
            IntSet ids = new IntSet();
            for(String p : w.split(",")) ids.add(Strings.parseInt(p.replace("#", ""), -1));
            return l.select(u -> ids.contains(u.id));
        }
        if(w.contains(":")){
            int[] p = pos(w.substring(0, w.indexOf(':')));
            float r = Strings.parseFloat(w.substring(w.indexOf(':') + 1), 10f);
            return l.select(u -> u.within(p[0] * 8, p[1] * 8, r * 8));
        }
        UnitType t = unit(w);
        return l.select(u -> u.type == t);
    }

    /** odds <units> <building|#unit|place> [direct]: how an attack would end, without sending anybody. */
    static String odds(Args a){
        String who = a.next("which units");
        Seq<Unit> l = select(who).select(u -> u.type.hasWeapons());
        if(l.isEmpty()) throw new CmdError("no armed units match " + who + ", see: units mine");
        boolean direct = a.flag("direct");
        String to = a.next("target position or #id");
        UnitType slow = l.min(u -> u.type.speed).type;
        float cx = l.sumf(Unit::x) / l.size, cy = l.sumf(Unit::y) / l.size;
        Unit foe = to.startsWith("#") ? Groups.unit.getByID(Strings.parseInt(to.substring(1), -1)) : null;
        if(to.startsWith("#") && foe == null) throw new CmdError("no unit " + to);
        int[] p = foe == null ? pos(to) : new int[]{foe.tileX(), foe.tileY()};
        Building t = foe == null ? world.build(p[0], p[1]) : null;
        if(t != null && t.team == player.team()) t = null;
        long at = System.nanoTime();
        Seq<Vec2> way = direct || t == null ? null : Fight.route(slow, cx, cy, t.x, t.y);
        long mid = System.nanoTime();
        if(!direct && t != null && way == null) return "no way there for " + slow.name;
        Fight.Odds o;
        if(t != null) o = Fight.strike(l, way, t);
        else{
            Seq<Unit> foes = new Seq<>();
            for(Unit u : Groups.unit) if(u.team != player.team() && u.team != Team.derelict && u.within(p[0] * 8, p[1] * 8, 30 * 8)) foes.add(u);
            if(foes.isEmpty()) throw new CmdError("neither an enemy building nor enemy units at " + p[0] + "," + p[1]);
            o = Fight.meet(l, foes, p[0] * 8, p[1] * 8);
        }
        long end = System.nanoTime();
        return (o.win ? "go" : "don't") + ": " + l.size + " " + (l.contains(u -> u.type != slow) ? "units" : slow.name) + " against " + (t == null ? "the enemies there" : t.block.name + "@" + t.tile.x + "," + t.tile.y) + ", " + Math.round(o.left * 100) + "% health left, " + Math.round(o.seconds) + " s. " + o.why
            + (way == null ? "" : "\n  way: " + way.toString(" → ", v -> World.toTile(v.x) + "," + World.toTile(v.y))) + "\n  worked out in " + Strings.autoFixed((mid - at) / 1e6f, 1) + " + " + Strings.autoFixed((end - mid) / 1e6f, 1) + " ms";
    }

    static void auto(Ctl.Batch b, Args a){
        if(!a.has()){
            b.print(Auto.status());
            return;
        }
        String w = a.next("");
        switch(w){
            case "on", "off" -> {
                Auto.set(null, w.equals("on"));
                b.print(Auto.status());
            }
            case "times" -> b.print(Auto.times());
            case "lessons" -> b.print(Lessons.text(a.has() ? a.integer("lines") : 15));
            case "boss" -> {
                Seq<String> n = new Seq<>();
                while(a.has()) n.add(a.next(""));
                if(n.any()) Talk.boss(n.toString(" "));
                b.print(Talk.boss().isEmpty() ? "nobody yet: auto boss <name in the game>" : "takes orders in the chat from " + (Talk.open() ? "everybody" : Talk.boss()) + "; anybody may say stop");
            }
            case "log" -> {
                String l = Auto.diary(a.has() ? a.integer("lines") : 30);
                b.print(l.isEmpty() ? "nothing was done automatically yet" : l);
            }
            default -> {
                Algo x = Auto.algos.find(q -> q.name.equals(w));
                if(x == null) throw new CmdError("no automatic job called " + w + ", there are: " + Auto.algos.toString(", ", q -> q.name));
                Seq<String> more = new Seq<>();
                while(a.has()) more.add(a.next(""));
                String rest = more.toString(" ");
                if(rest.equals("on") || rest.equals("off")){
                    Auto.set(x, rest.equals("on"));
                    b.print(x.name + " is " + rest + (Auto.on || rest.equals("off") ? "" : ", but everything automatic is off, see: auto on"));
                }else if(rest.isEmpty()) b.print(x.name + (x.on ? "" : " off") + ": " + x.what + (x.line() == null ? "" : "\n  " + x.line()));
                else{
                    String r = x.set(rest);
                    if(r == null) throw new CmdError(x.name + " doesn't know " + rest);
                    b.print(r);
                }
            }
        }
    }

    static void command(Ctl.Batch b, Args a){
        needGame();
        String who = a.next("which units");
        Seq<Unit> l = select(who);
        if(l.isEmpty()) throw new CmdError("no units match " + who + ", see: units mine");
        Herd.byHand(l);
        int[] ids = l.mapInt(u -> u.id).toArray();
        String w = a.next("move, attack, stop, stance or a command name");
        boolean queue = a.flag("queue");
        switch(w){
            case "move" -> {
                StringBuilder way = new StringBuilder();
                //several positions make a way, an attack may stand at the end of it
                do{
                    int[] p = pos(a.next("position"));
                    Call.commandUnits(player, ids, null, null, new Vec2(p[0] * 8, p[1] * 8), queue || way.length() > 0, true);
                    way.append(" → ").append(p[0]).append(',').append(p[1]);
                }while(a.has() && !a.peek().equals("attack"));
                b.print(ids.length + " units" + way);
                if(a.has()){
                    a.next("");
                    attack(b, ids, a.next("target position or #id"), true);
                }
            }
            case "attack" -> attack(b, ids, a.next("target position or #id"), queue);
            case "stop" -> {
                Call.setUnitStance(player, ids, UnitStance.stop, true);
                b.print(ids.length + " units stopped");
            }
            case "stance" -> {
                String n = a.next("stance");
                UnitStance st = find(content.unitStances(), n, "stance");
                boolean off = a.flag("off");
                Call.setUnitStance(player, ids, st, !off);
                int k = l.count(u -> ((CommandAI)u.controller()).hasStance(st));
                if(net.client()) b.print("asked the server to set stance " + st.name + " for " + ids.length + " units");
                else b.print(k + " of " + ids.length + " units now have stance " + st.name);
            }
            default -> {
                UnitCommand c = find(content.unitCommands(), w, "command");
                Seq<Unit> can = l.select(u -> u.type.allowCommand(u, c));
                if(can.isEmpty()) throw new CmdError("these units can't " + c.name + ". They know: " + l.first().type.commands.toString(" ", k -> k.name));
                Call.setUnitCommand(player, can.mapInt(u -> u.id).toArray(), c);
                b.print(can.size + " units now " + c.name);
            }
        }
    }

    static void attack(Ctl.Batch b, int[] ids, String t, boolean queue){
        Building bt = null;
        Unit ut = null;
        if(t.startsWith("#")){
            ut = Groups.unit.getByID(Strings.parseInt(t.substring(1), -1));
            if(ut == null || ut.team == player.team()) throw new CmdError("no enemy unit " + t);
        }else{
            int[] p = pos(t);
            bt = world.build(p[0], p[1]);
            if(bt == null || bt.team == player.team()) throw new CmdError("no enemy building at " + p[0] + "," + p[1]);
        }
        Call.commandUnits(player, ids, bt, ut, null, queue, true);
        b.print(ids.length + " units " + (queue ? "then " : "") + "attack " + (bt != null ? bt.block.name + "@" + bt.tile.x + "," + bt.tile.y : ut.type.name + " " + t));
    }

    // ---- time ----

    static Boolp cond(String c, StringBuilder text){
        text.append(text.length() > 0 ? " and " : "").append(c);
        if(c.equals("built")) return new Boolp(){
            int stuck;
            float seen = -1;

            @Override
            public boolean get(){
                if(Pilot.queueEmpty()) return true;
                //give up when nothing moves for 20 s
                float p = 0;
                if(!player.dead()) for(BuildPlan q : player.unit().plans) p += 1000 - q.progress;
                if(Math.abs(p - seen) > 0.0001f){
                    seen = p;
                    stuck = 0;
                }else if(++stuck > 1200) Ctl.finish("building is stuck: " + Pilot.queueLine());
                return false;
            }
        };
        if(c.equals("planted")) return Plant.until();
        if(c.equals("jobs")) return () -> Pilot.jobs.isEmpty();
        if(c.equals("idle")) return () -> Pilot.jobs.isEmpty() && Pilot.queueEmpty() && Pilot.goal == null;
        if(c.equals("clear")) return () -> !Groups.unit.contains(u -> u.team != player.team() && u.team != Team.derelict) && !spawner.isSpawning();
        if(c.equals("wave")){
            int w = state.wave;
            return () -> state.wave > w;
        }
        if(c.equals("arrived") || c.startsWith("arrived=")){
            UnitType only = c.length() > 8 ? unit(c.substring(8)) : null;
            return () -> !player.team().data().units.contains(u -> (only == null || u.type == only) && u.controller() instanceof CommandAI ai && (ai.targetPos != null || ai.attackTarget != null));
        }
        if(c.startsWith("lost=")){
            int n = Strings.parseInt(c.substring(5), 1);
            IntSeq had = new IntSeq();
            for(Unit u : player.team().data().units) if(!u.isPlayer()) had.add(u.id);
            return () -> {
                int gone = 0;
                for(int i = 0; i < had.size; i++) if(Groups.unit.getByID(had.get(i)) == null) gone++;
                return gone >= n;
            };
        }
        if(c.startsWith("near=")){
            String s = c.substring(5);
            int k = s.indexOf(':');
            int[] p = pos(k < 0 ? s : s.substring(0, k));
            float r = (k < 0 ? 15 : Strings.parseFloat(s.substring(k + 1), 15)) * 8;
            return () -> Groups.unit.contains(u -> u.team != player.team() && u.team != Team.derelict && u.within(p[0] * 8, p[1] * 8, r));
        }
        var m = java.util.regex.Pattern.compile("^([a-z0-9-]+)(>=|<=|=|>|<)(\\d+)$").matcher(c);
        if(!m.matches()) throw new CmdError("unknown condition " + c + ". There are: built, wave, wave=5, clear, jobs, idle, copper>=500, dagger>=3, core<80, near=pos:r (enemy units), arrived, arrived=dagger, lost=5");
        String n = m.group(1), op = m.group(2);
        int v = Integer.parseInt(m.group(3));
        Floatp read;
        if(n.equals("wave")) read = () -> state.wave;
        else if(n.equals("core")) read = () -> player.team().core() == null ? 0 : player.team().core().healthf() * 100;
        else if(n.equals("enemies")) read = () -> Groups.unit.count(u -> u.team != player.team() && u.team != Team.derelict);
        else if(content.item(n) != null) {
            Item it = content.item(n);
            read = () -> player.team().core() == null ? 0 : player.team().core().items.get(it);
        }else{
            UnitType u = unit(n);
            read = () -> player.team().data().countType(u);
        }
        boolean waveEq = n.equals("wave") && op.equals("=");
        return () -> {
            float x = read.get();
            return switch(op){
                case ">=" -> x >= v;
                case "<=" -> x <= v;
                case ">" -> x > v;
                case "<" -> x < v;
                default -> waveEq ? x >= v : x == v;
            };
        };
    }

    static void until(Ctl.Batch b, Args a, boolean quiet){
        needGame();
        int max = 18000;
        Seq<Boolp> all = new Seq<>();
        StringBuilder text = new StringBuilder();
        while(a.has()){
            String w = a.next("");
            if(w.startsWith("max=")) max = ticks(w.substring(4));
            else for(String c : w.split(",(?=[a-z])")) all.add(cond(c, text));
        }
        if(all.isEmpty()) throw new CmdError("until what? built, wave, clear, jobs, idle, copper>=500, dagger>=3, core<80, near=pos:r (enemy units), arrived, arrived=dagger, lost=5");
        Ctl.step(b, Mathf.clamp(max, 1, 216000), () -> !all.contains(c -> !c.get()), text.toString(), quiet);
    }

    // ---- matches ----

    static void maps(Ctl.Batch b){
        //map files put into the maps folder since the start count too
        if(customMapDirectory.exists() && customMapDirectory.seq().count(f -> f.extEquals(mapExtension)) != Vars.maps.customMaps().size) Vars.maps.reload();
        for(Map m : Vars.maps.all()){
            Seq<String> modes = new Seq<>();
            for(Gamemode g : new Gamemode[]{Gamemode.survival, Gamemode.attack, Gamemode.pvp}) if(g.valid(m)) modes.add(g.name());
            b.print("  " + m.plainName() + " " + m.width + "x" + m.height + " · " + modes.toString(" ") + (m.custom ? " · custom" : "") + (m.rules().winWave > 0 ? " · win at wave " + m.rules().winWave : ""));
        }
    }

    static void hideDialogs(){
        ui.restart.hide();
        ui.paused.hide();
        for(int i = 0; i < 10 && Core.scene.getDialog() != null; i++) Core.scene.getDialog().hide(null);
    }

    static void start(Ctl.Batch b, Args a){
        Seq<String> w = a.words;
        Gamemode mode = Gamemode.survival;
        if(w.size > 1){
            Gamemode g = new Seq<>(Gamemode.values()).find(x -> x.name().equals(w.peek()));
            if(g != null){
                mode = g;
                w.pop();
            }
        }
        String name = String.join(" ", w);
        if(name.isEmpty()) throw new CmdError("missing: map name, see: maps");
        Map map = Vars.maps.all().find(m -> m.plainName().equalsIgnoreCase(name));
        if(map == null) map = Vars.maps.all().find(m -> m.file.nameWithoutExtension().equalsIgnoreCase(name));
        if(map == null) throw new CmdError("no map called " + name + ", see: maps");
        //the game counts spawns and teams only once it has drawn the little picture for the menu
        if(map.spawns == 0 && map.teams.isEmpty()){
            try{
                mindustry.io.MapIO.generatePreview(map).dispose();
            }catch(java.io.IOException e){
                throw new CmdError("the map file " + map.file.name() + " can't be read: " + e.getMessage());
            }
        }
        if(!mode.valid(map)) throw new CmdError(map.plainName() + " can't be played as " + mode.name());
        Rules rules = map.applyRules(mode);
        String extra = "";
        if(a.opts.containsKey("winwave")){
            rules.winWave = a.opt("winwave", 0);
            extra = ", win by surviving to wave " + rules.winWave;
        }
        hideDialogs();
        control.playMap(map, rules);
        waitWorld(b, "started " + map.plainName() + " " + mode.name() + extra);
    }

    static void sector(Ctl.Batch b, Args a){
        String n = a.next("sector name");
        SectorPreset p = find(content.sectors(), n, "sector");
        Sector s = p.sector;
        boolean own = s.save != null;
        if(!own && p != SectorPresets.groundZero && p != SectorPresets.onset) throw new CmdError(p.name + " has to be launched from a sector you hold, with the launch cost paid. Do that in the game's planet view; afterwards sector " + p.name + " opens it");
        hideDialogs();
        control.playSector(s);
        waitWorld(b, (own ? "continued " : "started ") + "campaign sector " + p.name);
    }

    static void waitWorld(Ctl.Batch b, String done){
        int[] f = {0};
        long[] loaded = {-1};
        boolean[] seenLoad = {false};
        Runnable mark = () -> seenLoad[0] = true;
        worldLoaded = mark;
        b.blocker = () -> {
            f[0]++;
            if(seenLoad[0] && state.isGame() && !world.isGenerating()){
                //the core landing animation needs a running game and moves the clock by itself
                if(renderer.isCutscene()) return false;
                if(loaded[0] < 0) loaded[0] = f[0];
                state.set(State.paused);
                if(f[0] - loaded[0] < 5) return false;
                worldLoaded = null;
                state.set(State.paused);
                b.print(done);
                state.teams.updateTeamStats();
                String kept = Pilot.recall();
                b.print(View.status());
                if(!kept.isEmpty()) b.print("standing orders taken up again: " + kept);
                return true;
            }
            if(f[0] > 60 * 40){
                worldLoaded = null;
                b.failed = true;
                b.print("✗ the match didn't load, look at a screenshot: shot x ui");
                return true;
            }
            return false;
        };
    }

    static Runnable worldLoaded;

    static{
        Events.on(WorldLoadEvent.class, e -> {
            if(worldLoaded != null) worldLoaded.run();
        });
    }

    static void research(Ctl.Batch b, Args a){
        if(!state.isCampaign()) throw new CmdError("research only exists in the campaign, custom matches have everything");
        TechNode root = state.getPlanet().techTree;
        CoreBuild core = player.team().core();
        if(!a.has()){
            Seq<String> l = new Seq<>();
            root.each(n -> {
                if(n.content.unlocked() || n.parent != null && n.parent.content.locked()) return;
                if(n.objectives.contains(o -> !o.complete())) l.add("  " + n.content.name + ": first " + n.objectives.select(o -> !o.complete()).toString(", ", o -> Strings.stripColors(o.display())));
                else{
                    Seq<String> r = new Seq<>();
                    for(int i = 0; i < n.requirements.length; i++) r.add(n.requirements[i].item.name + " " + (n.requirements[i].amount - n.finishedRequirements[i].amount));
                    l.add("  " + n.content.name + ": " + (r.isEmpty() ? "free" : r.toString(" ")));
                }
            });
            b.print("can be researched next, paid from this core:\n" + l.toString("\n"));
            return;
        }
        UnlockableContent c = anyContent(a.next(""));
        TechNode n = c.techNode;
        if(n == null) throw new CmdError(c.name + " isn't in the tech tree");
        if(c.unlocked()) throw new CmdError(c.name + " is already researched");
        if(n.parent != null && n.parent.content.locked()) throw new CmdError("first research " + n.parent.content.name);
        if(n.objectives.contains(o -> !o.complete())) throw new CmdError("first " + n.objectives.select(o -> !o.complete()).toString(", ", o -> Strings.stripColors(o.display())));
        if(core == null) throw new CmdError("no core to pay from");
        boolean complete = true;
        Seq<String> paid = new Seq<>(), miss = new Seq<>();
        for(int i = 0; i < n.requirements.length; i++){
            ItemStack q = n.requirements[i], f = n.finishedRequirements[i];
            int use = Mathf.clamp(q.amount - f.amount, 0, core.items.get(q.item));
            core.items.remove(q.item, use);
            f.amount += use;
            if(use > 0) paid.add(q.item.name + " " + use);
            if(f.amount < q.amount){
                complete = false;
                miss.add(q.item.name + " " + (q.amount - f.amount));
            }
        }
        if(complete){
            c.unlock();
            Events.fire(new ResearchEvent(c));
        }
        n.save();
        b.print((complete ? "researched " + c.name : "paid towards " + c.name + ", still missing " + miss.toString(", ")) + (paid.isEmpty() ? "" : " · paid " + paid.toString(", ")));
    }
}
