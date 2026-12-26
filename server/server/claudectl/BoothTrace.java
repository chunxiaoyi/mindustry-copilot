package claudectl;

import arc.Events;
import arc.struct.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.power.*;

import java.util.Arrays;
import java.util.Comparator;
import static mindustry.Vars.*;

/** Watch mode only. One bounded snapshot per game second, plus exact bullet
 * damage callbacks. Never keep a mutable engine object, player or connection. */
final class BoothTrace{
    private static final int window=30*60, radius=36, maxText=64000;
    private final Frame[] history=new Frame[window/60+1];
    private String match;
    private long last=-1;
    private int errors;

    private record Enemy(int id,String type,int x,int y,int hp){}
    private record Gun(String type,int x,int y,String item,int ammo,int shots,int power){}
    private record GridPoint(int x,int y,int id,int satisfaction,int made,int used,int stored){}
    private record Round(int x,int y,boolean enemy){}
    private record Hit(long tick,String block,int x,int y,int hp,String by,int ux,int uy){}
    private static final class Frame{
        final long second;
        long tick=-1;
        int wave;
        boolean limited;
        final Seq<Enemy> enemies=new Seq<>();
        final Seq<Gun> guns=new Seq<>();
        final Seq<GridPoint> grids=new Seq<>();
        final Seq<Round> rounds=new Seq<>();
        final Seq<Hit> hits=new Seq<>();
        Frame(long second){ this.second=second; }
    }

    void listen(){
        reset();
        Events.on(WorldLoadEvent.class,e->reset());
        Events.on(BuildDamageEvent.class,e->{
            try{ damage(e.build,e.source); }
            catch(RuntimeException ignored){ errors++; }
        });
        Events.run(Trigger.afterGameUpdate,()->{
            try{ sample(); }
            catch(RuntimeException ignored){ errors++; }
        });
    }

    private void reset(){
        Arrays.fill(history,null);
        // Bench counters can restart in a different watch session. Never draw from the game RNG.
        match=Bench.matchId()+"-"+Long.toUnsignedString(System.nanoTime(),36);
        last=-1;
        errors=0;
    }

    String match(){ return match; }

    static String risk(int x,int y){
        if(world.tile(x,y)==null) return "坐标超出地图";
        String gate=Neck.outside(x,y) ? "步兵防线外侧" : "未标记为步兵防线外侧";
        String sea=SeaLanes.connected(x,y) ? "出兵点沿水路可达（忽略可破坏障碍）" : "未标记为出兵点连通水域";
        String bank=SeaLanes.exposed(x,y) ? "岸边海防预留区" : "未标记为海防预留区";
        return "("+x+","+y+") "+gate+" · "+sea+" · "+bank+
            " · 越墙单位地形可通行="+Mobility.legs.terrain(world.tile(x,y))+
            " · 悬浮单位地形可通行="+Mobility.hover.terrain(world.tile(x,y))+
            " · 空军不受墙阻挡 · 未标记不保证安全";
    }

    private Frame current(){
        long tick=(long)state.tick;
        if(tick<last) reset();
        last=tick;
        long second=tick/60;
        int i=(int)(second%history.length);
        Frame f=history[i];
        if(f==null || f.second!=second) history[i]=f=new Frame(second);
        return f;
    }

    private void damage(Building b,Bullet shot){
        if(!state.isGame() || b==null || b.tile==null || b.team!=state.rules.defaultTeam ||
            shot==null || shot.team!=state.rules.waveTeam || b.health>=b.maxHealth) return;
        Frame f=current();
        if(f.hits.size>=192){ f.limited=true; return; }
        String by=shot.owner instanceof Unit u ? u.type.name : shot.owner instanceof Building gun ? gun.block.name : "unknown";
        int x=shot.owner instanceof Posc p ? p.tileX() : shot.tileX();
        int y=shot.owner instanceof Posc p ? p.tileY() : shot.tileY();
        f.hits.add(new Hit((long)state.tick,b.block.name,b.tile.x,b.tile.y,Math.round(b.health),by,x,y));
    }

    void sample(){
        if(!state.isGame() || state.isPaused()) return;
        Frame f=current();
        if(f.tick>=0) return;
        f.tick=(long)state.tick;
        f.wave=state.wave;
        for(Unit u:Groups.unit) if(u.team==state.rules.waveTeam){
            if(f.enemies.size>=192){ f.limited=true; break; }
            f.enemies.add(new Enemy(u.id,u.type.name,u.tileX(),u.tileY(),Math.round(u.health)));
        }
        LongMap<Boolean> sectors=new LongMap<>();
        for(Building b:state.rules.defaultTeam.data().buildings){
            if(b instanceof Turret.TurretBuild g){
                if(f.guns.size>=160){ f.limited=true; continue; }
                // hasAmmo() can reorder a turret's internal stack. Read raw fields only.
                String item=g.ammo.any() && g.ammo.peek() instanceof ItemTurret.ItemEntry e ? e.item.name : "-";
                f.guns.add(new Gun(b.block.name,b.tile.x,b.tile.y,item,g.totalAmmo,g.totalShots,
                    b.power==null ? -1 : Math.round(100*b.power.status)));
            }
            if(b.power==null || b.power.graph==null) continue;
            PowerGraph grid=b.power.graph;
            long sector=((long)grid.getID()<<32) | ((b.tile.x>>3)<<16) | (b.tile.y>>3);
            if(f.grids.size>=256){ f.limited=true; continue; }
            if(sectors.put(sector,Boolean.TRUE)!=null) continue;
            // Both scaled values already remove Time.delta. Different viewing speeds must agree.
            f.grids.add(new GridPoint(b.tile.x,b.tile.y,grid.getID(),Math.round(100*grid.getSatisfaction()),
                Math.round(grid.getLastScaledPowerIn()*60),Math.round(grid.getLastScaledPowerOut()*60),Math.round(grid.getLastPowerStored())));
        }
        for(Bullet b:Groups.bullet) if(b.team==state.rules.defaultTeam || b.team==state.rules.waveTeam){
            if(f.rounds.size>=256){ f.limited=true; break; }
            f.rounds.add(new Round(b.tileX(),b.tileY(),b.team==state.rules.waveTeam));
        }
    }

    private static int d2(int x,int y,int tx,int ty){
        return (x-tx)*(x-tx)+(y-ty)*(y-ty);
    }

    private static void hit(StringBuilder out,Hit h){
        if(h==null){ out.append("none observed"); return; }
        out.append('t').append(h.tick).append(' ').append(h.block).append('@').append(h.x).append(',').append(h.y)
            .append(" hp=").append(h.hp).append(" from ").append(h.by).append('@').append(h.ux).append(',').append(h.uy);
    }

    String report(int tx,int ty){
        try{ return render(tx,ty); }
        catch(RuntimeException ignored){ return "trace unavailable, match "+match; }
    }

    private String render(int tx,int ty){
        long now=(long)state.tick, from=Math.max(0,now-window);
        Seq<Frame> frames=new Seq<>();
        for(Frame f:history) if(f!=null && f.second>=from/60 && f.second<=now/60) frames.add(f);
        frames.sort(Comparator.comparingLong(f->f.second));
        Hit first=null,near=null;
        boolean limited=false;
        IntSet seen=new IntSet();
        for(Frame f:frames){
            limited|=f.limited;
            for(Hit h:f.hits) if(h.tick>=from && h.tick<=now){
                if(first==null) first=h;
                if(near==null && d2(h.x,h.y,tx,ty)<=radius*radius) near=h;
            }
            if(f.tick>=from) for(Enemy e:f.enemies) if(d2(e.x,e.y,tx,ty)<=radius*radius) seen.add(e.id);
        }
        StringBuilder out=new StringBuilder("match ").append(match).append(" ticks ").append(from).append("..").append(now)
            .append(" @60/s, 1 snapshot/game second, focus ").append(tx).append(',').append(ty).append(" radius ").append(radius)
            .append("\nfirst enemy bullet damage (near) ");
        hit(out,near);
        out.append("\nfirst enemy bullet damage (map) ");
        hit(out,first);
        out.append("\nE local track #type@x,y/hp, G turret@x,y:top-ammo/total-ammo/shots/power%, ")
            .append("P grid@x,y:supply%/made/needed/stored (power/s, battery units), B bullets in flight friendly/enemy\n");
        IntIntMap alias=new IntIntMap();
        for(Frame f:frames){
            if(f.tick<from || f.tick>now) continue;
            StringBuilder line=new StringBuilder("t").append(f.tick).append(" w").append(f.wave).append(" E");
            var tracks=f.enemies.select(e->seen.contains(e.id));
            tracks.sort(e->d2(e.x,e.y,tx,ty));
            var guns=f.guns.select(g->d2(g.x,g.y,tx,ty)<=radius*radius);
            guns.sort(g->d2(g.x,g.y,tx,ty));
            limited|=tracks.size>24 || guns.size>12;
            tracks.truncate(24);
            guns.truncate(12);
            for(Enemy e:tracks){
                if(!alias.containsKey(e.id)) alias.put(e.id,alias.size+1);
                line.append(" #").append(alias.get(e.id,0)).append('-').append(e.type).append('@')
                    .append(e.x).append(',').append(e.y).append('/').append(e.hp);
            }
            line.append(" G");
            for(Gun g:guns) line.append(' ').append(g.type).append('@').append(g.x).append(',').append(g.y)
                .append(':').append(g.item).append('/').append(g.ammo).append('/').append(g.shots).append('/').append(g.power<0 ? "-" : g.power+"%");
            line.append(" P");
            var grids=f.grids.select(g->d2(g.x,g.y,tx,ty)<=radius*radius);
            grids.sort(g->d2(g.x,g.y,tx,ty));
            IntSet added=new IntSet();
            for(GridPoint p:grids) if(added.add(p.id)){
                if(added.size>4){ limited=true; break; }
                line.append(" @").append(p.x).append(',').append(p.y).append(':').append(p.satisfaction)
                    .append("%/").append(p.made).append('/').append(p.used).append('/').append(p.stored);
            }
            int enemy=0,friendly=0;
            for(Round b:f.rounds) if(d2(b.x,b.y,tx,ty)<=radius*radius){
                if(b.enemy) enemy++; else friendly++;
            }
            line.append(" B ").append(friendly).append('/').append(enemy).append('\n');
            if(out.length()+line.length()>maxText-120){ limited=true; break; }
            out.append(line);
        }
        if(limited) out.append("partial: sampling or display cap reached\n");
        if(errors>0) out.append("sampling errors this match: ").append(errors).append('\n');
        return out.toString();
    }
}
