package claudectl;
import arc.struct.*;
import static mindustry.Vars.*;
/** Ask <map name in the pool> <n> <order…>: one order on one map, n times, with what it says and how long it took. */
public class Ask{
    public static void main(String[] a) throws Exception{
        Pool.Row r = Pool.rows(System.getProperty("list", "/root/w/pool/list.tsv")).find(x -> x.name.equals(a[0]) || x.file.equals(a[0]));
        if(r == null) r = Pool.rows(a[0]).first();
        Lab.boot();
        Prof.start(Thread.currentThread());
        schematics.all().addAll(Pool.prints(new String[]{"/root/w/deliver/D/prints", "/root/w/real"}, 0));
        System.out.println(r.name + (Lab.open(r.file, r.save) ? "" : " NO CORE"));
        StringBuilder t = new StringBuilder();
        for(int i = 2; i < a.length; i++) t.append(i > 2 ? " " : "").append(a[i]);
        for(int i = 0; i < Integer.parseInt(a[1]); i++){
            Prof.on = true;
            synchronized(Prof.hits){ Prof.hits.clear(); }
            long t0 = System.nanoTime();
            String s;
            Slice c = null;
            Plant.reset();
            Ctl.Batch b = new Ctl.Batch("");
            try{
                Cmd.run(b, t.toString());
                Lab.finish(b);
                s = b.out.toString();
            }catch(CmdError e){
                s = "✗ " + e.getMessage();
            }
            System.out.println((System.nanoTime() - t0) / 1000000 + " ms\n" + (i == 0 ? s : i == Integer.parseInt(a[1]) - 1 && Boolean.getBoolean("prof") ? Prof.top(24) : ""));
            Prof.on = false;
        }
        System.exit(0);
    }
}
