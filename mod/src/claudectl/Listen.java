package claudectl;

import arc.struct.*;
import arc.util.*;

import java.util.concurrent.*;

import static mindustry.Vars.*;

/** Waits for somebody to speak on a server, beside the queue of commands. Checked once per frame on the game's own thread. */
public class Listen{
    static final ConcurrentLinkedQueue<Listen> incoming = new ConcurrentLinkedQueue<>();
    static final Seq<Listen> waiting = new Seq<>(), told = new Seq<>();
    /** time to finish a second line before the answer goes out */
    static final long settle = 1200;

    final CountDownLatch done = new CountDownLatch(1);
    final boolean losses;
    final long begin = Time.millis(), limit;
    volatile boolean gone, delivered;
    volatile String out = "";
    int from, upTo;
    long heardAt;
    @Nullable String event;

    Listen(String line){
        Cmd.Args a = new Cmd.Args(line.substring("listen".length()), false);
        if(line.trim().equals("listen")) a.words.clear();
        losses = a.flag("losses");
        int ticks = a.has() ? Cmd.ticks(a.next("")) : 20 * 3600;
        Cmd.leftovers(a);
        //the command line gives up after an hour
        limit = Math.min(ticks * 1000L / 60, 55 * 60000L);
    }

    static void frame(){
        for(Listen l; (l = incoming.poll()) != null; ){
            if(!net.active()){
                l.end("✗ listen\n   there is nobody to listen to outside multiplayer" + (NetCtl.lastEnd != null ? ", last one ended: " + NetCtl.lastEnd : "") + "\n");
                continue;
            }
            //one is enough, an older one may belong to a program that is long gone
            for(Listen o : waiting) o.end("a newer listen took over\n");
            waiting.clear();
            l.from = NetCtl.chatSeen;
            waiting.add(l);
        }
        waiting.removeAll(l -> l.gone || l.check());
        told.removeAll(l -> {
            //only now it is certain that somebody has read it
            if(l.delivered) NetCtl.chatSeen = Math.max(NetCtl.chatSeen, l.upTo);
            return l.delivered || Time.timeSinceMillis(l.heardAt) > 10000;
        });
    }

    private boolean check(){
        long now = Time.millis();
        if(heardAt == 0){
            String speaker = NetCtl.spokenSince(from);
            if(speaker != null){
                heardAt = now;
                event = speaker + " said something";
            }else if(event != null) heardAt = now - settle;
        }
        String why = !net.active() && NetCtl.endFrames < 0 ? "not connected any more: " + NetCtl.lastEnd
            : heardAt > 0 && now - heardAt >= settle ? event
            : heardAt == 0 && now - begin >= limit ? "nobody said anything" : null;
        if(why == null) return false;
        upTo = NetCtl.chatTotal;
        heardAt = now;
        end("▶ listened " + Strings.autoFixed((now - begin) / 1000f, 1) + "s\n" + NetCtl.since(from) + "   ■ " + why + "\n");
        told.add(this);
        return true;
    }

    static void event(String what, boolean loss){
        for(Listen l : waiting) if((!loss || l.losses) && l.event == null) l.event = what;
    }

    private void end(String text){
        out = text;
        done.countDown();
    }
}
