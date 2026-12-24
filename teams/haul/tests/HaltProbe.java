package claudectl;

import arc.struct.*;
import mindustry.ai.types.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.defense.turrets.Turret.*;
import mindustry.world.blocks.logic.*;
import mindustry.world.blocks.logic.LogicBlock.*;

import static mindustry.Vars.*;

/** Switching the carriers off and on again: what the processor, the cargo and other people's things do. */
class HaltProbe extends Game{
    static HaulAuto auto;
    static LogicBuild cpu;
    static TurretBuild gun;
    static Seq<Unit> l = new Seq<>();

    /** the real thing from the start: the board asks for a processor, we put it up as our own unit would, and it runs */
    static void start(int n, boolean burn) throws Exception{
        fresh();
        state.rules.coreIncinerates = burn;
        Auto.on = true;
        auto = new HaulAuto();
        l.clear();
        gun = (TurretBuild)put(Blocks.duo, 30, 26, 0);
        for(int k = 0; k < n; k++) l.add(UnitTypes.flare.spawn(us, home.x + 24 + k * 8, home.y));
        cpu = null;
        for(int s = 0; s < 40 && cpu == null; s++){
            auto.run(Auto.board);
            for(Board.Need q : Auto.board.all(Board.Kind.BUILD)){
                var p = q.plans.first();
                world.tile(p.x, p.y).setBlock(p.block, us, 0);
                cpu = (LogicBuild)world.build(p.x, p.y);
                cpu.lastAccessed = player.coloredName();
            }
            ticks(60);
        }
        require(cpu != null, "no processor asked for: " + auto.line());
        run(20);
    }

    static void run(int secs){
        for(int s = 0; s < secs; s++){
            auto.run(Auto.board);
            ticks(60);
        }
    }

    static int bound(){
        return l.count(u -> u.controller() instanceof LogicAI a && a.controller == cpu);
    }

    static int laden(){
        return l.count(u -> u.stack.amount > 0);
    }

    static void drain(){
        gun.ammo.clear();
        gun.totalAmmo = 0;
    }

    static int processors(){
        int n = 0;
        for(Building b : us.data().buildings) if(b instanceof LogicBuild) n++;
        return n;
    }

    static void all() throws Exception{
        for(boolean burn : new boolean[]{true, false}) for(String how : new String[]{"stop", "twice", "reset", "leave", "lent"}){
            start(3, burn);
            check("works-" + how, true, gun.totalAmmo > 0 && Haul.ours(cpu), "ammo=" + gun.totalAmmo + ", " + auto.line());
            //caught with something on board
            int wait = 0;
            drain();
            while(laden() == 0 && wait++ < 1200) ticks(1);
            int had = laden(), stock = 0, now = 0;
            for(Item i : content.items()) stock += home.items.get(i);
            for(Unit u : l) stock += u.stack.amount;
            switch(how){
                case "stop" -> auto.stop();
                case "twice" -> {
                    auto.stop();
                    auto.stop();
                    ticks(30);
                    auto.stop();
                }
                case "reset" -> auto.reset();
                case "leave" -> auto.leave();
                case "lent" -> auto.stop();
            }
            drain();
            ticks(1500);
            for(Item i : content.items()) now += home.items.get(i);
            for(Unit u : l) now += u.stack.amount;
            boolean on = how.equals("leave");
            check(how + (burn ? "-burn" : ""), on, on ? gun.totalAmmo > 0 && Haul.ours(cpu) : gun.totalAmmo == 0 && bound() == 0 && laden() == 0 && now == stock,
                "laden then " + had + " now " + laden() + ", bound " + bound() + ", ammo " + gun.totalAmmo + ", items " + stock + "/" + now + ", all alive " + l.count(Unit::isValid));
            if(how.equals("stop") || how.equals("twice")){
                run(25);
                check(how + "-again" + (burn ? "-burn" : ""), true, gun.totalAmmo > 0 && processors() == 1, "ammo " + gun.totalAmmo + ", processors " + processors() + ", " + auto.line());
            }
        }

        //somebody wrote something else into it while it was off, or before we switched it off
        for(boolean before : new boolean[]{true, false}){
            start(2, true);
            if(!before){
                auto.stop();
                ticks(60);
            }
            cpu.updateCode("print \"friend\"\nend");
            String his = cpu.code;
            if(before) auto.stop();
            ticks(120);
            boolean kept = cpu.code.equals(his);
            run(15);
            check(before ? "his-before" : "his-while-off", false, kept && cpu.code.equals(his), "kept " + kept + ", after going on " + cpu.code.equals(his));
        }

        //another map in between: nothing is written to what stands at the same place there
        start(2, true);
        HaulAuto was = auto;
        int x = cpu.tileX(), y = cpu.tileY();
        fresh();
        LogicBuild other = (LogicBuild)put(Blocks.microProcessor, x, y, 0);
        other.updateCode("print \"other world\"\nend");
        was.reset();
        was.stop();
        ticks(60);
        check("other-map", false, other.code.contains("other world"), other.code.replace('\n', '|'));

        //the round that is under way when somebody switches it off doesn't start the processor again
        start(2, true);
        TurretBuild more = (TurretBuild)put(Blocks.hail, 50, 26, 0);
        Haul.Manager[] m = {null};
        var f = HaulAuto.class.getDeclaredField("man");
        f.setAccessible(true);
        m[0] = (Haul.Manager)f.get(auto);
        Slice.start(() -> {
            for(int k = 0; k < 6; k++) m[0].tick();
        });
        int bites = 0;
        while(Slice.busy() && bites++ < 3) Slice.work(20_000);
        boolean mid = Slice.busy();
        auto.stop();
        while(Slice.busy()) Slice.work(1_000_000);
        ticks(1);
        drain();
        ticks(900);
        check("mid-round", false, gun.totalAmmo == 0 && more.totalAmmo == 0, "was under way " + mid + ", ammo " + gun.totalAmmo + " and " + more.totalAmmo);
    }
}
