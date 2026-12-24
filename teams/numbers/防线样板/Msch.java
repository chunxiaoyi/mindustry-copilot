package arena;
import arc.*; import arc.backend.headless.*; import arc.files.*; import arc.util.*;
import mindustry.*; import mindustry.core.*; import mindustry.game.*; import mindustry.net.*; import mindustry.net.Net;
public class Msch{
    public static void main(String[] a){
        Log.level = Log.LogLevel.err; Vars.platform = new Platform(){}; Vars.net = new Net(Vars.platform.getNet());
        new HeadlessApplication(new ApplicationListener(){ @Override public void init(){ Main.boot(); go(a); } }, 0f, t -> { t.printStackTrace(); Runtime.getRuntime().halt(1); });
    }
    static void go(String[] a){
        for(String f : a) try{
            Schematic s = Schematics.read(new Fi(f));
            System.out.println("S\t" + new java.io.File(f).getName() + "\t" + s.name().replace('\n', ' ') + "\t" + s.width + "\t" + s.height);
            for(Schematic.Stile t : s.tiles) System.out.println("T\t" + t.block.name + "\t" + t.block.size + "\t" + t.x + "\t" + t.y + "\t" + (t.config instanceof mindustry.ctype.UnlockableContent u ? u.name : "-"));
        }catch(Throwable e){ System.out.println("E\t" + f + "\t" + e); }
        System.out.flush(); Runtime.getRuntime().halt(0);
    }
}
