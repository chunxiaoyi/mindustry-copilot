package claudectl;

import arc.struct.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;

/** Gross simultaneous Flare equivalents. The unit planner subtracts the
 * current fleet, including those already committed, exactly once. */
record HaulDemand(int production,int defense,float urgency,int tripTicks,int committed,long delivered,boolean available){
    static HaulDemand none(long delivered){
        return new HaulDemand(0,0,0,0,0,delivered,false);
    }

    static HaulDemand survey(Haul.Manager m, Seq<CoreBuild> cores){
        var t=UnitTypes.flare;
        m.fixed.clear();
        // An existing automation has asked for a Flare and has none.
        // Don't finance an aircraft the planner cannot claim.
        if(m.waiting(t)>0) return none(m.delivered);
        int enroute=0,trip=0;
        float production=0,defense=0,priority=0;
        boolean available=false;
        for(Unit u:m.team.data().units) if(m.assigned(u)) enroute++;
        for(var core:cores){
            var all=m.look.wants(core,null,t.itemCapacity);
            all.removeAll(w->m.out.reserved(w.b));
            var retained=new ObjectSet<String>();
            for(var post:m.posts) if(post.core==core) retained.addAll(post.served);
            var inspect=retained.isEmpty()?all:m.look.wants(core,retained,t.itemCapacity);
            if(inspect!=all) inspect.removeAll(w->m.out.reserved(w.b));
            fixed(m,inspect);
            all.removeAll(w->m.fixed.contains(w.key()));
            for(var w:m.extra) if(w.b.isValid() && m.look.hub(m.look.closest(w.b))==core &&
                !all.contains(o->o.key().equals(w.key()))) all.add(w);
            var seen=new ObjectSet<Building>();
            all.removeAll(w->{
                if(!w.b.enabled || core.items.get(w.item)<=w.keep) return true;
                if(w.b instanceof ItemTurretBuild gun){
                    if(gun.totalAmmo>=w.limit || !seen.add(gun)) return true;
                }else if(w.b.items==null || w.b.items.get(w.item)>=w.limit ||
                    Haul.eats(w.b) && !Haul.ready(w.b)) return true;
                return m.risky(w,t);
            });
            if(all.isEmpty()) continue;
            if(!m.posts.contains(p->p.core==core && p.at!=null && p.holds())){
                var probe=new Haul.Manager.Post();
                probe.core=core;
                probe.block=Haul.processor(core);
                if(probe.block==null || !Haul.site(probe,all,m.posts)) continue;
            }
            available=true;
            for(var w:all){
                int ticks=(int)Math.ceil(210+2*w.b.dst(core)/t.speed);
                float urgency=w.ammo && ((ItemTurretBuild)w.b).totalAmmo==0 ? 95 : Math.max(20,80-10*w.tier);
                if(urgency>priority || urgency==priority && ticks>trip){
                    priority=urgency;
                    trip=ticks;
                }
                // Cover dry guns in ten seconds. For machines budget the
                // observed deficit share; full-rate bulk flow needs belts.
                if(w.ammo) defense+=Math.min(1,ticks/600f);
                else{
                    float starved=Math.max(.15f,m.look.starved(w.b,w.item));
                    production+=Math.min(1,Math.max(ticks/1800f,w.rate*starved*ticks/(60*Math.max(1,w.load))));
                }
            }
        }
        return new HaulDemand((int)Math.ceil(production),(int)Math.ceil(defense),priority,trip,enroute,m.delivered,available);
    }

    /** Avoid buying more couriers for an already working belt. The
     * destination and its last input must both have the requested item.
     * No speculative handoff for a dry gun or a stopped factory. */
    static void fixed(Haul.Manager m,Seq<Haul.Want> wants){
        var requests=new Seq<SupplyNetwork.Request>();
        var candidates=new Seq<Haul.Want>();
        for(var w:wants){
            if(requests.size>=64) break;
            if(!w.b.enabled || !w.b.proximity.contains(b->Flow.carrier(b.block))) continue;
            float rate=w.rate;
            if(w.b instanceof ItemTurretBuild gun){
                ItemTurret t=(ItemTurret)gun.block;
                if(gun.ammo.isEmpty() || ((ItemTurret.ItemEntry)gun.ammo.peek()).item!=w.item ||
                    gun.totalAmmo<t.ammoPerShot) continue;
                rate=60f*t.ammoPerShot*gun.timeScale()/Math.max(1,t.reload*w.each);
            }else if(!Haul.ready(w.b) || w.b.items==null || !w.b.items.has(w.item) || w.b.efficiency<=0) continue;
            if(rate<=0) continue;
            requests.add(new SupplyNetwork.Request(w.b,w.item,rate));
            candidates.add(w);
        }
        if(requests.isEmpty()) return;
        float[] shares=SupplyNetwork.allocate(requests);
        for(int i=0;i<requests.size;i++){
            var r=requests.get(i);
            if(shares[i]>=r.perSecond() && SupplyNetwork.entering(r)) m.fixed.add(candidates.get(i).key());
        }
    }
}
