package claudectl;
import static mindustry.Vars.*;
public class Dbg{
    public static void main(String[] a) throws Exception{
        Lab.load("default/fork");
        Print p = Print.of(Prints.all().get(Integer.parseInt(a[0])), 0);
        for(var q : p.plans) System.out.println(q.block + " " + q.x + "," + q.y + " r" + q.rotation);
        var t = new Print.Trace(p.plans, p.w(), p.h(), new arc.struct.IntMap<>());
        for(var n : t.nodes) System.out.println(n + " rot " + n.rot + " items " + Flow.names(n.items) + " from " + n.from);
        System.exit(0);
    }
}
