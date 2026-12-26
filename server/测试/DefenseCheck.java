package claudectl;
import mindustry.world.blocks.production.Drill;

import arc.*;
import arc.backend.headless.*;
import arc.files.*;
import arc.struct.*;
import arc.util.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.core.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.net.Net;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import static mindustry.Vars.*;

/** Run on the assembled server jar and v160.9 with a private java.io.tmpdir. No network or player saves. */
public class DefenseCheck{
    static final Team us = Team.sharded;

    public static void main(String[] args){
        platform = new Platform(){};
        net = new Net(platform.getNet());
        new HeadlessApplication(new ApplicationListener(){
            public void init(){
                Core.settings.setDataDirectory(new Fi(System.getProperty("java.io.tmpdir")).child("defense"));
                headless = true;
                loadLocales = false;
                Vars.loadSettings();
                Vars.init();
                content.createBaseContent();
                mods.loadScripts();
                content.createModContent();
                content.init();
                mods.loadModPatches();
                bases.load();
                logic = new Logic();
                netServer = new NetServer();
                Time.setDeltaProvider(() -> 1f);
            }

            public void update(){
                check();
                System.out.println("Defense checks passed");
                System.exit(0);
            }
        }, 0f, t -> { t.printStackTrace(); System.exit(1); });
    }

    static void expect(boolean ok, String what){
        if(!ok) throw new AssertionError(what);
    }

    static void captureNames(){
        try{
            expect(Booth.captureEdition("观战-GPT-守波02").equals("守波02-"), "folder edition");
            expect(Booth.captureEdition("观战12").isEmpty(), "old launcher without edition");
            Fi dir = Core.settings.getDataDirectory().child("问题");
            dir.mkdirs();
            String stem = Booth.captureEdition("协作04") + "01-23号沉没码头-第1波";
            Fi note = dir.child(stem+".txt");
            note.writeString("note");
            dir.child(stem+".msav").writeString("save");
            dir.child("01.png").writeString("shot");
            var pack = Booth.class.getDeclaredMethod("pack", Fi.class, String.class);
            pack.setAccessible(true);
            pack.invoke(null, note, "01");
            try(var z = new java.util.zip.ZipFile(dir.child("协作04-01-23号沉没码头-第1波.zip").file())){
                expect(z.size()==3 && z.getEntry(stem+".png")!=null && z.getEntry(stem+".msav")!=null
                    && z.getEntry(stem+".txt")!=null, "same watch edition inside and outside the archive");
            }
        }catch(Exception e){
            throw new AssertionError(e);
        }
    }

    static Building put(Block block, int x, int y){
        world.tile(x, y).setBlock(block, us, 0);
        return world.build(x, y);
    }

    /** Seed a single planned seal without forcing a particular min-cut on this empty synthetic map. */
    static void breach(){
        try{
            var map = Seal.class.getDeclaredField("map");
            var w = Seal.class.getDeclaredField("w");
            var tiles = Seal.class.getDeclaredField("tiles");
            map.setAccessible(true);
            w.setAccessible(true);
            tiles.setAccessible(true);
            map.set(null, world.tiles);
            w.setInt(null, world.width());
            IntSet reserved = (IntSet)tiles.get(null);
            reserved.add(29 + 30 * world.width());
            reserved.add(11 + 10 * world.width());
            expect(GunRow.holds(29, 30), "seal still reserved for the wall");
            var history = us.data().plans;
            history.addLast(new Teams.BlockPlan(29, 30, (short)0, Blocks.copperWallLarge, null));
            history.addLast(new Teams.BlockPlan(11, 10, (short)0, Blocks.copperWallLarge, null));
            Seq<BuildPlan> missing = GunRow.gaps();
            expect(missing.size == 1 && missing.first().x == 29, "restore a reserved wall, protect the factory exit");
            Pilot.waiting.add(missing.first());
            expect(GunRow.gaps().isEmpty(), "no duplicate repair while queued");
            Pilot.waiting.clear();
            history.clear();
            Seal.reset();
        }catch(ReflectiveOperationException ex){
            throw new AssertionError(ex);
        }
    }

    static void bank(){
        GunRow row = new GunRow(24, 30, 0, 2, 6);
        Neck n = row.neck = new Neck();
        n.kinds = 4;
        n.x = n.px = 26;
        n.y = 39;
        n.py = 30;
        n.approach.add(n.x + n.y * world.width());
        expect(GunRow.bankCoverage(n, (ItemTurret)Blocks.fuse) > 0, "short bank in reach");
        n.py = 20;
        expect(GunRow.bankCoverage(n, (ItemTurret)Blocks.fuse) == 0, "do not favor a short barrel across a wide channel");
        world.tile(26, 35).setFloor(Blocks.deepwater.asFloor());
        world.tile(28, 35).setOverlay(Blocks.oreThorium);
        Seq<BuildPlan> w = row.wall();
        expect(!w.contains(p -> p.y == 35 && (p.x == 26 || p.x == 28)), "leave deep water and ore clear");
        for(int k = 24; k < 30; k++){
            int x = k;
            expect(w.contains(p -> x>=Plan.lo(p.block,p.x) && x<=Plan.hi(p.block,p.x) && p.y >= 33 && p.y <= 35), "every column of the bank covered");
        }
        expect(w.contains(p -> Plan.overlap(p.block,p.x,p.y,Blocks.copperWall,25,34)) &&
            w.contains(p -> Plan.overlap(p.block,p.x,p.y,Blocks.copperWall,27,34)), "connected bends");
        put(Blocks.copperWall, 26, 34);
        expect(!row.wall().contains(p -> p.x == 26 && p.y == 34), "reuse the wall already there");
        var core = us.core();
        expect(row.buildable((ItemTurret)Blocks.salvo), "footprint plus feed can be built");
        expect(new GunRow.Screen(core).solve(row,n,null) == 0, "bent wall has no gap");
        world.tile(28,33).setFloor(Blocks.deepwater.asFloor());
        world.tile(28,34).setFloor(Blocks.deepwater.asFloor());
        var planning = new GunRow.Screen(core);
        expect(planning.solve(row,n,null) > 0, "deep channel and ore make this position unprotectable");
        GunRow inland = new GunRow(24,29,0,2,6);
        expect(inland.buildable((ItemTurret)Blocks.salvo) && planning.solve(inland,n,null) == 0, "one tile back allows a screen");
        world.tile(23,29).setFloor(Blocks.deepwater.asFloor());
        expect(!inland.buildable((ItemTurret)Blocks.salvo), "inlet must be legal too");
        world.tile(23,29).setFloor(Blocks.stone.asFloor());
        world.tile(25,31).setFloor(Blocks.deepwater.asFloor());
        expect(!inland.buildable((ItemTurret)Blocks.salvo), "check the whole multi-tile gun");
        world.tile(26,34).setAir();
        world.tile(28,35).setOverlay(Blocks.air);
        // Exhaust every 4x3 patch of deep water between two open ends. Flood fill
        // is independent of the planner and requires real edge contact at every turn.
        for(int mask = 0; mask < 4096; mask++){
            int land = 7 | (7 << 15) | (mask << 3);
            for(int i = 0; i < 12; i++) world.tile(25+i/3,33+i%3).setFloor(
                ((mask & (1<<i)) == 0 ? Blocks.deepwater : Blocks.stone).asFloor());
            var test = new GunRow.Screen(core);
            Seq<BuildPlan> planned = new Seq<>();
            boolean covered = test.solve(row,n,planned) == 0;
            int built = 0;
            for(BuildPlan p : planned){
                int bit = 1 << ((p.x-24)*3 + p.y-33);
                expect((land & bit) != 0 && (built & bit) == 0, "no water or duplicate tile in "+mask);
                built |= bit;
            }
            expect(covered == across(land) && covered == across(built), "wall feasibility versus flood fill "+mask);
        }
    }

    static void largeWall(){
        logic.reset();
        Rules rules=new Rules();
        rules.defaultTeam=us;
        rules.canGameOver=rules.waves=false;
        state.rules=rules;
        world.loadGenerator(48,48,tiles->{
            for(int x=0;x<48;x++) for(int y=0;y<48;y++) tiles.set(x,y,new Tile(x,y,Blocks.stone,Blocks.air,Blocks.air));
            tiles.get(5,5).setBlock(Blocks.coreShard,us,0);
        });
        logic.play();
        var c=us.core();
        Seat.player=Player.create();
        Seat.player.team(us);
        Seat.player.unit(UnitTypes.alpha.spawn(us,c.x,c.y));
        c.items.set(Items.copper,3000);
        GunRow r=new GunRow(20,20,0,2,6);
        Seq<BuildPlan> front=new Seq<>();
        for(int x=20;x<26;x++) front.add(new BuildPlan(x,23,0,Blocks.copperWall));
        GunRow.thicken(front,0,1,c);
        for(int i=0;i<3;i++){
            expect(front.size==3,"one large wall per two tiles");
            for(BuildPlan p:front){
                expect(p.block==Blocks.copperWallLarge && p.y==23+i*2,"every layer is two tiles thick");
                put(p.block,p.x,p.y);
            }
            front.clear();
            r.reinforce(c,front,1,3);
        }
        expect(front.isEmpty(),"six tiles of wall complete");
        world.tile(19,17).setFloor(Blocks.water.asFloor());
        c.items.set(Items.metaglass,500);
        c.items.set(Items.lead,500);
        var wet=r.water(-1);
        expect(wet!=null && wet.size==7 && wet.count(p->p.block==Blocks.liquidRouter)==3,"rear cooling line");
        world.tile(19,17).setFloor(Blocks.tar.asFloor());
        expect(r.water(-1)==null,"oil must never enter coolant");
        var end=Seq.with(new BuildPlan(33,12,0,Blocks.copperWall));
        GunRow.thicken(end,0,0,c);
        expect(end.first().block==Blocks.copperWallLarge,"even a lone end is a large wall if possible");
        for(Block b:new Block[]{Blocks.pneumaticDrill,Blocks.laserDrill,Blocks.blastDrill}){
            Drill d=(Drill)b;
            float dry=DrillFlow.capacity(d,Items.copper,4,0,1);
            float wetSpeed=DrillFlow.capacity(d,Items.copper,4,1,1);
            expect(dry>0 && Math.abs(wetSpeed-dry*d.liquidBoostIntensity*d.liquidBoostIntensity)<0.01f,"wet warmup "+b.name);
            expect(DrillFlow.capacity(d,Items.copper,4,1,0)==0,"power outage "+b.name);
        }
        world.tile(34,34).setFloor(Blocks.water.asFloor());
        var feed=DrillFlow.water((Drill)Blocks.laserDrill,31,34,new Seq<>());
        expect(feed!=null && feed.size==2 && feed.peek().rotation==2,"dedicated pump to an advanced drill");
        expect(DrillFlow.water((Drill)Blocks.laserDrill,31,34,Seq.with(new BuildPlan(33,34,1,Blocks.conveyor)))==null,"leave the ore outlet free");
    }

    static boolean across(int bits){
        int reached = bits & 7, before;
        do{
            before = reached;
            reached |= bits & ((before << 3) | (before >>> 3) | ((before & 0x1b6db) << 1) | ((before & 0x36db6) >>> 1));
        }while(before != reached);
        return (reached & (7 << 15)) != 0;
    }

    static void escort(ItemTurret.ItemTurretBuild gun){
        try{
            var map = Neck.class.getDeclaredField("map");
            var outside = Neck.class.getDeclaredField("beyond");
            map.setAccessible(true);
            outside.setAccessible(true);
            map.set(null, world.tiles);
            Bits mask = new Bits();
            mask.set(18 + 21 * world.width());
            mask.set(46 + 46 * world.width());
            outside.set(null, mask);
            expect(Neck.exposed(18, 21), "default closed");
            expect(Neck.coveredBy(gun, () -> !Neck.exposed(18, 21) && Neck.exposed(46, 46)), "allow only the tiles under cover");
            expect(Neck.exposed(18, 21), "no exception leaks to other orders");
            gun.ammo.clear();
            gun.totalAmmo = 0;
            expect(Neck.coveredBy(gun, () -> Neck.exposed(18, 21)), "empty gun offers no protection");
        }catch(ReflectiveOperationException ex){
            throw new AssertionError(ex);
        }finally{
            Neck.reset();
        }
    }

    /** Pre-place the proposed route in a small blank world. No carrier, core tap or hand feeding. */
    static void localSupply(){
        logic.reset();
        Rules r = new Rules();
        r.defaultTeam = us;
        r.canGameOver = r.waves = false;
        state.rules = r;
        world.loadGenerator(48, 48, tiles -> {
            for(int x = 0; x < 48; x++) for(int y = 0; y < 48; y++){
                boolean ore = x >= 7 && x <= 12 && y >= 33 && y <= 38;
                tiles.set(x, y, new Tile(x, y, Blocks.stone, ore ? Blocks.oreThorium : Blocks.air, Blocks.air));
            }
            tiles.get(8, 8).setBlock(Blocks.coreShard, us, 0);
        });
        logic.play();
        Seat.player = Player.create();
        Seat.player.team(us);
        var c = us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us, c.x, c.y));
        for(Item i : content.items()) c.items.set(i, 500);
        var gun = (ItemTurret.ItemTurretBuild)put(Blocks.spectre, 24, 22);
        var plant = put(Blocks.rtgGenerator, 39, 12);
        expect(Solo.ammo((ItemTurret)Blocks.salvo, c) == Items.thorium, "prefer a stocked local source over silicon");
        Seq<BuildPlan> orders = FrontSupport.supply(c, gun, plant);
        expect(orders != null && orders.count(p -> p.block == Blocks.laserDrill) == 1, "one local mine");
        for(BuildPlan p : orders) world.tile(p.x, p.y).setBlock(p.block, us, p.rotation);
        for(BuildPlan p : orders) if(p.config != null) world.build(p.x, p.y).configured(Seat.player.unit(), p.config);
        var drill = orders.find(p -> p.block == Blocks.laserDrill);
        expect(world.build(drill.x, drill.y).power.graph == plant.power.graph, "actual live power link");
        expect(gun.totalAmmo == 0, "start with empty gun");
        plant.items.add(Items.thorium, 5);
        for(int t = 0; t < 3600 && gun.totalAmmo == 0; t++) logic.update();
        expect(gun.totalAmmo > 0 && gun.peekAmmo() == ((ItemTurret)Blocks.spectre).ammoTypes.get(Items.thorium), "ore reaches the turret");
    }

    static void supplyBeforeBuilding(){
        logic.reset();
        Rules rules = new Rules();
        rules.defaultTeam = us;
        rules.canGameOver = rules.waves = false;
        state.rules = rules;
        world.loadGenerator(56,56, tiles -> {
            for(int x = 0; x < 56; x++) for(int y = 0; y < 56; y++){
                boolean copper = x >= 13 && x <= 19 && y >= 17 && y <= 23;
                tiles.set(x,y,new Tile(x,y,Blocks.stone,copper ? Blocks.oreCopper : Blocks.air, Blocks.air));
            }
            tiles.get(8,10).setBlock(Blocks.coreShard,us,0);
        });
        logic.play();
        Seat.player = Player.create();
        Seat.player.team(us);
        var c = us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us,c.x,c.y));
        c.items.clear();
        c.items.set(Items.copper,780);
        c.items.set(Items.lead,500);
        c.items.set(Items.graphite,90);
        GunRow row = new GunRow(24,24,0,1,6);
        row.neck = new Neck();
        row.neck.kinds = 4;
        row.neck.x = 27;
        row.neck.y = 31;
        row.neck.approach.add(27+31*world.width());
        GunRow.all.add(row);
        Seq<BuildPlan> plans = row.grow((ItemTurret)Blocks.duo,2);
        expect(plans.contains(p -> p.block instanceof mindustry.world.blocks.production.Drill),"mine with first pair");
        for(BuildPlan p : plans) world.tile(p.x,p.y).setBlock(p.block,us,p.rotation);
        for(BuildPlan p : plans) if(p.config != null) world.build(p.x,p.y).configured(Seat.player.unit(),p.config);
        for(int i=0;i<3000;i++) logic.update();
        int loaded = us.data().buildings.count(b -> b instanceof ItemTurret.ItemTurretBuild t && t.hasAmmo());
        expect(loaded == 2,"both turrets receive mined copper");
    }

    static void glass(){
        logic.reset();
        Rules rules = new Rules();
        rules.defaultTeam = us;
        rules.canGameOver = rules.waves = false;
        state.rules = rules;
        world.loadGenerator(56, 56, tiles -> {
            for(int x = 0; x < 56; x++) for(int y = 0; y < 56; y++){
                Block floor = x >= 27 && x <= 38 && y >= 31 && y <= 38 ? Blocks.sand : Blocks.stone;
                Block ore = x >= 26 && x <= 34 && y >= 18 && y <= 25 ? Blocks.oreLead : Blocks.air;
                tiles.set(x,y,new Tile(x,y,floor,ore,Blocks.air));
            }
            tiles.get(9,21).setBlock(Blocks.coreShard,us,0);
        });
        logic.play();
        Seat.player = Player.create();
        Seat.player.team(us);
        var core = us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us,core.x,core.y));
        for(Item i : content.items()) core.items.set(i,800);
        core.items.set(Items.metaglass,0);
        var line = FrontSupport.glass(core,world.tile(27,22));
        expect(line.contains(p -> p.block == Blocks.solarPanel) && line.contains(p -> p.block == Blocks.kiln),"isolated kiln without coal");
        expect(Gives.meets(line,true) == null,"glass routing");
        for(BuildPlan p : line) world.tile(p.x,p.y).setBlock(p.block,us,p.rotation);
        for(BuildPlan p : line) if(p.config != null) world.build(p.x,p.y).configured(Seat.player.unit(),p.config);
        for(int i = 0; i < 4200 && core.items.get(Items.metaglass) == 0; i++) logic.update();
        expect(core.items.get(Items.metaglass) > 0,"fresh glass returned to the core");
    }

    static void singles(){
        var core = us.core();
        for(int dir = 0; dir < 4; dir++){
            int dx = arc.math.geom.Geometry.d4x(dir), dy = arc.math.geom.Geometry.d4y(dir);
            for(Block gun : new Block[]{Blocks.duo,Blocks.salvo,Blocks.fuse}){
                Seq<BuildPlan> shield = new Seq<>();
                GunRow.Screen fit = new GunRow.Screen(core);
                int missing = fit.single(gun,33,8,dir,shield);
                expect(missing == 0 && shield.size == gun.size,"wall for every barrel");
                for(BuildPlan p : shield){
                    int distance = (p.x-33)*dx + (p.y-8)*dy;
                    expect(distance > (dx+dy > 0 ? gun.size/2 : (gun.size-1)/2),"screen is in front of the gun");
                }
                Seq<BuildPlan> more = new Seq<>();
                new GunRow.Screen(Blocks.copperWall,shield).single(gun,33,8,dir,more);
                expect(more.isEmpty(),"two planned guns may share a screen");
            }
        }
        Seq<BuildPlan> taken = Seq.with(new BuildPlan(35,8,0,Blocks.duo), new BuildPlan(36,8,0,Blocks.duo), new BuildPlan(37,8,0,Blocks.duo));
        expect(new GunRow.Screen(Blocks.copperWall,taken).single(Blocks.salvo,33,8,0,null) > 0,"no cover on a future gun");
        Neck n = new Neck();
        n.kinds = 4;
        n.x = 1;
        n.y = 45;
        n.approach.add(n.x+n.y*world.width());
        Neck.found().add(n);
        try{
            expect(FrontSupport.incoming(33,8,15) < 0,"the offshore choke alone misses this gun");
            world.tile(26,8).setFloor(Blocks.deepwater.asFloor());
            n.shippingLane(Seq.with(world.tile(26,8),world.tile(27,8)));
            expect(n.water.size == 1 && FrontSupport.incoming(33,8,15) == 2,"approach follows ships to the last water tile");
            int oldX=n.x;
            n.x=45;
            expect(n.face(33,8,0)==-1,"the bank, not a distant offshore gate, determines the screen");
            Neck other=new Neck();
            other.x=33; other.y=13;
            Neck.found().add(other);
            var faces=Neck.faces(33,8,15,7);
            expect(faces.primary()==1 && faces.mask()==6,"land and water approaches survive together");
            expect(Neck.faces(33,8,15,4).mask()==4,"a ship cannot use a land gate");
            Neck.found().remove(other,true);
            n.x=oldX;
            for(int x = 30; x <= 32; x++) for(int y = 6; y <= 11; y++)
                world.tile(x,y).setFloor(Blocks.deepwater.asFloor());
            Seq<BuildPlan> moved = FrontSupport.singles((ItemTurret)Blocks.salvo,Seq.with(world.tile(33,8)),core,null);
            expect(moved.size == 3 && moved.first().x == 34 && moved.first().y == 8,"retreat one tile before placing a lone coastal gun");
            expect(moved.get(1).x == 33 && moved.get(2).x == 33,"two wall pieces on the original bank");
            Tile target = FrontSupport.intercept(core,16);
            expect(target == world.tile(26,8),"the ship's firing position, not its spawn");
            ItemTurret duo = (ItemTurret)Blocks.duo;
            Tile shot = Solo.bankSpot(duo,core,new Seq<>(),target);
            expect(shot != null && shot.within(target.worldx(),target.worldy(),duo.range-tilesize),"gun reaches the ship from shore");
        }finally{
            Neck.found().remove(n,true);
            for(int x = 30; x <= 32; x++) for(int y = 6; y <= 11; y++) world.tile(x,y).setFloor(Blocks.stone.asFloor());
            world.tile(26,8).setFloor(Blocks.stone.asFloor());
        }
    }

    static void drillWithoutDesign(){
        yard();
        state.rules.schematicsAllowed=false;
        state.wave=10;
        var solo=new Solo();
        var core=us.core();
        core.items.set(Items.copper,500);
        expect(!solo.starter(core,null),"past opening");
        for(int x=24;x<=25;x++) for(int y=24;y<=25;y++) world.tile(x,y).setOverlay(Blocks.oreCopper);
        var old=put(Blocks.mechanicalDrill,24,24);
        for(int i=0;i<12;i++) logic.update();
        expect(solo.better(core,6)==null,"leave a player drill alone");
        Deed.take(old,"cmd");
        var pick=solo.better(core,6);
        expect(pick!=null && pick.to==Blocks.pneumaticDrill && pick.old.contains(old,true),
            "the blueprint policy must not block a terrain-based drill upgrade");
    }

    /** Real drill ticks with a free outlet. Count items after warmup, then cut power. */
    static void extraction(){
        for(Block type:new Block[]{Blocks.pneumaticDrill,Blocks.laserDrill,Blocks.blastDrill}){
            Drill d=(Drill)type;
            logic.reset();
            Rules rules=new Rules();
            rules.defaultTeam=us;
            rules.waves=rules.canGameOver=false;
            state.rules=rules;
            world.loadGenerator(42,42,tiles->{
                for(int x=0;x<42;x++) for(int y=0;y<42;y++)
                    tiles.set(x,y,new Tile(x,y,Blocks.stone,Blocks.air,Blocks.air));
                tiles.get(6,6).setBlock(Blocks.coreShard,us,0);
            });
            logic.play();
            Seat.player=Player.create();
            Seat.player.team(us);
            Seat.player.unit(UnitTypes.alpha.spawn(us,48,48));
            for(int x=Plan.lo(d,20);x<=Plan.hi(d,20);x++) for(int y=Plan.lo(d,20);y<=Plan.hi(d,20);y++)
                world.tile(x,y).setOverlay(Blocks.oreCopper);
            var drill=(Drill.DrillBuild)put(d,20,20);
            put(Blocks.powerSource,Plan.lo(d,20)-1,20);
            int dry=0;
            for(int stage=0;stage<3;stage++){
                if(stage==1){
                    world.tile(Plan.hi(d,20)+2,20).setFloor(Blocks.water.asFloor());
                    var feed=DrillFlow.water(d,20,20,new Seq<>());
                    expect(feed!=null,"a legal feed for "+d);
                    for(var p:feed) world.tile(p.x,p.y).setBlock(p.block,us,p.rotation);
                }
                if(stage==2) world.tile(Plan.lo(d,20)-1,20).setAir();
                int made=0;
                double cap=0;
                for(int j=0;j<4500;j++){
                    logic.update();
                    if(j>=900){ made+=drill.items.total(); cap+=DrillFlow.capacity(drill)/3600d; }
                    drill.items.clear();
                }
                expect(Math.abs(made-cap)<1.01,"measured drill rate "+d+" stage "+stage);
                if(stage==0) dry=made;
                if(stage==1) expect(made>dry,"boosted throughput");
                if(stage==2 && d.consPower!=null) expect(made==0,"a powerless drill stops");
            }
        }
    }

    static void yard(){
        logic.reset();
        Rules rules=new Rules();
        rules.defaultTeam=us;
        rules.waves=rules.canGameOver=false;
        state.rules=rules;
        world.loadGenerator(108,108,tiles->{
            for(int x=0;x<108;x++) for(int y=0;y<108;y++)
                tiles.set(x,y,new Tile(x,y,Blocks.stone,Blocks.air,Blocks.air));
            tiles.get(50,50).setBlock(Blocks.coreNucleus,us,0);
        });
        logic.play();
        Seat.player=Player.create();
        Seat.player.team(us);
        Seat.player.unit(UnitTypes.alpha.spawn(us,400,400));
        var core=us.core();
        for(var i:content.items()) core.items.set(i,11000);
    }

    /** Dispatch the real generated logic. Only construction and coal delivery
     * are instant. Do not change the enabled state of any consumer in this test. */
    static void brownout(){
        yard();
        Auto.board.clear();
        Auto.on=true;
        Role.handed=true;
        Role.now=Role.ALONE;
        Power power=new Power();
        power.on=true;
        Seq<Building> drills=new Seq<>(), sources=new Seq<>();
        for(int j=0;j<36;j++) put(Blocks.powerNode,25+j,30);
        for(int j=0;j<12;j++){
            int x=26+j*3;
            for(int dx=-1;dx<=1;dx++) for(int y=31;y<=33;y++) world.tile(x+dx,y).setOverlay(Blocks.oreCopper);
            drills.add(put(Blocks.laserDrill,x,32));
            for(int k=0;k<2;k++) sources.add(put(Blocks.combustionGenerator,x+k,29));
        }
        for(Building d:drills) Deed.take(d,"solo");
        for(int tick=0;tick<6900;tick++){
            for(int i=0;i<sources.size;i++){
                Building g=sources.get(i);
                g.enabled=tick<1800 || tick>=4500 || i<9;
                g.items.set(Items.coal,8);
            }
            for(Building d:drills) d.items.clear();
            logic.update();
            state.tick=Math.max(tick,state.tick);
            if(tick%10==0){
                power.run(Auto.board);
                for(var n:Auto.board.all(Board.Kind.BUILD)) if(n.by.equals("power")) for(var p:n.plans){
                    if(world.build(p.x,p.y)!=null || !(p.block instanceof mindustry.world.blocks.logic.LogicBlock)) continue;
                    Building b=put(p.block,p.x,p.y);
                    if(p.config!=null) b.configured(Seat.player.unit(),p.config);
                    Deed.take(b,"power");
                }
            }
            if(tick==1700 || tick==3600 || tick==4400 || tick==6600){
                int off=drills.count(b->!b.enabled);
                System.out.println("power tick "+tick+" offline "+off);
                expect(us.data().buildings.contains(Power::ours),"processor has executable code");
                expect(off==(tick==3600 || tick==4400 ? 4 : 0),"shed only the deficit, then restore");
                if(off>0) expect(Power.spare(drills.first())==0,"curtailment is not spare power");
            }
        }
    }

    /** Public designs, one isolated world per line. The source supplies electricity
     * only. All raw material travels from real ore patches to a counted core. */
    static void deposits(){
        yard();
        for(int x=18;x<=34;x++) for(int y=18;y<=38;y++) world.tile(x,y).setFloor(Blocks.sand.asFloor());
        for(int x=62;x<=76;x++) for(int y=18;y<=38;y++) world.tile(x,y).setOverlay(Blocks.oreCoal);
        for(int x=20;x<=34;x++) for(int y=62;y<=78;y++) world.tile(x,y).setOverlay(Blocks.oreLead);
        put(Blocks.powerSource,54,50);
        for(int j=0;j<120;j++) logic.update();
        Book.lookAtPower();
    }

    static int delivered(Item item,Seq<BuildPlan> orders){
        var core=us.core();
        core.items.set(item,0);
        for(var t:orders) world.tile(t.x,t.y).setBlock(t.block,us,t.rotation);
        for(var t:orders) if(t.config!=null) world.build(t.x,t.y).configured(Seat.player.unit(),t.config);
        for(int j=0;j<3600;j++) logic.update();
        int before=core.items.get(item);
        for(int j=0;j<3600;j++) logic.update();
        return core.items.get(item)-before;
    }

    static void factory(Item item,int rate){
        deposits();
        boolean glass=item==Items.metaglass;
        Block workshop=glass?Blocks.kiln:Blocks.siliconSmelter;
        var line=new Brew((mindustry.world.blocks.production.GenericCrafter)workshop,null,
            glass?27:69,glass?70:28,12,50,50,true);
        Spot.connect(world.build(54,50),line.plans.find(t->t.block==workshop),line.plans);
        int old=delivered(item,line.plans);
        expect(old>0,"starter actually delivered "+item);
        deposits();
        var p=Shelf.prints.find(v->v.makes==item && v.rate()==rate && !v.core);
        expect(p!=null,"public design for "+item);
        var options=Plant.parse("sand=mine coal=mine lead=mine edge=ok r=35 least=0.35");
        var plan=Plant.plan(p.plan,options);
        var o=plan.offers.find(v->v.whole);
        expect(o!=null && o.plans.contains(t->t.block instanceof Drill),"wired factory with dedicated extraction");
        int made=delivered(item,o.plans);
        System.out.println(item.name+" starter "+old+" gain "+(made-old)+" pieces "+line.plans.size+" -> "+o.plans.size+
            " draw/s "+draw(line.plans)+" -> "+draw(o.plans)+" blueprint cost "+Plan.cost(o.plans).toString().replace("\n"," "));
        expect(made>old,"blueprint beats the single workshop in this fixture");
        System.out.println(item.name+" estimate "+Math.round(rate*o.share)+" delivered "+made);
        expect(made>0 && Math.abs(made-rate*o.share)<0.15f*rate*o.share,"factory delivers within 15 percent");
        // Replay the opening, sample its actual work, then present the measured
        // design as a candidate. Placement was evaluated in a separate yard.
        deposits();
        int second=delivered(item,line.plans);
        expect(Math.abs(second-old)<=3,"stable starter before upgrade");
        var oldPlan=line.plans.find(t->t.block==workshop);
        Building prior=world.build(oldPlan.x,oldPlan.y);
        Deed.take(prior,"cmd");
        Econ e=new Econ();
        for(int j=0;j<1800;j++){
            // This bare Logic fixture has no server clock advancing state.tick.
            double tick=state.tick;
            logic.update();
            if(state.tick==tick) state.tick++;
            e.books.sample(Long.MAX_VALUE);
        }
        int scans=0;
        while(!e.books.look(Long.MAX_VALUE)) expect(++scans<100,"observed plant flow");
        var candidate=new EconStep.Make(e,new EconPrint(p.plan),item);
        candidate.plans.addAll(o.plans);
        candidate.rate=rate*o.share;
        candidate.needs=draw(o.plans);
        candidate.finish();
        e.spare=candidate.needs+5;
        var offer=EconUpgrade.compare(e,candidate);
        if(offer==null){
            System.err.println("comparison missing "+e.books.lines+" t="+state.tick+" owned="+Deed.holds(prior)+
                " liquids="+prior.block.hasLiquids+" n="+(e.books.machs.get(prior.id)==null?0:e.books.machs.get(prior.id).n)+
                " cost="+candidate.cost+" seconds="+EconRate.effort(candidate.plans)/e.speed()/60f+
                " blueprints="+state.rules.schematicsAllowed);
        }
        expect(offer!=null && offer.old()==prior && offer.gain()>0,"measured starter versus "+item+" blueprint");
        candidate.upgrade=offer;
        var upgrade=new Econ.Plot(candidate);
        var fast=new Econ.Plot();
        fast.time=3f;
        upgrade.time=3.1f;
        var choices=arc.struct.Seq.with(fast,upgrade);
        expect(ProductionStrategy.choose(choices,item,10,true)==upgrade,"profitable replacement is a planning objective");
        expect(ProductionStrategy.choose(choices,item,10,false)==fast,"only one unverified replacement");
        upgrade.time=7f;
        expect(ProductionStrategy.choose(choices,item,10,true)==fast,"do not miss an urgent delivery");
        System.out.println("comparison "+offer.report());
        e.spare=0;
        expect(EconUpgrade.compare(e,candidate)==null,"insufficient grid for blueprint");
        e.spare=candidate.needs+5;
        us.core().items.set(Items.copper,0);
        expect(EconUpgrade.compare(e,candidate)==null,"cannot finance replacement from demolition");
        Deed.reset();
    }

    static int draw(Seq<BuildPlan> plans){
        return Math.round(plans.sumf(t->t.block.consPower==null?0:60*t.block.consPower.usage));
    }

    /** Audit candidates without loading them into the public shelf or reporting
     * titles. This is a structural check, not a prediction of a safe build. */
    static void inventory(){
        if(Econ.library==null) return;
        int read=0, dry=0, power=0;
        var counts=new java.util.TreeMap<String,Integer>();
        for(var design:Econ.library){
            expect(!design.tiles.contains(t->t.block instanceof mindustry.world.blocks.logic.LogicBlock),
                "automation must never inherit a private processor program");
            EconPrint p=new EconPrint(design);
            p.look();
            if(p.trouble!=null || p.rate.power<=100 && !content.items().contains(i->p.rate.item[i.id]>0)) continue;
            p.read();
            read++;
            if(p.trouble!=null || !p.dry()) continue;
            dry++;
            if(p.rate.power>100) power++;
            for(Item i:content.items()) if(p.rate.item[i.id]>20 && p.out.contains(q->q.item==i))
                counts.merge(i.name,1,Integer::sum);
        }
        System.out.println("catalog "+Econ.library.size+" outputs "+read+" self-contained fluids "+dry+
            " positive power "+power+" material outlets "+counts);
        expect(Shelf.prints.size==13,"no new public designs");
    }

    static void upgradeAndDefence(){
        yard();
        Deed.init();
        expect(GunRow.broadside(-6,2) && !GunRow.broadside(1,7) && !GunRow.broadside(0,0),"wall faces the actual approach");
        Neck n=new Neck();
        n.kinds=4;
        n.x=31; n.y=30;
        n.water.add(24+30*world.width());
        expect(n.from(30,30,4).direction()==2,"use water path instead of misleading gate");
        put(Blocks.cyclone,30,30);
        put(Blocks.thoriumWallLarge,33,30);
        expect(Neck.exposedRelay(Blocks.powerNode,35,30),"no relay in front of the wall");
        expect(Neck.exposedRelay(Blocks.powerNodeLarge,35,29),"check every cell of a large node");
        expect(!Neck.exposedRelay(Blocks.powerNode,32,30),"sheltered relay");
        expect(Plan.whyNot(Blocks.powerNode,35,30,0,null)!=null,"ordinary power planner uses the same rule");
        expect(EconUpgrade.pays(108,545,200,180,145),"stronger plant");
        expect(!EconUpgrade.pays(108,545,150,180,145),"do not take the grid down");
        expect(!EconUpgrade.pays(108,119,200,180,145),"tiny gain after transport");
        expect(!EconUpgrade.pays(108,145,200,180,800),"too late to pay back");
        LocalIndustry local=new LocalIndustry();
        var core=us.core();
        state.wave=1;
        expect(!new LocalIndustry().starter(core,null),"rich opening goes directly to blueprints");
        core.items.set(Items.titanium,50);
        state.wave=10;
        expect(local.starter(core,Items.graphite),"time alone is not industrial development");
        Building old=put(Blocks.graphitePress,20,20);
        expect(!local.starter(core,Items.graphite),"no repeated hand-built press");
        core.items.set(Items.titanium,300);
        expect(!local.starter(core,Items.silicon),"developed industry uses designs");
        core.items.set(Items.silicon,0);
        expect(!local.starter(core,Items.metaglass),"spending resources cannot reset development");

        var books=new EconBooks();
        var prior=new EconBooks.Line(Items.graphite);
        var next=new EconBooks.Line(Items.graphite);
        books.lines.add(prior,next);
        var successor=put(Blocks.multiPress,70,20);
        for(var l:books.lines){
            var m=new EconBooks.Mach(l==prior?old:successor);
            m.n=EconBooks.enough;
            l.makers.add(m);
            l.gives=l.could=l==prior?40:160;
            l.into.add(new EconFlow.Node(Blocks.titaniumConveyor,1,1,0,null,null,false));
        }
        var q=new EconUpgrade.Quote(old,Items.graphite,40,40,160,108,40,new ItemSeq());
        var plan=Seq.with(new BuildPlan(70,20,0,Blocks.multiPress));
        var board=new Board();
        board.managed=true;
        Role.now=Role.ALONE;
        Role.handed=true;
        core.items.set(Items.graphite,300);
        var order=new EconUpgrade(q,plan,core);
        state.tick+=3600;
        board.outlook(true,null,0);
        core.items.set(Items.graphite,500);
        successor.efficiency=1;
        var unit=Seat.player.unit();
        expect(order.finish(books,core,board) && unit.plans.isEmpty(),"no rights to a player's workshop");
        Deed.take(old,"cmd");
        core.items.set(Items.graphite,310);
        expect(!order.finish(books,core,board) && unit.plans.isEmpty(),"wait for delivery to core");
        core.items.set(Items.graphite,500);
        prior.ammo=true;
        expect(order.finish(books,core,board) && unit.plans.isEmpty(),"never remove an ammo line");
        prior.ammo=false;
        expect(order.finish(books,core,board) && unit.plans.size==1 && unit.plans.first().breaking &&
            unit.plans.first().x==20 && unit.plans.first().y==20,"retire only the superseded workshop");
        float startX=unit.x,startY=unit.y;
        expect(!unit.within(old,Pilot.buildRange(unit)),"retirement requires a real flight");
        for(int j=0;j<1800 && !unit.plans.isEmpty();j++){
            Pilot.tick();
            unit.updateBuilding(true);
            logic.update();
        }
        expect(!unit.within(startX,startY,tilesize),"builder left the core");
        expect(world.build(20,20)==null && successor.isValid(),"builder retires only the old workshop: "+world.build(20,20)+
            " plans="+unit.plans+" next="+successor.isValid()+" unit="+unit.x+","+unit.y);
        expect(Auto.diary(10).contains("retired graphite-press"),"actual dismantling is recorded");
        Deed.reset();
        Role.reset();
    }

    /** Real extraction and delivery, with the public five-kiln print placed
     * immediately and powered externally. No construction or affordability claim. */
    static int glassYield(int width){
        deposits();
        var item=Items.metaglass;
        us.core().items.set(item,0);
        for(int x=18+width;x<=34;x++) for(int y=18;y<=38;y++) world.tile(x,y).setFloor(Blocks.stone.asFloor());
        var board=Auto.board;
        board.clear();
        board.managed=true;
        Role.now=Role.ALONE;
        Role.handed=true;
        Econ e=new Econ();
        state.tick=6000;
        for(int i=0;i<8000;i++){
            double tick=state.tick;
            logic.update();
            if(state.tick==tick) state.tick++;
            board.outlook(true,item,6500);
            e.run(board);
            var reader=Econ.reader;
            if(reader!=null) try{
                reader.join(5000);
            }catch(InterruptedException ex){
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
            for(var s:e.looked) if(s.fail==null && s.plans.count(t->t.block==Blocks.kiln)==5){
                var plans=s.plans.copy();
                Spot.connect(world.build(54,50),plans.find(t->t.block==Blocks.kiln),plans);
                int actual=delivered(item,plans);
                System.out.printf("five kilns sand width %d expected %.1f actual %d/min%n",width,s.gain(),actual);
                expect(actual>0 && Math.abs(s.gain()-actual)<actual*.1f,"effective five-kiln output");
                return actual;
            }
        }
        throw new AssertionError("lost the five-kiln candidate at sand width "+width);
    }

    static void partialSupply(){
        var library=Econ.library;
        var p=Shelf.prints.find(v->v.makes==Items.metaglass && v.rate()==600 && !v.core);
        Econ.library=Seq.with(p.plan);
        try{
            int normal=glassYield(17), narrow=glassYield(3);
            expect(narrow<normal && normal<600,"scarce sand reduces deliveries without rejecting the design");
        }finally{
            Econ.library=library;
            Auto.board.clear();
            Role.reset();
        }
    }

    static void check(){
        expect(EconStep.Feeder.topUp(540,600,180,8,35,4,4),"short final sand connection");
        expect(!EconStep.Feeder.topUp(540,600,180,20,35,80,4),"avoid a remote line for 10% more sand");
        expect(EconStep.Feeder.topUp(240,600,360,40,35,80,4),"longer feed justified by actual gain");
        expect(!EconStep.Feeder.topUp(540,600,180,80,35,4,4),"late delivery cannot pay back");
        expect(!EconStep.Feeder.topUp(540,540,180,1,35,4,4),"already limited downstream");
        ServerSide.shelf();
        expect(Shelf.prints.size==13,"shared shelf remains public");
        factory(Items.metaglass,600);
        factory(Items.silicon,540);
        upgradeAndDefence();
        inventory();
        drillWithoutDesign();
        extraction();
        expect(Power.tier(put(Blocks.impactReactor,24,24),Feeds.plant)<0,"keep running reactor");
        expect(Power.tier(put(Blocks.cryofluidMixer,24,30),Feeds.fuel)==2,"preserve reactor supply until emergency");
        expect(Power.tier(put(Blocks.arc,30,24),Feeds.guard)<0,"no turret blackout");
        expect(Power.tier(put(Blocks.siliconSmelter,30,30),Feeds.make)==0,"idle industry can yield first");
        Board claims=new Board();
        claims.beat=state.tick;
        var fire=claims.post("fire","urgent",Board.Kind.BUILD,8,8,80,90,"pump");
        var future=claims.post("aura","normal",Board.Kind.BUILD,10,10,70,90,"boost");
        fire.rank=1;
        future.rank=99;
        expect(claims.order(fire)>claims.order(future),"keep fire response ahead of profitable upgrades");
        expect(!claims.freeMouth(8,8),"a player must agree to core access");
        claims.managed=true;
        expect(claims.defer(future) && !claims.defer(fire),"pause growth without pausing firefighting");
        claims.clear();
        expect(!claims.managed && claims.shortOf==null,"arena policy expires on map change");
        Seq<BuildPlan> branch=Seq.with(new BuildPlan(10,10,0,Blocks.laserDrill));
        var exit=new arc.math.geom.Point2(10,30);
        for(int y=12;y<=30;y++) branch.add(new BuildPlan(10,y,1,Blocks.conveyor));
        expect(EconStep.Mine.compact(branch,exit),"a direct ore line");
        for(int y=0;y<30;y++) branch.add(new BuildPlan(15,y,1,Blocks.conveyor));
        expect(!EconStep.Mine.compact(branch,exit),"reject an oversized detour");
        expect(AimCode.fits(Blocks.cyclone) && !AimCode.fits(Blocks.scatter),"control only supported guns");
        var pending=claims.post("power","test",Board.Kind.BUILD,23,23,50,90,"processor");
        pending.plans.add(new BuildPlan(23,23,0,Blocks.microProcessor));
        expect(claims.claimed(Blocks.kiln,22,22,"solo")==pending && claims.claimed(Blocks.kiln,22,22,"power")==null,
            "pending processor blocks adjacent footprint, not its own reservation");
        logic.reset();
        Rules rules = new Rules();
        rules.defaultTeam = us;
        rules.canGameOver = false;
        rules.waves = false;
        state.rules = rules;
        world.loadGenerator(48, 48, tiles -> {
            for(int x = 0; x < 48; x++) for(int y = 0; y < 48; y++)
                tiles.set(x, y, new Tile(x, y, Blocks.stone, Blocks.air, Blocks.air));
            tiles.get(12, 20).setBlock(Blocks.coreShard, us, 0);
        });
        logic.play();
        Seat.player = Player.create();
        Seat.player.name = "test";
        Seat.player.team(us);
        var core = us.core();
        Seat.player.unit(UnitTypes.alpha.spawn(us, core.x, core.y));
        core.items.clear();
        Unit lead = Seat.player.unit();
        expect(Swarm.parse("it") == Swarm.adaptive && Swarm.parse("9") == 9 && Swarm.parse("0") < 0, "mode and request");
        expect(Swarm.need(lead, core) == 1, "no idle swarm");
        for(int i = 0; i < 10; i++){
            BuildPlan p = new BuildPlan(3 + 4*i, 39, 0, Blocks.salvo);
            Plan.own(p, "solo");
            lead.addBuild(p, true);
        }
        expect(Swarm.need(lead, core) == 1, "unfunded jobs cannot recruit builders");
        for(ItemStack s : Blocks.salvo.requirements) core.items.set(s.item, s.amount);
        expect(Swarm.need(lead, core) == 1, "count each stack once");
        for(ItemStack s : Blocks.salvo.requirements) core.items.set(s.item, s.amount * 10);
        expect(Swarm.need(lead, core) > 1 && Swarm.need(lead, core) <= 6, "parallel affordable jobs");
        rules.instantBuild = true;
        expect(Swarm.need(lead, core) == 1, "instant building needs no crew");
        rules.instantBuild = false;
        lead.plans.clear();
        core.items.clear();
        core.items.add(Items.copper, 2000);
        core.items.add(Items.metaglass, 500);
        core.items.add(Items.lead, 1000);
        expect(Solo.ammo((ItemTurret)Blocks.scatter, core) == Items.metaglass, "glass before lead");
        expect(Guard.shell((ItemTurret)Blocks.scatter, core) == Items.metaglass,"emergency and ordinary ammo agree");
        singles();
        core.items.set(Items.metaglass, 0);
        expect(Solo.ammo((ItemTurret)Blocks.scatter, core) == Items.lead, "no glass left");
        core.items.set(Items.thorium, 120);
        expect(Solo.ammo((ItemTurret)Blocks.spectre, core) == Items.thorium, "supply a reclaimed turret first");
        expect(!GunRow.thorium(core, (ItemTurret)Blocks.salvo), "do not promise scarce thorium to a whole battery");
        core.items.set(Items.thorium, 0);
        put(Blocks.airFactory, 10, 10);
        expect(GunRow.holds(12, 10) && !GunRow.holds(10, 12), "one exit reserved");
        breach();
        bank();
        Building coast = put(Blocks.salvo, 36, 17);
        Seq<BuildPlan> screen = new Seq<>();
        FrontSupport.protect(coast, 0, Blocks.titaniumWall, screen);
        expect(screen.size == 2 && screen.first().x == 38, "cover both barrels facing east");
        FrontSupport.protect(coast, 0, Blocks.titaniumWall, screen);
        expect(screen.size == 2, "no second layer over pending cover");
        screen.clear();
        put(Blocks.conveyor, 38, 17);
        put(Blocks.copperWall, 39, 18);
        world.tile(39, 17).setOverlay(Blocks.oreCopper);
        FrontSupport.protect(coast, 0, Blocks.titaniumWall, screen);
        expect(screen.size == 1 && screen.first().x == 40 && screen.first().y == 17, "leave ore, feed and existing cover alone");
        FrontSupport.protect(coast, 2, Blocks.titaniumWall, screen);
        expect(screen.size == 3 && screen.peek().x == 35, "even-sized gun has a shorter west offset");
        Tile ruin = world.tile(26, 8);
        ruin.setOverlay(Blocks.oreLead);
        ruin.setBlock(Blocks.pneumaticDrill, Team.derelict, 0);
        expect(Auto.board.clearance.removable(ruin.build), "clear even a drill on ore");
        ruin.setBlock(Blocks.conveyor, Team.derelict, 0);
        expect(Plan.clearRuin(ruin.build), "salvage the belt");
        expect(Seat.player.unit().plans.size == 1, "a single demolition");
        ruin.setBlock(Blocks.conveyor, us, 0);
        Plan.guard(Seat.player.unit());
        expect(Seat.player.unit().plans.size == 0 && !Plan.clearRuin(ruin.build), "no demolition after a player claims it");
        Tile debris = world.tile(17, 14);
        debris.setBlock(Blocks.scrapWallLarge, Team.derelict, 0);
        expect(Plan.clearRuin(debris.build), "start salvaging a ruin");
        for(int t = 0; t < 180 && debris.build != null; t++){
            Plan.guard(lead);
            logic.update();
        }
        expect(debris.block() == Blocks.air, "the original wreck can be removed to completion");
        Seq<BuildPlan> jobs = Seq.with(new BuildPlan(2, 3, 0, Blocks.salvo), new BuildPlan(4, 5, 0, Blocks.copperWall));
        GunRow.funded(jobs, 12);
        expect(jobs.size == 1 && jobs.first().block == Blocks.copperWall, "do not wait for graphite to repair a wall");
        core.items.set(Items.copper, 6);
        jobs.add(new BuildPlan(6, 5, 0, Blocks.copperWall));
        GunRow.funded(jobs, 12);
        expect(jobs.size == 1, "do not spend the same six copper twice");
        core.items.set(Items.copper, 2000);

        GunRow row = new GunRow(16, 20, 0, 2, 6);
        row.item = Items.silicon;
        Building tap = put(Blocks.unloader, 14, 20);
        tap.configured(Seat.player.unit(), row.item);
        var plans = Seq.with(new BuildPlan(14, 20, 0, Blocks.unloader, row.item));
        row.rememberSource(plans, true);
        put(Blocks.conveyor, 15, 20);
        put(Blocks.conveyor, 16, 20);
        put(Blocks.underflowGate, 17, 20);
        var gun = (ItemTurret.ItemTurretBuild)put(Blocks.salvo, 16, 21);
        expect(!row.reserveAmmo(core), "no permission for another player's tap");
        Deed.take(tap, "cmd");
        tap.configured(Seat.player.unit(), Items.graphite);
        expect(!row.reserveAmmo(core) && tap.config() == Items.graphite, "preserve a manual config change");
        tap.configured(Seat.player.unit(), Items.silicon);
        core.items.set(Items.silicon, 400);
        expect(!row.reserveAmmo(core), "healthy stock stays put");
        core.items.set(Items.silicon, 0);
        put(Blocks.duo, 18, 20);
        expect(!row.reserveAmmo(core), "shared output");
        world.tile(18, 20).setAir();
        world.build(15, 20).handleItem(tap, Items.silicon);
        expect(!row.reserveAmmo(core), "wait until the last silicon has passed");
        for(int i = 0; i < 90; i++) logic.update();
        expect(gun.hasAmmo(), "last silicon arrived");
        gun.ammo.clear();
        gun.totalAmmo = 0;
        expect(row.reserveAmmo(core) && tap.config() == Items.copper && row.item == Items.copper, "switch a dedicated exhausted line");
        for(int i = 0; i < 240; i++) logic.update();
        expect(gun.hasAmmo(), "copper actually arrived");
        escort(gun);
        world.tile(16, 21).setAir();
        put(Blocks.scatter, 16, 21);
        for(int x = 15; x <= 17; x++){
            world.tile(x,20).setAir();
            put(x == 17 ? Blocks.underflowGate : Blocks.conveyor, x, 20);
        }
        tap.configured(lead, Items.lead);
        row.item = Items.lead;
        Deed.take(tap, "solo");
        core.items.set(Items.metaglass, 500);
        expect(row.reserveAmmo(core) && tap.config() == Items.metaglass, "isolated scatter feed returns to glass");
        localSupply();
        supplyBeforeBuilding();
        glass();
        Seat.player.clearUnit();
        expect(GunRow.gaps().isEmpty(), "defer repairs until the builder respawns");
        captureNames();
        largeWall();
        brownout();
        partialSupply();
    }
}
