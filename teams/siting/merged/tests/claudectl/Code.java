package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.world.blocks.logic.*;
import java.io.*;
/** Code file: the programs of a blueprint's processors */
public class Code{
    public static void main(String[] a) throws Exception{
        Lab.load("default/fork");
        Schematic s = Schematics.read(new FileInputStream(a[0]));
        for(var t : s.tiles) if(t.block instanceof LogicBlock && t.config instanceof byte[] b){
            try(DataInputStream in = new DataInputStream(new java.util.zip.InflaterInputStream(new ByteArrayInputStream(b)))){
                int v = in.read(); byte[] c = new byte[in.readInt()]; in.readFully(c);
                System.out.println("== " + t.block.name + "@" + t.x + "," + t.y + "\n" + new String(c, "UTF-8"));
                int n = in.readInt(); for(int i = 0; i < n; i++) System.out.print(in.readUTF() + "(" + in.readShort() + "," + in.readShort() + ") ");
                System.out.println();
            }
        }
        System.exit(0);
    }
}
