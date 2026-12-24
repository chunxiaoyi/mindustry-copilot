package claudectl;

import arc.struct.*;
import mindustry.game.*;

/** Blueprints that are part of a core: their stores share its stock, or what they make goes straight in. */
public class PrintsR{
    static final String smelter = """
        vault 1 1 0
        unloader 3 0 0 coal
        unloader 3 1 0 sand
        silicon-smelter 4 0 0
        titanium-conveyor 5 2 1
        titanium-conveyor 5 3 2
        titanium-conveyor 4 3 2
        titanium-conveyor 3 3 2
        titanium-conveyor 2 3 3
        power-node 4 2 0
        """;

    static Seq<Schematic> all(){
        Seq<Schematic> l = new Seq<>();
        l.add(Prints.make("贴芯硅", smelter));
        //two stores that have to touch the same core, five rows apart
        l.add(Prints.make("贴芯双仓", smelter + """
            vault 1 6 0
            unloader 3 5 0 lead
            unloader 3 6 0 sand
            kiln 4 5 0
            titanium-conveyor 5 7 1
            titanium-conveyor 5 8 2
            titanium-conveyor 4 8 2
            titanium-conveyor 3 8 2
            titanium-conveyor 2 8 3
            power-node 4 7 0
            """));
        //takes with its own unloader and gives with its own face
        l.add(Prints.make("贴芯石墨", """
            unloader 0 1 0 coal
            graphite-press 1 0 0
            """));
        return l;
    }
}
