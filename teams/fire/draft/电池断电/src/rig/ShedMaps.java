package rig;

import arc.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;
import claudectl.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.io.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.power.*;

import java.util.*;

import static mindustry.Vars.*;
import static rig.Yard.*;

/** The biggest base of a real map becomes ours, its generators lose power, later they get it back: no errors, no hitch, the wiring as before. Arguments: files; secs=; */
public class ShedMaps{
    public static void main(String[] a) throws Exception{
        boot();
        int secs = 60;
        for(String f : a){
            if(f.equals("v")){ v = true; continue; }
            if(f.equals("forced")){ forced = true; continue; }
            if(f.startsWith("secs=")){ secs = Integer.parseInt(f.substring(5)); continue; }
            String name = f.substring(f.lastIndexOf('/') + 1).replace(".msav", "");
            try{
                float none = one(new Fi(f), name, secs, null); if(none >= 0) one(new Fi(f), name, secs, "act"); last = -1;
            }catch(Throwable t){
                System.out.println(name + "  FAILED " + t);
                t.printStackTrace(System.out);
            }
            System.out.flush();
        }
        System.exit(0);
    }

    static boolean self(Building b){
        return b.block.outputsPower && b.block.consPower != null && !b.block.consPower.buffered && b.block.consPower.usage > 0;
    }

    static TreeSet<String> wires(Team t){
        TreeSet<String> s = new TreeSet<>();
        for(Building b : t.data().buildings) if(b.block instanceof PowerNode) for(int i = 0; i < b.power.links.size; i++) s.add(b.pos() + ">" + b.power.links.get(i));
        return s;
    }

    static float last = -1; static int lastFull; static boolean v, forced; static int seen;
    static float one(Fi file, String name, int secs, String mode) throws Exception{
        fresh(20, 20, 1, null);
        mindustry.maps.Map map = MapIO.createMap(file, true);
        world.loadMap(map, map.applyRules(Gamemode.survival));
        Rules r = state.rules = map.applyRules(Gamemode.survival);
        r.sector = null; r.waves = r.waveTimer = r.attackMode = r.canGameOver = r.pvp = r.fog = r.staticFog = false; r.winWave = 0; r.infiniteResources = false; r.weather.clear(); r.objectives.clear();
        for(Team t : Team.all){ var q = r.teams.get(t); q.cheat = q.fillItems = q.infiniteResources = q.buildAi = q.rtsAi = q.prebuildAi = false; }
        logic.play();
        r = state.rules; r.waves = r.waveTimer = r.attackMode = r.canGameOver = r.pvp = false;
        Team us = null;
        for(Team t : Team.all) if(t != Team.derelict && t.core() != null && (us == null || t.data().buildings.size > us.data().buildings.size)) us = t;
        if(us == null){ System.out.println(name + "  no core"); return -1; }
        for(Unit u : Groups.unit.copy(new Seq<>())) u.remove();
        var core = us.core();
        Me.join(UnitTypes.beta, core.x, core.y);
        player.team(us); player.unit().team(us);
        for(Item i : content.items()) if(!i.isHidden()) core.items.set(i, core.storageCapacity / 2);
        //everything that works in this base has something to work with, as far as that can be done by hand
        Seq<Building> all = us.data().buildings.copy();
        ObjectSet<PowerGraph> graphs = new ObjectSet<>();
        int nodes = 0, uses = 0;
        for(Building b : all){
            if(b.power != null) graphs.add(b.power.graph);
            if(b.block instanceof PowerNode) nodes++;
            if(b.block.consPower != null && !b.block.consPower.buffered) uses++;
        }
        TreeSet<String> before = wires(us);
        if(mode != null){ Peek.set(shed); shed.set(mode); }else Peek.set();
        Peek.zero();
        //what must not lose power and hangs on something that makes some
        Seq<Building> must = all.select(b -> b.block.consPower != null && !b.block.consPower.buffered && b.power.graph.producers.any() && (b.block instanceof mindustry.world.blocks.defense.turrets.BaseTurret || b.block instanceof mindustry.world.blocks.defense.MendProjector || b.block instanceof mindustry.world.blocks.defense.ForceProjector || b.block instanceof mindustry.world.blocks.units.RepairTurret || b.block instanceof mindustry.world.blocks.production.Pump && !(b.block instanceof mindustry.world.blocks.production.Fracker) || b.block.outputsPower));
        double served = 0; int full = 0;
        Yard.calls = 0; callTicks.clear();
        LongSeq times = new LongSeq();
        int told = 0, off = 0, most = 0; String what = "";
        for(int i = 0; i < 60 * secs * 3; i++){
            if(i % 120 == 0) for(Building b : all) if(b.isValid() && b.block.consPower != null && b.items != null && !(b instanceof mindustry.world.blocks.storage.StorageBlock.StorageBuild)) for(Item it : content.items()) if(b.block.itemFilter[it.id]) b.items.set(it, Math.max(b.items.get(it), b.block.itemCapacity / 2));
            //reactors that need power themselves are fuelled and cooled, and go out by themselves when the grid is weak
            if(i % 30 == 0) for(Building b : all) if(b.isValid() && self(b)){
                for(Liquid q : content.liquids()) if(b.block.liquidFilter[q.id]) b.liquids.set(q, b.block.liquidCapacity);
                if(i < 60 * 20 && b instanceof ImpactReactor.ImpactReactorBuild r2) r2.warmup = 1f;
            }
            //first a third with what is there, then most generators stop, then all run again
            for(Building b : all) if(b.isValid() && b instanceof PowerGenerator.GeneratorBuild g && (forced || !self(b))) g.productionEfficiency = i < 60 * secs || i > 120 * secs ? 1f : (b.tile.x * 31 + b.tile.y * 17) % 3 == 0 ? 1f : 0f;
            if(i == 60 * secs) for(Building b : all) if(b.isValid() && b.block.consPower != null && b.block.consPower.buffered) b.power.status = Math.min(b.power.status, 0.5f);
            long t = Peek.sum;
            Rig.tick(); Peek.tick(); Me.tick();
            if(Peek.sum - t > 15_000) times.add(Peek.sum - t);
            if(i >= 60 * secs && i < 120 * secs && must.any()){
                float q = 0;
                for(Building b : must) if(b.isValid()) q += Math.min(1f, b.power.status);
                served += q / must.size;
                if(q / must.size >= 0.98f) full++;
            }
            if(v && i % 300 == 0){ float q = 0; for(Building b : must) if(b.isValid()) q += Math.min(1f, b.power.status); System.out.println("    " + i / 60 + "s must " + (int)(q * 100 / must.size) + "%  " + shed.line() + "   first of all: made " + (int)(must.first().power.graph.getLastScaledPowerIn() * 60) + " need " + (int)(must.first().power.graph.getLastScaledPowerOut() * 60)); }
            if(v && mode != null && Yard.calls != seen){
                seen = Yard.calls;
                ObjectIntMap<PowerGraph> n = new ObjectIntMap<>();
                for(Building b : must) if(b.isValid()) n.increment(b.power.graph);
                StringBuilder q = new StringBuilder("    t" + (long)state.tick + " settings " + Yard.calls + " protected by grid:");
                for(var e : n) if(e.value > 8) q.append(" ").append(e.value).append("(").append(e.key.all.size).append(" big, made ").append((int)(e.key.getLastScaledPowerIn() * 60)).append(" need ").append((int)(e.key.getLastScaledPowerOut() * 60)).append(" sat ").append((int)(e.key.getSatisfaction() * 100)).append("%)");
                System.out.println(q);
            }
            if(told() != null){ told++; what = told().what; }
        }
        float share = must.isEmpty() ? 0 : (float)(served / (60 * secs)) * 100;
        if(mode == null){
            if(must.isEmpty()) System.out.println(name + "  nothing in this base needs protection by power");
            last = share;
            lastFull = full / 60;
            return must.isEmpty() ? -1 : share;
        }
        String mid = shed.line();
        int n = calls, peak = peak(360);
        Peek.stop(shed);
        int back = 0;
        while(back < 60 * 60 && !before.equals(wires(us))){ Rig.tick(); back++; }
        TreeSet<String> now = wires(us), lost = new TreeSet<>(before), extra = new TreeSet<>(now);
        lost.removeAll(now); extra.removeAll(before);
        times.sort();
        long sum = 0; for(int i = 0; i < times.size; i++) sum += times.get(i);
        System.out.printf("%-34s power of the %d protected while two thirds of the generators are out: %.1f%% -> %.1f%%, fully served %d s -> %d s of %d%n", name, must.size, last, share, lastFull, full / 60, secs);
        System.out.printf("   %-34s %4dx%-4d %5d buildings %4d nodes %4d consumers %4d grids | settings %3d (peak %d/6s) told %d s | wiring %s | run mean %.2f ms worst %.1f ms, over 6 ms: %d %s | errors %d | %s%n", name.length() > 34 ? name.substring(0, 34) : name, world.width(), world.height(), all.size, nodes, uses, graphs.size, n, peak, told / 60, lost.isEmpty() && extra.isEmpty() ? "as before after " + back / 60 + " s" : "MISSING " + lost.size() + " NEW " + extra.size(), times.size == 0 ? 0 : sum / 1e6 / (secs * 6), times.size == 0 ? 0 : times.peek() / 1e6, times.size == 0 ? 0 : count(times, 6_000_000), Peek.slow, Peek.errors() % 100, what.isEmpty() ? mid : what);
        if(v) System.out.println(Peek.diary(60));
        return share;
    }

    static int count(LongSeq l, long over){ int n = 0; for(int i = 0; i < l.size; i++) if(l.get(i) > over) n++; return n; }
}
