package industry;

import java.io.*;
import arc.math.geom.Point2;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import mindustry.game.Schematics;
import mindustry.type.Item;
import mindustry.world.Block;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.consumers.ConsumeItems;

import static mindustry.Vars.content;
import static mindustry.content.Blocks.*;

/** Reviewed cuts of local originals. The manifest supplies the perimeter wiring,
 * never the equipment. Unknown configurations fail closed. */
final class FactoryLibrary {
    record Port(Item item, int x, int y, int dir, double demand) {}
    record Intake(int x, int y, int dir, double perSecond) {}
    record Part(Block block, int x, int y, int dir, Object config) {
        // Do not credit a dedicated well's surplus to an isolated consumer
        // on a different branch. Piped and shared supplies stay pooled.
        double waterLimit(List<Part> parts) {
            double limit=Double.POSITIVE_INFINITY;
            for (var p:parts) {
                if (p==this || !p.block.hasLiquids) continue;
                int dx=Math.max(x-p.x-p.block.size,p.x-x-block.size);
                int dy=Math.max(y-p.y-p.block.size,p.y-y-block.size);
                if (!(dx==0 && dy<0 || dy==0 && dx<0)) continue;
                if (!(p.block instanceof GenericCrafter machine) || p.block.outputsLiquid)
                    return Double.POSITIVE_INFINITY;
                var liquid=machine.findConsumer(c->c instanceof mindustry.world.consumers.ConsumeLiquidBase);
                if (liquid instanceof mindustry.world.consumers.ConsumeLiquid use &&
                        use.liquid==mindustry.content.Liquids.water) {
                    if (Double.isFinite(limit)) return Double.POSITIVE_INFINITY;
                    limit=60d*use.amount;
                }
            }
            return limit;
        }

        Object rotated(int turn) {
            return config instanceof Point2 link ? new Point2(link.x,link.y).rotate(turn) : config;
        }
    }
    // A second outlet identifies paired stack returns. Sand can come
    // from dedicated internal wells and drills or its own driver inlet.
    record Bulk(int width,int height,Outlet second,double capacity,boolean localSand) {}
    record Outlet(int x,int y) {}
    record Module(String id, Item output, double rate, List<Part> parts, List<Port> ports,
                  int outletX, int outletY, boolean powered, boolean whole, boolean expansion, boolean elective, Intake oil,
                  double water, Bulk bulk, Outlet second, LocalStore store, Module integrated) {
        boolean aquatic() { return water>0 && ports.isEmpty() && oil==null; }
        boolean legal() {
            for (var part : parts) {
                var b = part.block;
                if (b.isBanned() || !b.canBeBuilt() || !b.isPlaceable() || !b.unlockedNowHost()) return false;
            }
            return true;
        }
    }

    static List<Module> load(Consumer<String> log) {
        var out = new ArrayList<Module>();
        try (var file = open("factories.tsv");
             var input = new BufferedReader(new InputStreamReader(file, StandardCharsets.UTF_8))) {
            for (String line; (line = input.readLine()) != null;) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] f = line.split("\\s+");
                try (var stream = open("module-" + f[0] + ".msch")) {
                    out.add(read(f, stream, out));
                } catch (IOException | RuntimeException error) {
                    log.accept("factory unavailable " + f[0] + " " + error);
                }
            }
        } catch (IOException error) {
            log.accept("factory catalog unavailable " + error);
        }
        return List.copyOf(out);
    }

    private static InputStream open(String name) throws IOException {
        var in = FactoryLibrary.class.getResourceAsStream(name);
        if (in == null) throw new FileNotFoundException(name);
        return in;
    }

    private static int n(String[] fields, int index) { return Integer.parseInt(fields[index]); }

    private static Module read(String[] f, InputStream file,List<Module> catalog) throws IOException {
        int left = n(f,3), bottom = n(f,4), width = n(f,5), height = n(f,6);
        var plan = Schematics.read(file);
        boolean whole = left == 0 && bottom == 0 && width == plan.width && height == plan.height;
        // An explicit set of original anchors disambiguates nonrectangular cuts.
        // Keep the bounding box check and reject missing or duplicate anchors.
        Set<String> anchors=null;
        String last=f[f.length-1];
        if (last.startsWith("anchors=")) {
            anchors=new HashSet<>();
            for (String a : last.substring(8).split(",",-1))
                if (!anchors.add(a)) throw new IOException("duplicate anchor");
            f=Arrays.copyOf(f,f.length-1);
            whole=false;
        }
        int split=Arrays.asList(f).indexOf("|");
        boolean stored=split>0 && split+1<f.length && f[split+1].startsWith("store:");
        boolean column=split==10 && f.length==12 && f[11].startsWith("alloy:");
        var aquatic=split==10 && f.length==12 && f[11].equals("aquatic") ? new Aquatic() : null;
        if (aquatic!=null && (!whole || n(f,7)!=0)) throw new IOException("unverified aquatic layout");
        if (stored && (!whole || n(f,7)!=0 || split+2!=f.length))
            throw new IOException("unverified local store");
        Bulk bulk=null;
        if (split>0 && split+1<f.length && f[split+1].startsWith("drivers:")) {
            var p=f[split+1].split(":");
            double capacity=Double.parseDouble(p[p.length-1]);
            if (!whole || n(f,7)!=0 || p.length!=2 && p.length!=4 || !Double.isFinite(capacity) || capacity<=0)
                throw new IOException("unverified driver layout");
            var other=p.length==4 ? new Outlet(n(p,1),n(p,2)) : null;
            bulk=new Bulk(width,height,other,capacity,plan.tiles.contains(t->t.block==blastDrill));
        }
        var parts = new ArrayList<Part>();
        var recipes=new RecipeFlow<Item>();
        var wellsByProduct=new HashMap<Item,Double>();
        var oilByProduct=new HashMap<Item,Double>();
        boolean power = false;
        int wells = 0;
        for (var t : plan.tiles) {
            int x = t.x-left, y = t.y-bottom;
            if (!column && (x<0 || y<0 || x>=width || y>=height)) continue;
            if (anchors!=null && !anchors.remove(t.x+":"+t.y)) continue;
            var b = t.block;
            // Store lower-left footprint offsets for rotation, even for odd-size machines.
            x-=(b.size-1)/2;
            y-=(b.size-1)/2;
            if (column && (x+b.size<=0 || y+b.size<=0 || x>=width || y>=height)) continue;
            if (x<0 || y<0 || x+b.size>width || y+b.size>height) throw new IOException("cut through block");
            if (aquatic!=null) {
                aquatic.add(b);
            } else if (b instanceof GenericCrafter machine) {
                ConsumeItems food = machine.findConsumer(c -> c instanceof ConsumeItems);
                if (machine.outputItems==null || machine.outputItems.length!=1 || machine.outputItem==null ||
                        food==null && b!=coalCentrifuge) throw new IOException("recipe");
                var product=machine.outputItem.item;
                var liquid=machine.findConsumer(c -> c instanceof mindustry.world.consumers.ConsumeLiquidBase);
                if (liquid!=null) {
                    if (!(liquid instanceof mindustry.world.consumers.ConsumeLiquid use))
                        throw new IOException("unsupported liquid");
                    if (use.liquid==mindustry.content.Liquids.oil) oilByProduct.merge(product,60d*use.amount,Double::sum);
                    else if (use.liquid==mindustry.content.Liquids.water) wellsByProduct.merge(product,60d*use.amount,Double::sum);
                    else throw new IOException("unsupported liquid");
                }
                recipes.add(product,machine.outputItem.amount*60d/machine.craftTime);
                power |= machine.hasPower;
                if (food!=null) for (var stack : food.items)
                    recipes.consumes(product,stack.item,stack.amount*60d/machine.craftTime);
            } else if (b==waterExtractor) {
                wells++;
                power=true;
            } else if (column && (b==vault || b==unloader)) {
                power |= b.hasPower;
            } else if (stored && (b==blastDrill || b==unloader || b==container || b==battery)) {
                power |= b.hasPower;
            } else if (bulk!=null && (b==blastDrill || b==battery || b==massDriver || b==unloader)) {
                power |= b.hasPower;
            } else if (b != router && b != sorter && b != junction && b != underflowGate && b != overflowGate && b != conveyor &&
                       b != titaniumConveyor && b != itemBridge && b != powerNode && b != invertedSorter &&
                       b != conduit && b != liquidRouter && b != bridgeConduit && b != liquidJunction &&
                       b != liquidContainer && b != plastaniumConveyor && b != message)
                throw new IOException("unsupported part " + b);
            int turn=n(f,7);
            Object config = b==message ? null : t.config;
            if ((b==itemBridge || b==bridgeConduit) && config instanceof Point2 delta) {
                if (!whole) throw new IOException("unverified cut bridge");
                int tx=x+delta.x, ty=y+delta.y;
                // A saved terminal can point to the original world's -1 or outside the copy.
                // Never apply those links to an unrelated tile in the new world.
                if (tx<0 || ty<0 || tx>=width || ty>=height) config=null;
                else if ((delta.x==0)==(delta.y==0) ||
                        Math.abs(delta.x)+Math.abs(delta.y)>((mindustry.world.blocks.distribution.ItemBridge)b).range ||
                        !plan.tiles.contains(peer -> peer.x==tx && peer.y==ty && peer.block==b))
                    throw new IOException("invalid bridge");
                else config=new Point2(delta.x,delta.y).rotate(turn);
            } else if (b==massDriver && config instanceof Point2 link) {
                if (t.x+link.x>=0 && t.x+link.x<width && t.y+link.y>=0 && t.y+link.y<height)
                    throw new IOException("non-terminal driver");
                config=null;
            } else if (b==powerNode && config instanceof Point2[]) {
                // Reconnect locally using GeoPower's guarded automatic links only.
                config=null;
            } else if (config!=null && !((b==sorter || b==invertedSorter || stored && b==unloader) && config instanceof Item))
                throw new IOException("configuration");
            if (turn==1) {
                int prev=x;
                x=height-y-b.size;
                y=prev;
            } else if (turn!=0) throw new IOException("catalog rotation");
            parts.add(new Part(b,x,y,(t.rotation+turn) & 3,config));
        }
        if (whole && parts.size()!=plan.tiles.size) throw new IOException("incomplete plan");
        if (anchors!=null && !anchors.isEmpty()) throw new IOException("missing anchor");
        if (aquatic!=null) return aquatic.read(f[0],parts,width,height,n(f,8),n(f,9));
        if (column) {
            if (whole || anchors!=null || n(f,7)!=0 || width!=3 || height!=11 || n(f,8)!=4 || n(f,9)!=10)
                throw new IOException("invalid alloy crop or outlet");
            return AlloyColumn.connect(f[0],parts,recipes,catalog,f[11]);
        }
        var flow=recipes.solve();
        if (!whole && flow.duty().size()>1) throw new IOException("unverified internal links");
        var input=stored ? new HashMap<>(flow.external()) : flow.external();
        double mined=stored ? input.getOrDefault(mindustry.content.Items.sand,0d) : 0;
        if (stored) input.remove(mindustry.content.Items.sand);
        var output=flow.product();
        double rate=flow.rate(),oil=0,water=0;
        for (var e:flow.duty().entrySet()) {
            oil+=oilByProduct.getOrDefault(e.getKey(),0d)*e.getValue();
            water+=wellsByProduct.getOrDefault(e.getKey(),0d)*e.getValue();
        }
        if (bulk==null && !stored && (water>0)!=(wells>0)) throw new IOException("unresolved water");
        var ports = new ArrayList<Port>();
        Intake intake=null;
        var counts = new HashMap<Item,Integer>();
        for (int j=10; !f[j].equals("|"); j++)
            if (!f[j].startsWith("oil:")) counts.merge(content.item(f[j].split(":")[0]),1,Integer::sum);
        int i=10;
        for (; !f[i].equals("|"); i++) {
            String[] p = f[i].split(":");
            if (p[0].equals("oil")) {
                if (oil<=0 || intake!=null || !whole) throw new IOException("oil inlet");
                intake=new Intake(n(p,1),n(p,2),n(p,3),oil);
                continue;
            }
            Item item = content.item(p[0]);
            var demand = input.get(item);
            if (demand == null) throw new IOException("input mismatch");
            ports.add(new Port(item,n(p,1),n(p,2),n(p,3),demand/counts.get(item)));
        }
        if (!input.keySet().equals(counts.keySet()) || output == null) throw new IOException("missing port");
        // A verified independent module can be commissioned for expansion
        // without counting it as an uncut original in telemetry.
        boolean expansion=whole;
        boolean elective=i+1<f.length && f[i+1].equals("elective");
        Outlet second=null;
        LocalStore store=null;
        i++;
        if (stored) {
            var p=f[i++].split(":");
            if (water!=0 || oil!=0 || p.length!=3) throw new IOException("store liquids");
            store=LocalStore.attach(parts,ports,width,height,n(f,8),n(f,9),n(p,1),n(p,2),output,mined);
        } else if (bulk!=null) {
            if (!bulk.localSand() && (bulk.second()!=null || output!=mindustry.content.Items.phaseFabric ||
                    ports.size()!=2 || !input.containsKey(mindustry.content.Items.thorium)))
                throw new IOException("unverified external sand layout");
            if (water!=0 || oil!=0 || !input.containsKey(mindustry.content.Items.sand) ||
                    parts.stream().filter(p->p.block==blastDrill).count()!=wells ||
                    parts.stream().filter(p->p.block==massDriver).count()!=ports.size()-(bulk.localSand()?1:0) ||
                    bulk.second()!=null && parts.stream().mapToInt(p->p.block.size*p.block.size).sum()!=width*height)
                throw new IOException("driver layout");
            var inlets=new HashSet<Point2>();
            for (var port:ports) {
                Block expected=bulk.localSand() && port.item==mindustry.content.Items.sand ? blastDrill : massDriver;
                if (!inlets.add(new Point2(port.x,port.y)) || counts.get(port.item)!=1 ||
                        !plan.tiles.contains(t->t.x==port.x && t.y==port.y && t.block==expected))
                    throw new IOException("driver port");
            }
            i++;
            if (i<f.length && f[i].equals("elective")) {
                elective=true;
                i++;
            }
        } else if (i<f.length && f[i].startsWith("second:")) {
            String[] p=f[i++].split(":");
            if (!whole || p.length!=3 || n(p,1)==n(f,8) && n(p,2)==n(f,9))
                throw new IOException("unverified second outlet");
            second=new Outlet(n(p,1),n(p,2));
        } else if (elective || i<f.length && f[i].equals("expand")) {
            expansion=true;
            i++;
        }
        for (; i<f.length; i++) {
            String[] p = f[i].split(":");
            Block b = content.block(p[0]);
            if (b!=junction && b!=conveyor && b!=titaniumConveyor && b!=router &&
                    !(bulk!=null && b==plastaniumConveyor)) throw new IOException("invalid external belt");
            parts.add(new Part(b,n(p,1),n(p,2),n(p,3),null));
        }
        if (oil>0 && intake==null) throw new IOException("missing oil");
        return new Module(f[0],output,rate,List.copyOf(parts),List.copyOf(ports),n(f,8),n(f,9),power,whole,expansion,elective,intake,water,bulk,second,store,null);
    }
}
