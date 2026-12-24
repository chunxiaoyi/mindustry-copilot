package claudectl;

import arc.*;
import arc.struct.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;

import static mindustry.Vars.*;

/**
 * Laser links of power nodes. The game has one order for both: it links what isn't linked and cuts what is. So the wish is
 * kept per pair until it shows, asked for once, checked again in the moment it goes out, and given up when somebody else
 * works on one of the two in between.
 */
class Wire{
    private static class Wish{
        Building node, other;
        boolean on, sent;
        double at;
    }

    private static final Seq<Wish> wishes = new Seq<>();

    static void reset(){
        wishes.clear();
    }

    static void init(){
        Events.on(ConfigEvent.class, e -> {
            if(e.player == null || e.player == player) return;
            wishes.removeAll(w -> (w.node == e.tile || w.other == e.tile) && note(w, NetCtl.name(e.player) + " works on it"));
        });
    }

    private static boolean note(Wish w, String why){
        Ctl.note("gave up " + (w.on ? "linking " : "cutting ") + w.node.block.name + "@" + w.node.tile.x + "," + w.node.tile.y + " – " + w.other.block.name + "@" + w.other.tile.x + "," + w.other.tile.y + ": " + why);
        return true;
    }

    static boolean linked(Building a, Building b){
        return a.power != null && b.power != null && (a.power.links.contains(b.pos()) || b.power.links.contains(a.pos()));
    }

    /** @return false when the same wish is still on its way */
    static boolean want(Building node, Building other, boolean on){
        wishes.removeAll(w -> !w.node.isValid() || !w.other.isValid() || w.sent && (linked(w.node, w.other) == w.on || state.tick - w.at > 180));
        Wish old = wishes.find(w -> w.node == node && w.other == other || w.node == other && w.other == node);
        if(old != null && old.on == on) return false;
        if(old != null) wishes.remove(old);
        Wish w = new Wish();
        w.node = node;
        w.other = other;
        w.on = on;
        w.at = state.tick;
        wishes.add(w);
        Gate.run(() -> {
            if(!wishes.contains(w, true) || !node.isValid() || !other.isValid()) return;
            w.sent = true;
            w.at = state.tick;
            if(linked(node, other) != on) node.configure(other.pos());
        });
        return true;
    }
}
