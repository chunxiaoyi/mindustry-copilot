package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.ctype.*;
import mindustry.type.*;

import java.nio.file.*;
import java.util.*;

import static mindustry.Vars.*;

/** AskTest file=cases.tsv · do=items · do=words · do=fuzz · do=speed · say=缺玻璃 */
public class AskTest{
    public static void main(String[] a) throws Exception{
        Rig.main(a, o -> {
            state.rules.planet = Planets.serpulo;
            if(o.containsKey("file")) corpus(o.get("file"));
            if(o.containsKey("say")) System.out.println(o.get("say").replace('_', ' ') + "\n   " + Ask.parseAll(o.get("say").replace('_', ' ')).toString("\n   ", AskTest::show));
            switch(o.get("do", "")){
                case "items" -> items();
                case "sides" -> sides();
                case "words" -> words();
                case "forms" -> forms();
                case "fuzz" -> fuzz();
                case "scan" -> scan(o.get("in"));
                case "speed" -> speed(o.get("with", "cases.tsv"));
            }
        });
    }

    static String thing(Ask k){
        if(k.maybe.any()){
            Seq<String> n = k.maybe.map(c -> c.name);
            n.sort();
            return "?" + n.toString(",");
        }
        return k.item != null ? k.item.name : k.liquid != null ? k.liquid.name : k.power ? "power" : k.unit != null ? k.unit.name : k.tier > 0 ? "t" + k.tier : k.block != null ? k.block.name : "";
    }

    static String show(Ask k){
        return k.kind + "\t" + thing(k) + "\t" + (k.amount == 0 ? "" : Strings.autoFixed(k.amount, 2)) + "\t" + (k.perMinute ? "y" : "") + "\t“" + k.words + "”";
    }

    static void corpus(String file) throws Exception{
        int n = 0, right = 0, wish = 0, wishRight = 0;
        for(String l : Files.readAllLines(Path.of(file))){
            if(l.isBlank() || l.startsWith("# ")) continue;
            String[] f = Arrays.copyOf(l.split("\t"), 5);
            for(int i = 0; i < 5; i++) if(f[i] == null) f[i] = "";
            Seq<Ask> got = Ask.parseAll(f[0]);
            Ask one = got.isEmpty() ? null : got.first();
            String want = f[1] + "\t" + f[2] + "\t" + f[3] + "\t" + f[4];
            String have = one == null ? "-\t\t\t" : one.kind + "\t" + got.toString("+", AskTest::thing) + "\t" + (one.amount == 0 ? "" : Strings.autoFixed(one.amount, 2)) + "\t" + (one.perMinute ? "y" : "");
            n++;
            if(!f[1].equals("-")) wish++;
            if(want.equals(have)){
                right++;
                if(!f[1].equals("-")) wishRight++;
            }else System.out.println("  " + f[0] + "\n      want " + want.replace('\t', ' ') + "\n      have " + have.replace('\t', ' ') + (got.size > 1 ? " kinds " + got.map(k -> k.kind) : ""));
        }
        System.out.println(file + ": " + right + " of " + n + " right; wishes " + wishRight + " of " + wish + ", other talk " + (right - wishRight) + " of " + (n - wish));
    }

    static void items(){
        ObjectMap<String, String> zh = new ObjectMap<>(), tw = new ObjectMap<>(), en = new ObjectMap<>();
        read(zh, "_zh_CN"); read(tw, "_zh_TW"); read(en, "");
        int n = 0, bad = 0;
        for(Item i : content.items()){
            String z = zh.get("item." + i.name + ".name"), t = tw.get("item." + i.name + ".name"), e = en.get("item." + i.name + ".name");
            for(String l : new String[]{"缺" + z, z + "不够了", "多造点" + z, "need more " + e, "缺" + t, t + "不夠了", "need more " + e.toLowerCase() + " pls", "没" + z + "了", "来500" + z, "缺" + i.emoji(), "缺 :" + i.name + ":"}){
                Ask k = Ask.parse(l);
                n++;
                if(k == null || k.kind != Ask.Kind.MORE || k.item != i){
                    bad++;
                    System.out.println("  " + l + ": " + (k == null ? "nothing" : show(k)));
                }
            }
        }
        for(Liquid i : content.liquids()) for(String l : new String[]{"缺" + zh.get("liquid." + i.name + ".name"), "need " + en.get("liquid." + i.name + ".name")}){
            Ask k = Ask.parse(l);
            n++;
            if(k == null || k.kind != Ask.Kind.MORE || k.liquid != i){
                bad++;
                System.out.println("  " + l + ": " + (k == null ? "nothing" : show(k)));
            }
        }
        for(UnitType i : content.units()) if(!i.internal && !i.hidden) for(String l : new String[]{"准备" + zh.get("unit." + i.name + ".name"), "prepare " + en.get("unit." + i.name + ".name")}){
            Ask k = Ask.parse(l);
            n++;
            if(k == null || k.kind != Ask.Kind.PREPARE || k.unit != i){
                bad++;
                System.out.println("  " + l + ": " + (k == null ? "nothing" : show(k)));
            }
        }
        System.out.println("names of the game: " + (n - bad) + " of " + n + " right");
    }

    /** "too little" must never come out as "enough", nor the other way round, whatever stands between (words that turn the sense round are left out) */
    static void sides(){
        String[] little = {"不够", "不够了", "不够用了", "没了", "没有了", "缺", "不足", "少了", "不够多", "不太够", "用完了", "见底了"}, plenty = {"够了", "够用了", "太多了", "满了", "不缺", "不缺了", "用不完", "多了", "足够了", "别造了", "不用造了"},
            between = "|快|要|快要|都|还|又|也|是|好|真|真的|好像|可能|应该|有点|现在|一直|老是|还是|要不|不如|行|可以|能|就|只|只是|总|再|是不是|会|会不会|已经|根本|完全|肯定|似乎".split("\\|", -1);
        int n = 0, wrong = 0, right = 0;
        for(String t : new String[]{"玻璃", "硅", "电", "水", "合金"}) for(String b : between) for(String c : new String[]{"", "啊", "吧", "吗", "呢"}) for(int k = 0; k < 2; k++) for(String p : k == 0 ? little : plenty) for(String l : new String[]{t + b + p + c, b + p + t + c}){
            Ask a = Ask.parse(l);
            n++;
            if(a == null) continue;
            if(a.kind == (k == 0 ? Ask.Kind.ENOUGH : Ask.Kind.MORE)){
                wrong++;
                if(t.equals("硅")) System.out.println("  " + l + "  →  " + a.kind);
            }else right++;
        }
        System.out.println(n + " lines of little and plenty: " + right + " understood, " + wrong + " the wrong way round");
    }

    static void read(ObjectMap<String, String> to, String lang){
        try{
            arc.util.io.PropertiesUtils.load(to, arc.Core.files.internal("bundles/bundle" + lang + ".properties").reader("UTF-8"));
        }catch(Exception e){ throw new RuntimeException(e); }
    }

    /** no word twice in the table, no slang for something that is not there */
    static void words(){
        ObjectMap<String, Character> had = new ObjectMap<>();
        for(String l : Ask.vocabulary) for(String w : l.substring(1).split("\\|")){
            if(had.containsKey(w)) System.out.println("  twice: " + w + " " + had.get(w) + " " + l.charAt(0));
            had.put(w, l.charAt(0));
        }
        for(String[] s : Ask.Names.slang) if(!s[0].equals("power") && !content.items().contains(i -> i.name.equals(s[0])) && !content.liquids().contains(i -> i.name.equals(s[0])) && content.block(s[0]) == null) System.out.println("  no such thing: " + s[0]);
        System.out.println(had.size + " words");
    }

    /** the short forms of materials that were kept */
    static void forms(){
        long t = System.nanoTime();
        Ask.Names.load();
        System.out.println("loaded in " + (System.nanoTime() - t) / 1000000 + " ms, " + Ask.Names.forms.size + " names and short forms");
        for(UnlockableContent c : Seq.<UnlockableContent>withArrays(content.items(), content.liquids(), content.units(), content.blocks())){
            StringBuilder b = new StringBuilder(c.name + ":");
            for(var e : Ask.Names.forms) for(var h : e.value) if(h.thing() == c) b.append(' ').append(e.key).append(h.cost() > 0 ? h.cost() : "");
            System.out.println(b);
        }
    }

    static void fuzz(){
        Random r = new Random(5);
        StringBuilder all = new StringBuilder();
        for(String l : Ask.vocabulary) all.append(l);
        for(Item i : content.items()) all.append(i.name);
        all.append("缺玻璃石墨硅钛电沙布一二三千万百0123456789 ,.，。？！@\"“”[]()（）\uD83D\uDC4D\uD83D\u200d\ufe0f\t\n\0çñéж的一是");
        String[] parts = "缺 没 玻璃 石墨 硅 不够 够了 别 造 点 T5 500 两千 每分钟 了 吗 ？ ， 和 @ claude 准备 死星 什么 继续 停 need glass more stop [red] [ ] 呢 怎么 条 厂 要 来 再 好 可以".split(" ");
        int wishes = 0;
        long slowest = 0;
        String slow = "";
        Ask.parse("缺玻璃了");
        for(int i = 0; i < 20000; i++){
            StringBuilder b = new StringBuilder();
            int n = r.nextInt(i % 50 == 0 ? 450 : 40);
            for(int k = 0; k < n; k++) switch(i % 3){
                case 0 -> b.append((char)r.nextInt(65536));
                case 1 -> b.append(all.charAt(r.nextInt(all.length())));
                default -> b.append(parts[r.nextInt(parts.length)]);
            }
            try{
                long t = System.nanoTime();
                if(Ask.parse(b.toString()) != null) wishes++;
                t = System.nanoTime() - t;
                if(i > 2000 && t > slowest){
                    slowest = t;
                    slow = b.toString();
                }
            }catch(Throwable t){
                System.out.println("THROWN " + t + " by " + b);
                t.printStackTrace(System.out);
                return;
            }
        }
        System.out.println("20000 random lines, nothing thrown, " + wishes + " taken for a wish, slowest " + slowest / 1000000f + " ms with " + slow.length() + " letters; null and empty: " + Ask.parse(null) + " " + Ask.parse(""));
    }

    /** what is taken for a wish in a text that holds none on purpose */
    static void scan(String file) throws Exception{
        int n = 0, hit = 0;
        for(String l : Files.readAllLines(Path.of(file))) for(String k : l.replace("\\n", "\n").split("\n")){
            if(k.isBlank()) continue;
            n++;
            Seq<Ask> got = Ask.parseAll(k);
            if(got.isEmpty()) continue;
            hit++;
            System.out.println("  " + k + "  →  " + got.toString(" + ", a -> a.kind + " " + thing(a) + (a.amount > 0 ? " " + a.amount : "")));
        }
        System.out.println(hit + " of " + n + " lines taken for a wish");
    }

    static void speed(String file) throws Exception{
        Seq<String> l = new Seq<>();
        for(String s : Files.readAllLines(Path.of(file))) if(!s.isBlank() && !s.startsWith("# ")) l.add(s.split("\t")[0]);
        long t = System.nanoTime();
        Ask.Names.load();
        System.out.printf("loading %.0f ms%n", (System.nanoTime() - t) / 1e6);
        for(int k = 0; k < 6; k++){
            long worst = 0, begin = System.nanoTime();
            String slow = "";
            for(String s : l){
                t = System.nanoTime();
                Ask.parse(s);
                t = System.nanoTime() - t;
                if(t > worst){
                    worst = t;
                    slow = s;
                }
            }
            System.out.printf("round %d: %.4f ms a line, slowest %.3f ms: %s%n", k + 1, (System.nanoTime() - begin) / 1e6 / l.size, worst / 1e6, slow);
        }
    }
}
