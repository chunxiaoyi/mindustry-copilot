package claudectl;

import arc.math.Mathf;
import arc.struct.Seq;
import mindustry.entities.bullet.BulletType;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.type.Item;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import mindustry.world.blocks.distribution.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.*;
import mindustry.world.blocks.storage.Unloader.UnloaderBuild;
import mindustry.world.modules.ItemModule;
import java.util.IdentityHashMap;

import static mindustry.Vars.*;

/** Defense 09. An item/minute at a consumer, a transport ceiling and a round in
 * the breech are three different quantities. Never call hasAmmo while surveying. */
final class AmmoEndurance{
    static final boolean enabled = Boolean.parseBoolean(System.getProperty("claudectl.supplyD", "true"));
    static final float fight = 25f;
    private static Snapshot snapshot;

    // A dry measurement needs an actual consumer with room to accept the next item.
    static boolean needsFeed(GunRow row){
        if(row.item == null) return false;
        for(var t : row.guns()){
            if(!(t instanceof ItemTurretBuild g) || !g.enabled) continue;
            ItemTurret k = (ItemTurret)g.block;
            BulletType b = k.ammoTypes.get(row.item);
            if(b == null || g.totalAmmo + units(b) > k.maxAmmo) continue;
            var r = SupplyMeter.query(g,row.item);
            if(r.known() && r.active() && r.observedTicks() >= 600) return true;
        }
        return false;
    }

    private static int units(BulletType b){
        return Math.max(1,(int)b.ammoMultiplier);
    }

    static float lasting(ItemTurretBuild gun, BulletType shot){
        return lasting(gun,shot,fight);
    }

    static float lasting(ItemTurretBuild gun, BulletType shot, float seconds){
        if(!(seconds > 0) || shot == null || !gun.isValid() || !gun.enabled) return 0;
        if(gun.cheating()) return 1;
        ItemTurret k = (ItemTurret)gun.block;
        // Keep the actual magazine entry. A second ammo type cannot inherit its damage.
        for(int i = gun.ammo.size-1; i >= 0; i--){
            ItemTurret.ItemEntry e = (ItemTurret.ItemEntry)gun.ammo.get(i);
            if(e.type() != shot || e.amount < k.ammoPerShot) continue;
            GunRow row = GunRow.of(gun);
            float deliveries = row == null || row.item != e.item ? 0 : received(row,gun,seconds);
            float rounds = e.amount + deliveries * units(shot) * seconds / 60f;
            float speed = gun.timeScale() * shot.reloadMultiplier;
            if(k.coolant != null && gun.liquids != null && gun.liquids.currentAmount() >= k.coolant.amount)
                speed *= 1 + AmmoWorth.cooled(k,gun.liquids.current());
            float uses = 60f * seconds / Math.max(.01f,k.reload) * speed *
                k.ammoPerShot * (k.consumeAmmoOnce ? 1 : k.shoot.shots);
            return Mathf.clamp(rounds / Math.max(1,uses));
        }
        return 0;
    }

    static float reliable(GunRow row){
        if(row.item == null) return 0;
        float sum = 0;
        for(var t : row.guns()) if(t instanceof ItemTurretBuild g) sum += received(row,g,fight);
        return sum;
    }

    private static float received(GunRow row, ItemTurretBuild gun, float seconds){
        if(!gun.isValid() || !gun.enabled || GunRow.of(gun) != row) return 0;
        var r = SupplyMeter.query(gun,row.item);
        // Do not extrapolate a single startup tick or a stale receipt from a dry gun.
        if(!r.known() || r.rate() <= 0 || r.observedTicks() < 120 || r.dryTicks() >= 120) return 0;
        if(snapshot == null || snapshot.stale()) snapshot = new Snapshot();
        Path path = snapshot.paths.get(gun);
        if(path == null || path.row != row || path.item != row.item) return 0;
        return Math.min(r.rate()*60f, snapshot.ceiling(path,seconds));
    }

    private static Building stock(UnloaderBuild u, Item item){
        if(!u.isValid() || !u.enabled || u.sortItem != item) return null;
        for(Building b : u.proximity){
            if(b.team != u.team || !b.isValid() || b.items == null || !b.canUnload() || !b.items.has(item)) continue;
            if(!((Unloader)u.block).allowCoreUnload && b instanceof StorageBlock.StorageBuild s &&
                (b instanceof CoreBlock.CoreBuild || s.linkedCore != null)) continue;
            return b;
        }
        return null;
    }

    // Planning estimate only. No credit for an empty extractor or a full belt behind it.
    static float unloader(UnloaderBuild u, Item item){
        Building source = stock(u,item);
        if(source == null) return 0;
        return Math.min(3600f * u.timeScale() / ((Unloader)u.block).speed,
            source.items.get(item) * 60f / fight);
    }

    private record Path(GunRow row, Item item, Seq<Flow.Node> route, ItemModule pool){}

    /** One directed route per consumer. Count a merged storage inventory once
     * per item, and split every common segment across all of its users. */
    private static final class Snapshot{
        final Object map = world.tiles;
        final Team team = player.team();
        final double at = state.tick;
        final int changes = world.tileChanges, rows = GunRow.all.size;
        final IdentityHashMap<Building,Path> paths = new IdentityHashMap<>();
        final IdentityHashMap<Building,Integer> users = new IdentityHashMap<>();
        final IdentityHashMap<ItemModule,IdentityHashMap<Item,Integer>> pools = new IdentityHashMap<>();

        boolean stale(){
            return map != world.tiles || team != player.team() || state.tick < at ||
                state.tick-at >= 120 || changes != world.tileChanges || rows != GunRow.all.size;
        }

        Snapshot(){
            Flow flow = new Flow(null,null);
            for(var row : GunRow.all){
                if(row.item == null) continue;
                for(var t : row.guns()){
                    if(!(t instanceof ItemTurretBuild g) || !g.enabled || GunRow.of(g) != row) continue;
                    Path path = trace(flow,row,g);
                    if(path == null) continue;
                    paths.put(g,path);
                    for(var n : path.route) users.merge(n.build,1,Integer::sum);
                    if(path.pool != null)
                        pools.computeIfAbsent(path.pool,key -> new IdentityHashMap<>()).merge(path.item,1,Integer::sum);
                }
            }
        }

        private Path trace(Flow flow,GunRow row,ItemTurretBuild gun){
            var goal = flow.at(gun.tileX(),gun.tileY());
            var lane = flow.at(row.x,row.y);
            if(goal == null || goal.build != gun || lane == null || lane.build == null) return null;
            var next = new IdentityHashMap<Flow.Node,Flow.Node>();
            var open = new java.util.ArrayDeque<Flow.Node>();
            long bit = Flow.bit(row.item);
            // First show that the recorded inlet still leads to this particular gun.
            // Then trace that inlet to one working supplier, ignoring all planned nodes.
            next.put(goal,null);
            open.add(goal);
            boolean upstream = false;
            while(!open.isEmpty()){
                var n = open.remove();
                Building b = n.build;
                if(b == null || b.team != team || !b.enabled || !b.isValid()) continue;
                if(n == lane){
                    open.clear();
                    upstream = true;
                }
                if(upstream && !Flow.carrier(b.block)){
                    Building source = b instanceof UnloaderBuild u ? stock(u,row.item) : null;
                    if(source == null && !(b instanceof Drill.DrillBuild d && d.dominantItem == row.item) &&
                        !(b.block instanceof GenericCrafter k && k.outputItem != null && k.outputItem.item == row.item)) continue;
                    var path = new Seq<Flow.Node>();
                    for(var step = n; step != goal; step = next.get(step)) path.add(step);
                    return new Path(row,row.item,path,source == null ? null : source.items);
                }
                if(n != goal && !Flow.carrier(b.block)) continue;
                for(int i=0; i<n.from.size; i++){
                    var f = n.from.get(i);
                    if((n.fromItems.get(i) & bit) == 0 || next.containsKey(f)) continue;
                    next.put(f,n);
                    open.add(f);
                }
            }
            return null;
        }

        float ceiling(Path path,float seconds){
            float cap = Float.POSITIVE_INFINITY;
            // Read stock, production and operation live, including during a cached topology.
            for(var n : path.route){
                Building b = n.build;
                if(!b.isValid() || !b.enabled || b.team != team || b.rotation != n.rot) return 0;
                float rate;
                if(b instanceof UnloaderBuild u){
                    Building src = stock(u,path.item);
                    if(src == null || src.items != path.pool) return 0;
                    cap = Math.min(cap,src.items.get(path.item)*60f/seconds/pools.get(path.pool).get(path.item));
                    rate = 3600f*u.timeScale()/((Unloader)b.block).speed;
                }else if(b instanceof Drill.DrillBuild d) rate = d.dominantItem == path.item ? DrillFlow.capacity(d) : 0;
                else if(b.block instanceof GenericCrafter k) rate = 3600f/k.craftTime*k.outputItem.amount*b.efficiency*b.timeScale();
                else if(b.block instanceof Conveyor belt) rate = belt.displayedSpeed*60f*b.timeScale();
                else if(b instanceof ItemBridge.ItemBridgeBuild bridge && bridge.link != n.link ||
                    b.block instanceof Sorter && b.config() != n.config) return 0;
                else continue;
                cap = Math.min(cap,rate / users.get(b));
            }
            return cap;
        }
    }
}
