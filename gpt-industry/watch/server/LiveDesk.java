import com.sun.net.httpserver.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import arc.Core;
import mindustry.content.*;
import mindustry.world.Block;
import mindustry.type.Item;
import static mindustry.Vars.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Publish immutable samples. No network handler reads live groups or serves filesystem paths. */
final class LiveDesk {
    private HttpServer http;
    private volatile byte[] snapshot, terrain;
    private int last=-1, drawn=-1;
    private String layout="[]";
    private final ArrayDeque<String> history=new ArrayDeque<>();
    static String product(Block b){
        if(b==Blocks.graphitePress || b==Blocks.multiPress)return "石墨";
        if(b==Blocks.siliconSmelter || b==Blocks.siliconCrucible)return "硅";
        if(b==Blocks.kiln)return "玻璃";
        if(b==Blocks.plastaniumCompressor)return "塑钢";
        return null;
    }
    static String q(String s){
        return "\""+s.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r")
            .replaceAll("[\\x00-\\x1f]"," ")+"\"";
    }
    void reset(SpectatorHost host) throws IOException {
        history.clear();last=drawn=-1;
        var img=new BufferedImage(world.width(),world.height(),BufferedImage.TYPE_INT_RGB);
        for(var t:world.tiles){
            Item ore=t.drop();
            int color=t.floor().isLiquid?0x254765:t.block().isStatic()?0x101519:
                t.floor().attributes.get(mindustry.world.meta.Attribute.heat)>0?0xbd5538:0x252e35;
            if(ore!=null)color=ore==Items.sand?0x494738:ore==Items.coal?0x06080c:ore.color.rgb888();
            img.setRGB(t.x,world.height()-t.y-1,color);
        }
        var png=new ByteArrayOutputStream();
        ImageIO.write(img,"png",png);terrain=png.toByteArray();
        sample();publish(host);
    }
    static String stocks(){
        var items=state.rules.defaultTeam.core().items;
        var s=new StringJoiner(",","[","]");
        for(var g:new Item[]{Items.copper,Items.lead,Items.titanium,Items.thorium,
            Items.graphite,Items.silicon,Items.metaglass,Items.plastanium})s.add(""+items.get(g));
        return s.toString();
    }
    void sample(){
        int second=(int)(state.tick/60);
        if(last==second)return;
        last=second;
        if(history.size()==181)history.removeFirst();
        history.add("["+second+","+stocks()+"]");
    }
    private void geometry(SpectatorHost h){
        var img=new BufferedImage(world.width(),world.height(),BufferedImage.TYPE_INT_ARGB);
        var bases=new StringJoiner(",","[","]");
        for(var b:state.rules.defaultTeam.data().buildings){
            var k=b.block;
            int c=switch(k.name){
                case "blast-drill","laser-drill","pneumatic-drill","mechanical-drill"->0xffeebf68;
                case "thermal-generator","combustion-generator","solar-panel","large-solar-panel","steam-generator","differential-generator"->0xffd96b50;
                case "mechanical-pump","rotary-pump","conduit","pulse-conduit"->0xff51a7db;
                default->product(k)!=null?0xff4beba8:k.name.startsWith("core-")?0xffffffff:0xff8b9ca7;
            };
            if(k.name.startsWith("core-"))bases.add("["+b.tileX()+","+b.tileY()+"]");
            int start=-(k.size-1)/2;
            for(int i=start;i<start+k.size;i++)for(int j=start;j<start+k.size;j++){
                int x=b.tileX()+i,y=world.height()-1-b.tileY()-j;
                if(x>=0&&y>=0&&x<img.getWidth()&&y<img.getHeight())img.setRGB(x,y,c);
            }
        }
        try{
            var png=new ByteArrayOutputStream();
            ImageIO.write(img,"png",png);
            layout="["+bases+","+q(Base64.getEncoder().encodeToString(png.toByteArray()))+"]";
            drawn=h.completed;
        }catch(IOException ex){throw new UncheckedIOException(ex);}
    }
    void publish(SpectatorHost h){
        if(drawn!=h.completed)geometry(h);
        var workers=new StringJoiner(",","[","]");
        int busy=0;
        for(var p:h.pilots){
            boolean assigned=h.swarm.busy(p);
            if(assigned)busy++;
            workers.add("["+p.unit().tileX()+","+p.unit().tileY()+","+assigned+"]");
        }
        var production=new StringJoiner(",","[","]");
        for(var b:state.rules.defaultTeam.data().buildings){
            String s=product(b.block);
            if(s!=null)production.add("["+q(s)+","+b.tileX()+","+b.tileY()+","+(b.efficiency>0)+"]");
        }
        var orders=new StringJoiner(",","[","]");
        for(String msg:h.orders)orders.add(q(msg));
        snapshot=("{\"round\":"+h.round+",\"slot\":"+h.slot+",\"tick\":"+(long)state.tick+
            ",\"players\":"+h.guests.size()+",\"seats\":"+h.seats+",\"auto\":"+h.auto+
            ",\"ready\":"+h.joinedOnce+",\"pending\":"+h.pending+",\"speed\":"+h.speed+
            ",\"actual\":"+Math.round(10*h.actual)/10d+",\"busy\":"+busy+",\"workers\":"+workers+
            ",\"completed\":"+h.completed+",\"blast\":"+h.blasts.size()+",\"layout\":"+layout+
            ",\"factory\":"+production+",\"stock\":"+stocks()+",\"history\":"+history+
            ",\"last\":"+q(h.latest)+",\"orders\":"+orders+",\"feedback\":"+h.notes.done+
            ",\"annotating\":"+(h.notes.author!=null)+"}").getBytes(UTF_8);
    }
    void listen(SpectatorHost h) throws IOException {
        byte[] html=Files.readAllBytes(Path.of("../live.html"));
        String host="127.0.0.1:"+SpectatorHost.webPort;
        var list=new StringJoiner(",","[","]");
        for(var f:h.maps.values())list.add("["+f.number()+","+q(f.name())+","+f.special()+"]");
        byte[] meta=("{\"game\":"+q(SpectatorHost.version)+",\"port\":"+SpectatorHost.port+
            ",\"maps\":"+list+",\"seed\":"+SpectatorHost.seed+",\"physics\":"+SpectatorHost.physics+"}").getBytes(UTF_8);
        http=HttpServer.create(new InetSocketAddress("127.0.0.1",SpectatorHost.webPort),8);
        http.createContext("/",ex->{
            try(ex){
                var req=ex.getRequestHeaders();
                var path=ex.getRequestURI().getPath();
                if(!host.equals(req.getFirst("Host"))){ex.sendResponseHeaders(403,-1);return;}
                byte[] data;
                String type="application/json";
                if(ex.getRequestMethod().equals("GET")){
                    switch(path){
                        case "/","/index.html"->{data=html;type="text/html; charset=utf-8";}
                        case "/now.json"->data=snapshot;
                        case "/meta.json"->data=meta;
                        case "/terrain.png"->{data=terrain;type="image/png";}
                        default->{ex.sendResponseHeaders(404,-1);return;}
                    }
                }else if(ex.getRequestMethod().equals("POST") && path.equals("/control") &&
                         ("http://"+host).equals(req.getFirst("Origin")) && "1".equals(req.getFirst("X-Watch"))){
                    String line=new String(ex.getRequestBody().readNBytes(97),UTF_8);
                    if(!line.matches("[0-9]{1,9} (again|next|(map|swarm|speed|to|back) ([0-9]{1,5}|it|[+-]{1,3}))")){
                        ex.sendResponseHeaders(400,-1);return;
                    }
                    var parts=line.split(" ",2);
                    var task=new FutureTask<String>(() -> h.round==Integer.parseInt(parts[0])?h.control(parts[1]):"局号已变化");
                    Core.app.post(task);
                    try{data=q(task.get(4,TimeUnit.SECONDS)).getBytes(UTF_8);}
                    catch(Exception timeout){task.cancel(false);ex.sendResponseHeaders(503,-1);return;}
                }else{ex.sendResponseHeaders(403,-1);return;}
                var head=ex.getResponseHeaders();
                head.set("Cache-Control","no-store");
                head.set("X-Content-Type-Options","nosniff");
                head.set("Content-Security-Policy","default-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'");
                head.set("Content-Type",type);
                ex.sendResponseHeaders(200,data.length);ex.getResponseBody().write(data);
            }
        });
        http.setExecutor(Executors.newFixedThreadPool(3,r->{var t=new Thread(r,"watch-web");t.setDaemon(true);return t;}));
        http.start();
    }
    void stop(){if(http!=null)http.stop(0);}
}
