import arc.files.*;
import arc.*;
import arc.util.*;
import claudectl.trial.*;
import claudectl.trial.Scenario.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.io.*;

import java.util.*;

import static mindustry.Vars.*;

/** How fast the sandbox is and how close its cut-out stays to the world it was cut from. args: map.msav seconds size [warm-up seconds] */
public class Bench{
    public static void main(String[] a) throws Exception{
        Probe0.boot();
        Trial trial = new Trial();
        long t = System.nanoTime();
        trial.warm().get();
        System.out.printf("child: boot %.0f ms inside, %.0f ms seen from here%n", trial.bootMs, trial.startMs);
        int secs = Integer.parseInt(a[1]), size = Integer.parseInt(a[2]);
        Scenario s = new Scenario();
        s.width = 100; s.height = 60;
        s.builds.add(new Put("core-shard", 60, 30, 0, "sharded", null, null, (byte)0, null));
        s.core = Map.of("copper", 200, "lead", 200, "graphite", 100);
        for(int x = 30; x < 59; x++) s.builds.add(new Put("conveyor", x, 30, 0, "sharded", null, null, (byte)0, null));
        s.crew.add(new Crew("nova", "sharded", 44 * 8, 26 * 8, 0, null, 0, "hands"));
        s.events.add(Act.of(0, "feed", null, 28, 30, 0, -1));
        s.events.add(Act.of(0, "wire", 28, 30));
        s.builds.add(new Put("kiln", 28, 30, 0, "sharded", null, null, (byte)0, null));
        s.probes.add(new Probe("core", "metaglass", 0, 0));
        s.horizon = secs * 60;
        s.budgetMs = 30000;
        for(int i = 0; i < 6; i++) s.options.add(new Option("o" + i, i % 2 == 0 ? List.of() : List.of(Act.of(3, "build", "kiln", 28, 33, 0, 0)), false));
        for(int k = 0; k < 3; k++){
            Result r = trial.run(s);
            if(r == null || r.error != null){ System.out.println(trial.lastError + (r == null ? "" : r.error)); return; }
            StringBuilder b = new StringBuilder("small 100x60, " + secs + " s of game: whole " + r.ms + " ms, round trip " + trial.lastMs + " ms, options");
            for(Run q : r.runs) b.append(" ").append(q.error != null ? q.error : q.ms + "ms=" + q.end(0));
            System.out.println(b);
        }
        // a real base
        Fi f = new Fi(a[0]);
        logic.reset(); SaveIO.load(f); logic.play(); state.rules.canGameOver = false;
        int warm = a.length > 3 ? Integer.parseInt(a[3]) : 0;
        for(int i = 0; i < warm * 60; i++){ asyncCore.begin(); logic.update(); asyncCore.end(); }
        Team team = state.rules.attackMode ? state.rules.waveTeam : state.rules.defaultTeam;
        if(team.core() == null) for(var d : state.teams.present) if(d.hasCore()) team = d.team;
        for(var d : state.teams.present) if(d.hasCore() && d.buildings.size > team.data().buildings.size) team = d.team;
        Building core = team.core();
        int half = size / 2, cx = core.tileX(), cy = core.tileY();
        t = System.nanoTime();
        Scenario c = Cutout.of(cx - half, cy - half, cx + half - 1, cy + half - 1, team, null);
        float cut = (System.nanoTime() - t) / 1e6f;
        c.horizon = secs * 60; c.budgetMs = 50000;
        List<String> items = new ArrayList<>();
        content.items().each(i -> { if(items.size() < 16){ items.add(i.name); c.probes.add(new Probe("core", i.name, 0, 0)); } });
        c.options.add(new Option("a", List.of(), false)); c.options.add(new Option("b", List.of(), false));
        Result r = trial.run(c);
        if(r == null || r.error != null){ System.out.println(trial.lastError + (r == null ? "" : r.error)); return; }
        for(Run q : r.runs) if(q.error != null) System.out.println(q.error);
        System.out.printf("%s %dx%d of %dx%d: %d buildings, %d units, cutting %.1f ms, round trip %.0f ms, per option %.0f / %.0f ms = %.2f ms per second of game%n", f.name(), c.width, c.height, world.width(), world.height(), c.builds.size(), c.crew.size(), cut, trial.lastMs, r.runs.get(0).ms, r.runs.get(1).ms, r.runs.get(1).ms / secs);
        StringBuilder b = new StringBuilder("  stock at the start / after in the sandbox / after in the whole world:");
        int[] start = new int[items.size()];
        for(int i = 0; i < items.size(); i++) start[i] = core.items.get(content.item(items.get(i)));
        for(int i = 0; i < secs * 60; i++){ asyncCore.begin(); logic.update(); asyncCore.end(); }
        for(int i = 0; i < items.size(); i++) if(start[i] != r.runs.get(0).end(i) || start[i] != core.items.get(content.item(items.get(i)))) b.append(" ").append(items.get(i)).append(" ").append(start[i]).append("/").append(r.runs.get(0).end(i)).append("/").append(core.items.get(content.item(items.get(i))));
        System.out.println(b);
        trial.close();
        System.exit(0);
    }
}
