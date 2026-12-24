package arena;

import arc.struct.*;
import claudectl.*;
import mindustry.game.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.defense.turrets.Turret.*;

import java.util.*;

import static mindustry.Vars.*;

/** 把弹药评分和实战成绩对一遍：环境变量 AMMOCHECK=成绩文件，一行 炮|敌人(单位:只数,…)|弹:丢血,弹:丢血… */
public class AmmoCheck implements Policy{
    public void start(Seq<TurretBuild> q, Battle b){
        try{
            int pairs = 0, right = 0, top = 0, n = 0;
            for(String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(System.getenv("AMMOCHECK")))){
                String[] p = l.split("\\|"); ItemTurret t = (ItemTurret)content.block(p[0]); ObjectIntMap<UnitType> w = new ObjectIntMap<>();
                for(String s : p[1].split(",")){ String[] a = s.split(":"); w.put(content.unit(a[0]), Integer.parseInt(a[1])); }
                Seq<Object[]> r = new Seq<>(); for(String s : p[2].split(",")){ String[] a = s.split(":"); r.add(new Object[]{a[0], Float.parseFloat(a[1]), score(t, t.ammoTypes.get(content.item(a[0])), w)}); }
                for(int i = 0; i < r.size; i++) for(int j = i + 1; j < r.size; j++){ float dl = (Float)r.get(i)[1] - (Float)r.get(j)[1], dw = (Float)r.get(i)[2] - (Float)r.get(j)[2]; if(Math.abs(dl) < 0.08f * Math.max((Float)r.get(i)[1], (Float)r.get(j)[1])) continue; pairs++; if(dl * dw < 0) right++; }
                Object[] bw = r.max(o -> (Float)o[2]), bl = r.min(o -> (Float)o[1]); n++; if((Float)bw[1] <= (Float)bl[1] * 1.1f + 0.5f) top++;
                StringBuilder s = new StringBuilder(p[0] + " " + p[1] + "："); r.sort(o -> -(Float)o[2]); for(Object[] o : r) s.append(String.format(Locale.ROOT, " %s 分%.0f 丢%.0f;", o[0], o[2], o[1])); System.err.println(s);
            }
            System.err.println("两两排对 " + right + "/" + pairs + "，挑出的最好弹就是实战最好（或差 10% 内）" + top + "/" + n);
        }catch(Exception e){ throw new RuntimeException(e); }
    }
    /** AMMORULE=panel：面板伤害；haul：搬运队现在用的；不填：AmmoWorth */
    static float score(ItemTurret t, mindustry.entities.bullet.BulletType b, ObjectIntMap<UnitType> w){
        String r = System.getenv("AMMORULE");
        if("panel".equals(r)) return (b.damage + b.splashDamage) * b.reloadMultiplier;
        if("haul".equals(r)){ float d = b.damage * Math.max(1, b.pierce ? 2 : 1) + b.splashDamage * Math.max(1f, b.splashDamageRadius / 16f); if(b.fragBullet != null) d += b.fragBullets * (b.fragBullet.damage + b.fragBullet.splashDamage) * 0.5f; return Math.max(d, 1f) * b.reloadMultiplier * (float)Math.sqrt(b.ammoMultiplier / Math.max(0.1f, b.reloadMultiplier)); }
        if("astra".equals(r) || "astra2".equals(r)){ //她的波次预判里估每发伤害的写法，乘射速；按这波每种兵的血量加权
            float all = 0, time = 0; for(var e : w){ UnitType u = e.key; if(u.flying ? !t.targetAir || !b.collidesAir : !t.targetGround || !b.collidesGround) continue; float d = Math.max(0, b.damage); if(!b.pierceArmor) d = mindustry.entities.Damage.applyArmor(d, u.armor * b.armorMultiplier); d += "astra2".equals(r) && b.splashDamage > 0 ? mindustry.entities.Damage.applyArmor(b.splashDamage, u.armor * b.armorMultiplier) * 0.75f : Math.max(0, b.splashDamage) * 0.75f; if(b.fragBullet != null) d += Math.max(0, b.fragBullet.damage) * b.fragBullets * 0.35f; float hp = e.value * u.health; all += hp; time += hp / Math.max(0.01f, d * t.shoot.shots * b.reloadMultiplier / t.reload * 60f); } return all <= 0 ? 0 : all / time;
        }
        return AmmoWorth.worth(t, b, w);
    }
}
