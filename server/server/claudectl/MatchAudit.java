package claudectl;

import arc.files.Fi;
import arc.util.serialization.JsonValue;
import arc.util.serialization.JsonWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.UUID;
import mindustry.io.JsonIO;
import mindustry.maps.Map;
import mindustry.world.modules.ItemModule;
import static mindustry.Vars.*;

/** Bench receipts only. No planner, game RNG, or player names. */
final class MatchAudit{
    String task="", mapId="", source="", expected="", actual="", run="", startRules="", flags="";
    int seed, batches, spawned, winner=-1;
    boolean test, failed;
    private long next;
    private Fi log;
    private String lastRules;

    boolean requested(){ return !expected.isEmpty(); }

    private static String hash(byte[] bytes){
        try{ return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch(Exception ex){ throw new IllegalStateException(ex); }
    }

    void verify(Map map){
        if(!requested()) return;
        actual=hash(map.file.readBytes());
        if(!expected.equals(actual)) throw new IllegalArgumentException("loaded map checksum mismatch");
    }

    private static JsonValue object(){ return new JsonValue(JsonValue.ValueType.object); }
    private static void add(JsonValue o,String k,String v){ o.addChild(k,new JsonValue(v)); }
    private static void add(JsonValue o,String k,long v){ o.addChild(k,new JsonValue(v)); }
    private static void add(JsonValue o,String k,boolean v){ o.addChild(k,new JsonValue(v)); }
    private static String prop(String name){ return System.getProperty("audit."+name,""); }

    void start(Fi dir){
        if(!requested()) return;
        verify(state.map);
        run=Booth.on ? Booth.runId() : System.getProperty("lab.token",UUID.randomUUID().toString());
        if(!run.matches("[a-zA-Z0-9_-]+")) throw new IllegalArgumentException("invalid audit run");
        log=dir.child("receipts").child(run+".jsonl");
        if(log.exists()) throw new IllegalArgumentException("duplicate audit run");
        flags=java.util.Arrays.stream(prop("flags").split(",")).filter(k->!k.isEmpty())
            .map(k->k+"="+System.getProperty("claudectl."+k,"unknown"))
            .collect(java.util.stream.Collectors.joining(","));
        sample("start");
        if(Booth.on && !failed){
            if(!Bench.now.with.equals("all") && !Bench.now.with.equals("none")){
                for(String name:Bench.now.with.split("\\+"))
                    if(!Auto.algos.contains(a->a.on && a.name.equals(name)))
                        throw new IllegalStateException("inactive watch module "+name);
            }
            System.setProperty("watch.task",task);
        }
        System.out.println("MATCH_READY "+run+" "+task+" "+actual);
    }

    void tick(){
        if(log!=null && state.tick>=next) sample("minute");
    }

    void wave(){
        if(log!=null){ batches++; sample("wave"); }
    }

    void sample(String event){
        if(log==null || failed) return;
        try{
            var r=state.rules;
            JsonValue o=object();
            add(o,"event",event);
            add(o,"at",java.time.Instant.now().toString());
            add(o,"tick",(long)state.tick);
            add(o,"wave",state.wave);
            add(o,"enemies",state.enemies);
            add(o,"waveEvents",batches);
            add(o,"enemySpawns",spawned);
            add(o,"seats",Swarm.count());
            add(o,"playerLimit",netServer.admins.getPlayerLimit());
            add(o,"speed",System.getProperty("watch.speed",""));
            add(o,"automatic",Swarm.automatic);
            add(o,"capacityLimited",Swarm.capacityLimited);
            add(o,"requested",Swarm.initial);
            add(o,"attackMode",r.attackMode);
            add(o,"winWave",r.winWave);
            add(o,"waves",r.waves);
            add(o,"cheat",r.teams.get(r.defaultTeam).cheat);
            add(o,"infinite",r.isInfiniteResources(r.defaultTeam));
            if(event.equals("start") || event.equals("end") || event.equals("minute")){
                String rules=JsonIO.write(r);
                String hash=hash(rules.getBytes(StandardCharsets.UTF_8));
                if(startRules.isEmpty()) startRules=hash;
                if(!hash.equals(lastRules)) add(o,"rules",rules);
                lastRules=hash;
                add(o,"rulesSha",hash);
                next=(long)state.tick+3600;
            }
            var stocks=new IdentityHashMap<ItemModule,Integer>();
            var cores=new JsonValue(JsonValue.ValueType.array);
            var pools=new JsonValue(JsonValue.ValueType.array);
            for(var c:r.defaultTeam.cores()){
                JsonValue b=object();
                add(b,"x",c.tileX()); add(b,"y",c.tileY()); add(b,"hp",Math.round(c.health));
                if(!stocks.containsKey(c.items)){
                    stocks.put(c.items,stocks.size());
                    JsonValue pool=object();
                    c.items.each((item,n)->add(pool,item.name,n));
                    pools.addChild(pool);
                }
                add(b,"pool",stocks.get(c.items)); cores.addChild(b);
            }
            o.addChild("cores",cores); o.addChild("stocks",pools);
            add(o,"enemyCores",r.waveTeam.cores().size);
            var targets=new JsonValue(JsonValue.ValueType.array);
            for(var c:r.waveTeam.cores()){
                var target=object();
                add(target,"x",c.tileX()); add(target,"y",c.tileY()); add(target,"hp",Math.round(c.health));
                targets.addChild(target);
            }
            o.addChild("targets",targets);
            if(event.equals("start") || event.equals("end")){
                add(o,"run_id",run); add(o,"build",Bench.build()); add(o,"seed",Bench.seed());
                add(o,"title",state.map.plainName()); add(o,"file",state.map.file.name());
                add(o,"enabled",Auto.algos.select(a->a.on).toString("+",a->a.name));
                o.addChild("audit",facts());
            }
            log.writeString(o.toJson(JsonWriter.OutputType.json)+"\n",true,"UTF-8");
        }catch(Throwable e){
            failed=true;
            System.err.println("MATCH_AUDIT_FAILED "+run+" "+e);
        }
    }

    JsonValue facts(){
        var o=object();
        add(o,"run",run); add(o,"task",task); add(o,"mapId",mapId); add(o,"source",source);
        add(o,"expected",expected); add(o,"sha256",actual); add(o,"test",test);
        add(o,"width",world.width()); add(o,"height",world.height());
        add(o,"rulesSha",startRules); add(o,"endRulesSha",lastRules==null?"":lastRules);
        add(o,"flags",flags); add(o,"mod",prop("mod")); add(o,"engine",prop("engine"));
        add(o,"libraries",prop("libraries")); add(o,"failed",failed);
        add(o,"attackMode",state.rules.attackMode); add(o,"winWave",state.rules.winWave);
        add(o,"cheat",state.rules.teams.get(state.rules.defaultTeam).cheat);
        add(o,"infinite",state.rules.isInfiniteResources(state.rules.defaultTeam));
        add(o,"waveEvents",batches); add(o,"enemySpawns",spawned);
        add(o,"winner",winner); add(o,"team",state.rules.defaultTeam.id);
        return o;
    }
}
