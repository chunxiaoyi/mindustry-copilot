package arena;

import java.nio.file.*;
import java.util.*;

/** 场景文件：一行一条，# 开头是注释。格式见 说明-炮塔擂台.md */
public class Scenario{
    public String name = "?";
    public int width = 150, height = 90;
    public String map = null; //自带地图的 msav 路径，写了就不用 size
    public String floor = "stone", wall = "stone-wall";
    public List<String[]> cmds = new ArrayList<>();
    public List<Wave> waves = new ArrayList<>();
    public List<String[]> gens = new ArrayList<>();
    public int limit = 180; //秒
    public int spawnX = -1, spawnY = -1;
    public int leakRadius = 14;
    public boolean endless = false;
    public String[] auto = null, mapWaves = null;
    public Map<String, String> vars = new HashMap<>();

    public static class Wave{
        public float time; public String unit; public int amount; public float shield; public String effect;
        public int x = -1, y = -1;
    }

    public static Scenario read(Path p, Map<String, String> over) throws Exception{
        Scenario s = new Scenario();
        s.name = p.getFileName().toString().replaceAll("\\.[^.]*$", "");
        List<String> lines = new ArrayList<>(Files.readAllLines(p));
        for(int i = 0; i < lines.size(); i++){
            String l = lines.get(i).trim();
            if(l.isEmpty() || l.startsWith("#")) continue;
            if(l.startsWith("include ")){
                lines.addAll(i + 1, Files.readAllLines(p.resolveSibling(l.substring(8).trim())));
                continue;
            }
            if(l.startsWith("set ")){ //set 名字 值：后面用 $名字
                String[] t = l.split("\\s+", 3);
                s.vars.put(t[1], over.getOrDefault(t[1], t[2]));
                continue;
            }
            for(var e : s.vars.entrySet()) l = l.replace("$" + e.getKey(), e.getValue());
            String[] t = l.split("\\s+");
            switch(t[0]){
                case "size" -> { s.width = in(t[1]); s.height = in(t[2]); }
                case "map" -> s.map = t[1];
                case "floor" -> s.floor = t[1];
                case "wallblock" -> s.wall = t[1];
                case "limit" -> s.limit = in(t[1]);
                case "endless" -> s.endless = true;
                case "leak" -> s.leakRadius = in(t[1]);
                case "spawn" -> { s.spawnX = in(t[1]); s.spawnY = in(t[2]); }
                case "wave" -> { //wave 秒 单位 只数 [shield=] [effect=] [at=x,y]
                    Wave w = new Wave();
                    w.time = Float.parseFloat(t[1]); w.unit = t[2]; float am = 1; for(String q : t[3].split("\\*")) am *= Float.parseFloat(q); w.amount = Math.max(1, Math.round(am));
                    for(int k = 4; k < t.length; k++){
                        String[] kv = t[k].split("=", 2);
                        if(kv[0].equals("shield")) w.shield = Float.parseFloat(kv[1]);
                        if(kv[0].equals("effect")) w.effect = kv[1];
                        if(kv[0].equals("at")){ String[] xy = kv[1].split(","); w.x = in(xy[0]); w.y = in(xy[1]); }
                    }
                    s.waves.add(w);
                }
                case "auto", "mapwaves" -> { if(t[0].equals("auto")) s.auto = t; else s.mapWaves = t; }
                case "gen" -> s.gens.add(t); //gen difficulty=0.6 from=20 to=30 every=30 naval=false
                default -> s.cmds.add(t);
            }
        }
        return s;
    }

    static int in(String v){ return Math.round(Float.parseFloat(v)); }
}
