package bench;
import mindustry.content.*; import mindustry.game.*; import mindustry.type.*; import mindustry.world.*;
import java.lang.reflect.*; import java.util.*;
/** 同一套测试台也能对着旧版 server.jar 编译，用来对照「老版本里是多少」。 */
public class Compat{
    static void call(Class<?> c, Object o, String m){ try{ c.getMethod(m).invoke(o); }catch(NoSuchMethodException e){ }catch(Exception e){ throw new RuntimeException(e); } }
    static void set(Object o, String f, Object v){ try{ o.getClass().getField(f).set(o, v); }catch(NoSuchFieldException e){ }catch(Exception e){ throw new RuntimeException(e); } }
    static float buildTime(Block b){ for(String n : new String[]{"buildTime", "buildCost"}) try{ return ((Number)Block.class.getField(n).get(b)).floatValue(); }catch(Exception e){} return 60; }
    static Map<String, String> pl;
    static boolean on(Block b, Planet p){
        try{ return (Boolean)Block.class.getMethod("isOnPlanet", Planet.class).invoke(b, p); }catch(NoSuchMethodException e){ }catch(Exception e){ throw new RuntimeException(e); }
        if(pl == null){ pl = new HashMap<>(); try{ for(String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(System.getProperty("bench.planets", System.getProperty("user.home") + "/bp/bench/planets.tsv")))) pl.put(l.split("\t")[0], l.split("\t")[1]); }catch(Exception e){ throw new RuntimeException(e); } }
        String s = pl.getOrDefault(b.name, "SE"); return s.contains(p == Planets.erekir ? "E" : "S");
    }
}
