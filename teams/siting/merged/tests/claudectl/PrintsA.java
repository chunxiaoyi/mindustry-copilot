package claudectl;

import arc.struct.*;
import mindustry.game.*;

/** Blueprints that depend on where they stand. */
public class PrintsA{
    static Seq<Schematic> all(){
        Seq<Schematic> l = new Seq<>();
        //six drills on sand along a belt that ends in two smelters' shared line, coal from outside
        l.add(Prints.make("沙钻硅厂", """
            laser-drill 1 1 0
            laser-drill 4 1 0
            laser-drill 1 5 0
            laser-drill 4 5 0
            titanium-conveyor 0 3 0
            titanium-conveyor 1 3 0
            titanium-conveyor 2 3 0
            titanium-conveyor 3 3 0
            titanium-conveyor 4 3 0
            titanium-conveyor 5 3 0
            titanium-conveyor 6 3 0
            silicon-smelter 7 3 0
            titanium-conveyor 9 3 2
            titanium-conveyor 7 2 0
            titanium-conveyor 8 2 0
            titanium-conveyor 9 2 0
            power-node 6 5 0
            """));
        //a pump of its own, spores leave below
        l.add(Prints.make("孢子带水泵", """
            mechanical-pump 0 1 0
            conduit 1 1 0
            cultivator 2 1 0
            conveyor 2 0 0
            conveyor 3 0 0
            conveyor 4 0 0
            """));
        //stands against the core or a vault: coal out of it, graphite away on a belt
        l.add(Prints.make("贴仓石墨", """
            unloader 0 1 0 coal
            graphite-press 1 1 0
            conveyor 1 0 0
            conveyor 2 0 0
            conveyor 3 0 0
            """));
        //needs hot rock
        l.add(Prints.make("地热", """
            thermal-generator 0 0 0
            power-node 2 0 0
            """));
        l.add(many());
        return l;
    }

    /** nine times the two compressors, 21x15 */
    static Schematic many(){
        StringBuilder s = new StringBuilder();
        for(int i = 0; i < 3; i++) for(int j = 0; j < 3; j++) for(String t : """
            titanium-conveyor 0 1 0
            plastanium-compressor 1 1 0
            titanium-conveyor 6 1 2
            plastanium-compressor 4 1 0
            conduit 3 4 3
            conduit 3 3 3
            liquid-router 3 2 0
            titanium-conveyor 1 0 0
            titanium-conveyor 2 0 0
            titanium-conveyor 3 0 0
            titanium-conveyor 4 0 0
            titanium-conveyor 5 0 0
            power-node 3 1 0
            """.trim().split("\n")){
            String[] p = t.trim().split(" ");
            s.append(p[0]).append(' ').append(Integer.parseInt(p[1]) + i * 9).append(' ').append(Integer.parseInt(p[2]) + j * 7).append(' ').append(p[3]).append('\n');
        }
        return Prints.make("塑钢十八台", s.toString());
    }

    /** 400 tiles without a gap, for the clock */
    static Schematic full(){
        StringBuilder s = new StringBuilder();
        for(int x = 0; x < 20; x++) for(int y = 0; y < 20; y++) s.append("solar-panel ").append(x).append(' ').append(y).append(" 0\n");
        return Prints.make("满格四百", s.toString());
    }
}
