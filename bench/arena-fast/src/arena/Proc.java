package arena;


import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.bullet.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/** 把规则写成处理器代码，真的放处理器、真的一条条执行。 */
public class Proc implements Policy{
    final ObjectMap<String, String> o = new ObjectMap<>(); final String spec;
    public static boolean dump = System.getenv("DUMP") != null;
    ObjectSet<String> skip = new ObjectSet<>(), only = new ObjectSet<>();

    /** proc:n=6,p=logic-processor,air=1,ok=1,alt=maxHealth,skip=ripple/foreshadow */
    public Proc(String spec){
        this.spec = spec;
        for(String s : spec.substring(spec.indexOf(':') + 1).split("\\+")){ int e = s.indexOf('='); if(e > 0) o.put(s.substring(0, e), s.substring(e + 1)); }
        if(o.containsKey("skip")) skip.addAll(o.get("skip").split("/")); if(o.containsKey("only")) only.addAll(o.get("only").split("/"));
    }
    int i(String k, int d){ return o.containsKey(k) ? Integer.parseInt(o.get(k)) : d; }

    public void start(Seq<TurretBuild> turrets, Battle b){
        LogicBlock pb = (LogicBlock)content.block(o.get("p", "logic-processor"));
        int n = i("n", 6);
        ObjectMap<Block, Seq<TurretBuild>> by = new OrderedMap<>();
        for(var t : turrets) if(!skip.contains(t.block.name) && (only.isEmpty() || only.contains(t.block.name))) by.get(t.block, Seq::new).add(t);
        for(var e : by){
            Seq<TurretBuild> left = e.value.copy();
            while(left.any()){
                TurretBuild first = left.min(t -> t.y * 1000 + t.x); Seq<TurretBuild> g = new Seq<>();
                while(g.size < n && left.any()){
                    TurretBuild q = left.min(t -> t.dst(first)); if(q.dst(first) > pb.range * 1.6f && g.any()) break;
                    left.remove(q); g.add(q);
                }
                put(pb, g, b);
            }
        }
    }

    void put(LogicBlock pb, Seq<TurretBuild> g, Battle b){
        float cx = 0, cy = 0; for(var t : g){ cx += t.x / g.size; cy += t.y / g.size; }
        Tile best = null; float bd = 1e9f;
        for(Tile t : world.tiles){
            if(t.x < 3 || t.y < 3 || t.x > world.width() - 4 || t.y > world.height() - 4) continue;
            float wx = t.x * 8 + pb.offset, wy = t.y * 8 + pb.offset, d = o.get("at", pb == Blocks.microProcessor ? "near" : "back").equals("near") ? Mathf2.dst(wx, wy, cx - 24, cy) : Mathf2.dst(wx, wy, b.core.x, b.core.y);
            if(d >= bd) continue;
            boolean ok = true;
            for(var q : g) if(Mathf2.dst(wx, wy, q.x, q.y) > pb.range + q.block.size * 4 - 1) ok = false;
            if(!ok) continue;
            int off = (pb.size - 1) / 2;
            for(int dx = 0; dx < pb.size && ok; dx++) for(int dy = 0; dy < pb.size; dy++){ Tile z = world.tile(t.x + dx - off, t.y + dy - off); if(z == null || z.block() != Blocks.air || z.build != null){ ok = false; break; } }
            if(ok){ best = t; bd = d; }
        }
        if(best == null) throw new RuntimeException("处理器没地方放");
        LogicBuild p = (LogicBuild)b.place(pb, best.x, best.y, 0);
        if(p.power != null) b.link(p);
        if(pb == Blocks.hyperProcessor) b.cool.put(p, Liquids.cryofluid);
        Seq<LogicLink> links = new Seq<>(); int k = 1; String nm = LogicBlock.getLinkName(g.first().block);
        for(var t : g) links.add(new LogicLink(t.tileX() - p.tileX(), t.tileY() - p.tileY(), nm + k++, true));
        String code = o.get("v", "2").equals("0") ? "end\n" : o.get("v", "2").equals("4") ? code4(g, nm) : o.get("v", "2").equals("1") ? code(g, nm) : o.get("v", "2").equals("3") ? code3(g, nm) : code2(g, nm);
        if(dump){ System.err.println("--- " + spec + " " + g.size + " 门 " + nm + "，" + code.split("\n").length + " 行\n" + code); }
        for(var st : mindustry.logic.LAssembler.read(code, false)) if(st.getClass().getSimpleName().contains("Invalid")) throw new RuntimeException("处理器代码里有不认识的指令");
        p.configureAny(LogicBlock.compress(code, links));
        if(p.executor.instructions.length == 0) throw new RuntimeException("代码没编译过");
    }

    /** 一次齐射打在没有护甲的靶子上的伤害 */
    static float volley(TurretBuild t){ BulletType b = t.peekAmmo(); if(b == null) return 100; float d = b instanceof FlakBulletType ? b.splashDamage : b.damage + b.splashDamage; return d * ((Turret)t.block).shoot.shots; }

    String code(Seq<TurretBuild> g, String nm){
        Turret tb = (Turret)g.first().block; int n = g.size; Mlog m = new Mlog();
        boolean air = i("air", 1) == 1 && tb.targetAir && tb.targetGround; int ok = i("ok", 1); String alt = o.get("alt", "maxHealth");
        String base = tb.targetAir ? (tb.targetGround ? "any" : "flying") : "ground"; float vol = volley(g.first()) * i("vm", 100) / 100f;
        //主循环
        m.a("top:");
        for(int k = 1; k <= n; k++){
            m.a("jump s" + k + " strictEqual t" + k + " null");
            m.a("sensor d t" + k + " @dead");
            m.a("jump r" + k + " equal d 1");
            m.a("control shootp " + nm + k + " t" + k + " 1");
            m.a("s" + k + ":");
        }
        //轮到谁，谁重新挑
        m.a("op add w w 1"); m.a("jump w0 lessThan w " + n); m.a("set w 0"); m.a("w0:");
        m.a("op mul q w 2"); m.a("op add @counter @counter q");
        for(int k = 1; k <= n; k++){ m.a("set me " + k); m.a("jump r" + k + " always"); }
        for(int k = 1; k <= n; k++){
            m.a("r" + k + ":");
            m.a("set old t" + k); m.a("set t" + k + " null"); m.a("set tb " + nm + k);
            m.a("set ret @counter"); //回来时 +1 跳过下面这句 jump
            m.a("jump think always");
            m.a("set t" + k + " best");
            m.a("jump g" + k + " notEqual best null");
            m.a("jump s" + k + "b strictEqual old null");
            m.a("control shootp tb null 0");
            m.a("s" + k + "b:"); m.a("jump top always");
            m.a("g" + k + ":"); m.a("control shootp tb best 1"); m.a("jump top always");
        }
        //挑目标：tb 是哪门炮，结果放 best
        m.a("think:");
        if(air){ m.a("radar enemy flying any distance tb 1 best"); m.a("set f flying"); m.a("jump chk notEqual best null"); }
        m.a("radar enemy " + base + " any distance tb 1 best");
        m.a("jump back strictEqual best null");
        if(air) m.a("chk:");
        if(ok == 1){
            m.a("sensor h best @health"); m.a("sensor s best @shield"); m.a("op add h h s"); m.a("set c 0");
            for(int k = 1; k <= n; k++){ m.a("op strictEqual e t" + k + " best"); m.a("op add c c e"); }
            m.a("op mul c c " + vol); m.a("jump back lessThan c h");
            m.a("set b2 best");
            m.a("radar enemy " + base + " any " + alt + " tb " + i("ord", 1) + " best");
            m.a("jump back notEqual best null"); m.a("set best b2");
        }
        m.a("back:"); m.a("op add @counter ret 1");
        return m.toString();
    }

    /** 第二版：死没死每一圈都查，别的活拆成小块插空做 */
    String code2(Seq<TurretBuild> g, String nm){
        Turret tb = (Turret)g.first().block; int n = g.size, M = i("m", 4); Mlog m = new Mlog();
        int ok = i("ok", 1); String alt = o.get("alt", "health");
        String f = tb.targetAir ? (tb.targetGround ? "any" : "flying") : "ground"; float vol = volley(g.first()) * i("vm", 100) / 100f;
        for(int k = 1; k <= n; k++){ m.a("set t" + k + " " + nm + k); m.a("set p" + k + " {{c" + k + "_0}}"); }
        m.a("set bg {{b1}}");
        m.a("top:");
        for(int k = 1; k <= n; k++){ m.a("sensor d t" + k + " @dead"); m.a("jump r" + k + " notEqual d 0"); m.a("s" + k + ":"); }
        m.a("set @counter bg");
        for(int k = 1; k <= n; k++){ //插空做：续瞄准，看看有没有更近的
            String T = nm + k, t = "t" + k, next = "b" + (k % n + 1), near = "radar enemy " + f + " any distance " + T + " 1 u", big = "radar enemy " + f + " any " + alt + " " + T + " 1 ";
            m.a("b" + k + ":"); m.a("set bg {{" + next + "}}");
            m.a("jump i" + k + " equal a" + k + " 0");
            m.a("control shootp " + T + " " + t + " 1");
            m.a("i" + k + ":"); m.a(near); m.a("jump top equal u " + t);
            m.a("sensor d u @dead"); m.a("jump j" + k + " equal d 0");
            m.a("jump top notEqual a" + k + " 0"); //最近的是残骸，手上的还活着，接着打
            m.a(big + "u"); m.a("sensor d u @dead"); m.a("jump j" + k + " equal d 0"); m.a("jump top always");
            //目标死了
            m.a("r" + k + ":"); m.a("set @counter p" + k);
            for(int q = 0; q < M; q++){ //雷达指令各自 30 tick 才重扫一次，轮着用才总是新的
                m.a("c" + k + "_" + q + ":"); m.a(near); m.a("set p" + k + " {{c" + k + "_" + (q + 1) % M + "}}"); if(q < M - 1) m.a("jump q" + k + " always");
            }
            m.a("q" + k + ":"); m.a("sensor d u @dead"); m.a("jump j" + k + " equal d 0");
            m.a(big + "u"); m.a("sensor d u @dead"); m.a("jump y" + k + " equal d 0"); //最近的是残骸，先打血最多的
            m.a("jump s" + k + " equal a" + k + " 0"); m.a("set a" + k + " 0"); m.a("set " + t + " " + T); m.a("control shootp " + T + " null 0"); m.a("jump s" + k + " always");
            m.a("j" + k + ":");
            if(ok == 1){ //已经有够多的炮在打它了吗
                m.a("sensor h u @health"); m.a("sensor s u @shield"); m.a("op add h h s"); m.a("op div h h " + vol); m.a("set c 0");
                for(int j = 1; j <= n; j++) if(j != k){ m.a("op strictEqual e t" + j + " u"); m.a("op add c c e"); }
                m.a("jump y" + k + " lessThan c h");
                m.a(big + "x"); m.a("sensor d x @dead"); m.a("select u equal d 0 x u");
            }
            m.a("y" + k + ":");
            m.a("set " + t + " u"); m.a("set a" + k + " 1"); m.a("control shootp " + T + " u 1"); m.a("jump s" + k + " always");
        }
        return m.link();
    }

    /** 第四版：几门炮一个处理器，候选一个个过「有没有够多的炮在打它」 */
    String code4(Seq<TurretBuild> g, String nm){
        Turret tb = (Turret)g.first().block; int n = g.size, M = i("m", 3); Mlog m = new Mlog(); String chain = o.get("chain", "gRh");
        String f = tb.targetAir ? (tb.targetGround ? "any" : "flying") : "ground"; float vol = volley(g.first()) * i("vm", 100) / 100f; boolean any = f.equals("any");
        for(int k = 1; k <= n; k++){ m.a("set t" + k + " " + nm + k); m.a("set p" + k + " {{c" + k + "_0}}"); }
        m.a("set bg {{b1}}");
        m.a("top:");
        for(int k = 1; k <= n; k++){ m.a("sensor d t" + k + " @dead"); m.a("jump r" + k + " notEqual d 0"); m.a("s" + k + ":"); }
        m.a("set @counter bg");
        for(int k = 1; k <= n; k++){
            String T = nm + k, t = "t" + k, next = "b" + (k % n + 1), near = "radar enemy " + f + " any " + o.get("first", "distance") + " " + T + " 1 u";
            Seq<String> back = new Seq<>();
            for(char c : chain.toCharArray()){
                if(c == 'g' && any) back.add("radar enemy ground any distance " + T + " 1 u");
                if(c == 'R') back.add("radar enemy " + f + " any health @this 1 u");
                if(c == 'h') back.add("radar enemy " + f + " any health " + T + " 1 u");
                if(c == 'd') back.add("radar enemy " + f + " any distance " + T + " 1 u");
                if(c == 'm') back.add("radar enemy " + f + " any maxHealth " + T + " 1 u");
                if(c == 'l' ) back.add("radar enemy " + f + " any distance " + T + " 0 u");
                if(c == 'p' && n > 1) back.add("radar enemy " + f + " any distance " + nm + (k % n + 1) + " 1 u");
            }
            m.a("b" + k + ":"); m.a("set bg {{" + next + "}}");
            m.a("jump i" + k + " equal a" + k + " 0");
            m.a("control shootp " + T + " " + t + " 1");
            m.a("i" + k + ":"); m.a(near); m.a("jump top equal u " + t); m.a("sensor d u @dead"); m.a("jump j" + k + " equal d 0");
            m.a("jump top notEqual a" + k + " 0"); m.a("set b null"); m.a("jump n" + k + " always");
            m.a("r" + k + ":"); m.a("set " + t + " null"); m.a("set @counter p" + k);
            for(int q = 0; q < M; q++){ m.a("c" + k + "_" + q + ":"); m.a(near); m.a("set p" + k + " {{c" + k + "_" + (q + 1) % M + "}}"); if(q < M - 1) m.a("jump q" + k + " always"); }
            m.a("q" + k + ":"); m.a("set b null"); m.a("sensor d u @dead"); m.a("jump n" + k + " notEqual d 0");
            m.a("j" + k + ":"); m.a("set b u"); test(m, k, n, vol, "n" + k);
            m.a("n" + k + ":");
            for(int q = 0; q < back.size; q++){ String e = "e" + k + "_" + q; m.a(back.get(q)); m.a("sensor d u @dead"); m.a("jump " + e + " notEqual d 0"); m.a("select b strictEqual b null u b"); test(m, k, n, vol, e); m.a(e + ":"); }
            m.a("set u b"); m.a("jump y" + k + " notEqual b null");
            m.a("jump s" + k + " equal a" + k + " 0"); m.a("set a" + k + " 0"); m.a("control shootp " + T + " null 0"); m.a("set " + t + " " + T); m.a("jump s" + k + " always");
            m.a("y" + k + ":"); m.a("set " + t + " u"); m.a("set a" + k + " 1"); m.a("control shootp " + T + " u 1"); m.a("jump s" + k + " always");
        }
        return m.link();
    }
    /** 打 u 的炮够不够多：不够就去 y，够了就落到 no */
    void test(Mlog m, int k, int n, float vol, String no){
        if(i("ok", 1) == 0){ m.a("jump y" + k + " always"); return; }
        m.a("sensor h u @health"); m.a("sensor s u @shield"); m.a("op add h h s"); m.a("op div h h " + vol); m.a("set c 0");
        for(int j = 1; j <= n; j++) if(j != k){ m.a("op strictEqual e t" + j + " u"); m.a("op add c c e"); }
        m.a("jump y" + k + " lessThan c h");
    }

    /** 第三版：一门炮一个微型处理器，贴着放，最短的反应 */
    String code3(Seq<TurretBuild> g, String nm){
        Turret tb = (Turret)g.first().block; Mlog m = new Mlog(); String T = nm + 1, f = tb.targetAir ? (tb.targetGround ? "any" : "flying") : "ground"; int M = i("m", 3);
        String near = "radar enemy " + f + " any distance " + T + " 1 ", ctl = "control shootp " + T + " t 1", die = "sensor d t @dead";
        String chain = o.get("chain", "grh"); boolean any = f.equals("any");
        Seq<String> back = new Seq<>();
        for(char c : chain.toCharArray()){ if(c == 'g' && any) back.add("radar enemy ground any distance " + T + " 1 t"); if(c == 'r') back.add("radar enemy " + f + " any health @this 1 t"); if(c == 'h') back.add("radar enemy " + f + " any health " + T + " 1 t"); if(c == 'H' && any) back.add("radar enemy ground any health " + T + " 1 t"); }
        m.a("set p {{c0}}"); m.a("jump idle always");
        m.a("top:"); m.a(die); m.a("jump re notEqual d 0"); m.a(ctl); m.a(die); m.a("jump re notEqual d 0"); m.a(near + "u"); m.a("sensor e u @dead"); m.a(die); m.a("jump re notEqual d 0"); m.a("select t equal e 0 u t"); m.a("jump top always");
        m.a("re:"); m.a("set @counter p");
        for(int q = 0; q < M; q++){ m.a("c" + q + ":"); m.a(near + "t"); m.a(ctl); m.a("set p {{c" + (q + 1) % M + "}}"); if(q < M - 1) m.a("jump q always"); }
        m.a("q:"); m.a(die); m.a("jump top equal d 0");
        for(String b : back){ m.a(b); m.a(die); m.a("jump got equal d 0"); }
        m.a("control shootp " + T + " null 0");
        m.a("idle:"); m.a(near + "t"); m.a(die); m.a("jump got equal d 0");
        for(String b : back){ if(b.contains("@this")) continue; m.a(b); m.a(die); m.a("jump got equal d 0"); }
        m.a("jump idle always");
        m.a("got:"); m.a(ctl); m.a("jump top always");
        return m.link();
    }

    static class Mathf2{ static float dst(float a, float b, float c, float d){ return arc.math.Mathf.dst(a, b, c, d); } }
    static class Mlog{ StringBuilder s = new StringBuilder(); void a(String l){ s.append(l).append('\n'); } public String toString(){ return s.toString(); }
        /** 把 {{标签}} 换成行号（标签自己不占行） */
        String link(){
            ObjectIntMap<String> at = new ObjectIntMap<>(); int line = 0; StringBuilder out = new StringBuilder();
            for(String l : s.toString().split("\n")) if(l.endsWith(":")) at.put(l.substring(0, l.length() - 1), line); else line++;
            for(String l : s.toString().split("\n")){ int a = l.indexOf("{{"); if(a >= 0){ int z = l.indexOf("}}"); String nm = l.substring(a + 2, z); if(!at.containsKey(nm)) throw new RuntimeException("没有标签 " + nm); l = l.substring(0, a) + at.get(nm) + l.substring(z + 2); } out.append(l).append('\n'); }
            return out.toString();
        }
    }
}
