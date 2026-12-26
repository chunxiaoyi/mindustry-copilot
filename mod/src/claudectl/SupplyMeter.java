package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.ctype.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.production.GenericCrafter.*;
import mindustry.world.blocks.production.GenericCrafter;
import mindustry.world.blocks.units.UnitFactory.*;
import mindustry.world.consumers.*;

import static mindustry.Vars.*;

/** Inbound material at a consumer. Do not touch the engine's shared UI
 * flow buffers. All suppliers count, so do not add the air ledger again. */
final class SupplyMeter{
    /** Recipe/weapon demand when open to supply. Received and rate cover
     * the last ~10 seconds including idle time. Rates are per second. */
    record Reading(float demand,float received,float rate,int dryTicks,int observedTicks,
                   boolean active,boolean known,boolean lowerBound){}
    private static final Reading unknown=new Reading(0,0,0,0,0,false,false,true);
    private static final int automatic=128,limit=192,period=1800;
    private static final Seq<Line> lines=new Seq<>(false,limit);
    private static Team owner;
    private static Object map;
    private static double last,nextScan,nextReport;
    private static int cursor,rotation;

    static void reset(){
        owner=null;
        map=null;
        lines.clear();
        cursor=rotation=0;
        last=-1;
    }

    private static boolean stale(Team team){
        return owner!=team || map!=world.tiles || state.tick<last || state.tick-last>Math.max(2,Time.delta*1.5f);
    }

    /** Also request a watch, including an unfed turret with known desired ammo. */
    static Reading query(Building dest,UnlockableContent material){
        if(dest==null || !dest.isValid() || stale(dest.team)) return unknown;
        Line l=register(dest,material,true);
        if(l==null) return unknown;
        l.wanted=state.tick;
        return l.read();
    }

    /** One sample at a consumer, prior to window averaging. -1 means
     * unknown. A caller still has to establish which lane supplied it. */
    static float arrival(Building dest,Item item){
        if(!dest.isValid() || stale(dest.team) || last!=state.tick) return -1;
        var l=register(dest,item,true);
        if(l==null) return -1;
        l.wanted=state.tick;
        return l.arrival;
    }

    static void tick(Team team){
        if(team==null) return;
        double now=state.tick;
        if(stale(team)){
            reset();
            owner=team;
            map=world.tiles;
            nextScan=now;
            nextReport=now+period;
        }
        if(now==last) return;
        float dt=(float)(now-last);
        last=now;
        for(int i=lines.size-1;i>=0;i--){
            Line l=lines.get(i);
            if(!l.b.isValid() || l.b.team!=team || l.recipe()!=l.plan) lines.remove(i);
            else l.sample(dt);
        }
        // Incremental discovery. No grid walks, no topology queries.
        if(now>=nextScan){
            var buildings=team.data().buildings;
            for(int n=0;n<24 && cursor<buildings.size;n++){
                Building b=buildings.get(cursor++);
                if(b.enabled && b.isValid()) discover(b);
            }
            if(cursor>=buildings.size){ cursor=0; nextScan=now+120; }
        }
        if(now>=nextReport){
            nextReport=now+period;
            String report=summary();
            if(!report.isEmpty()) Auto.log("supply","endpoint receipt, 10s window",report);
        }
    }

    private static void discover(Building b){
        if(b instanceof ItemTurret.ItemTurretBuild gun){
            if(gun.totalAmmo>0) register(b,gun.getAmmoContent(),false);
        }else if(b.block instanceof LiquidTurret){
            if(b.liquids.currentAmount()>.01f) register(b,b.liquids.current(),false);
        }else if(Watch.works(b)){
            for(Consume co:b.block.nonOptionalConsumers){
                ItemStack[] items=items(co,b);
                if(items!=null) for(var s:items) register(b,s.item,false);
                if(co instanceof ConsumeLiquid q) register(b,q.liquid,false);
                if(co instanceof ConsumeLiquids q) for(var s:q.liquids) register(b,s.liquid,false);
            }
        }
    }

    private static ItemStack[] items(Consume co, Building b){
        return co instanceof ConsumeItems input?input.items:
            co instanceof ConsumeItemDynamic dynamic?dynamic.items.get(b):null;
    }

    private static Line register(Building b,UnlockableContent c,boolean direct){
        if(!(c instanceof Item || c instanceof Liquid)) return null;
        Line retire=null;
        boolean full=lines.size>=(direct?limit:automatic);
        for(int i=0;i<lines.size;i++){
            Line x=lines.get(i);
            if(x.b==b && x.c==c && x.plan==x.recipe()) return x;
            if(!full || state.tick-x.wanted<period || !direct && state.tick-x.began<period) continue;
            if(retire==null || x.began<retire.began) retire=x;
        }
        if(full && retire==null) return null;
        Line l=make(b,c);
        if(l==null) return null;
        if(retire!=null) lines.remove(retire,true);
        // A gun may accept several different items. Watching a fallback
        // must not create several simultaneous shortages on one gun.
        if(l.co==null && l.before==0) for(int i=0;i<lines.size;i++){
            Line x=lines.get(i);
            if(x.b==b && !x.displaced) l.displaced=true;
        }
        lines.add(l);
        return l;
    }

    private static Line make(Building b,UnlockableContent c){
        if(b.block instanceof ItemTurret t && c instanceof Item i && t.ammoTypes.containsKey(i))
            return new Line(b,c,null,1f/Math.max(1,(int)t.ammoTypes.get(i).ammoMultiplier));
        if(b.block instanceof LiquidTurret t && c instanceof Liquid l && t.ammoTypes.containsKey(l))
            return new Line(b,c,null,1f/Math.max(.001f,t.ammoTypes.get(l).ammoMultiplier));
        if(!Watch.works(b)) return null;
        for(Consume co:b.block.nonOptionalConsumers){
            ItemStack[] items=items(co,b);
            if(items!=null && b.items!=null) for(var s:items)
                if(s.item==c) return new Line(b,c,co,s.amount);
            if(b.liquids==null) continue;
            if(co instanceof ConsumeLiquid liq && liq.liquid==c) return new Line(b,c,co,liq.amount);
            if(co instanceof ConsumeLiquids ls) for(var s:ls.liquids)
                if(s.liquid==c) return new Line(b,c,co,s.amount);
        }
        return null;
    }

    private static final class Line{
        final Building b;
        final UnlockableContent c;
        final Consume co;
        final float unit,cycle;
        final int plan;
        final double began=state.tick;
        double wanted=-1e9;
        float before,progress,dry,demand;
        float arrival=-1;
        int shots;
        boolean mixed,displaced,active,reported,recovered;
        final float[] receipts=new float[11],ticks=new float[11];
        final boolean[] uncertain=new boolean[11];
        int bin;

        Line(Building b,UnlockableContent c,Consume co,float unit){
            this.b=b;
            this.c=c;
            this.co=co;
            this.unit=unit;
            plan=recipe();
            cycle=co==null?((Turret)b.block).reload:c instanceof Liquid?1:Haul.period(b);
            before=stock();
            if(b instanceof GenericCrafterBuild g) progress=g.progress;
            if(b instanceof Turret.TurretBuild t){ shots=t.totalShots; mixed=other(t); }
        }

        int recipe(){ return b instanceof UnitFactoryBuild f?f.currentPlan:-1; }

        float stock(){
            if(b instanceof ItemTurret.ItemTurretBuild gun){
                for(int i=0;i<gun.ammo.size;i++){
                    ItemTurret.ItemEntry e=(ItemTurret.ItemEntry)gun.ammo.get(i);
                    if(e.item==c) return e.amount*unit;
                }
                return 0;
            }
            return c instanceof Item i?b.items.get(i):b.liquids.get((Liquid)c);
        }

        boolean other(Turret.TurretBuild t){
            if(b.block instanceof LiquidTurret) return b.liquids.currentAmount()>.001f && b.liquids.current()!=c;
            return t.ammo.size>1 || t.ammo.any() && t.getAmmoContent()!=c;
        }

        void sample(float dt){
            if(ticks[bin]>=60){
                bin=(bin+1)%ticks.length;
                ticks[bin]=receipts[bin]=0;
                uncertain[bin]=false;
            }
            float now=stock(),used=0,need=unit;
            boolean exact=!net.client();
            boolean enabled=b.enabled && b.allowUpdate() && !b.cheating() &&
                (b.power==null || b.block.consPower==null || b.power.status>.001f);
            if(b instanceof Turret.TurretBuild t){
                Turret gun=(Turret)b.block;
                boolean different=other(t);
                int count=Math.max(0,t.totalShots-shots);
                need*=c instanceof Item?gun.ammoPerShot:1;
                exact&=!mixed && !different && (!gun.consumeAmmoOnce ||
                    gun.shoot.shots==1 && gun.shoot.firstShotDelay==0);
                if(exact && !b.cheating()) used=count*need;
                shots=t.totalShots;
                mixed=different;
                if(different || now>0) displaced=different;
                active=enabled && !displaced && (c instanceof Item?t.totalAmmo+1/unit<=gun.maxAmmo:
                    now+.001f<gun.liquidCapacity);
                demand=active?need*60*b.timeScale()*(gun.consumeAmmoOnce?1:gun.shoot.shots)/Math.max(1,cycle):0;
            }else{
                need*=co.multiplier.get(b);
                if(c instanceof Item i){
                    need=Math.round(need);
                    exact&=b instanceof GenericCrafterBuild;
                    if(b instanceof GenericCrafterBuild g){
                        // One recipe is consumed on a wrap, even if the
                        // belt refills the exact amount in this same step.
                        if(exact && g.progress<progress && g.efficiency>0 && !b.cheating()) used=need;
                        progress=g.progress;
                    }
                    active=enabled && now<b.getMaximumAccepted(i) && b.shouldConsume();
                }else{
                    exact&=co.update && Math.abs(dt-Time.delta)<.01f;
                    if(exact && b.efficiency>0 && enabled) used=need*b.edelta();
                    active=enabled && now+.001f<b.block.liquidCapacity && b.shouldConsume();
                }
                demand=active && cycle>0?need*60*b.timeScale()/cycle:0;
            }
            float delta=now-before+used;
            before=now;
            float got=delta>.00001f?delta:0;
            arrival=got;
            receipts[bin]+=got;
            ticks[bin]+=dt;
            uncertain[bin]|=!exact || delta<-.0001f;
            boolean empty=now+.0001f<need && used==0 && got==0;
            dry=active && demand>0 && empty?dry+dt:0;
            if(reported && got>0 && (now+.0001f>=need || used>0)) recovered=true;
        }

        Reading read(){
            float sum=0,time=0;
            boolean uncertainRate=false;
            for(int i=0;i<ticks.length;i++){
                sum+=receipts[i];
                time+=ticks[i];
                uncertainRate|=uncertain[i];
            }
            return time<=0?unknown:new Reading(demand,sum,60*sum/time,(int)dry,
                (int)time,active,true,uncertainRate);
        }
    }

    /** A dry input can precede any noticeable fall in the core's stock.
     * Refer the downstream product to Doctor, never order a fix on this evidence alone. */
    static void outages(Team team,Seq<Item> wanted,int extra){
        int limit=wanted.size+extra;
        if(SupplyPlan.feedback) Auto.board.supply.outages(team.core(),wanted,limit);
        if(stale(team)) return;
        for(Line l:lines){
            if(l.dry<600 || !l.b.enabled || !l.b.isValid() || l.b.team!=team ||
               !(l.b.block instanceof GenericCrafter g) || g.outputItems==null) continue;
            for(var out:g.outputItems){
                if(wanted.size>=limit) return;
                wanted.addUnique(out.item);
            }
        }
    }

    /** Rotate sustained outages. A stop, replacement or power loss cannot
     * count as a recovery without observed arrival. */
    static String summary(){
        StringBuilder out=new StringBuilder();
        for(int checked=0,count=0;checked<lines.size && count<3;checked++){
            rotation%=lines.size;
            Line l=lines.get(rotation++);
            boolean missing=l.dry>=600;
            if(missing?l.reported:!l.recovered || l.dry>0) continue;
            var r=l.read();
            if(count++>0) out.append(", ");
            out.append(l.b.block.name).append('@').append(l.b.tileX()).append('/').append(l.b.tileY())
                .append(' ').append(l.c.name).append(missing?" dry ":" resupplied ")
                .append(r.dryTicks()).append("t ").append(r.lowerBound()?">=":"")
                .append(Strings.autoFixed(r.received(),2)).append(" in ").append(r.observedTicks()).append("t ")
                .append(Strings.autoFixed(r.rate(),2)).append("/s need ").append(Strings.autoFixed(r.demand(),2)).append("/s");
            l.reported=missing;
            l.recovered=false;
        }
        return out.toString();
    }
}
