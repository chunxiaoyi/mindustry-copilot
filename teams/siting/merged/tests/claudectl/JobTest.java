package claudectl;
import arc.math.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.world.*;
import java.io.*;
import static mindustry.Vars.*;
/** The whole order from the text to the verdict, with a builder that loses things on the way. JobTest [runs] [seed] [folder] */
public class JobTest{
    static Rand r;

    static String say(String line){
        Ctl.Batch b = new Ctl.Batch("");
        try{
            Cmd.run(b, line);
            //the answer is worked out over several frames
            while(b.blocker != null && !b.blocker.get());
            if(b.failed) return b.out.toString().trim().replaceFirst("(?s)^✗ .*?\n\\s*", "ERROR ");
        }catch(CmdError e){
            return "ERROR " + e.getMessage();
        }
        return b.out.toString().trim();
    }

    /** Builds what is queued, a few pieces a second, and lets the jobs look on. */
    static int work(boolean trouble, int max){
        int s = 0, broke = 0;
        for(; s < max * 2 && Plant.busy(); s++){
            for(int k = 0; k < 6 && Pilot.waiting.any(); k++){
                BuildPlan p = Pilot.waiting.remove(0);
                //some orders get lost on the way
                if(trouble && r.chance(0.04)) continue;
                Lab.build(Seq.with(p));
            }
            if(trouble && s > 6 && broke < 4 && r.chance(0.05)){
                Seq<BuildPlan> l = Plant.jobs.peek().plans.select(p -> world.build(p.x, p.y) != null && world.build(p.x, p.y).block == p.block);
                if(l.any()){
                    BuildPlan p = l.random();
                    world.tile(p.x, p.y).setNet(Blocks.air);
                    broke++;
                }
            }
            Lab.run(0.5f);
            for(int k = 0; k < 31; k++) Plant.tick();
        }
        return s / 2;
    }

    public static void main(String[] a) throws Exception{
        int runs = a.length > 0 ? Integer.parseInt(a[0]) : 8, good = 0;
        long seed = a.length > 1 ? Long.parseLong(a[1]) : 1;
        for(int i = 0; i < runs; i++){
            if(Integer.getInteger("only", i) != i) continue;
            r = Batch.rand = new Rand(seed * 1000 + i);
            for(int k = 0; k < 5; k++) r.nextInt();
            Lab.boot();
            Lab.load(Batch.mapNames[r.nextInt(Batch.mapNames.length)]);
            Plant.reset();
            Seq<Schematic> prints = a.length > 2 && a[2].equals("air") ? Prints.air() : Prints.all();
            if(a.length > 2 && !a[2].equals("air")) for(File f : new File(a[2]).listFiles()) if(f.getName().endsWith(".msch")) prints.add(Schematics.read(new FileInputStream(f)));
            Schematic print = prints.get(r.nextInt(prints.size));
            schematics.all().clear();
            schematics.all().add(print);
            String opts = (Batch.scene() + " " + Batch.supplies(print)).trim();
            String look = say("?plant " + print.name() + " " + opts), go = say("plant " + print.name() + " " + opts);
            System.out.println("==== " + state.map.plainName() + " " + print.name() + " " + opts);
            if(i == Integer.getInteger("only", 0)) System.out.println(look + "\n--");
            if(go.startsWith("ERROR")){
                System.out.println(go.split("\n")[Math.min(1, go.split("\n").length - 1)]);
                continue;
            }
            if(i == Integer.getInteger("only", 0)) System.out.println(go);
            int s = work(i % 2 == 1 && !Boolean.getBoolean("calm"), 500);
            String t = say("plant status");
            System.out.println((i % 2 == 1 ? "with losses, " : "") + s + " s: " + t);
            if(t.contains("✓")) good++;
        }
        System.out.println("plants that ran in the end: " + good + " of " + runs);

        //water and shells for what stands already
        Lab.load("serpulo/littoralShipyard");
        Plant.reset();
        Lab.build(Seq.with(new BuildPlan(446, 307, 0, Blocks.vault)));
        int n = 0;
        for(int x = 462; x < 480 && n < 5; x += 5) for(int y = 292; y < 300 && n < 5; y += 5) if(Build.validPlace(Blocks.ripple, player.team(), x, y, 0)){
            Lab.build(Seq.with(new BuildPlan(x, y, 0, Blocks.ripple)));
            n++;
        }
        Lab.fill();
        for(String c : new String[]{"?ammo ripple", "ammo ripple", "plant status"}) System.out.println("> " + c + "\n" + say(c));
        System.out.println(work(false, 200) + " s: " + say("plant status"));
        System.out.println("> ammo ripple again\n" + say("ammo ripple"));
        n = 0;
        for(Tile t : world.tiles) if(n < 6 && t.drop() == Items.titanium && t.within(player.team().core(), 500) && Build.validPlace(Blocks.pneumaticDrill, player.team(), t.x, t.y, 0)){
            Lab.build(Seq.with(new BuildPlan(t.x, t.y, 0, Blocks.pneumaticDrill)));
            n++;
        }
        for(String c : new String[]{"?water pneumatic-drill", "water pneumatic-drill"}) System.out.println("> " + c + "\n" + say(c));
        System.out.println(work(false, 200) + " s: " + say("plant status"));
        System.exit(0);
    }
}
