package claudectl;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import static mindustry.Vars.*;
/** Corner cases: walls behind a closed row, little stock, a store beside, a turret for another line beside. */
public class AmmoEdge{
    static Seq<BuildPlan> l;
    static void base(){ Lab.load("serpulo/littoralShipyard"); AmmoTest.vault(); l = new Seq<>(); }
    static void go(String name, Seq<Shells.Result> r, boolean draw){
        Seq<String> no = Lab.build(l);
        for(var q : r) no.addAll(Lab.build(q.plans));
        Lab.run(90);
        Seq<String> s = new Seq<>();
        for(BuildPlan p : l) if(world.build(p.x, p.y) instanceof ItemTurret.ItemTurretBuild t) s.add(p.block.name + " " + t.totalAmmo + "/" + ((ItemTurret)t.block).maxAmmo + (t.ammo.any() ? " " + t.ammo.toString("+", e -> ((ItemTurret.ItemEntry)e).item.name) : ""));
        System.out.println("== " + name + "\n" + r.toString("\n", q -> q + " notes " + q.notes + " problems " + q.problems) + "\n" + s + " refused " + no);
        if(draw){ int x0 = 999, y0 = 999, x1 = 0, y1 = 0; for(BuildPlan p : l){ x0 = Math.min(x0, p.x - 6); y0 = Math.min(y0, p.y - 5); x1 = Math.max(x1, p.x + 6); y1 = Math.max(y1, p.y + 5);} System.out.println(Lab.draw(x0, y0, x1, y1, null)); }
    }
    public static void main(String[] a){
        base();
        //eight guns in a closed row, walls on three sides
        Seq<BuildPlan> walls = new Seq<>();
        for(int x = 0; x < 8; x++){ l.add(new BuildPlan(465 + x, 312, 0, Blocks.hail)); walls.add(new BuildPlan(465 + x, 311, 0, Blocks.titaniumWall)); }
        walls.add(new BuildPlan(464, 312, 0, Blocks.titaniumWall)); walls.add(new BuildPlan(473, 312, 0, Blocks.titaniumWall)); walls.add(new BuildPlan(464, 311, 0, Blocks.titaniumWall)); walls.add(new BuildPlan(473, 311, 0, Blocks.titaniumWall));
        Lab.build(walls);
        go("closed row, open on one side", Shells.turrets(new Grid(), l, null, null, false), true);
        base();
        var c = player.team().core();
        for(Item i : content.items()) c.items.set(i, 0);
        c.items.set(Items.graphite, 600); c.items.set(Items.silicon, 150); c.items.set(Items.metaglass, 90); c.items.set(Items.copper, 3000);
        l.add(new BuildPlan(465, 312, 0, Blocks.ripple), new BuildPlan(470, 312, 0, Blocks.cyclone), new BuildPlan(475, 312, 0, Blocks.duo), new BuildPlan(478, 312, 0, Blocks.wave));
        go("little in the core", Shells.turrets(new Grid(), l, null, null, false), false);
        base();
        l.add(new BuildPlan(465, 312, 0, Blocks.ripple), new BuildPlan(468, 312, 0, Blocks.fuse), new BuildPlan(471, 312, 0, Blocks.ripple), new BuildPlan(474, 312, 0, Blocks.cyclone));
        go("two kinds side by side", Shells.turrets(new Grid(), l, null, null, false), true);
        base();
        //a container and a factory that also take graphite stand right beside
        Lab.build(Seq.with(new BuildPlan(467, 314, 0, Blocks.container), new BuildPlan(470, 314, 0, Blocks.plastaniumCompressor), new BuildPlan(467, 310, 0, Blocks.kiln)));
        l.add(new BuildPlan(467, 312, 0, Blocks.salvo), new BuildPlan(470, 312, 0, Blocks.salvo), new BuildPlan(473, 312, 0, Blocks.salvo));
        go("a container beside", Shells.turrets(new Grid(), l, Items.graphite, null, false), true);
        System.out.println("container holds " + world.build(467, 314).items);
        base();
        go("nothing takes it", Shells.turrets(new Grid(), l.add(new BuildPlan(467, 312, 0, Blocks.salvo)), Items.metaglass, null, false), false);
        //machines instead of turrets
        base();
        for(int i = 0; i < 6; i++) l.add(new BuildPlan(465 + i * 3, 306, 0, Blocks.graphitePress));
        var r = Shells.spread(new Grid(), Items.coal, l, Ends.source(new Grid(), Items.coal, null, false));
        go("six presses", Seq.with(r), true);
        for(BuildPlan p : l) System.out.print(world.build(p.x, p.y).items + " ");
        System.exit(0);
    }
}
