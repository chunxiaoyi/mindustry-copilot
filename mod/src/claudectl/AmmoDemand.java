package claudectl;

import arc.struct.*;
import mindustry.gen.Building;
import mindustry.type.Item;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;

import static mindustry.Vars.*;

/** One active round per gun. A configured belt is a recovery goal, not evidence of loading.
 * Use the same observation for emergency reserves and production requests. */
final class AmmoDemand{
    static final boolean enabled = Boolean.parseBoolean(System.getProperty("claudectl.batteryC", "true"));
    private static final ObjectMap<ItemTurretBuild,History> records = new ObjectMap<>();
    private static final ObjectSet<Item> active = new ObjectSet<>();
    private static Object inventory;
    private static double sampled = -1;

    private static final class History{
        Item round;
        double loaded;
        int shots;
        double observed;
        float perMinute;
    }

    static void reset(){
        records.clear();
        active.clear();
        inventory = null;
        sampled = -1;
    }

    static Item loaded(ItemTurretBuild t){
        return t.ammo.isEmpty() ? null : ((ItemTurret.ItemEntry)t.ammo.peek()).item;
    }

    // Preserve the last confirmed backup during an outage. A requested delivery alone
    // never changes the round charged to the gun. Replacement buildings start fresh.
    static Item serving(ItemTurretBuild t){
        Item now = loaded(t);
        if(now != null || !enabled) return now;
        History h = records.get(t);
        if(h == null || state.tick < h.loaded || state.tick - h.loaded > Math.max(3600f, state.rules.waveSpacing * 2)) return null;
        return h.round;
    }

    static void observe(CoreBuild core){
        if(!enabled || core == null) return;
        if(inventory != core.items || state.tick < sampled){
            reset();
            inventory = core.items;
        }
        if(sampled == state.tick) return;
        sampled = state.tick;
        active.clear();
        for(var it = records.keys().iterator(); it.hasNext();){
            ItemTurretBuild t = it.next();
            if(!t.isValid() || t.team != core.team) it.remove();
        }
        for(Building b : core.team.data().buildings){
            if(!(b instanceof ItemTurretBuild t) || !b.isValid()) continue;
            History h = records.get(t,History::new);
            Item now = loaded(t);
            if(now != null){
                if(h.round != now){
                    h.perMinute = 0;
                    h.shots = t.totalShots;
                    h.observed = state.tick;
                }
                h.loaded = state.tick;
                h.round = now;
            }
            Item i = serving(t);
            if(i == null) continue;
            active.add(i);
            // Only attribute an interval to the observed round with no competing stack.
            double elapsed = state.tick - h.observed;
            if(t.ammo.size > 1 || elapsed >= 600){
                ItemTurret gun = (ItemTurret)t.block;
                if(elapsed >= 600 && t.ammo.size <= 1 && (gun.shoot.shots == 1 || !gun.consumeAmmoOnce)){
                    float used = Math.max(0,t.totalShots - h.shots) * gun.ammoPerShot / gun.ammoTypes.get(i).ammoMultiplier;
                    h.perMinute = .8f*h.perMinute + .2f*used*3600f/(float)elapsed;
                }
                h.shots = t.totalShots;
                h.observed = state.tick;
            }
        }
    }

    static boolean inUse(Item i){
        return enabled && active.contains(i);
    }

    static float draw(ItemTurretBuild t,Item i){
        History h = records.get(t);
        return enabled && h != null && h.round == i ? h.perMinute : 0;
    }
}
