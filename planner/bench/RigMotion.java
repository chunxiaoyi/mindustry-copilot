package claudectl;

import mindustry.content.Items;
import static mindustry.Vars.player;

public class RigMotion {
    public static void main(String[] args) throws Exception {
        Rig.main(args, options -> {
            Rig.open(options);
            Auto.on = false;
            player.team().core().items.add(Items.copper, 200);
            var check = new MotionCheck();
            while (!check.step(player)) Rig.step();
            if (!check.passed) throw new AssertionError("industrial rig failed motion check");
        });
    }
}
