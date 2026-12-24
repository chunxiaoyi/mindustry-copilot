package pay;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.math.*;
import arc.math.geom.*;
import arc.mock.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.*;
import mindustry.net.Net;
import mindustry.type.*;
import mindustry.ui.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.ItemTurret.*;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static mindustry.Vars.*;

/** java -cp server.jar:build pay.Lab "kind=carrier unit=mega d=150" "kind=titanium d=150" ...   one line of JSON per case.
 *  Everything is real 160.9 game code (Logic.update once per tick); only the core stock is refilled and the sink vaults are emptied every tick. */
public class Lab{
    static ArrayDeque<String> queue = new ArrayDeque<>();
    public static void main(String[] a) throws Exception{
        for(String s : a){ if(s.startsWith("@")) for(String l : Files.readAllLines(Path.of(s.substring(1)))){ if(!l.isBlank() && !l.startsWith("#")) queue.add(l); } else queue.add(s); }
        Log.level = Log.LogLevel.err;
        Vars.platform = new Platform(){};
        Vars.net = new Net(platform.getNet());
        ApplicationListener app = new ApplicationListener(){
            @Override public void init(){ boot(); }
            @Override public void update(){
                try{
                    String c = queue.poll();
                    if(c == null){ System.out.flush(); System.exit(0); }
                    new Case(c).run();
                }catch(Throwable e){ e.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); }
            }
        };
        new HeadlessApplication(app, 0f, t -> { t.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1); });
    }

    static void boot(){
        Fi dir = new Fi("/tmp/pay-data-" + ProcessHandle.current().pid());
        Core.settings.setDataDirectory(dir);
        loadLocales = false; headless = true;
        Vars.loadSettings(); Vars.init();
        UI.loadColors(); Fonts.loadContentIconsHeadless();
        content.createBaseContent(); mods.loadScripts(); content.createModContent(); content.init(); mods.loadModPatches();
        bases.load();
        logic = new Logic(); netServer = new NetServer();
        Time.setDeltaProvider(() -> 1f);
        Core.graphics = new MockGraphics(){ @Override public float getDeltaTime(){ return 1f / 60f; } };
        Runtime.getRuntime().addShutdownHook(new Thread(() -> dir.deleteDirectory()));
    }

    static class Case{
        final String spec; final HashMap<String, String> kv = new LinkedHashMap<>();
        final int W, H, cy, cx, e; //e = x of the core's right edge column
        Building core; Seq<Building> sinks = new Seq<>();
        ObjectIntMap<Item> got = new ObjectIntMap<>(); long total = 0; int first = -1; int tick = 0;
        Seq<Item> items = new Seq<>(); ObjectIntMap<String> cost = new ObjectIntMap<>(); int blocks = 0; float power = 0, btime = 0;
        boolean trace; ObjectIntMap<Block> placed = new ObjectIntMap<>();
        ArrayDeque<int[]> events = new ArrayDeque<>();
        LogicBuild proc; Seq<Unit> units = new Seq<>(); Vec2[] home, front; Block box; Seq<TurretBuildRef> turrets = new Seq<>();
        long hungry = 0; long[] perLine = new long[20];

        Case(String spec){
            this.spec = spec;
            for(String s : spec.trim().split("\\s+")){ int q = s.indexOf('='); if(q > 0) kv.put(s.substring(0, q), s.substring(q + 1)); }
            W = i("d", 80) + 70; H = 80; cy = 40; cx = 20; e = cx + 2; trace = i("trace", 0) > 0;
            for(String s : g("items", "graphite").split(",")) items.add(content.item(s));
        }
        String g(String k, String d){ return kv.getOrDefault(k, d); }
        int i(String k, int d){ return kv.containsKey(k) ? Integer.parseInt(kv.get(k)) : d; }

        Building put(Block b, int x, int y, int rot, Object cfg){ return put(b, x, y, rot, cfg, true); }
        Building put(Block b, int x, int y, int rot, Object cfg, boolean count){
            Tile t = world.tile(x, y);
            int off = (b.size - 1) / 2;
            for(int dx = 0; dx < b.size; dx++) for(int dy = 0; dy < b.size; dy++){ Tile q = world.tile(x + dx - off, y + dy - off); if(q == null || q.build != null) throw new RuntimeException("occupied " + b + " at " + (x + dx - off) + "," + (y + dy - off) + " by " + (q == null ? "edge" : q.block())); }
            t.setBlock(b, Team.sharded, rot);
            if(cfg != null) t.build.configureAny(cfg);
            if(count){ for(ItemStack s : b.requirements) cost.increment(s.item.name, s.amount); blocks++; btime += b.buildTime / 60f; placed.increment(b); if(b.consPower != null) power += b.consPower.usage * 60f; }
            if(System.getenv("LAYOUT") != null) System.err.println("LAYOUT " + b.name + "," + (x - e) + "," + (y - cy) + "," + rot + "," + (cfg == null ? "" : cfg instanceof byte[] ? "code" : cfg) + (count ? "" : ",test-only"));
            return t.build;
        }
        void sink(int x, int y){ sinks.add(put(Blocks.vault, x, y, 0, null, false)); }

        void run(){
            logic.reset();
            Mathf.rand.setSeed(i("seed", 1) * 7919L + 17);
            Rules r = new Rules();
            r.waves = false; r.waveTimer = false; r.canGameOver = false; r.waveTeam = Team.crux; r.defaultTeam = Team.sharded; r.disableUnitCap = true; r.fire = true;
            r.loadout = ItemStack.list(); r.ghostBlocks = i("ghost", 0) == 1; r.infiniteResources = false;
            state.rules = r;
            world.loadGenerator(W, H, tiles -> {
                for(int x = 0; x < W; x++) for(int y = 0; y < H; y++) tiles.set(x, y, new Tile(x, y, Blocks.stone, Blocks.air, Blocks.air));
                tiles.get(cx, cy).setBlock(Blocks.coreNucleus, Team.sharded, 0);
            });
            state.rules = r;
            core = world.build(cx, cy);
            logic.play(); state.rules.canGameOver = false;
            build();
            long t0 = System.nanoTime();
            int min = i("min", 20), warm = i("warm", 5); long atWarm = 0;
            Seq<Long> perMin = new Seq<>();
            StringBuilder ev = new StringBuilder();
            for(tick = 0; tick < min * 3600; tick++){
                if(tick == warm * 3600) atWarm = total;
                if(tick % 3600 == 0) perMin.add(total);
                script(ev); feedDemand();
                if(supply) for(Item it : items) core.items.set(it, core.getMaximumAccepted(it));
                if(i("spare", 1) == 1) for(Item it : new Item[]{Items.titanium, Items.thorium, Items.copper}) core.items.set(it, 2000);
                asyncCore.begin(); logic.update(); asyncCore.end();
                for(int si = 0; si < sinks.size; si++){ Building s = sinks.get(si); int si2 = si; if(s.isValid()) s.items.each((it, n) -> { int li = 0; while(li < lineSinks.size && si2 >= lineSinks.get(li)) li++; perLine[li] += n; got.increment(it, n); total += n; if(first < 0 && n > 0) first = tick; }); }
                for(Building s : sinks) if(s.isValid()) s.items.clear();
                after();
                if(trace && tick % (i("trace", 1) * 60) == 0) System.err.println(frame());
            }
            perMin.add(total);
            StringBuilder pm = new StringBuilder(); for(int k = 1; k < perMin.size; k++) pm.append(k > 1 ? "," : "").append(perMin.get(k) - perMin.get(k - 1));
            double rate = (total - atWarm) / (double)(min - warm);
            System.out.printf(Locale.ROOT, "{\"case\":\"%s\",\"rate\":%.0f,\"first\":%.1f,\"total\":%d,\"kinds\":\"%s\",\"cost\":\"%s\",\"blocks\":%d,\"buildSec\":%.0f,\"power\":%.0f,\"boxesLeft\":%d,\"units\":%d%s%s,\"perMin\":[%s],\"wall\":%.1f}%n", spec, rate, first / 60f, total, got.toString(), cost.toString(), blocks, btime, power, boxes(), units.count(u -> u.isValid()), turrets.any() ? ",\"turretsAlive\":" + turrets.count(q -> q.t.isValid()) + ",\"turretHp\":\"" + turrets.toString(" ", q -> (int)(100 * Math.max(0, q.t.health) / q.t.maxHealth) + "%") + "\",\"hungryPct\":" + Strings.fixed(100f * hungry / Math.max(1, (long)turrets.size * (min - warm) * 3600), 2) + ",\"used\":" + usedAmmo() : "", (lineSinks.size > 1 ? ",\"lines\":" + Arrays.toString(Arrays.copyOf(perLine, lineSinks.size)) : "") + (ev.length() > 0 ? ",\"events\":\"" + ev + "\"" : ""), pm, (System.nanoTime() - t0) / 1e9);
            System.out.flush();
        }

        int boxes(){ if(box == null) return 0; int n = 0; for(Tile t : world.tiles) if(t.build != null && t.isCenter() && t.block() == box && !sinks.contains(t.build) && !(t.build.items == core.items)) n++; for(Unit u : units) if(u.isValid() && u instanceof Payloadc p) n += p.payloads().size; return n; }

        String frame(){
            StringBuilder s = new StringBuilder("t=" + tick / 60f + " total=" + total);
            for(Unit u : units) if(units.size < 4) s.append(String.format(" [%s %.1f,%.1f v=%.2f %s pay=%d stack=%d]", u.type.name, u.x / 8 - e, u.y / 8 - cy, u.vel.len(), u.isValid() ? "" : "DEAD", u instanceof Payloadc p ? p.payloads().size : 0, u.stack.amount));
            if(home != null) for(Vec2[] v : new Vec2[][]{home, front}){ s.append(" |"); for(Vec2 p : v){ Building b = world.buildWorld(p.x * 8, p.y * 8); s.append(" ").append(b == null ? "-" : b.block == box ? "" + b.items.total() : b.block.name); } }
            if(proc != null && i("vars", 0) == 1) for(var v : proc.executor.vars) if(v != null && !v.constant && !v.name.startsWith("@")) s.append(" ").append(v.name).append("=").append(v.isobj ? "" + v.objval : "" + (float)v.numval);
            return s.toString();
        }

        // ------------------------------------------------------------------ building the lines
        void build(){
            switch(g("kind", "carrier")){
                case "carrier" -> carrier();
                case "hand" -> hand();
                case "conveyor" -> belt(Blocks.conveyor);
                case "titanium" -> belt(Blocks.titaniumConveyor);
                case "plast" -> plast();
                case "driver" -> driver();
                case "fill" -> fill();
                case "facts" -> facts();
                case "demand" -> demand();
                default -> throw new RuntimeException("kind?");
            }
        }

        /** core edge -> 1 unloader -> n belt tiles -> depot */
        void belt(Block b){
            int d = i("d", 80);
            put(Blocks.unloader, e + 1, cy, 0, items.first());
            for(int k = 2; k <= d; k++) put(b, e + k, cy, 0, null);
            sink(e + d + 2, cy);
        }

        /** heads=1: 3 unloaders on one loading tile; heads=2: a second loading head joins from the side */
        void plast(){
            int d = i("d", 80); Item it = items.first();
            put(Blocks.vault, e + 2, cy, 0, null); //linked to the core, only to get more edge
            for(int k = -1; k <= 1; k++) put(Blocks.unloader, e + 4, cy + k, 0, it);
            put(Blocks.titaniumConveyor, e + 5, cy + 1, 3, null); put(Blocks.titaniumConveyor, e + 5, cy - 1, 1, null);
            for(int k = 5; k <= d; k++) put(Blocks.plastaniumConveyor, e + k, cy, 0, null);
            if(i("heads", 1) == 2){
                put(Blocks.vault, cx + 1, cy + 4, 0, null); //on top of the core
                for(int k = -1; k <= 1; k++) put(Blocks.unloader, cx + 3, cy + 4 + k, 0, it);
                put(Blocks.titaniumConveyor, cx + 4, cy + 5, 3, null); put(Blocks.titaniumConveyor, cx + 4, cy + 3, 1, null);
                for(int x = cx + 4; x < e + 9; x++) put(Blocks.plastaniumConveyor, x, cy + 4, 0, null);
                for(int y = cy + 4; y > cy; y--) put(Blocks.plastaniumConveyor, e + 9, y, 3, null);
            }
            sink(e + d + 2, cy);
        }

        /** relay=single: every station receives and shoots; relay=pair: a receiver touching a shooter */
        void driver(){
            int d = i("d", 80); Item it = items.first(); boolean pair = g("relay", "single").equals("pair");
            put(Blocks.vault, e + 2, cy, 0, null);
            for(int k = -1; k <= 1; k++) put(Blocks.unloader, e + 4, cy + k, 0, it);
            put(Blocks.unloader, e + 3, cy + 2, 0, it); put(Blocks.titaniumConveyor, e + 4, cy + 2, 0, null); put(Blocks.titaniumConveyor, e + 5, cy + 2, 0, null); put(Blocks.titaniumConveyor, e + 6, cy + 2, 3, null);
            Seq<Building> all = new Seq<>();
            Building prev = put(Blocks.massDriver, e + 6, cy, 0, null); all.add(prev); int x = e + 6, end = e + d - 1;
            int len = end - x, hops = 1; while(true){ float hop = (len - (pair ? 3 * (hops - 1) : 0)) / (float)hops; if(hop <= 54.5f) break; hops++; }
            float hop = (len - (pair ? 3 * (hops - 1) : 0)) / (float)hops; float fx = x;
            for(int k = 1; k <= hops; k++){
                fx += hop; int nx = k == hops ? end : (int)fx;
                Building b = put(Blocks.massDriver, nx, cy, 0, null); all.add(b);
                prev.configureAny(b.pos()); prev = b;
                if(k < hops && pair){ Building c = put(Blocks.massDriver, nx + 3, cy, 0, null); all.add(c); prev = c; fx += 3; }
            }
            sink(end + 3, cy);
            for(Building b : all){ Building p = put(Blocks.powerSource, b.tileX(), cy - 3, 0, null, false); link(p, b); }
        }
        void link(Building p, Building b){ p.power.links.addUnique(b.pos()); b.power.links.addUnique(p.pos()); p.power.graph.addGraph(b.power.graph); }

        void hand(){
            int d = i("d", 80); UnitType u = content.unit(g("unit", "flare"));
            box = Blocks.container; int fx = e + d + 1;
            if(g("depot", "sink").equals("direct")){ ammo = items.first(); turrets.add(new TurretBuildRef((ItemTurretBuild)put(content.block(g("turret", "ripple")), fx, cy, 0, null), ammo)); enemyWall(fx + 20, cy); }
            else put(Blocks.container, fx, cy, 0, null);
            int out = i("out", 4);
            if(g("depot", "sink").equals("ripples")) ripples(fx); else if(g("depot", "sink").equals("sink")){
            for(int k = 0; k < Math.min(2, out); k++){ put(Blocks.unloader, fx + 2, cy + k, 0, null); put(Blocks.invertedSorter, fx + 3, cy + k, 0, null, false); }
            for(int k = 0; k < out - 2; k++){ put(Blocks.unloader, fx - 1, cy + k, 0, null); put(Blocks.invertedSorter, fx - 2, cy + k, 0, null, false); }
            sink(fx + 5, cy); if(out > 2) sink(fx - 4, cy); }
            code("hand.mlog", Map.of("UNIT", "@" + u.name, "ITEM", "@" + items.first().name, "hx", "" + cx, "hy", "" + cy, "fx", "" + (fx + 0.5f), "fy", "" + (cy + 0.5f)), e + 1, cy + 6);
            for(int k = 0; k < i("n", 1); k++) unit(u, cx + (k % 5) * 2 - 4, cy + 6 + k / 5 * 2);
        }

        Unit unit(UnitType u, float x, float y){ Unit q = u.create(Team.sharded); q.set(x * 8, y * 8); q.add(); units.add(q); return q; }

        void code(String file, Map<String, String> set, int x, int y){
            try{
                List<String> out = new ArrayList<>(); Set<String> seen = new HashSet<>();
                for(String l : Files.readAllLines(Path.of(System.getProperty("mlog", "/tmp/work/payload/mlog") + "/" + file))){
                    String[] p = l.trim().split("\\s+");
                    if(p.length == 3 && p[0].equals("set") && set.containsKey(p[1]) && seen.add(p[1])) l = "set " + p[1] + " " + set.get(p[1]);
                    out.add(l);
                }
                Block pb = content.block(g("proc", "micro-processor"));
                proc = (LogicBuild)put(pb, x, y, 0, null);
                proc.configureAny(LogicBlock.compress(String.join("\n", out), new Seq<>()));
                if(proc.executor.instructions.length < 10) throw new RuntimeException("code did not compile");
                if(System.getenv("CODE") != null) Files.writeString(Path.of(System.getenv("CODE")), String.join("\n", out) + "\n");
            }catch(java.io.IOException ex){ throw new RuntimeException(ex); }
        }

        /** Home pads: bay=real -> linked vault, unloaders, inverted sorters; bay=ideal -> item sources (upper bound). */
        void carrier(){
            int L = i("lines", 1);
            if(L == 1) carrier(cy); else for(int q = 0; q < L; q++) carrier(cy + (int)((q - (L - 1) / 2f) * 24));
        }
        void carrier(int cy){
            UnitType u = content.unit(g("unit", "mega")); box = content.block(g("box", u == UnitTypes.mega ? "container" : "vault"));
            int d = i("d", 80), s = box.size, k = i("k", 1), n = i("pads", 2 * k), nf = i("fpads", n), lanes = i("lanes", 3), out = i("out", 4), cap = box.itemCapacity * items.size;
            boolean real = g("bay", "real").equals("real");
            float off = s == 2 ? 0.5f : 0f; int step = i("step", real ? 0 : s + 4);
            int[][] hp = new int[n][], fp = new int[nf][];
            if(real){
                if(n != 2) throw new RuntimeException("real bay has 2 pads");
                put(Blocks.vault, e + 2, cy, 0, null); //linked to the core
                int up = s == 2 ? cy + 4 : cy + 5, dn = s == 2 ? cy - 5 : cy - 5, bx = s == 2 ? e + 2 : e + 2;
                hp[0] = new int[]{bx, up}; hp[1] = new int[]{bx, dn};
                int id = 0;
                for(int side = 0; side < 2; side++){
                    int sg = side == 0 ? 1 : -1; int have = 0;
                    int[] cols = s == 2 ? new int[]{2, 3} : new int[]{2, 3, 1};
                    for(int c : cols){ if(have >= lanes) break; put(Blocks.unloader, e + c, cy + 2 * sg, 0, item(have)); put(Blocks.invertedSorter, e + c, cy + 3 * sg, 0, null); have++; }
                    if(have < lanes){ //one more lane round the corner, from the right side of the vault
                        put(Blocks.unloader, e + 4, cy + sg, 0, item(have));
                        put(Blocks.titaniumConveyor, e + 4, cy + 2 * sg, side == 0 ? 1 : 3, null); put(Blocks.titaniumConveyor, e + 4, cy + 3 * sg, side == 0 ? 1 : 3, null);
                        put(Blocks.titaniumConveyor, e + 4, cy + 4 * sg, 2, null); have++;
                    }
                    if(have < lanes) throw new RuntimeException("too many lanes");
                }
            }else{
                for(int j = 0; j < n; j++){
                    int y = cy + (int)((j - (n - 1) / 2f) * step); hp[j] = new int[]{e + 6, y};
                    int left = e + 6 - (s == 2 ? 1 : 2), right = e + 6 + 2;
                    int m = 0; for(int q = 0; q < s; q++){ int yy = y + q - (s - 1) / 2; put(Blocks.itemSource, left, yy, 0, item(m++), false); put(Blocks.itemSource, right, yy, 0, item(m++), false); }
                }
            }
            int X = e + d + 3, fstep = i("fstep", s + 4);
            for(int j = 0; j < nf; j++){
                int y = cy + (int)((j - (nf - 1) / 2f) * fstep); fp[j] = new int[]{X, y};
                if(g("depot", "sink").equals("ripples")) fp[j] = new int[]{X + 3 * j, y = cy};
                int left = X - (s == 2 ? 1 : 2), right = X + 2, c = 0;
                if(!g("depot", "sink").equals("sink")) continue;
                for(int side = 0; side < 2; side++) for(int q = 0; q < s && c < out; q++){
                    int yy = y + q - (s - 1) / 2, xx = side == 0 ? right : left, dir = side == 0 ? 1 : -1;
                    put(Blocks.unloader, xx, yy, 0, null); put(Blocks.invertedSorter, xx + dir, yy, 0, null, false); c++;
                }
                int sy = y + (s == 2 ? 0 : 0); sink(X + 5, sy); sink(X - (s == 2 ? 4 : 5), sy);
            }
            home = new Vec2[n]; front = new Vec2[nf];
            for(int j = 0; j < n; j++){ home[j] = new Vec2(hp[j][0] + off, hp[j][1] + off); }
            for(int j = 0; j < nf; j++) front[j] = new Vec2(fp[j][0] + off, fp[j][1] + off);
            int have = i("boxes", 3 * k);
            //start: everything empty at home, the rest of the boxes at the front
            for(int j = 0; j < Math.min(have, n); j++) put(box, hp[j][0], hp[j][1], 0, null);
            for(int j = 0; j < have - n; j++) put(box, fp[j][0], fp[j][1], 0, null);
            Map<String, String> m = new HashMap<>();
            m.put("UNIT", "@" + u.name); m.put("BOX", "@" + box.name); m.put("K", "" + k); m.put("NH", "" + n); m.put("NF", "" + nf); m.put("BOXES", "" + i("rebuild", 3 * k));
            m.put("hx", "" + home[0].x); m.put("hy", "" + home[0].y); m.put("hdx", "" + (home[1].x - home[0].x)); m.put("hdy", "" + (home[1].y - home[0].y));
            m.put("fx", "" + front[0].x); m.put("fy", "" + front[0].y); m.put("fdx", "" + (front[1].x - front[0].x)); m.put("fdy", "" + (front[1].y - front[0].y));
            m.put("need", "" + (kv.containsKey("need") ? i("need", 0) : (int)(cap * 0.97f))); m.put("low", "" + i("low", 0));
            code(g("mlog", "carrier.mlog"), m, e + 10, cy);
            for(int q = 0; q < i("n", 1); q++) unit(u, e + 8, cy + 8 + q * 3); lineSinks.add(sinks.size);
            if(g("depot", "sink").equals("ripples")) ripples(X);
        }
        Item item(int lane){ return items.get(lane % items.size); }

        /** a real depot: ripples touching unloaders that touch the two front pads, firing without a pause at a wall that never dies */
        Building target;
        void ripples(int X){ int cy = this.cy;
            //pads A (X..X+1) and B (X+3..X+4), rows cy..cy+1; the two unloaders between them touch both boxes, a bridge takes the ammo to 3 turrets on each side
            ammo = items.first(); int y = cy; ItemTurret t = (ItemTurret)content.block(g("turret", "ripple")); int left = i("turrets", 5);
            for(int sg = 1; sg >= -1; sg -= 2){
                int m = sg == 1 ? y + 1 : y; //row of the unloader on this side
                put(Blocks.unloader, X + 2, m, 0, null);
                Building b1 = put(Blocks.itemBridge, X + 2, m + sg, 0, null), b2 = put(Blocks.itemBridge, X + 2, m + 4 * sg, 0, null); b1.configureAny(b2.pos()); if(System.getenv("LAYOUT") != null) System.err.println("LINK bridge " + (X + 2 - e) + "," + (m + sg - this.cy) + " -> " + (X + 2 - e) + "," + (m + 4 * sg - this.cy));
                for(int[] q : new int[][]{{X, m + 3 * sg}, {X + 4, m + 3 * sg}, {X + 2, m + 6 * sg}}) if(left-- > 0) turrets.add(new TurretBuildRef((ItemTurretBuild)put(t, q[0], q[1], 0, null), ammo));
            }
            enemyWall(X + 25, y);
        }

        /** seconds until an empty box next to the core holds everything it can, by number of lanes */
        void fill(){ carrier(); for(Unit u : units) u.remove(); units.clear(); }

        void step(int n){ for(int k = 0; k < n; k++){ for(Item it : items) core.items.set(it, core.getMaximumAccepted(it)); asyncCore.begin(); logic.update(); asyncCore.end(); } }
        /** small questions answered by the game itself */
        void facts(){
            Item it = items.first(); StringBuilder o = new StringBuilder();
            //1. core | unloader | container
            put(Blocks.unloader, e + 1, cy, 0, it); Building c = put(Blocks.container, e + 2, cy, 0, null); step(300);
            o.append("unloader touching core and container moved ").append(c.items.total()).append(" items in 5 s; ");
            //2. container touching the core
            Building l = put(Blocks.container, e + 1, cy - 2, 0, null); step(2);
            o.append("container touching the core: canPickup=").append(l.canPickup()).append(" shares core stock=").append(l.items == core.items).append("; ");
            //3. how exact must the carrier be
            Building b = put(Blocks.container, 60, 40, 0, null); b.items.set(it, 123);
            put(Blocks.unloader, 62, 40, 0, null); put(Blocks.invertedSorter, 63, 40, 0, null); sink(65, 40);
            Unit u = unit(UnitTypes.mega, 60.5f, 40.5f); Payloadc p = (Payloadc)u; step(1);
            int before = b.items.total(); p.pickup(b); step(120); o.append("picked up with ").append(before).append(" items, still ").append(((mindustry.world.blocks.payloads.BuildPayload)p.payloads().first()).build.items.total()).append(" after 2 s in the air; ");
            StringBuilder ok = new StringBuilder();
            for(float dx = 0; dx <= 7; dx += 0.5f){ u.set(60.5f * 8 + dx, 40.5f * 8); if(p.dropLastPayload()){ Building q = world.build(60, 40); boolean same = q != null && q.block == Blocks.container; ok.append(same ? "" : "(1 tile off)").append(dx).append(" "); Building w = q != null && q.block == Blocks.container ? q : world.build(61, 40); p.pickup(w); }else ok.append(dx).append(":fail "); }
            o.append("drop works with this offset in px from the pad centre: ").append(ok).append("; ");
            //4. occupied
            Building w = put(Blocks.conveyor, 61, 41, 0, null); u.set(60.5f * 8, 40.5f * 8); boolean r = p.dropLastPayload(); o.append("drop with one conveyor in the way: ").append(r).append(", box still on board=").append(p.hasPayload()).append("; ");
            w.tile.remove(); Unit g = unit(UnitTypes.dagger, 60.5f, 40.5f); step(1); u.set(60.5f * 8, 40.5f * 8); r = p.dropLastPayload(); o.append("drop with a dagger standing there: ").append(r).append("; "); g.remove(); step(1);
            //5. do the unloaders start again
            u.set(60.5f * 8, 40.5f * 8); r = p.dropLastPayload(); int t = 0; long s0 = sinks.first().items.total(); while(sinks.first().items.total() == s0 && t < 600){ step(1); t++; }
            o.append("dropped=").append(r).append(", first item out ").append(t).append(" ticks later");
            System.out.println("FACTS " + o);
        }
        record TurretBuildRef(ItemTurretBuild t, Item ammo){}
        long fed = 0; Item ammo; Building wall; Liquid cool;
        /** kind=demand turret=ripple n=5 items=graphite cool=none|water|cryofluid : items a depot eats when it never stops firing (ammo handed over by hand, counted) */
        void demand(){
            ItemTurret t = (ItemTurret)content.block(g("turret", "ripple")); ammo = items.first(); cool = g("cool", "none").equals("none") ? null : content.liquid(g("cool", "none"));
            for(int k = 0; k < i("n", 1); k++) turrets.add(new TurretBuildRef((ItemTurretBuild)put(t, 40, 6 + k * (t.size + 1), 0, null), ammo));
            enemyWall(40 + (int)(t.range / 8 * 0.6f), 6 + (i("n", 1) / 2) * (t.size + 1));
        }
        void enemyWall(int x, int y){ world.tile(x, y).setBlock(Blocks.thoriumWallLarge, Team.crux, 0); wall = world.build(x, y); wall.health = 1e9f; }
        void feedDemand(){
            for(var q : turrets){ if(cool != null) q.t.liquids.set(cool, q.t.block.liquidCapacity); if(kv.get("kind").equals("demand")) while(q.t.acceptItem(null, ammo)){ q.t.handleItem(null, ammo); fed++; total++; } }
            if(wall != null) wall.health = 1e9f;
        }
        long usedAmmo(){ return fed; }
        /** at=60:killfront;90:killunit;... : accidents on purpose, seconds:action */
        ArrayDeque<String[]> todo; boolean supply = true; byte[] procCode; int procX, procY;
        void script(StringBuilder ev){
            if(todo == null){ todo = new ArrayDeque<>(); for(String a : g("at", "").split(";")) if(!a.isEmpty()) todo.add(a.split(":")); }
            while(!todo.isEmpty() && tick >= Float.parseFloat(todo.peek()[0]) * 60){ String[] a = todo.poll(); ev.append(ev.length() > 0 ? " " : "").append(a[0]).append(":").append(a[1]).append("(").append(act(a[1])).append(")"); }
        }
        Building at(Vec2 p){ return world.buildWorld(p.x * 8, p.y * 8); }
        String act(String a){
            switch(a){
                case "killfront" -> { Building best = null; for(Vec2 p : front){ Building b = at(p); if(b != null && b.block == box && (best == null || b.items.total() > best.items.total())) best = b; } if(best == null) return "none"; int n = best.items.total(); best.kill(); return "lost " + n; }
                case "killfrontall" -> { int c = 0; for(Vec2 p : front){ Building b = at(p); if(b != null && b.block == box){ b.kill(); c++; } } return c + " boxes"; }
                case "killhome" -> { int c = 0; for(Vec2 p : home){ Building b = at(p); if(b != null && b.block == box){ b.kill(); c++; } } return c + " boxes"; }
                case "killloaded" -> { Unit u = units.find(q -> q.isValid() && q instanceof Payloadc p && p.hasPayload()); if(u == null){ todo.addFirst(new String[]{"" + (tick / 60f + 0.5f), "killloaded"}); return "wait"; } u.kill(); return "dead at x=" + (int)(u.x / 8 - e); }
                case "killunit" -> { Unit u = units.find(q -> q.isValid()); if(u == null) return "none"; u.kill(); return "dead"; }
                case "spawn" -> { unit(content.unit(g("unit", "mega")), e + 8, cy + 8); return "ok"; }
                case "poly" -> { unit(UnitTypes.poly, front[0].x - 6, front[0].y + 8); return "ok"; }
                case "killproc" -> { procCode = proc.config(); procX = proc.tileX(); procY = proc.tileY(); proc.kill(); return "gone"; }
                case "newproc" -> { proc = (LogicBuild)put(content.block(g("proc", "micro-processor")), procX, procY, 0, procCode, false); return "ok"; }
                case "block" -> { for(Vec2 p : front) if(at(p) == null){ put(Blocks.conveyor, (int)p.x, (int)p.y, 0, null, false); blockX = (int)p.x; blockY = (int)p.y; return "conveyor on the free pad"; } todo.addFirst(new String[]{"" + (tick / 60f + 0.5f), "block"}); return "wait"; }
                case "unblock" -> { world.tile(blockX, blockY).remove(); return "ok"; }
                case "dagger" -> { for(Vec2 p : front) if(at(p) == null){ Unit u = unit(UnitTypes.fortress, p.x, p.y); u.controller(new mindustry.ai.types.CommandAI()); return "fortress stands on the free pad"; } todo.addFirst(new String[]{"" + (tick / 60f + 0.5f), "dagger"}); return "wait"; }
                case "undagger" -> { units.each(u -> { if(u.type == UnitTypes.fortress) u.remove(); }); return "ok"; }
                case "dry" -> { supply = false; for(Item it : items) core.items.set(it, 0); return "core empty"; }
                case "wet" -> { supply = true; return "core full"; }
                case "steal" -> { units.each(u -> { if(u.type.name.equals(g("unit", "mega")) && u.isValid()) u.controller(new mindustry.ai.types.CommandAI()); }); return "ok"; }
            }
            throw new RuntimeException(a);
        }
        int blockX, blockY; IntSeq lineSinks = new IntSeq(); ObjectFloatMap<Building> lastReload = new ObjectFloatMap<>(); double shot = 0;
        void after(){ if(kv.get("kind").equals("fill") && first < 0 && at(home[0]).items.total() >= box.itemCapacity * items.size) first = tick; for(var q : turrets){ if(tick >= i("warm", 5) * 3600 && !q.t.hasAmmo()) hungry++; float rc = q.t.reloadCounter; if(rc < lastReload.get(q.t, 0f) && !kv.get("kind").equals("demand")){ ItemTurret t = (ItemTurret)q.t.block; shot += t.ammoPerShot / t.ammoTypes.get(q.ammo).ammoMultiplier; total = (long)shot; if(first < 0) first = tick; } lastReload.put(q.t, rc); } }
    }
}
