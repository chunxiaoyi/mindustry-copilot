package arena;
import arc.*; import arc.backend.headless.*; import arc.files.*; import arc.util.*;
import mindustry.*; import mindustry.content.*; import mindustry.core.*; import mindustry.game.*; import mindustry.maps.Map; import mindustry.net.*; import mindustry.net.Net;
import mindustry.type.*;
import java.io.*; import java.nio.file.*; import java.util.*;
import static mindustry.Vars.*;
/** 把每张图各波真会来的兵抄出来：arena.Waves 图… > 表 */
public class Waves{
    static String def;
    static String sig(arc.struct.Seq<SpawnGroup> g){ StringBuilder b = new StringBuilder(); for(SpawnGroup s : g) b.append(s.type.name).append(s.begin).append('/').append(s.end).append('/').append(s.spacing).append('/').append(s.unitScaling).append(';'); return b.toString(); }
    public static void main(String[] a){
        Log.level = Log.LogLevel.err; Vars.platform = new Platform(){}; Vars.net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            @Override public void init(){ Main.boot(); go(a); }
        }, 0f, t -> { t.printStackTrace(); Runtime.getRuntime().halt(1); });
    }
    static void go(String[] a){
        def = sig(waves.get());
        for(String f : a){
            try{
                Map m = mindustry.io.MapIO.createMap(new Fi(f), true); Rules r = m.applyRules(Gamemode.survival);
                String who = sig(r.spawns).equals(def) ? "默认" : "自定";
                System.out.println("M\t" + new File(f).getName() + "\t" + who + "\t" + r.spawns.size + "\t" + r.winWave + "\t" + r.waveSpacing / 60 + "\t" + r.waves + "\t" + r.attackMode + "\t" + r.planet);
                for(int w : new int[]{3, 5, 8, 10, 15, 20, 25, 30, 35, 40, 50, 60, 80}) for(SpawnGroup g : r.spawns){
                    int n = g.getSpawned(w - 1); if(n <= 0) continue;
                    System.out.println("W\t" + new File(f).getName() + "\t" + w + "\t" + g.type.name + "\t" + n + "\t" + (int)g.getShield(w - 1) + "\t" + (g.effect == null || g.effect == StatusEffects.none ? "-" : g.effect.name) + "\t" + (int)g.type.health + "\t" + (int)g.type.armor + "\t" + (g.type.flying ? "空" : g.type.naval ? "水" : "地"));
                }
            }catch(Throwable e){ System.out.println("E\t" + new File(f).getName() + "\t" + e); }
        }
        System.out.flush(); Runtime.getRuntime().halt(0);
    }
}
