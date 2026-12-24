package claudectl;
import arc.struct.*; import mindustry.content.*; import mindustry.game.*; import mindustry.gen.*;
import static mindustry.Vars.*;
public class HosePerf{
    public static void go(){
        IntSeq t = new IntSeq(); FloatSeq f = new FloatSeq();
        for(Building b : Team.sharded.data().buildings) if(Blaze.heat(b) >= 1f) b.tile.getLinkedTiles(x -> { t.add(x.array()); f.add(1f); });
        for(int k = 0; k < 12; k++){
            long a = System.nanoTime(); Hose.Spot s = Hose.best(t, f, player.unit(), null, 1f, 0f, 1f); long b = System.nanoTime();
            Hose.Spot c = Hose.best(t, f, null, null, 0.1f, 1e9f, 1f); long d = System.nanoTime();
            System.out.println("tiles " + t.size + " hurry " + (b - a) / 1000 + " us calm " + (d - b) / 1000 + " us " + (s == null ? "-" : s.block + "@" + s.x + "," + s.y + " covers " + s.covers) + (c == null ? " -" : " calm " + c.block + "@" + c.x + "," + c.y + " " + c.covers + " pieces " + c.plans.size));
        }
    }
}
