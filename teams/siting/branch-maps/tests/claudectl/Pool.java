package claudectl;

import arc.math.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.production.*;

import java.io.*;
import java.nio.file.*;

import static mindustry.Vars.*;

/**
 * Every map of the pool with its own rules and buildings. Pool <list.tsv or map file> [scenarios] [seed] [from] [to] [folders with .msch…]
 * Plans only; one line per map: exceptions, times, answers.   -Dbuild=true builds and runs what was offered whole.
 */
public class Pool{
    static Rand rand;

    static class Row{
        String file, name;
        boolean save;
    }

    static Seq<Row> rows(String list) throws Exception{
        Seq<Row> l = new Seq<>();
        if(!list.endsWith(".tsv")){
            Row r = new Row();
            r.file = list;
            r.name = list.substring(list.lastIndexOf('/') + 1).replace(".msav", "");
            r.save = list.contains("/real/");
            l.add(r);
            return l;
        }
        for(String s : Files.readAllLines(Paths.get(list))){
            String[] p = s.split("\t");
            if(p.length < 5 || !p[1].endsWith(".msav")) continue;
            Row r = new Row();
            r.file = p[1].startsWith("社区") ? "/root/w/pool/community/" + p[1].substring(p[1].indexOf('/') + 1) : "/root/w/pool/jar/" + p[1];
            r.name = p[1].substring(p[1].indexOf('/') + 1).replace(".msav", "");
            l.add(r);
        }
        return l;
    }

    static Seq<Schematic> prints(String[] a, int from) throws Exception{
        Seq<Schematic> l = Prints.all();
        for(int i = from; i < a.length; i++){
            File[] fs = new File(a[i]).listFiles();
            java.util.Arrays.sort(fs);
            for(File f : fs) if(f.getName().endsWith(".msch")) l.add(Schematics.read(new FileInputStream(f)));
        }
        return l;
    }

    static String trace(Throwable t){
        StringBuilder s = new StringBuilder(t.toString());
        int n = 0;
        for(var e : t.getStackTrace()) if(n < 5 && (n < 1 || e.getClassName().startsWith("claudectl"))){
            s.append(" < ").append(e.getClassName().replace("claudectl.", "")).append('.').append(e.getMethodName()).append(':').append(e.getLineNumber());
            n++;
        }
        return s.toString();
    }

    public static void main(String[] a) throws Exception{
        Seq<Row> maps = rows(a[0]);
        int n = a.length > 1 ? Integer.parseInt(a[1]) : 4;
        long seed = a.length > 2 ? Long.parseLong(a[2]) : 1;
        int from = a.length > 3 ? Integer.parseInt(a[3]) : 0, to = Math.min(maps.size, a.length > 4 ? Integer.parseInt(a[4]) : 9999);
        boolean build = Boolean.getBoolean("build");
        Lab.boot();
        boolean sliced = !"false".equals(System.getProperty("sliced"));
        if(sliced) Prof.lates(Float.parseFloat(System.getProperty("late", "5")));
        else Prof.start(Thread.currentThread());
        IntSeq longest = new IntSeq();
        Kit.lab = false;
        Seq<Schematic> prints = prints(a, 5);
        IntSeq all = new IntSeq();
        int errors = 0;
        for(int m = from; m < to; m++){
            Row r = maps.get(m);
            rand = new Rand(seed * 7919 + r.name.hashCode());
            StringBuilder s = new StringBuilder();
            int whole = 0, worst = 0, err = 0, worked = 0, built = 0;
            long t0 = System.nanoTime();
            boolean core;
            try{
                core = Lab.open(r.file, r.save);
            }catch(Throwable t){
                System.out.println("LOAD " + r.name + " " + trace(t));
                continue;
            }
            long load = (System.nanoTime() - t0) / 1000000;
            IntSeq times = new IntSeq();
            int far = 0;
            String head = r.name + " " + world.width() + "x" + world.height() + " " + (state.rules.planet == null ? "?" : state.rules.planet.name) + " ours " + player.team().data().buildings.size + (core ? "" : " NO CORE");
            for(int k = 0; k < n; k++){
                Schematic p = prints.get(rand.nextInt(prints.size));
                String cmd = "plant " + p.name() + options(core);
                if(k == n - 1) cmd = serve(core);
                if(cmd == null) continue;
                Ctl.Batch b = new Ctl.Batch("");
                Prof.on = true;
                synchronized(Prof.hits){ Prof.hits.clear(); }
                long t1 = System.nanoTime();
                String out;
                int slice = 0;
                try{
                    if(cmd.startsWith("plant")){
                        String what = cmd.substring(6);
                        Plant q;
                        if(sliced){
                            Plant[] got = {null};
                            Slice c = new Slice(() -> got[0] = Plant.plan(p, Plant.parse(what)));
                            slice = steps(c);
                            q = got[0];
                        }else q = Plant.plan(p, Plant.parse(what));
                        out = q.preview();
                        if(q.offers.any() && q.offers.first().whole){
                            whole++;
                            if(build && built < 1 + n / 4){
                                built++;
                                Seq<String> bad = Batch.check(q.offers.first(), cmd);
                                if(bad.isEmpty()) worked++;
                                else s.append("  BAD ").append(cmd).append(" → ").append(bad.toString(" | ")).append('\n');
                            }
                        }
                    }else{
                        Cmd.run(b, "?" + cmd);
                        Lab.finish(b);
                        out = b.out.toString();
                    }
                }catch(CmdError e){
                    out = "✗ " + e.getMessage();
                }catch(Throwable t){
                    out = "ERROR " + trace(t);
                    err++;
                }
                int ms = (int)((System.nanoTime() - t1) / 1000000);
                Prof.on = false;
                longest.add(slice);
                far = Math.max(far, slice);
                if(!(build && cmd.startsWith("plant"))){
                    times.add(ms);
                    all.add(ms);
                }
                worst = Math.max(worst, ms);
                String first = out.startsWith("ERROR") ? out : out.lines().filter(x -> x.contains("⚠") || x.contains("✗")).findFirst().orElse(out.lines().findFirst().orElse(""));
                if(Boolean.getBoolean("v") || out.startsWith("ERROR")) s.append("  ").append(ms).append(" ms ").append(cmd).append(" → ").append(first.length() > 260 ? first.substring(0, 260) : first).append('\n');
                if(ms > Integer.getInteger("slow", 1500) && !build) s.append("  SLOW ").append(ms).append(" ms ").append(cmd).append('\n').append(Prof.top(16)).append('\n');
            }
            times.sort();
            errors += err;
            System.out.println(m + " " + head + " | load " + load + " | errors " + err + " | whole " + whole + "/" + n + (build ? " built " + built + " worked " + worked : "") + " | median " + (times.size == 0 ? 0 : times.get(times.size / 2)) + " worst " + worst + " longest slice " + far);
            if(s.length() > 0) System.out.print(s);
        }
        all.sort();
        if(all.size > 0) System.out.println("ALL " + all.size + " orders, errors " + errors + ", median " + all.get(all.size / 2) + ", 95% " + all.get(all.size * 95 / 100) + ", worst " + all.peek() + (sliced ? "; longest slice " + top(longest) + ", slices over 20 ms in " + over(longest, 20) + " orders\nlate:\n" + Prof.lates(40) : ""));
        System.exit(0);
    }

    /** Runs it to its end. @return the most milliseconds of processor time one piece took, other programs on this machine don't count */
    static int steps(Slice c){
        var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        long most = 0, last = 0;
        while(!c.step()){
            long t = bean.getThreadCpuTime(c.thread.getId());
            if(last > 0) most = Math.max(most, t - last);
            if(t - last > 15000000 && last > 0 && Boolean.getBoolean("v")) System.out.println("     piece " + c.pieces + " took " + (t - last) / 1000000 + " ms");
            last = t;
        }
        return (int)(most / 1000000);
    }

    static int top(IntSeq l){
        int m = 0;
        for(int i = 0; i < l.size; i++) m = Math.max(m, l.get(i));
        return m;
    }

    static int over(IntSeq l, int ms){
        int n = 0;
        for(int i = 0; i < l.size; i++) if(l.get(i) > ms) n++;
        return n;
    }

    static String options(boolean core){
        StringBuilder o = new StringBuilder();
        if(rand.chance(0.4)){
            for(int k = 0; k < 60; k++){
                int x, y;
                if(core){
                    x = player.team().core().tile.x + rand.range(60);
                    y = player.team().core().tile.y + rand.range(60);
                }else{
                    x = rand.nextInt(world.width());
                    y = rand.nextInt(world.height());
                }
                Tile t = world.tile(x, y);
                if(t == null || t.solid() || t.floor().isDeep()) continue;
                o.append(" near=").append(x).append(',').append(y);
                break;
            }
        }
        if(rand.chance(0.6)) o.append(" edge=ok");
        if(rand.chance(0.2)) o.append(" by=driver");
        if(rand.chance(0.5)) o.append(" power=none");
        return o.toString();
    }

    /** Water for drills or shells for turrets, some that stand and some that are put down first. */
    static String serve(boolean core){
        boolean water = rand.chance(0.5);
        if(!core) return water ? "water 20,20" : "ammo 20,20";
        var c = player.team().core();
        Block k = water ? rand.chance(0.5) ? Blocks.laserDrill : Blocks.pneumaticDrill : rand.chance(0.5) ? Blocks.duo : rand.chance(0.5) ? Blocks.ripple : Blocks.salvo;
        int n = 0;
        for(int i = 0; i < 400 && n < 6; i++){
            int x = c.tile.x + rand.range(35), y = c.tile.y + rand.range(35);
            if(!Build.validPlace(k, player.team(), x, y, 0)) continue;
            Lab.build(Seq.with(new BuildPlan(x, y, 0, k)));
            n++;
        }
        return n == 0 ? null : (water ? "water " : "ammo ") + k.name + (rand.chance(0.6) && !water ? " edge=ok" : "");
    }
}
