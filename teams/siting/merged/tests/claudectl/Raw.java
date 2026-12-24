package claudectl;
import arc.math.geom.*;
import arc.struct.*;
import java.io.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** Raw <file.msch> [yard]: what a blueprint can do at best, with endless sources right at its ends and voids at the way out. */
public class Raw{
    public static void main(String[] a) throws Exception{
        Kit.lab = true;
        Lab.load("default/fork");
        for(int x = 60; x < 140; x++) for(int y = 60; y < 120; y++){ var t = world.tile(x, y); t.setFloor(Blocks.stone.asFloor()); t.setOverlay(Blocks.air); t.setBlock(Blocks.air); }
        Print p = Print.of(Schematics.read(new FileInputStream(a[0])), 0);
        Grid g = new Grid();
        Seq<BuildPlan> all = p.at(90, 90, true);
        g.add(all);
        boolean yard = a.length > 1;
        Seq<BuildPlan> put = new Seq<>();
        for(Port q : p.in){
            Port m = p.move(q, 90, 90);
            if(yard && q.yards.any()) m.widen(g, q.rate, new Seq<>());
            if(m.liquid != null) put.add(new BuildPlan(m.ends.first().x, m.ends.first().y, 0, Blocks.liquidSource, m.liquid));
            else for(Port.End e : m.ends) if(!put.contains(b -> b.x == e.x && b.y == e.y)) put.add(new BuildPlan(e.x, e.y, 0, Blocks.itemSource, m.item));
        }
        Item made = null;
        for(Port q : p.out) if(q.item != null){
            made = q.item;
            Port m = p.move(q, 90, 90);
            if(yard && q.yards.any()) m.widen(g, q.rate, new Seq<>());
            for(Port.End e : m.ends) if(!put.contains(b -> b.x == e.x && b.y == e.y)) put.add(new BuildPlan(e.x, e.y, 0, Blocks.vault.size == 3 ? Blocks.container.size == 2 ? Blocks.itemVoid : Blocks.itemVoid : Blocks.itemVoid));
        }
        Kit.power(g, new Seq<>(g.plans), 1, new ObjectMap<>());
        Lab.build(g.plans.select(b -> !Plant.helper(b.block))).each(System.out::println);
        Lab.put(g.plans.select(b -> Plant.helper(b.block)));
        Lab.put(put);
        Lab.run(20);
        ObjectFloatMap<Building> prog = new ObjectFloatMap<>();
        float sum = 0;
        int n = 0;
        for(int k = 0; k < 60 * 60; k++){
            Lab.run(1f / 60f);
            for(BuildPlan b : g.plans) if(world.build(b.x, b.y) instanceof mindustry.world.blocks.production.GenericCrafter.GenericCrafterBuild c){
                sum += c.progress < prog.get(c, 0f) ? 1 : 0;
                prog.put(c, c.progress);
            }
        }
        for(BuildPlan b : g.plans) if(b.block instanceof mindustry.world.blocks.production.GenericCrafter c){ n = c.outputItem.amount; }
        System.out.println(p.name + (yard ? " with yards" : "") + ": " + sum * n + " a minute of at most " + p.out.sumf(q -> q.item != null ? q.rate * 60 : 0));
        for(BuildPlan b : g.plans) if(world.build(b.x, b.y) != null && Watch.works(world.build(b.x, b.y))) System.out.print(b.block.name + "@" + (b.x - 90) + "," + (b.y - 90) + " " + world.build(b.x, b.y).items + " ");
        System.out.println(Lab.draw(85, 85, 110, 105, null));
        System.exit(0);
    }
}
