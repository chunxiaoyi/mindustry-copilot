package industry;

import java.util.Map;
import java.util.function.Consumer;
import mindustry.gen.Player;
import mindustry.type.Item;

/** Explicit delegation by the host. Permission to hand-build a first transition factory
 * is never inferred from the amount of stock, the seed or the map name. */
public interface Development {
    void tick(Map<Item,Integer> floors);
    void settle();
    String status();

    static Development start(Player actor, Access access, Consumer<String> log, boolean allowFirstFactory) {
        var t = actor.team();
        if (allowFirstFactory && t.cores().size == 1 && t.data().buildings.size == 1
                && t.data().buildings.first() == t.core() && Opening.basicLoadout(t.core()))
            return new Opening(actor, access, log);
        return Takeover.expand(actor, access, log);
    }
}
