package industry;

import java.lang.ref.WeakReference;
import java.util.BitSet;
import mindustry.content.Bullets;
import mindustry.entities.Fires;
import mindustry.entities.Puddles;
import mindustry.entities.bullet.FireBulletType;
import mindustry.gen.Fire;
import mindustry.gen.Groups;
import mindustry.world.Tile;
import mindustry.world.Tiles;

import static mindustry.Vars.*;

/** One game-thread snapshot shared by all builders. Direct fire is checked live.
 * Only active fires with fuel can throw fireballs in v160.9 Fire.update(). */
final class FireRisk {
    private static final BitSet exposed = new BitSet();
    private static WeakReference<Tiles> terrain = new WeakReference<>(null);
    private static double sampled;

    static void refresh() {
        if (terrain.get() != world.tiles) terrain = new WeakReference<>(world.tiles);
        else if (state.tick >= sampled && state.tick - sampled < 15) return;
        sampled = state.tick;
        exposed.clear();
        if (!(Bullets.fireball instanceof FireBulletType ball)) return;
        // Upper bound from flight time and geometric drag, plus tile rounding.
        double duration = ball.drag > 0 ? Math.min(ball.lifetime, 1d / ball.drag) : ball.lifetime;
        int radius = (int)Math.ceil(ball.velMax * duration / tilesize + Math.sqrt(.5));
        int width = world.width();
        for (var entity : Groups.sync) {
            if (!(entity instanceof Fire fire)) continue;
            Tile t = fire.tile;
            if (t == null || Fires.get(t) != fire) continue;
            var puddle = Puddles.get(t);
            if (t.getFlammability() <= 0 && (puddle == null || puddle.getFlammability() <= 0)) continue;
            for (int y = Math.max(0, t.y-radius); y <= Math.min(world.height()-1, t.y+radius); y++) {
                int dy = y - t.y;
                int dx = (int)Math.sqrt(radius*radius - dy*dy);
                exposed.set(y*width + Math.max(0, t.x-dx), y*width + Math.min(width, t.x+dx+1));
            }
        }
    }

    static boolean exposed(Tile t) {
        return t != null && (exposed.get(t.array()) || Fires.has(t.x, t.y));
    }
}
