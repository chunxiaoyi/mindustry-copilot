package claudectl;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.serialization.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import java.nio.file.*;
import static mindustry.Vars.*;
/** Puts a list of buildings (block, x, y, rotation, settings) onto a map. */
public class Base{
    static int put(String file) throws Exception{
        Seq<BuildPlan> l = new Seq<>();
        for(String line : Files.readAllLines(Paths.get(file))){
            if(line.startsWith("#") || line.isBlank()) continue;
            String[] p = line.split("\t");
            Block b = content.block(p[0]);
            if(b == null) continue;
            int x = Integer.parseInt(p[1]), y = Integer.parseInt(p[2]);
            Object c = null;
            if(p.length > 4 && !p[4].equals("null")){
                JsonValue j = new JsonReader().parse(p[4]);
                if(j.isString()) c = content.item(j.asString()) != null ? content.item(j.asString()) : content.liquid(j.asString());
                else if(j.has("rel")) c = new Point2(j.get("rel").getInt(0), j.get("rel").getInt(1));
                else if(j.has("rels")){
                    Seq<Point2> q = new Seq<>();
                    for(JsonValue v : j.get("rels")) q.add(new Point2(v.getInt(0), v.getInt(1)));
                    c = q.toArray(Point2.class);
                }else if(j.has("item")) c = content.item(j.getString("item"));
                else if(j.has("liquid")) c = content.liquid(j.getString("liquid"));
                else for(JsonValue v : j) if(v.isString() && content.item(v.asString()) != null) c = content.item(v.asString());
            }
            l.add(new BuildPlan(x, y, Integer.parseInt(p[3]), b, c));
        }
        Team t = null;
        int n = 0;
        for(BuildPlan p : l){
            Tile tile = world.tile(p.x, p.y);
            if(tile == null) continue;
            if(tile.build != null && tile.build.block == p.block && tile.build.tile == tile) continue;
            ConstructBlock.constructFinish(tile, p.block, null, (byte)p.rotation, player.team(), p.config);
            n++;
        }
        //links once more, now that both ends stand
        for(BuildPlan p : l) if(p.config != null && world.build(p.x, p.y) != null && !(p.config instanceof Point2[])) world.build(p.x, p.y).configured(null, p.config);
        for(BuildPlan p : l) if(p.config instanceof Point2[] q && world.build(p.x, p.y) != null) for(Point2 v : q){
            Building b = world.build(p.x, p.y), o = world.build(p.x + v.x, p.y + v.y);
            if(o != null && !b.power.links.contains(o.pos())) b.configured(null, o.pos());
        }
        return n;
    }
    public static void main(String[] a) throws Exception{
        Lab.load("serpulo/littoralShipyard");
        System.out.println(put((System.getProperty("mc.real", "build/real12") + "/base.tsv")) + " buildings");
        int x0 = Integer.parseInt(a[0]), y0 = Integer.parseInt(a[1]), x1 = Integer.parseInt(a[2]), y1 = Integer.parseInt(a[3]);
        System.out.println(Lab.draw(x0, y0, x1, y1, null));
        Flow f = new Flow(null, null);
        for(var n : f.nodes) if(n.x >= x0 && n.x <= x1 && n.y >= y0 && n.y <= y1 && (n.config != null || Flow.carrier(n.block)) && (a.length > 4))
            System.out.println(n + " r" + n.rot + " " + (n.config instanceof Item i ? "=" + i.name : n.link >= 0 ? "->" + Point2.x(n.link) + "," + Point2.y(n.link) : "") + " [" + Flow.names(n.items) + "]");
        System.exit(0);
    }
}
