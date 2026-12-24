package claudectl;
import mindustry.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
public class Smoke{
    public static void main(String[] a){
        long t = System.currentTimeMillis();
        Lab.load(a.length > 0 ? a[0] : "serpulo/littoralShipyard");
        System.out.println("loaded in " + (System.currentTimeMillis() - t) + " ms, " + Vars.world.width() + "x" + Vars.world.height() + " team " + Vars.player.team() + " core " + Vars.player.team().core() + " " + Vars.player.team().core().tile + " buildings " + Vars.player.team().data().buildings.size);
        t = System.currentTimeMillis();
        Lab.run(60);
        System.out.println("60 s in " + (System.currentTimeMillis() - t) + " ms tick " + Vars.state.tick);
        var c = Vars.player.team().core();
        System.out.println(Lab.draw(c.tile.x - 60, c.tile.y - 30, c.tile.x + 60, c.tile.y + 30, null));
        System.exit(0);
    }
}
