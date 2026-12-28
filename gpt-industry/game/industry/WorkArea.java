package industry;

import java.util.HashSet;
import java.util.Set;

import mindustry.gen.Groups;
import mindustry.gen.Unit;
import mindustry.world.Block;
import mindustry.world.Tile;

import static mindustry.Vars.world;

/** Protect activity that is invisible in a static map of occupied buildings.
 * Player reservations not yet visible to the engine still come from the host. */
final class WorkArea implements Access {
    private static final Check BUSY = new Check(State.WAITING, "in use by teammate", "after release");
    private static final Check FIRE = new Check(State.WAITING, "fire or ember exposure", "after fire subsides");
    private final Access delegated;
    private final Set<Tile> claimed = new HashSet<>();

    WorkArea(Access delegated) {
        this.delegated = delegated;
    }

    void exclude(Set<Tile> reserved) {
        claimed.addAll(reserved);
    }

    void avoid(java.util.List<Site> sites) {
        var cells=new HashSet<Tile>();
        for (var site:sites) site.occupy(cells);
        claimed.addAll(cells);
        for (var t:cells) for (int d=0;d<4;d++) {
            var next=t.nearby(d);
            if (next!=null) claimed.add(next);
        }
    }

    void refresh(Unit worker) {
        FireRisk.refresh();
        claimed.clear();
        for (Unit u : Groups.unit) {
            if (u == worker || u.team != worker.team) continue;
            if (u.mineTile != null) claimed.add(u.mineTile);
            for (var plan : u.plans) reserve(plan.x, plan.y, plan.block);
        }
        for (var plan : worker.team.data().plans) reserve(plan.x, plan.y, plan.block);
    }

    private void reserve(int x, int y, Block block) {
        int size = block == null ? 1 : block.size;
        int low = -(size - 1) / 2;
        for (int i = low; i < low+size; i++) for (int j = low; j < low+size; j++)
            claimed.add(world.tile(x+i,y+j));
    }

    @Override public Check at(Tile t) {
        var check = delegated.at(t);
        if (!check.allowed()) return check;
        if (claimed.contains(t)) return BUSY;
        return FireRisk.exposed(t) ? FIRE : check;
    }

    @Override public Check rebuild(Site site) {
        return delegated.rebuild(site);
    }
}
