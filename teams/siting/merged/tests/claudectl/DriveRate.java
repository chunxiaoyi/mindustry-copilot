package claudectl;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.gen.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** What chains of drivers carry per second: a store with unloaders right beside the first one, relays, a store right beside the last. */
public class DriveRate{
    static final int Y = 60;
    static void clear(){
        for(int x = 5; x < 245; x++) for(int y = 40; y < 90; y++){ var t = world.tile(x, y); t.setFloor(Blocks.stone.asFloor()); t.setOverlay(Blocks.air); t.setBlock(Blocks.air); }
    }
    static void put(int x, int y, mindustry.world.Block b, Object c){
        world.tile(x, y).setBlock(b, player.team(), 0);
        if(c != null) world.build(x, y).configured(null, c);
    }
    static void power(int x, int y){ put(x, y + 2, Blocks.powerSource, null); }
    /** @param pairs relays of two  @param senders how many first drivers aim at the next */
    static float run(int hops, float dist, boolean pairs, int unloaders, int senders, int seconds){
        clear();
        Seq<Building> vaults = new Seq<>();
        int d = (int)dist, x = 12;
        int next = x + 6 + d;
        for(int k = 0; k < senders; k++){
            int y = Y + k * 8;
            put(x, y, Blocks.vault, null);
            vaults.add(world.build(x, y));
            for(int u = 0; u < unloaders; u++) put(x + 2, y - 1 + u, Blocks.unloader, Items.titanium);
            put(x + 4, y, Blocks.massDriver, null);
            power(x + 4, y);
        }
        int at = x + 4;
        Seq<int[]> from = new Seq<>();
        for(int k = 0; k < senders; k++) from.add(new int[]{at, Y + k * 8});
        for(int h = 1; h <= hops; h++){
            int to = at + d;
            put(to, Y, Blocks.massDriver, null);
            power(to, Y);
            for(int[] f : from) world.build(f[0], f[1]).configured(null, new Point2(to - f[0], Y - f[1]));
            from.clear();
            at = to;
            if(h < hops && pairs){
                put(to + 3, Y, Blocks.massDriver, null);
                power(to + 3, Y);
                at = to + 3;
            }
            from.add(new int[]{at, Y});
        }
        put(at + 3, Y, Blocks.vault, null);
        Building end = world.build(at + 3, Y);
        int got = 0, last = 0;
        for(int s = 0; s < seconds; s++){
            for(Building v : vaults) v.items.set(Items.titanium, 900);
            Lab.run(1);
            if(s >= 20) got += end.items.get(Items.titanium);
            end.items.clear();
        }
        return got / (float)(seconds - 20);
    }
    public static void main(String[] a){
        Lab.load("default/fork");
        for(float d : new float[]{15, 35, 54}) for(int u = 1; u <= 3; u++) System.out.println("1 hop " + d + " unloaders " + u + ": " + run(1, d, false, u, 1, 80));
        for(float d : new float[]{20, 45}) for(int h : new int[]{2, 3}) System.out.println(h + " hops " + d + " single relay: " + run(h, d, false, 3, 1, 100) + "  pair: " + run(h, d, true, 3, 1, 100) + "   with 2 unloaders single " + run(h, d, false, 2, 1, 100));
        System.out.println("2 senders 1 receiver: " + run(1, 30, false, 3, 2, 80) + "  3 senders " + run(1, 30, false, 3, 3, 80));
        System.exit(0);
    }
}
