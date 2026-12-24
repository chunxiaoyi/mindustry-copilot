package claudectl;

import arc.struct.*;

/** Test helper: explains the search for a place. Not part of the mod. */
public class Why{
    /** what stands in the way of a water turret here */
    public static String why(int x, int y){
        StringBuilder s = new StringBuilder();
        for(String n : new String[]{"wave", "tsunami", "mechanical-pump", "conduit", "bridge-conduit", "water-extractor"}){
            var b = mindustry.Vars.content.block(n);
            s.append(n).append(" ").append(Plan.available(b)).append(" cost ").append(Plan.costText(Seq.with(new mindustry.entities.units.BuildPlan(0, 0, 0, b)))).append("; ");
        }
        IntSeq t = new IntSeq(); FloatSeq f = new FloatSeq(); int w = mindustry.Vars.world.width();
        for(int dx = -5; dx <= 5; dx++) for(int dy = -5; dy <= 5; dy++){ t.add(x + dx + (y + dy) * w); f.add(1f); }
        var p = Hose.best(t, f, mindustry.Vars.player.unit(), null, 1f, 0f, 1f);
        s.append("\n  hurry ").append(p == null ? "none, fits " + Hose.fits : p.block + "@" + p.x + "," + p.y + " " + p.secs + "s covers " + p.covers + " " + p.plans.map(q -> q.block.name + "@" + q.x + "," + q.y));
        p = Hose.best(t, f, null, null, 0.15f, 1e9f, 1f);
        s.append("\n  calm ").append(p == null ? "none, fits " + Hose.fits : p.block + "@" + p.x + "," + p.y + " covers " + p.covers + " " + p.plans.map(q -> q.block.name + "@" + q.x + "," + q.y));
        s.append("\n  ").append(Hose.why).append("; grids:");
        ObjectSet<Object> seen = new ObjectSet<>();
        for(var b : mindustry.Vars.player.team().data().buildings) if(b.block instanceof mindustry.world.blocks.power.PowerNode n && b.within(x * 8f, y * 8f, 45 * 8f) && seen.add(b.power.graph)) s.append(" [made ").append(b.power.graph.getPowerProduced()).append(" needed ").append(b.power.graph.getPowerNeeded()).append(" stored ").append(b.power.graph.getBatteryStored()).append("]");
        int free = 0, all = 0;
        for(var b : mindustry.Vars.player.team().data().buildings) if(b.block instanceof mindustry.world.blocks.power.PowerNode n && b.within(x * 8f, y * 8f, 45 * 8f)){ all++; if(b.power.links.size < n.maxNodes) free++; }
        s.append(" nodes ").append(all).append(" with a free link ").append(free);
        return s.toString();
    }
}
