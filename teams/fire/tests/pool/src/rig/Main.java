package rig;

import arc.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.ai.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.game.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** key=value ...: seeds, secs, waves (none|six), at (second the waves appear, -1 = before), polys, megas, ignite (tiles), hold (1 = nobody rebuilds while it burns), v=1 */
public class Main{
    static int lost; static float[] cost = {0};
    static boolean counting;
    static ObjectMap<String, String> arg = new ObjectMap<>();
    static int n(String k, int d){ return arg.containsKey(k) ? Integer.parseInt(arg.get(k)) : d; }

    static int fires(){
        int[] n = {0};
        Groups.all.each(e -> { if(e instanceof Fire) n[0]++; });
        return n[0];
    }

    public static void main(String[] a) throws Exception{
        for(String s : a) arg.put(s.substring(0, s.indexOf('=')), s.substring(s.indexOf('=') + 1));
        Rig.boot("/tmp/rig-" + ProcessHandle.current().pid());
        Events.on(BlockDestroyEvent.class, e -> {
            if(!counting) return;
            lost++;
            for(ItemStack s : e.tile.block().requirements) cost[0] += s.amount;
        });
        int seeds = n("seeds", 5);
        IntSeq outs = new IntSeq(), losses = new IntSeq(), burns = new IntSeq(), alive = new IntSeq();
        for(int s = 0; s < seeds; s++) run(1000 + s, outs, losses, burns, alive);
        System.out.println(String.join(" ", a) + "\n   out(s) " + st(outs) + " | lost " + st(losses) + " | fire-seconds " + st(burns) + " | standing% " + st(alive));
        System.exit(0);
    }
    static String st(IntSeq l){ l.sort(); return "median " + l.get(l.size / 2) + " (" + l.first() + ".." + l.peek() + ")"; }

    static void run(long seed, IntSeq outs, IntSeq losses, IntSeq burns, IntSeq aliveL){
        Rig.blank(150, 150, Blocks.darksandTaintedWater, seed);
        int ox = 60, oy = 60, secs = n("secs", 300);
        Building core = Rig.put(Blocks.coreFoundation, 60 + n("core", 50), 40, 0);
        Rig.play();
        for(var i : content.items()) core.items.set(i, 9000);
        Seq<Building> plant = Plant.build(ox, oy);
        int full = plant.size;
        Seq<Unit> builders = new Seq<>();
        for(int i = 0; i < n("polys", 0) + n("megas", 0); i++){
            Unit u = (i < n("polys", 0) ? UnitTypes.poly : UnitTypes.mega).create(Team.sharded);
            u.set(core.x + Mathf.range(30f), core.y + Mathf.range(30f)); u.add();
            ((CommandAI)u.controller()).command(UnitCommand.rebuildCommand);
            builders.add(u);
        }
        String w = arg.get("waves", "none"); int at = n("at", -1);
        if(!w.equals("none") && at < 0) waves(ox, oy, w);
        counting = false;
        for(int i = 0; i < 2400; i++) Rig.tick();
        lost = 0; counting = true;
        int k = n("ignite", 2);
        for(int i = 0; i < k; i++) Fires.create(world.tile(ox + 7 + Mathf.random(i / 2), oy + 6 + Mathf.random(1 + i / 2)));
        int out = -1, burn = 0; StringBuilder line = new StringBuilder();
        boolean held = false; int quiet = 0;
        for(int i = 0; i < secs * 60; i++){
            if(at >= 0 && i == at * 60 && !w.equals("none")) waves(ox, oy, w);
            Rig.tick();
            if(i % 30 == 0){
                int f = fires();
                if(n("hold", 0) == 1){
                    quiet = f > 0 ? 0 : quiet + 1;
                    boolean want = f > 0 || quiet < 4;
                    if(want != held){
                        held = want;
                        for(Unit u : builders) if(u.isValid()) ((CommandAI)u.controller()).command(held ? UnitCommand.assistCommand : UnitCommand.rebuildCommand);
                    }
                }
                if(i % 60 == 0){
                    burn += f;
                    if(f > 0) out = -1; else if(out < 0) out = i / 60;
                    if(n("v", 0) == 1 && i % 600 == 0) line.append(" ").append(i / 60).append("s:").append(f).append("/").append(lost);
                }
            }
        }
        int alive = 0;
        for(Building b : plant){ Building n = world.build(b.tile.x, b.tile.y); if(n != null && n.block == b.block) alive++; }
        outs.add(out < 0 ? 9999 : out); losses.add(lost); burns.add(burn); aliveL.add(alive * 100 / full);
        if(n("v", 0) == 1) System.out.println("  seed " + seed + " out " + out + " lost " + lost + line);
    }

    static void waves(int ox, int oy, String which){
        for(int[] w : Plant.waves){
            int x = w[0] - 404 + ox, y = w[1] - 350 + oy;
            Rig.put(Blocks.wave, x, y, 0);
            boolean side = w[0] == 402;
            int px = w[0] == 422 ? x + 2 : side ? x - 1 : x;
            if(w[1] == 347){ Rig.put(Blocks.mechanicalPump, x, y - 1, 0); Rig.put(Blocks.mechanicalPump, x + 1, y - 1, 0); }
            else{ Rig.put(Blocks.mechanicalPump, px, y, 0); Rig.put(Blocks.mechanicalPump, px, y + 1, 0); }
        }
    }
}
