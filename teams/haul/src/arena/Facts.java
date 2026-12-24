package arena;
import arc.*; import arc.backend.headless.*; import arc.util.*; import mindustry.*; import mindustry.content.*; import mindustry.type.*; import mindustry.world.*; import mindustry.world.blocks.defense.turrets.*; import mindustry.entities.bullet.*;
import static mindustry.Vars.*;
public class Facts{
    public static void print(){
        for(Block b : content.blocks()) if(b instanceof ItemTurret t){
            StringBuilder s = new StringBuilder(b.name + " max " + t.maxAmmo + " per shot " + t.ammoPerShot + " reload " + t.reload + " shots " + t.shoot.shots + ":");
            for(var e : t.ammoTypes){ BulletType k = e.value; s.append(" ").append(e.key.name).append(" x").append(k.ammoMultiplier).append(" dps~").append((int)(claudectl.Haul.dps(k) * t.shoot.shots * 60 / t.reload)).append(" secPerItem ").append(Strings.autoFixed(k.ammoMultiplier / t.ammoPerShot * t.reload / 60f / k.reloadMultiplier, 2)); }
            System.out.println(s);
        }
        for(UnitType u : content.units()) if(u.itemCapacity > 0 && u.playerControllable) System.out.println(u.name + " cap " + u.itemCapacity + " speed " + u.speed + " hp " + u.health + " fly " + u.flying + " mine " + u.mineTier + " build " + u.buildSpeed + " heal " + u.canHeal + " carrier " + claudectl.Haul.carrier(u));
        for(Item i : content.items()) System.out.println(i.name + " expl " + i.explosiveness + " flam " + i.flammability + " charge " + i.charge + " radio " + i.radioactivity);
    }
}
