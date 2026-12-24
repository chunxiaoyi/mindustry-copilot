import arc.*; import arc.backend.headless.*; import arc.files.*; import arc.mock.*; import arc.struct.*; import arc.util.*;
import mindustry.*; import mindustry.content.*; import mindustry.core.*; import mindustry.entities.bullet.*; import mindustry.gen.*; import mindustry.net.Net; import mindustry.type.*; import mindustry.world.*; import mindustry.world.blocks.defense.turrets.*; import mindustry.world.consumers.*;
import mindustry.world.meta.*;
public class Num{
  static float cost(ItemStack[] r){ float s=0; for(ItemStack i:r) s+=i.amount*i.item.cost; return s; }
  static String req(ItemStack[] r){ StringBuilder b=new StringBuilder(); for(ItemStack i:r) b.append(i.item.name).append(i.amount).append('+'); return b.toString(); }
  /** one bullet on one target that it hits squarely: direct, splash, frags, lightning */
  static float A=0; static float ar(float d){ return d<=0?0:Math.max(d-A,d*Vars.minArmorDamage); }
  static float one(BulletType b, boolean bld, int depth){
    if(b==null||depth>3) return 0;
    float m = bld? b.buildingDamageMultiplier:1f;
    float s = ar((b.collides? b.damage:0)*m) + ar(b.splashDamage*m); if(b.pierceArmor) s=(b.collides?b.damage:0)*m+b.splashDamage*m;
    if(b.fragBullet!=null && b.fragBullet!=b) s += b.fragBullets*0.5f*one(b.fragBullet,bld,depth+1);
    if(b.intervalBullet!=null && b.intervalBullet!=b) s += b.intervalBullets*(b.lifetime/Math.max(1f,b.bulletInterval))*0.3f*one(b.intervalBullet,bld,depth+1);
    for(BulletType o: b.spawnBullets) s += one(o,bld,depth+1);
    if(b.lightning>0) s += b.lightning*ar((b.lightningDamage<0?b.damage:b.lightningDamage)*m);
    return s;
  }
  static float power(Block b){ float p=0; for(Consume c: b.consumers) if(c instanceof ConsumePower q && !c.optional) p+=q.usage*60; return p; }
  static void row(Turret t, String ammo, BulletType b, float perItem){ arm(t,ammo,b); if(b!=null&&!(t instanceof ContinuousTurret||t instanceof LaserTurret)) System.out.printf("Q\t%s\t%s\t%s\tshieldps=%.0f\tdirect=%.0f\tsplash=%.0f%n",t.name,ammo,b.absorbable&&!(b instanceof RailBulletType)?"stopped":"THROUGH",b.damage*b.shieldDamageMultiplier*t.shoot.shots*60f/t.reload*b.reloadMultiplier,b.damage,b.splashDamage);
    float shots = t.shoot.shots*60f/t.reload*b.reloadMultiplier;
    float u, d;
    if(t instanceof ContinuousTurret || t instanceof LaserTurret){
      float c = b.continuousDamage(); float duty = t instanceof LaserTurret l ? l.shootDuration/(l.shootDuration+l.reload) : 1f;
      u = c*duty; d = u*b.buildingDamageMultiplier; shots = duty;
    }else{ u = one(b,false,0)*shots; d = one(b,true,0)*shots; }
    float range = (t.range + b.rangeChange)/8f;
    System.out.printf("T\t%s\t%d\t%s\t%.0f\t%.0f\t%.1f\t%.1f\t%.1f\t%s%s\t%.0f\t%d\t%.0f\t%.2f\t%.0f\t%.0f\t%.1f\t%s\t%s\t%s%n", t.name,t.size,ammo,u,d,range,shots,b.splashDamageRadius/8f,t.targetGround?"G":"",t.targetAir&&b.collidesAir?"A":"",power(t),t.health,cost(t.requirements),perItem>0?shots/perItem/Math.max(1,1):0f,u/(t.size*t.size),u/Math.max(1,cost(t.requirements))*1000,b.knockback,b.status==StatusEffects.none?"-":b.status.name,(b.pierce?"P"+b.pierceCap:"-")+(b.pierceBuilding?"b":""),req(t.requirements));
  }
  static void arm(Turret t,String am,BulletType b){ if(b==null) return; StringBuilder o=new StringBuilder("A\t"+t.name+"\t"+t.size+"\t"+am+"\t"+Math.round(cost(t.requirements)));
    for(float a: new float[]{0,4,9,14,20,30}){ A=a; float v; if(t instanceof ContinuousTurret||t instanceof LaserTurret){ float duty=t instanceof LaserTurret l? l.shootDuration/(l.shootDuration+l.reload):1f; float per=b.damage; v=b.continuousDamage()*duty*(per<=0?1:ar(per)/per);} else v=one(b,false,0)*t.shoot.shots*60f/t.reload*b.reloadMultiplier; o.append("\t").append(Math.round(v)); } A=0; System.out.println(o); }
  static void dump(){
    for(Block bl: Vars.content.blocks()){
      if(!(bl instanceof Turret t) ) continue;
      if(t instanceof ItemTurret i) for(var e: i.ammoTypes) row(t,e.key.name,e.value,e.value.ammoMultiplier);
      else if(t instanceof LiquidTurret l) for(var e: l.ammoTypes) row(t,e.key.name,e.value,0);
      else if(t instanceof ContinuousLiquidTurret l) for(var e: l.ammoTypes) row(t,e.key.name,e.value,0);
      else if(t instanceof PowerTurret p) row(t,"power",p.shootType,0);
      else if(t instanceof LaserTurret p) row(t,"power",p.shootType,0);
      else if(t instanceof ContinuousTurret p) row(t,"power",p.shootType,0);
      else System.out.println("?\t"+t.name+"\t"+t.getClass().getSimpleName());
    }
    for(UnitType u: Vars.content.units()){
      if(u.internal) continue;
      float d=0,db=0; float rg=0;
      for(Weapon w: u.weapons){ float s=w.shotsPerSec(); float c=w.bullet.continuousDamage(); float a,b2;
        if(w.continuous && c>0){ a=c*(w.alwaysContinuous?1f:Math.min(1f,w.bullet.lifetime/Math.max(w.reload,1f))); b2=a*w.bullet.buildingDamageMultiplier; }
        else { a=one(w.bullet,false,0)*s; b2=one(w.bullet,true,0)*s; }
        d+=a; db+=b2; rg=Math.max(rg,w.range()/8f); }
      System.out.printf("U\t%s\t%.0f\t%.0f\t%.0f\t%.0f\t%.1f\t%.2f\t%b\t%.0f\t%.1f\t%s%n",u.name,u.health,u.armor,d,db,rg,u.speed*60/8,u.flying,u.estimateDps(),u.maxRange/8f,u.immunities.toSeq().toString(","));
    }
    for(StatusEffect s: Vars.content.statusEffects()) System.out.printf("S\t%s\tdmg%.2f\thp%.2f\tspd%.2f\trel%.2f\tdps%.1f\ttrans%.0f\taff=%s\topp=%s%n",s.name,s.damageMultiplier,s.healthMultiplier,s.speedMultiplier,s.reloadMultiplier,s.damage*60,s.transitionDamage,s.affinities.toSeq().toString(","),s.opposites.toSeq().toString(","));
    for(Block w: Vars.content.blocks()) if(w instanceof mindustry.world.blocks.defense.Wall && w.size==1) System.out.printf("W\t%s\t%d\t%.0f\t%.1f\t%s%n",w.name,w.health,cost(w.requirements),w.health/Math.max(1,cost(w.requirements)),req(w.requirements));
  }
  public static void main(String[] a){
    Log.level=Log.LogLevel.err; Vars.platform=new Platform(){}; Vars.net=new Net(Vars.platform.getNet());
    new HeadlessApplication(new ApplicationListener(){ public void init(){ try{
      Core.settings.setDataDirectory(new Fi("/tmp/num/data")); Vars.headless=true; Vars.loadLocales=false; Vars.init();
      Core.bundle = arc.util.I18NBundle.createEmptyBundle();
      Vars.content.createBaseContent(); Vars.content.init(); dump(); System.out.flush(); Runtime.getRuntime().halt(0);
    }catch(Throwable t){ t.printStackTrace(); System.err.flush(); Runtime.getRuntime().halt(1);} } }, 0f, t->{t.printStackTrace(); Runtime.getRuntime().halt(1);});
  }
}
