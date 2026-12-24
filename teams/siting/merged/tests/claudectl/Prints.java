package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.game.*;
import mindustry.type.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** Blueprints for the tests, written down piece by piece: block x y rotation [config]. */
public class Prints{
    static Schematic make(String name, String text){
        Seq<Schematic.Stile> tiles = new Seq<>();
        int w = 0, h = 0;
        for(String l : text.trim().split("[\n;]")){
            String[] p = l.trim().split("\\s+");
            Block b = content.block(p[0]);
            if(b == null) throw new RuntimeException("no block " + p[0]);
            int x = Integer.parseInt(p[1]), y = Integer.parseInt(p[2]);
            Object c = null;
            if(p.length > 4) c = p[4].contains(",") ? new Point2(Integer.parseInt(p[4].split(",")[0]), Integer.parseInt(p[4].split(",")[1])) : content.item(p[4]) != null ? content.item(p[4]) : content.liquid(p[4]);
            tiles.add(new Schematic.Stile(b, x, y, c, Byte.parseByte(p[3])));
            w = Math.max(w, x + b.size / 2 + 1);
            h = Math.max(h, y + b.size / 2 + 1);
        }
        StringMap tags = new StringMap();
        tags.put("name", name);
        return new Schematic(tiles, tags, w, h);
    }

    static Seq<Schematic> all(){
        Seq<Schematic> l = new Seq<>();
        l.add(make("硅一台", """
            conveyor 0 1 0
            silicon-smelter 1 1 0
            conveyor 3 1 2
            conveyor 1 0 0
            conveyor 2 0 0
            conveyor 3 0 0
            """));
        //titanium from the left, oil from above, plastanium leaves below
        l.add(make("塑钢两台", """
            titanium-conveyor 0 2 0
            plastanium-compressor 1 2 0
            titanium-conveyor 6 2 2
            plastanium-compressor 4 2 0
            conduit 3 5 3
            conduit 3 4 3
            liquid-router 3 3 0
            titanium-conveyor 1 1 0
            titanium-conveyor 2 1 0
            titanium-conveyor 3 1 0
            titanium-conveyor 4 1 0
            titanium-conveyor 5 1 0
            power-node 3 2 0
            """));
        //drills in the blueprint: sand for the kiln has to lie under them
        l.add(make("带钻头的窑", """
            pneumatic-drill 0 0 0
            pneumatic-drill 0 3 0
            conveyor 0 2 0
            conveyor 1 2 0
            conveyor 2 2 0
            kiln 3 2 0
            conveyor 5 2 2
            conveyor 3 4 0
            conveyor 4 4 0
            """));
        //a store in the middle, unloaders hand titanium to four compressors and take the plastanium out again
        l.add(make("塑钢四台带库", """
            bridge-conveyor 0 3 0 2,0
            bridge-conveyor 2 3 0
            container 3 3 0
            unloader 3 2 0 titanium
            unloader 3 5 0 titanium
            plastanium-compressor 1 1 0
            plastanium-compressor 4 1 0
            plastanium-compressor 1 5 0
            plastanium-compressor 4 5 0
            titanium-conveyor 1 0 0
            titanium-conveyor 2 0 0
            titanium-conveyor 3 0 0
            titanium-conveyor 4 0 0
            titanium-conveyor 5 0 0
            titanium-conveyor 1 7 0
            titanium-conveyor 2 7 0
            titanium-conveyor 3 7 0
            titanium-conveyor 4 7 0
            titanium-conveyor 5 7 0
            """));
        l.add(make("石墨两台", """
            conveyor 0 2 0
            conveyor 1 2 0
            router 2 2 0
            graphite-press 2 3 0
            graphite-press 2 0 0
            conveyor 4 3 3
            conveyor 4 2 3
            conveyor 4 1 3
            conveyor 4 0 3
            """));
        l.add(make("冷冻液", """
            cryofluid-mixer 1 0 0
            conveyor 0 0 0
            conduit 3 0 2
            conduit 1 2 1
            """));
        l.add(make("硫化物", """
            pyratite-mixer 1 2 0
            conveyor 0 2 0
            conveyor 3 2 2
            conveyor 1 4 3
            conveyor 1 1 0
            conveyor 2 1 0
            """));
        l.add(make("塑钢一台裸", "plastanium-compressor 0 0 0"));
        return l;
    }

    /** With mass drivers that bring things in or take them away, and with plastanium lines that want more than one belt. */
    static Seq<Schematic> air(){
        Seq<Schematic> l = new Seq<>();
        //titanium comes through the air, plastanium leaves that way; what is aimed at nothing is saved with a far off number
        l.add(make("塑钢两台炮进炮出", """
            mass-driver 1 2 0 -900,300
            plastanium-compressor 3 1 0
            plastanium-compressor 3 3 0
            mass-driver 6 2 0 -20,31
            conduit 3 0 1
            conduit 3 5 3
            power-node 1 4 0
            """));
        l.add(make("塑钢两台炮进", """
            plastanium-compressor 0 1 0
            mass-driver 3 2 0 700,2
            plastanium-compressor 5 1 0
            """));
        l.add(make("石墨两台炮出", """
            conveyor 0 2 0
            conveyor 1 2 0
            conveyor 2 2 0
            sorter 3 2 0 graphite
            graphite-press 3 3 0
            graphite-press 3 0 0
            mass-driver 6 2 0 0,45
            """));
        //one start of a plastanium line for more than it can load from one belt
        l.add(make("石墨三压快线", """
            plastanium-conveyor 0 3 0
            plastanium-conveyor 1 3 0
            plastanium-conveyor 2 3 0
            plastanium-conveyor 3 3 0
            plastanium-conveyor 4 3 0
            multi-press 3 5 0
            multi-press 3 1 0
            multi-press 6 3 0
            """));
        //the same with its start walled in, and what it makes leaves over the end of such a line
        l.add(make("石墨两压快线进出", """
            plastanium-conveyor 0 3 0
            plastanium-conveyor 1 3 0
            plastanium-conveyor 2 3 0
            titanium-wall 0 4 0
            titanium-wall 0 2 0
            multi-press 2 5 0
            multi-press 2 1 0
            plastanium-conveyor 1 7 0
            plastanium-conveyor 2 7 0
            plastanium-conveyor 3 7 0
            plastanium-conveyor 4 7 0
            """));
        return l;
    }
}
