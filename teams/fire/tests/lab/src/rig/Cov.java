package rig;
import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import static mindustry.Vars.*;
public class Cov{
    public static void main(String[] a) throws Exception{
        Rig.boot("/tmp/cov-" + ProcessHandle.current().pid());
        Rig.blank(150, 150, Blocks.darksandTaintedWater, 1); Rig.play();
        Lab.plant = Plant.build(Lab.ox, Lab.oy);
        Seq<Building> w = new Seq<>();
        for(int[] p : Plant.waves) w.add(Rig.put(Blocks.wave, p[0] - 404 + Lab.ox, p[1] - 350 + Lab.oy, 0));
        String[] best = new String[7]; float[] bv = new float[7];
        for(int m = 1; m < 64; m++){
            Seq<Building> s = new Seq<>(); StringBuilder n = new StringBuilder();
            for(int i = 0; i < 6; i++) if((m >> i & 1) == 1){ s.add(w.get(i)); n.append(n.length() > 0 ? "," : "").append(i); }
            float c = Lab.coverage(s), d = Lab.cover2(s), v = c * 100 + d;
            if(s.size == 1) System.out.println(n + " cov " + c);
            if(v > bv[s.size]){ bv[s.size] = v; best[s.size] = n + " cov " + c + " twice " + d; }
        }
        for(int i = 1; i < 7; i++) System.out.println(i + " best: " + best[i]);
        System.exit(0);
    }
}
