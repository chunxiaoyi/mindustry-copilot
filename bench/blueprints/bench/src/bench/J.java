package bench;
import java.util.*;
public class J{
    public static String q(String s){
        if(s == null) return "null"; StringBuilder b = new StringBuilder("\"");
        for(char c : s.toCharArray()) switch(c){ case '"' -> b.append("\\\""); case '\\' -> b.append("\\\\"); case '\n' -> b.append("\\n"); case '\r' -> b.append("\\r"); case '\t' -> b.append("\\t"); default -> { if(c < 32) b.append(String.format("\\u%04x", (int)c)); else b.append(c); } }
        return b.append('"').toString();
    }
    public static String o(Object v){
        if(v == null) return "null";
        if(v instanceof String s) return q(s);
        if(v instanceof Double || v instanceof Float){ double d = ((Number)v).doubleValue(); if(Double.isNaN(d) || Double.isInfinite(d)) return "null"; String s = String.format(Locale.ROOT, Math.abs(d) >= 100 ? "%.0f" : Math.abs(d) >= 10 ? "%.1f" : "%.2f", d); return s.contains(".") ? s.replaceAll("0+$", "").replaceAll("\\.$", "") : s; }
        if(v instanceof Map<?, ?> m){ StringBuilder b = new StringBuilder("{"); boolean f = true; for(var e : m.entrySet()){ if(!f) b.append(","); f = false; b.append(q("" + e.getKey())).append(":").append(o(e.getValue())); } return b.append("}").toString(); }
        if(v instanceof Collection<?> c){ StringBuilder b = new StringBuilder("["); boolean f = true; for(var e : c){ if(!f) b.append(","); f = false; b.append(o(e)); } return b.append("]").toString(); }
        if(v instanceof Object[] a) return o(Arrays.asList(a));
        if(v instanceof int[] a){ List<Integer> l = new ArrayList<>(); for(int i : a) l.add(i); return o(l); }
        return v instanceof Number || v instanceof Boolean ? v.toString() : q(v.toString());
    }
}
