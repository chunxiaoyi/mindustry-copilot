package bench;

import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.meta.*;

import java.util.*;

/** 测试口：1 格，代替玩家接上来的传送带或管道。往指定建筑送料（限速），或者收货并计数。 */
public class Port extends Block{
    public static Port block;

    public Port(String name){
        super(name);
        update = true; solid = true; hasItems = true; itemCapacity = 300; hasLiquids = true; liquidCapacity = 1000f; outputsLiquid = false;
        acceptsItems = true; health = 100000; envEnabled = Env.any; buildVisibility = BuildVisibility.hidden; destructible = false;
        group = BlockGroup.none; noUpdateDisabled = false;
        buildType = PortBuild::new;
    }

    public static class Feed{
        public Building target; public Item[] items; public float[] w; public float rate = 11f / 60f; float acc; float[] cr;
        public Liquid liquid; public float liqRate = 1e9f;
        public boolean direct, stock, loose; public Set<Item> off = new HashSet<>(); public boolean liqOff;
    }

    public class PortBuild extends Building{
        public List<Feed> feeds = new ArrayList<>();
        public boolean out, blocked, outLiquid;
        public Set<Item> refuse = new HashSet<>(); public Set<Liquid> refuseL = new HashSet<>(); public Building drain; float dacc;
        public double[] in = new double[64], got = new double[64], lin = new double[32], lgot = new double[32];
        public double tokens = 0, outRate = 1e9;

        @Override public void updateTile(){
            tokens = Math.min(tokens + outRate, 2);
            if(drain != null && !blocked && drain.items != null){ while(drain.items.any()){ Item i = drain.items.take(); if(i == null) break; got[i.id]++; } }
            for(Feed f : feeds){
                Building t = f.target; if(t == null || !t.isValid()) continue;
                if(f.stock){ for(Item i : f.items){ int n = items.get(i); if(f.off.contains(i)){ if(n > 0) items.set(i, 0); continue; } if(n < 200){ if(f.acc > 0) in[i.id] += 200 - n; items.set(i, 200); } } f.acc = 1; continue; }
                if(f.items != null){
                    f.acc = Math.min(f.acc + f.rate, 2f);
                    if(f.cr == null){ f.cr = new float[f.items.length]; System.arraycopy(f.w, 0, f.cr, 0, f.w.length); }
                    int guard = 0;
                    while(f.acc >= 1f && guard++ < 60){
                        int b = -1; for(int i = 0; i < f.items.length; i++) if(!f.off.contains(f.items[i]) && f.w[i] > 0 && !(f.direct && f.items.length > 1 && t.items.get(f.items[i]) >= t.block.itemCapacity / f.items.length) && !(f.loose && !t.acceptItem(this, f.items[i])) && (b < 0 || f.cr[i] > f.cr[b])) b = i;
                        if(b < 0) break;
                        if(f.direct ? t.items.total() >= t.block.itemCapacity : !t.acceptItem(this, f.items[b])) break;
                        if(f.direct) t.items.add(f.items[b], 1); else t.handleItem(this, f.items[b]); in[f.items[b].id]++; f.acc -= 1f;
                        float s = 0; for(float v : f.w) s += v; for(int i = 0; i < f.w.length; i++) f.cr[i] += f.w[i]; f.cr[b] -= s;
                    }
                }
                if(f.liquid != null && !f.liqOff && t.liquids != null){ t = t.getLiquidDestination(this, f.liquid); if(t == null) continue; }
                if(f.liquid != null && !f.liqOff && t.liquids != null && t.acceptLiquid(this, f.liquid)){
                    float a = Math.min(t.block.liquidCapacity - t.liquids.get(f.liquid), f.liqRate);
                    if(a > 0){ t.handleLiquid(this, f.liquid, a); lin[f.liquid.id] += a; }
                }
            }
        }
        @Override public boolean acceptItem(Building s, Item i){ return out && !blocked && !refuse.contains(i) && tokens >= 1 - 1e-6; }
        @Override public void handleItem(Building s, Item i){ got[i.id]++; if(outRate < 1e8) tokens -= 1; }
        @Override public int acceptStack(Item i, int n, Teamc s){ return 0; }
        @Override public boolean acceptLiquid(Building s, Liquid l){ return outLiquid && !blocked && !refuseL.contains(l); }
        @Override public void handleLiquid(Building s, Liquid l, float a){ lgot[l.id] += a; }
    }
}
