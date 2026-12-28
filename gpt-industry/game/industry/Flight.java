package industry;

import arc.math.geom.Position;
import arc.math.geom.Vec2;
import mindustry.gen.Unit;

/** One frame of normal core-unit flight. The engine owns velocity, drag and position. */
public final class Flight {
    private Flight() {}

    public static boolean approach(Unit unit, Position target, float radius) {
        boolean ready = unit.within(target, radius);
        Vec2 input = new Vec2();
        if (!ready) {
            // Aircraft lose speed when strafing. Follow the native turn-rate limit.
            unit.lookAt(target);
            input.set(target).sub(unit).limit(unit.speed());
        }
        unit.moveAt(input);
        return ready;
    }
}
