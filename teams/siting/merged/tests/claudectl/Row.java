package claudectl;
import arc.files.*;
import mindustry.game.*;
import static mindustry.Vars.*;
/** Every piece of a blueprint in one row or column, with its kind. */
public class Row{
    public static void main(String[] a) throws Exception{
        Lab.load("default/fork");
        Schematic s = Schematics.read(new Fi(a[0]));
        for(var t : s.tiles) if(t.y == Integer.parseInt(a[1])) System.out.println(t.x + "," + t.y + " " + t.block.name + " r" + t.rotation + " " + t.config);
        System.exit(0);
    }
}
