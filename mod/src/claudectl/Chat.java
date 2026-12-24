package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/** What goes into the game chat, one message after the other: servers throw out who sends too many at once. */
class Chat{
    /** parts one text may have, and messages that may wait */
    static final int most = 3, room = 6;
    private static final int spacing = 700;
    private static final Seq<String[]> queue = new Seq<>();
    private static long next;

    static void reset(){
        queue.clear();
    }

    static int waiting(){
        return queue.size;
    }

    /** @param topic a newer message on the same topic takes the place of one that still waits; null for what was said on purpose */
    static void add(String text, @Nullable String topic){
        if(topic != null){
            queue.removeAll(q -> topic.equals(q[1]));
            if(queue.size >= room / 2) return;
        }
        queue.add(new String[]{text, topic});
        frame();
    }

    static void frame(){
        if(queue.isEmpty() || Time.millis() < next || !net.active()) return;
        next = Time.millis() + spacing;
        Call.sendChatMessage(queue.remove(0)[0]);
    }
}
