package rig;

import arc.struct.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** Tonight's spore steam plant (sector 海滨船厂, tiles 404..421 x 350..367), copied from the two map prints in the play log. */
public class Plant{
    static final String[] rows = { //top to bottom, two tile rows each
        "BEEEETTEETTEEEETTB",
        "TTWWWWTTWWTTWWWWTT",
        "BTTEEEEEETTTTEEEEB",
        "TTHTTEETTEETTEETTH",
        "EEWWEEWWOOWWEEWWEE",
        "HTTEEEETTEETTTTHTT",
        "BEEEETTEETTEEEETTB",
        "TTWWWWTTWWTTWWWWTT",
        "BTTEEEEEETTTTEEEEB",
    };

    static Block of(char c){
        return switch(c){
            case 'B' -> Blocks.battery;
            case 'E' -> Blocks.cultivator;
            case 'T' -> Blocks.steamGenerator;
            case 'W' -> Blocks.rotaryPump;
            case 'O' -> Blocks.overdriveProjector;
            case 'H' -> Blocks.mechanicalPump;
            default -> null;
        };
    }

    /** ox, oy = lower left tile. */
    static Seq<Building> build(int ox, int oy){
        Seq<Building> all = new Seq<>();
        int n = rows.length;
        for(int r = 0; r < n; r++){
            String s = rows[n - 1 - r];
            for(int i = 0; i < s.length(); ){
                Block b = of(s.charAt(i));
                if(b.size == 2){
                    all.add(Rig.put(b, ox + i, oy + r * 2, 0));
                    i += 2;
                }else{
                    all.add(Rig.put(b, ox + i, oy + r * 2, 0));
                    all.add(Rig.put(b, ox + i, oy + r * 2 + 1, 0));
                    i++;
                }
            }
        }
        int[][] nodes = {{-3, 3}, {-3, 9}, {-3, 14}, {19, 3}, {20, 7}, {19, 16}, {4, -3}, {13, -3}, {4, 19}, {13, 19}};
        for(int[] p : nodes) all.add(Rig.put(Blocks.powerNodeLarge, ox + p[0], oy + p[1], 0));
        for(int i = 0; i < nodes.length; i++) for(int k = 0; k < i; k++){
            Building a = world.build(ox + nodes[i][0], oy + nodes[i][1]), b = world.build(ox + nodes[k][0], oy + nodes[k][1]);
            if(a.dst(b) < 14 * tilesize && a.power.links.size < 4 && b.power.links.size < 4) a.configureAny(b.pos());
        }
        for(Building b : all) if(b.block != Blocks.powerNodeLarge) b.placed();
        Rig.put(Blocks.powerSource, ox - 5, oy + 9, 0).placed(); //the rest of the grid
        return all;
    }

    /** The six waves put up tonight, two mechanical pumps each. */
    static final int[][] waves = {{402, 355}, {402, 362}, {410, 347}, {417, 347}, {422, 360}, {422, 363}};
}
