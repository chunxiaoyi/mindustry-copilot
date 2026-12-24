package bench;

import arc.files.*;
import arc.math.geom.*;
import arc.struct.*;
import mindustry.*;
import mindustry.ctype.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.game.Schematic.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.storage.*;

import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;

/** .msch 和文本互转；字符图；体检信息。 */
public class Text{
    public static Schematic load(String f) throws IOException{
        if(f.endsWith(".txt")) return parse(new String(java.nio.file.Files.readAllBytes(java.nio.file.Path.of(f)), StandardCharsets.UTF_8));
        try(InputStream in = new BufferedInputStream(new FileInputStream(f))){ return Schematics.read(in); }
    }
    public static void save(Schematic s, String f) throws IOException{
        Fi fi = new Fi(new File(f)); if(fi.exists()) fi.delete();
        Schematics.write(s, fi);
    }

    static String esc(String s){ return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", ""); }
    static String unesc(String s){ StringBuilder b = new StringBuilder(); for(int i = 0; i < s.length(); i++){ char c = s.charAt(i); if(c == '\\' && i + 1 < s.length()){ c = s.charAt(++i); b.append(c == 'n' ? '\n' : c); }else b.append(c); } return b.toString(); }

    public static String conf(Object c, Block b){
        if(c == null) return "";
        if(c instanceof UnlockableContent u) return u.getContentType().name() + ":" + u.name;
        if(c instanceof Point2 p) return "to:" + p.x + "," + p.y;
        if(c instanceof Point2[] ps){ StringBuilder s = new StringBuilder("links"); for(Point2 p : ps) s.append(':').append(p.x).append(',').append(p.y); return s.toString(); }
        if(c instanceof byte[] a && b instanceof LogicBlock) return "code64:" + Base64.getEncoder().encodeToString(a);
        if(c instanceof byte[] a) return "bytes64:" + Base64.getEncoder().encodeToString(a);
        if(c instanceof Integer i) return "int:" + i;
        if(c instanceof Boolean v) return "bool:" + v;
        if(c instanceof Float v) return "float:" + v;
        if(c instanceof String v) return "str:" + esc(v);
        if(c instanceof int[] a) return "ints:" + Arrays.toString(a).replaceAll("[\\[\\] ]", "");
        return "?" + c.getClass().getSimpleName() + ":" + c;
    }
    static Object unconf(String s){
        if(s == null || s.isEmpty()) return null;
        int i = s.indexOf(':'); String k = i < 0 ? s : s.substring(0, i), v = i < 0 ? "" : s.substring(i + 1);
        switch(k){
            case "to": { String[] p = v.split(","); return new Point2(Integer.parseInt(p[0]), Integer.parseInt(p[1])); }
            case "links": { if(v.isEmpty()) return new Point2[0]; String[] ps = v.split(":"); Point2[] r = new Point2[ps.length]; for(int j = 0; j < r.length; j++){ String[] p = ps[j].split(","); r[j] = new Point2(Integer.parseInt(p[0]), Integer.parseInt(p[1])); } return r; }
            case "code64": case "bytes64": return Base64.getDecoder().decode(v);
            case "int": return Integer.parseInt(v);
            case "bool": return Boolean.parseBoolean(v);
            case "float": return Float.parseFloat(v);
            case "str": return unesc(v);
            case "ints": return Arrays.stream(v.split(",")).mapToInt(Integer::parseInt).toArray();
        }
        for(ContentType t : ContentType.all) if(t.name().equals(k)){ Content c = Vars.content.getByName(t, v); if(c == null) throw new RuntimeException("no content " + s); return c; }
        throw new RuntimeException("config? " + s);
    }

    public static String dump(Schematic s){
        StringBuilder b = new StringBuilder("size " + s.width + " " + s.height + "\n");
        for(var e : s.tags) if(!e.key.equals("labels") && !e.key.equals("contentMap")) b.append("tag ").append(e.key).append(' ').append(esc(e.value)).append('\n');
        for(String l : s.labels) b.append("label ").append(l).append('\n');
        Seq<Stile> t = s.tiles.copy(); t.sort(Comparator.comparingInt((Stile a) -> -a.y).thenComparingInt(a -> a.x));
        for(Stile a : t) b.append(a.block.name).append(' ').append(a.x).append(' ').append(a.y).append(' ').append(a.rotation).append(' ').append(conf(a.config, a.block)).append('\n');
        return b.toString();
    }
    public static Schematic parse(String txt){
        Seq<Stile> ts = new Seq<>(); StringMap tags = new StringMap(); Seq<String> labels = new Seq<>(); int w = 0, h = 0;
        for(String l : txt.split("\n")){
            l = l.strip(); if(l.isEmpty() || l.startsWith("#")) continue;
            String[] p = l.split(" ", 5);
            switch(p[0]){
                case "size" -> { w = Integer.parseInt(p[1]); h = Integer.parseInt(p[2]); }
                case "tag" -> { String[] q = l.split(" ", 3); tags.put(q[1], q.length > 2 ? unesc(q[2]) : ""); }
                case "label" -> { if(l.length() > 6) labels.add(l.substring(6)); }
                default -> { Block b = Vars.content.block(p[0]); if(b == null) throw new RuntimeException("no block " + p[0]); ts.add(new Stile(b, Integer.parseInt(p[1]), Integer.parseInt(p[2]), p.length > 4 ? unconf(p[4].strip()) : null, p.length > 3 ? (byte)Integer.parseInt(p[3]) : 0)); }
            }
        }
        //重算边界，左下角归零
        int x0 = 9999, y0 = 9999, x1 = -9999, y1 = -9999;
        for(Stile t : ts){ int o = (t.block.size - 1) / 2; x0 = Math.min(x0, t.x - o); y0 = Math.min(y0, t.y - o); x1 = Math.max(x1, t.x - o + t.block.size - 1); y1 = Math.max(y1, t.y - o + t.block.size - 1); }
        for(Stile t : ts){ t.x -= x0; t.y -= y0; }
        Schematic s = new Schematic(ts, tags, x1 - x0 + 1, y1 - y0 + 1); s.labels = labels; return s;
    }

    static final String LEG = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789@#$%&*+=?";
    public static String map(Schematic s){
        char[][] g = new char[s.height][s.width]; for(char[] r : g) Arrays.fill(r, '.');
        LinkedHashMap<String, Character> leg = new LinkedHashMap<>(); Map<Character, Integer> cnt = new HashMap<>(); int k = 0;
        Seq<Stile> t = s.tiles.copy(); t.sort(Comparator.comparingInt((Stile a) -> -a.block.size));
        for(Stile a : t){
            char c;
            if(a.block.name.contains("conveyor") && !a.block.name.contains("bridge") || a.block.name.equals("duct") || a.block.name.equals("armored-duct")) c = "→↑←↓".charAt(a.rotation & 3);
            else if(a.block.name.endsWith("conduit") && !a.block.name.contains("bridge") || a.block.name.equals("reinforced-conduit")) c = "⇒⇑⇐⇓".charAt(a.rotation & 3);
            else{
                String key = a.block.name + (a.config instanceof UnlockableContent u ? "=" + u.name : ""); Character q = leg.get(key);
                if(q == null){ q = LEG.charAt(Math.min(k++, LEG.length() - 1)); leg.put(key, q); } c = q; cnt.merge(c, 1, Integer::sum);
            }
            int o = (a.block.size - 1) / 2;
            for(int x = 0; x < a.block.size; x++) for(int y = 0; y < a.block.size; y++){ int px = a.x - o + x, py = a.y - o + y; if(px >= 0 && py >= 0 && px < s.width && py < s.height) g[py][px] = c; }
        }
        StringBuilder b = new StringBuilder(); b.append(s.name()).append("  ").append(s.width).append("x").append(s.height).append('\n');
        for(int y = s.height - 1; y >= 0; y--) b.append(String.format("%3d ", y)).append(g[y]).append('\n');
        b.append("    "); for(int x = 0; x < s.width; x++) b.append(x % 10); b.append('\n');
        for(var e : leg.entrySet()) b.append("  ").append(e.getValue()).append(" ").append(e.getKey()).append(" x").append(cnt.get(e.getValue())).append('\n');
        return b.toString();
    }

    public static String code(Object c){
        if(!(c instanceof byte[] a)) return null;
        try(DataInputStream d = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(a)))){ d.read(); byte[] x = new byte[d.readInt()]; d.readFully(x); return new String(x, StandardCharsets.UTF_8); }catch(Exception e){ return "ERR " + e; }
    }

    public static Map<String, Object> basics(Schematic s){
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", s.name()); m.put("desc", s.tags.get("description", "")); m.put("w", s.width); m.put("h", s.height);
        TreeMap<String, Integer> bl = new TreeMap<>(), cost = new TreeMap<>(); int cells = 0;
        for(Stile t : s.tiles){ bl.merge(t.block.name, 1, Integer::sum); cells += t.block.size * t.block.size; for(ItemStack i : t.block.requirements) cost.merge(i.item.name, i.amount, Integer::sum); }
        m.put("blocks", bl); m.put("cost", cost); m.put("cells", cells);
        double v = 0; for(Stile t : s.tiles) for(ItemStack i : t.block.requirements) v += i.amount * i.item.cost; m.put("costv", v);
        return m;
    }
    public static String info(String f) throws IOException{
        Schematic s = load(f); Map<String, Object> m = new LinkedHashMap<>(); m.put("file", f); m.putAll(basics(s));
        List<Object> code = new ArrayList<>(); for(Stile t : s.tiles) if(t.block instanceof LogicBlock){ String c = code(t.config); if(c != null) code.add(c); }
        TreeMap<String, Integer> bad = new TreeMap<>(); for(Stile t : s.tiles) if(t.block instanceof LogicBlock lb){ String c = code(t.config); if(c == null) continue; if(c.startsWith("ERR")){ bad.merge("unreadable", 1, Integer::sum); continue; } var st = mindustry.logic.LAssembler.read(c, lb.privileged); String[] ln = c.split("\n"); for(int i = 0; i < st.size; i++) if(st.get(i) instanceof mindustry.logic.LStatements.InvalidStatement) bad.merge("invalid statement", 1, Integer::sum); }
        m.put("bad_code", bad); m.put("code", code); m.put("labels", Arrays.asList(s.labels.toArray(String.class)));
        return J.o(m);
    }
    public static String content(){
        StringBuilder b = new StringBuilder();
        for(Block k : Vars.content.blocks()){ if(k.requirements.length == 0) continue; b.append(k.name).append(" size=").append(k.size).append(" cost="); for(ItemStack i : k.requirements) b.append(i.item.name).append(':').append(i.amount).append(' '); if(k.consPower != null) b.append(" power=").append(k.consPower.usage * 60); b.append('\n'); }
        return b.toString();
    }
}
