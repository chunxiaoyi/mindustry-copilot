package claudectl;

import arc.*;
import arc.func.*;
import arc.struct.*;
import arc.util.*;
import mindustry.game.EventType.*;

import static mindustry.Vars.*;

/** What is different when the mod runs inside a dedicated server: the seat, the console command, the arena. */
public class ServerSide{
    /** what the whole mod took of the last frame, in nanoseconds */
    static long cost;
    private static long from, said;

    /** The mod is told to stay quiet after the server fell over again and again. */
    static boolean off = Boolean.getBoolean("claude.off");

    static void commands(CommandHandler h){
        h.register("claude", "<command...>", "What the algorithms do: status, auto on, bench on, results …", a -> {
            if(off){
                Log.err("The algorithms are off for this run: the server fell over too often. See: mindustry status");
                return;
            }
            run(a[0]);
        });
    }

    private static void run(String line){
        String w = line.trim().split("\\s+")[0];
        String rest = line.trim().substring(w.length()).trim();
        try{
            switch(w){
                case "bench" -> say(Bench.command(rest));
                case "swarm" -> say(Swarm.command(rest));
                case "results" -> say(Bench.table(rest.isEmpty() ? 20 : Strings.parseInt(rest, 20)));
                case "back" -> {
                    Seat.wanted = true;
                    say("back at my place, the algorithms stay off until: claude auto on");
                }
                case "health" -> say(Bench.health());
                case "cheat", "js", "join", "leave", "start", "sector", "load", "save", "quit", "shot", "listen" -> say("✗ not on a server");
                default -> {
                    Ctl.Batch b = new Ctl.Batch(line);
                    Ctl.submit(b);
                    Bench.whenDone(b, () -> say(b.out.toString()));
                }
            }
        }catch(Throwable t){
            Log.err("[claude-control] " + line, t);
        }
    }

    static void say(String text){
        for(String l : text.stripTrailing().split("\n")) Log.info("@", l);
    }

    static void init(){
        if(off){
            Log.warn("[claude-control] stays off for this run, the server fell over too often");
            return;
        }
        Events.on(ServerLoadEvent.class, e -> {
            var before = heard();
            Events.run(Trigger.update, () -> {
                cost = 0;
                Seat.tick();
            });
            Events.run(Trigger.beforeGameUpdate, () -> from = System.nanoTime());
            Events.run(Trigger.afterGameUpdate, () -> from = System.nanoTime());
            Seat.sit0();
            Ctl.init();
            Swarm.init();
            Auto.add(new Solo());
            Auto.add(new Skip());
            Auto.algos.peek().on = false;
            Time.setDeltaProvider(() -> Math.min(Core.graphics.getDeltaTime() * 60f, maxDeltaServer));
            Events.run(Trigger.beforeGameUpdate, () -> cost += System.nanoTime() - from);
            Events.run(Trigger.afterGameUpdate, () -> {
                cost += System.nanoTime() - from;
                Bench.tick();
            });
            shelf();
            Bench.init();
            Booth.init();
            guard(before);
        });
    }

    /** A client keeps the blueprints of the library in its schematics folder, here they come inside the jar. */
    static void shelf(){
        try{
            //the game makes this only for clients, but turning a blueprint into plans needs nothing of theirs
            if(schematics == null) schematics = new mindustry.game.Schematics();
            var sheets = new arc.files.Fi("shelf/blueprints.json"){
                @Override public boolean exists(){ return ServerSide.class.getResource("/shelf/blueprints.json") != null; }
                @Override public String readString(String set){ return text("blueprints.json"); }
            };
            var plans = new ObjectMap<String, mindustry.game.Schematic>();
            for(String f : text("list.txt").split("\n")) if(!f.isBlank()) try(var in = ServerSide.class.getResourceAsStream("/shelf/" + f.trim())){
                var s = mindustry.game.Schematics.read(in);
                plans.put(s.name(), s);
            }
            Shelf.load(sheets, plans::get);
            LocalIndustry.catalog();
            Log.info("[claude-control] @ blueprints on the shelf@", Shelf.prints.size, Shelf.trouble.isEmpty() ? "" : ", " + Shelf.trouble);
        }catch(Throwable t){
            Log.warn("[claude-control] no blueprints on the shelf: @", t.toString());
        }
    }

    private static String text(String f){
        try(var in = ServerSide.class.getResourceAsStream("/shelf/" + f)){
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }catch(java.io.IOException e){
            throw new java.io.UncheckedIOException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static ObjectMap<Object, Seq<Cons<?>>> listeners(){
        return Reflect.get(Events.class, "events");
    }

    private static ObjectSet<Cons<?>> heard(){
        var out = new ObjectSet<Cons<?>>();
        for(var l : listeners().values()) for(var c : l) out.add(c);
        return out;
    }

    /** Whatever goes wrong in the mod's own listeners is an error of this match, never the end of the server. */
    @SuppressWarnings("unchecked")
    private static void guard(ObjectSet<Cons<?>> before){
        for(var en : listeners()){
            if(en.key == ServerLoadEvent.class) continue;
            var l = en.value;
            for(int i = 0; i < l.size; i++){
                var c = (Cons<Object>)l.get(i);
                if(before.contains(c)) continue;
                l.set(i, (Cons<Object>)x -> {
                    try{
                        c.get(x);
                    }catch(Exception | StackOverflowError | LinkageError t){
                        if(Time.timeSinceMillis(said) < 5000){
                            Bench.errors++;   // the same thing every frame needs no page in the log each time
                            return;
                        }
                        said = Time.millis();
                        Log.err("[claude-control] an error, the server goes on", t);
                    }
                });
            }
        }
    }
}
