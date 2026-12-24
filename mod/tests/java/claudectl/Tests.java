package claudectl;

import arc.math.geom.*;
import arc.struct.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.storage.*;

import static mindustry.Vars.*;

/** Only in test builds (TEST=1 build.sh): plays a team mate and looks at what the algorithms do about it. Driven by guard.py. */
public class Tests{
    static Player friend;
    static int x0, y0;
    static Pilot.Errand errand;
    static Seq<Unit> units = new Seq<>();

    private static Unit mate(){
        if(friend == null || friend.dead()){
            friend = Player.create();
            friend.name = "friend";
            friend.team(player.team());
            Unit u = UnitTypes.alpha.spawn(player.team(), player.team().core().x + 80, player.team().core().y + 80);
            friend.unit(u);
        }
        return friend.unit();
    }

    /** a free place of this size near the core */
    private static void place(int w, int h){
        Building c = player.team().core();
        for(int r = 6; r < 60; r++) for(int dx = -r; dx <= r; dx++) for(int dy = -r; dy <= r; dy++){
            if(Math.max(Math.abs(dx), Math.abs(dy)) != r) continue;
            int x = c.tile.x + dx, y = c.tile.y + dy;
            boolean ok = true;
            for(int i = -1; i <= w && ok; i++) for(int j = -1; j <= h && ok; j++){
                Tile t = world.tile(x + i, y + j);
                ok = t != null && t.build == null && Build.validPlace(Blocks.conveyor, player.team(), x + i, y + j, 0);
            }
            if(!ok) continue;
            x0 = x;
            y0 = y;
            return;
        }
        throw new CmdError("no room for the test");
    }

    private static void byFriend(Block b, int x, int y, int rot, Object cfg){
        Tile t = world.tile(x, y);
        ConstructBlock.constructFinish(t, b, mate(), (byte)rot, player.team(), cfg);
    }

    private static Building at(int dx, int dy){
        return world.build(x0 + dx, y0 + dy);
    }

    private static Seq<BuildPlan> line(int n, int dy){
        Seq<BuildPlan> l = new Seq<>();
        for(int i = 0; i < n; i++) l.add(new BuildPlan(x0 + i, y0 + dy, 0, Blocks.conveyor));
        return l;
    }

    private static Unit unit(UnitType t, float dx, float dy){
        Unit u = t.spawn(player.team(), player.team().core().x + dx, player.team().core().y + dy);
        units.add(u);
        return u;
    }

    /** As an algorithm would, whose rules are stricter than those for a command. */
    private static Plan.Route routed(){
        Plan.Route[] r = {null};
        Slice.start(() -> r[0] = Plan.route(Blocks.conveyor, x0 + 3, y0 + 4, x0 + 7, y0 + 4, null, null));
        Slice.finish();
        return r[0];
    }

    static int had;

    static String run(String name){
        Board board = Auto.board;
        switch(name){
            case "base" -> {
                //the same plain base on any map: guns in a ring on whatever ground is free, some walls, a few of every kind of unit
                Building c = player.team().core();
                boolean e = state.getPlanet() == Planets.erekir;
                Block[] guns = e ? new Block[]{Blocks.breach, Blocks.disperse, Blocks.breach, Blocks.breach, Blocks.disperse, Blocks.breach, Blocks.breach, Blocks.disperse}
                    : new Block[]{Blocks.salvo, Blocks.hail, Blocks.ripple, Blocks.cyclone, Blocks.duo, Blocks.salvo, Blocks.hail, Blocks.ripple, Blocks.cyclone, Blocks.duo, Blocks.salvo, Blocks.scatter};
                int up = 0;
                for(int i = 0; i < guns.length * 2; i++){
                    Block k = i < guns.length ? guns[i] : e ? Blocks.berylliumWallLarge : Blocks.titaniumWallLarge;
                    float a = 360f * i / guns.length;
                    for(int r = c.block.size + (i < guns.length ? 6 : 13); r < c.block.size + 26; r++){
                        int x = c.tile.x + (int)arc.math.Angles.trnsx(a, r), y = c.tile.y + (int)arc.math.Angles.trnsy(a, r);
                        if(!Build.validPlace(k, player.team(), x, y, 0, false)) continue;
                        world.tile(x, y).setNet(k, player.team(), 0);
                        up++;
                        break;
                    }
                }
                for(Item i : content.items()) if(i.isOnPlanet(state.getPlanet()) && !i.isHidden()) c.items.set(i, Math.min(1500, c.block.itemCapacity / 2));
                String[] l = (e ? "merui 4 stell 6 elude 4 locus 2" : "mono 4 poly 4 mega 2 dagger 8 fortress 3 nova 4 zenith 4 flare 6").split(" ");
                for(int i = 0; i < l.length; i += 2) for(int n = Integer.parseInt(l[i + 1]); n > 0; n--)
                    content.unit(l[i]).spawn(player.team(), c.x + arc.math.Mathf.range(70f), c.y + arc.math.Mathf.range(70f));
                //the first wave soon, then one a minute
                state.wavetime = 60 * 20;
                return "base: " + up + " buildings";
            }
            case "standing" -> {
                float b = 0, u = 0, i = 0;
                CoreBlock.CoreBuild c = player.team().core();
                if(c == null) return "STANDING 0 0 0 0 wave " + state.wave;
                for(Building x : player.team().data().buildings) if(!(x instanceof CoreBlock.CoreBuild) && !(x instanceof ConstructBlock.ConstructBuild)) b += Book.value(x.block);
                for(Unit x : player.team().data().units) if(!x.isPlayer() && !x.spawnedByCore) u += Book.value(x.type);
                for(Item x : content.items()) i += c.items.get(x) * Book.base(x);
                return "STANDING " + (int)b + " " + (int)u + " " + (int)i + " " + (int)(c.healthf() * 100) + " wave " + state.wave;
            }
            case "place" -> {
                place(10, 8);
                return x0 + "," + y0;
            }
            case "order" -> {
                return "order: " + Plan.order(line(6, 0), true, "x", "k");
            }
            case "owned" -> {
                int n = 0;
                for(int i = 0; i < 6; i++) if(Deed.holds(at(i, 0), "x")) n++;
                return n + " held, other name: " + Deed.holds(at(0, 0), "y") + ", empty place: " + Deed.holds(at(0, 3));
            }
            case "remove" -> {
                //0 stays ours; 1 becomes a wall, 2 the same belt again, 3 is turned and turned back
                byFriend(Blocks.copperWall, x0 + 1, y0, 0, null);
                byFriend(Blocks.conveyor, x0 + 2, y0, 0, null);
                for(int r : new int[]{1, 0}) Call.beginPlace(mate(), Blocks.conveyor, player.team(), x0 + 3, y0, r, null);
                for(int i = 0; i < 4; i++){
                    Board.Need n = board.post("x", "cut" + i, Board.Kind.REMOVE, x0 + i, y0, 90, 600, "test cut");
                    n.plans = Seq.with(new BuildPlan(x0 + i, y0));
                }
                return "asked for 4";
            }
            case "race" -> {
                //queued while ours, changed by somebody in the same moment
                String a = Deed.remove(at(4, 0), "x"), b = Deed.remove(at(5, 0), "x");
                byFriend(Blocks.conveyor, x0 + 4, y0, 0, null);
                return "queued: " + a + " " + b;
            }
            case "stands" -> {
                StringBuilder s = new StringBuilder("row:");
                for(int i = 0; i < 6; i++) s.append(' ').append(at(i, 0) == null ? "-" : at(i, 0).block.name + (at(i, 0).block.rotate ? at(i, 0).rotation : ""));
                return s.toString();
            }
            case "hand" -> {
                //a plan put into the queue by hand, and an algorithm that wants the place
                player.unit().plans.clear();
                player.unit().addBuild(new BuildPlan(x0, y0 + 2, 0, Blocks.conveyor));
                String s = Plan.order(Seq.with(new BuildPlan(x0, y0 + 2, 1, Blocks.conveyor)), true, "x", "h");
                return "refused: " + (s != null) + ", still there: " + (player.unit().plans.size == 1 && player.unit().plans.first().rotation == 0);
            }
            case "retract" -> {
                player.unit().plans.clear();
                player.unit().addBuild(new BuildPlan(x0, y0 + 2, 0, Blocks.conveyor));
                Plan.commit(Seq.with(new BuildPlan(x0 + 1, y0 + 2, 0, Blocks.conveyor)), false, "x", "a");
                Plan.commit(Seq.with(new BuildPlan(x0 + 2, y0 + 2, 0, Blocks.conveyor)), false, "x", "b");
                Plan.commit(Seq.with(new BuildPlan(x0 + 3, y0 + 2, 0, Blocks.conveyor)), false, "y", "a");
                int one = Plan.retract("x", "a"), rest = Plan.retract("x", null), left = player.unit().plans.size;
                player.unit().plans.clear();
                return one + " " + rest + ", " + left + " left";
            }
            case "cross" -> {
                //a belt of a friend from bottom to top, ours has to get to the other side without a crossing in it
                for(int j = -1; j <= 7; j++) if(world.build(x0 + 5, y0 + j) == null) byFriend(Blocks.conveyor, x0 + 5, y0 + j, 1, null);
                Plan.Route r = routed();
                boolean touches = r.plans.contains(p -> world.build(p.x, p.y) != null);
                return "over a friend's: " + r.junctions + " crossings, " + r.bridges + " bridges, touches it: " + touches;
            }
            case "crossown" -> {
                for(int j = 2; j <= 6; j++) Deed.take(at(5, j), Auto.who());
                Plan.Route r = routed();
                return "over ours: " + r.junctions + " crossings";
            }
            case "supply" -> {
                byFriend(Blocks.duo, x0 + 8, y0 + 6, 0, null);
                byFriend(Blocks.duo, x0 + 9, y0 + 6, 0, null);
                Pilot.supplies.put(at(9, 6), Seq.with(Items.copper));
                Board.Need n = board.post("x", "ammo", Board.Kind.SUPPLY, x0 + 8, y0 + 6, 90, 1800, "test ammo");
                n.item = Items.graphite;
                return "asked";
            }
            case "supplied" -> {
                var a = (mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild)at(8, 6);
                return "ammo " + a.totalAmmo + ", need gone: " + (board.get("ammo") == null) + ", not a standing supply: " + !Pilot.supplies.containsKey(at(8, 6)) + ", the standing one is still there: " + Pilot.supplies.containsKey(at(9, 6));
            }
            case "bring" -> {
                Pilot.supplies.clear();
                Pilot.jobs.clear();
                Building c = player.team().core();
                int[] p = null;
                for(int r = 45; r < 80 && p == null; r++) for(int a = 0; a < 40 && p == null; a++){
                    int x = c.tile.x + (int)(Math.cos(a) * r), y = c.tile.y + (int)(Math.sin(a) * r);
                    if(Build.validPlace(Blocks.duo, player.team(), x, y, 0)) p = new int[]{x, y};
                }
                byFriend(Blocks.duo, p[0], p[1], 0, null);
                errand = Pilot.bring("b", world.build(p[0], p[1]), Items.graphite, 10);
                had = player.team().core().items.get(Items.graphite);
                return "asked";
            }
            case "calloff" -> {
                String had = player.unit().stack.amount + " " + player.unit().item().name;
                errand.cancel();
                return "called off with " + had + " in the hands";
            }
            case "hands" -> {
                return "over: " + errand.over() + " (" + errand.end + "), hands " + player.unit().stack.amount + ", delivered " + errand.delivered + ", lost " + (had - player.team().core().items.get(Items.graphite) - errand.delivered);
            }
            case "feedline" -> {
                //a drill-like source: a full container with an unloader, a sorter that has to be there, and the way to the core side
                byFriend(Blocks.container, x0 + 1, y0 + 4, 0, null);
                at(1, 4).items.add(Items.sand, 200);
                byFriend(Blocks.unloader, x0 + 3, y0 + 4, 0, Items.sand);
                Seq<BuildPlan> l = new Seq<>();
                for(int i = 4; i < 9; i++) l.add(i == 6 ? new BuildPlan(x0 + i, y0 + 4, 0, Blocks.sorter, Items.sand) : new BuildPlan(x0 + i, y0 + 4, 0, Blocks.conveyor));
                String s = Plan.order(l, true, "x", "feed");
                return "order: " + s + ", held back: " + (Pilot.last.isEmpty() ? 0 : Pilot.last.first().join.size);
            }
            case "occupy" -> {
                byFriend(Blocks.copperWall, x0 + 6, y0 + 4, 0, null);
                return "a wall in the middle";
            }
            case "joined" -> {
                Building b = at(4, 4);
                return "joined: " + (b != null && b.block == Blocks.conveyor) + ", others: " + (at(5, 4) != null) + ", waiting: " + Pilot.last.size;
            }
            case "missing" -> {
                Seq<BuildPlan> l = line(5, 6);
                byFriend(Blocks.copperWall, x0 + 2, y0 + 6, 0, null);
                int before = player.unit().plans.size;
                return "order: " + Plan.order(l, true, "x", "m") + ", queued: " + (player.unit().plans.size - before);
            }
            case "herd" -> {
                Herd.reset();
                units.clear();
                Unit a = unit(UnitTypes.flare, 40, 0), b = unit(UnitTypes.flare, 40, 40), c = unit(UnitTypes.flare, 0, 40), d = unit(UnitTypes.flare, -40, 40);
                //a free one, one that a friend ordered just before, one that he orders between claim and order, one with cargo
                Call.commandUnits(friendly(), new int[]{b.id}, null, null, new Vec2(b.x + 200, b.y), false, true);
                boolean ca = Herd.claim(a, "x", Herd.ARMY, "t"), cb = Herd.claim(b, "x", Herd.ARMY, "t"), cc = Herd.claim(c, "x", Herd.ARMY, "t");
                Call.commandUnits(friendly(), new int[]{c.id}, null, null, new Vec2(c.x + 200, c.y), false, true);
                Herd.move(Seq.with(a, c), a.x - 160, a.y);
                return "claims " + ca + " " + cb + " " + cc + ", a goes: " + goes(a, -120) + ", c goes on for the friend: " + goes(c, 200);
            }
            case "arrived" -> {
                Unit b = units.get(1), c = units.get(2);
                return "arrived: " + (target(b) == null && target(c) == null) + ", still his: " + !Herd.free(b, "x", Herd.HEAL) + " " + !Herd.free(c, "x", Herd.HEAL);
            }
            case "wire" -> {
                byFriend(Blocks.powerNode, x0, y0 + 7, 0, null);
                byFriend(Blocks.powerNode, x0 + 4, y0 + 7, 0, null);
                Building a = at(0, 7), b = at(4, 7);
                if(Wire.linked(a, b)) a.configure(b.pos());
                boolean one = Wire.want(a, b, true), two = Wire.want(b, a, true);
                return "asked " + one + ", linked: " + Wire.linked(a, b) + ", again " + two + ", linked: " + Wire.linked(a, b);
            }
        }
        throw new CmdError("no test " + name);
    }

    private static Player friendly(){
        mate();
        return friend;
    }

    private static Vec2 target(Unit u){
        return u.controller() instanceof mindustry.ai.types.CommandAI ai ? ai.targetPos : null;
    }

    private static boolean goes(Unit u, float dx){
        Vec2 t = target(u);
        return t != null && Math.abs(t.x - u.x - dx) < 60;
    }
}
