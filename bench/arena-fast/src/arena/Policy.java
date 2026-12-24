package arena;

import arc.struct.*;
import mindustry.world.blocks.defense.turrets.Turret.*;

/** 一种打法。摆好以后调用 start，之后每个 tick 在 logic.update() 之前调用 tick。 */
public interface Policy{
    default void start(Seq<TurretBuild> turrets, Battle battle){}
    default void tick(){}
}
