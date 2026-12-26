package claudectl;

import arc.func.*;
import arc.math.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.production.*;
import mindustry.world.blocks.storage.CoreBlock.*;
import mindustry.world.blocks.units.*;

import static mindustry.Vars.*;

/**
 * What to do next, by one rule instead of a list of cases. First the line: how long until a wave comes that the turrets don't
 * hold, against how long it takes to have enough of them. While there is time everything goes into growth, and of all that
 * could be built the one goes first that has earned back soonest what it takes, the waiting for its price included. What a
 * thing is worth follows from what is wanted: the part an item has in the price of the next purchases, divided by what is
 * there and on its way. So copper is dear while there is none, and a store that is full makes its drills worthless.
 */
final class MainLine{
    /** minutes that count: what comes in during them is as good as there, what earns back later isn't worth it */
    static final float soon = 5f, horizon = 14f;

    private static final boolean opening = !Boolean.getBoolean("claudectl.noopening");

    private double stalled = -1e9;
    private final Solo s;
    private double told = -1e9;

    MainLine(Solo s){
        this.s = s;
    }

    /** One thing that could be built: what it takes, what it brings a minute, how long the hands are busy with it. */
    static final class Offer{
        final String name;
        final ObjectFloatMap<Item> takes = new ObjectFloatMap<>(), brings = new ObjectFloatMap<>();
        /** minutes of building, and until it runs after that */
        float work, late;
        /** what it is worth besides what it brings, as a part of everything that comes in */
        float bonus;
        final Boolp go;
        /** what a mine is for */
        @Nullable Item digs;
        float wait, back, most = 999;

        Offer(String name, Boolp go){
            this.name = name;
            this.go = go;
        }

        Offer block(Block b, float n){
            for(ItemStack i : b.requirements) takes.increment(i.item, 0f, i.amount * n * state.rules.buildCostMultiplier);
            work += b.buildTime * n / 3600f;
            return this;
        }

        Offer brings(Item i, float n){
            brings.increment(i, 0f, n);
            return this;
        }
    }

    private CoreBuild core;
    private final ObjectFloatMap<Item> price = new ObjectFloatMap<>();

    private float have(Item i){
        //the turrets that stand need something to shoot
        int guns = Solo.turrets().size;
        return Math.max(0, core.items.get(i) - (i == Items.copper ? 30 + Math.min(270, 5 * guns) : i == Items.graphite && guns > 6 ? 30 : 0) - s.keep.get(i, 0));
    }

    /** What each item is worth: its part in the prices of what is wanted, over what there is of it. */
    private void prices(Seq<Offer> offers, @Nullable ItemTurret gun, int guns){
        price.clear();
        ObjectFloatMap<Item> stock = new ObjectFloatMap<>();
        for(Item i : content.items()) stock.put(i, core.items.get(i) + soon * s.income(i) + 40f);
        Seq<ObjectFloatMap<Item>> wish = new Seq<>();
        for(Offer o : offers) wish.add(o.takes);
        if(gun != null){
            Offer o = new Offer("guns", () -> false).block(gun, Math.max(2, guns));
            wish.add(o.takes, o.takes);
        }
        //better drills and what is made of silicon are wanted long before they can be offered
        Offer later = new Offer("later", () -> false).block(Blocks.pneumaticDrill, 8).block(Blocks.graphitePress, 1).block(Blocks.siliconSmelter, 1).block(Blocks.airFactory, 1);
        later.takes.increment(Items.silicon, 0f, 90);
        wish.add(later.takes);
        if(Solo.shells){
            ObjectFloatMap<Item> shells = s.better();
            if(shells.size > 0) wish.add(shells, shells);
        }
        //what the best gun is made of has to be dug long before the first one can be paid
        ItemTurret dream = Boolean.getBoolean("claudectl.nodream") ? null : s.dream();
        if(dream != null && dream != gun) wish.add(new Offer("dream", () -> false).block(dream, 4).takes);
        for(var w : wish){
            float all = 0;
            for(var e : w) all += e.value / stock.get(e.key, 40f);
            if(all <= 0) continue;
            for(var e : w) price.increment(e.key, 0f, e.value / stock.get(e.key, 40f) / all / wish.size);
        }
        for(Item i : content.items()){
            float p = price.get(i, 0f) / stock.get(i, 40f);
            //what the core can't take any more is worth nothing
            float full = core.items.get(i) / (float)core.storageCapacity;
            price.put(i, p * Mathf.clamp((0.95f - full) * 4f, 0.02f, 1f));
        }
        Worth.put(price);
    }

    private void rate(Offer o, float income){
        float cost = 0, gain = 0;
        o.wait = 0;
        for(var e : o.takes){
            cost += price.get(e.key, 0f) * e.value;
            float miss = e.value - have(e.key);
            if(miss > 0) o.wait = Math.max(o.wait, s.income(e.key) < 4 ? 999 : miss / s.income(e.key));
        }
        for(var e : o.brings) gain += price.get(e.key, 0f) * e.value;
        gain += o.bonus * income;
        //while the hands are at it they do nothing else: that time costs what comes in meanwhile
        float work = o.work / Math.max(0.3f, hands());
        o.back = gain <= 0 ? 999 : (cost + work * income * 0.5f) / gain + o.late + work;
    }

    /** how fast we build, megas that were called along included */
    private float hands(){
        if(s.units.report()!=null){
            Unit pilot=player().unit();
            return ((pilot!=null && pilot.canBuild()?pilot.type.buildSpeed:0)+s.units.hands())*
                state.rules.buildSpeed(player().team());
        }
        float v = 0;
        for(Unit u : player().team().data().units) if(u.canBuild() && (u == player().unit() || u.type == UnitTypes.mega || u.type == UnitTypes.poly)) v += u.type.buildSpeed;
        return v * state.rules.buildSpeed(player().team());
    }

    private static Player player(){
        return Seat.player;
    }

    /** minutes until that wave comes */
    private static float until(int wave){
        float gap = state.rules.waveTimer ? Math.max(0.2f, state.rules.waveSpacing / 3600f) : 3f, first = state.rules.waveTimer ? state.wavetime / 3600f : 1f;
        return first + (wave - state.wave) * gap;
    }

    /** the wave that the guns are being put up for, 0 when none is called early */
    int leap;

    /**
     * How far to jump: for every wave ahead what its guns take to stand, against the waiting it saves to call all until there
     * one after the other. @return how many more guns of that kind the best one takes
     */
    private int jump(ItemTurret kind, float enough, CoreBuild core){
        float gap = Math.max(0.3f, state.rules.waveSpacing / 3600f), best = 0;
        int guns = 0, end = Skip.end();
        ItemTurret fallback=(ItemTurret)(GunRow.established(core)?Blocks.salvo:Blocks.duo);
        for(int w = state.wave + 2; w <= Math.min(state.wave + 14, end); w++){
            int n = s.count(kind.targetGround ? kind : fallback, w, 1.15f * s.heap(w), core, true, false) + s.count(kind.targetAir ? kind : fallback, w, 1.15f * s.heap(w), core, false, true) - 1;
            float up = n <= 1 ? 0 : 0.5f + 0.1f * n + later(new Offer("guns", () -> false).block(kind, n), null);
            if(n >= 40 || up > 60) break;
            int left = w - state.wave;
            //those that come by themselves while we build
            float saved = left * gap - up - Math.max(0, left - up / gap) * 0.22f;
            if(saved > best){
                best = saved;
                leap = w;
                guns = n;
            }
        }
        return guns;
    }

    /** One natural-wave decision shared by defense and industry. All times
     * are game minutes. Calling a wave early is a separate optional bid. */
    record Forecast(int wave,boolean air,boolean known,float left,boolean established,
                    ItemTurret preferred,int requested,ItemTurret kind,int need,
                    Offer line,float up,float ready,Neck aim){
        static final float allowance=.5f;
        // No observed gap still needs time for a first response at the
        // edge of the inspected waves. Do not lend an infinite horizon.
        float slack(){return left-(need>0?ready:.9f)-allowance;}
        boolean due(){return need>0 && slack()<=0;}
        boolean publish(IndustryWindow dest){
            String why=!known?"unknown":wave==0?"bounded":air?"air":"ground";
            return dest.update(wave,left*60,known?slack()*60:0,why,line.takes);
        }
    }

    private Forecast shared;
    private double sharedTick=-1;
    private int sharedWave;
    private float sharedMargin;
    private CoreBuild sharedCore;

    Forecast forecast(CoreBuild core,float enough){
        this.core=core;
        if(shared!=null && sharedTick==state.tick && sharedCore==core && sharedWave==state.wave &&
            sharedMargin==enough) return shared;
        boolean known=false,air=false;
        int wave=0;
        int first=state.enemies>0 && state.wave>1?state.wave-1:state.wave;
        for(int w=first;w<=state.wave+12;w++){
            float sky=s.at(true,w),ground=s.at(false,w);
            known|=Float.isFinite(sky) || Float.isFinite(ground);
            if(!(Math.min(sky,ground)>=(w<state.wave?.8f:enough))){
                air=sky<ground;
                wave=w;
                break;
            }
        }
        boolean established=GunRow.established(core);
        ItemTurret kind = s.liked instanceof ItemTurret t && (!established || !GunRow.starter(t)) &&
            (wave == 0 || (air ? t.targetAir : t.targetGround)) ? t : (ItemTurret)(established?Blocks.salvo:Blocks.duo);
        int need = wave == 0 ? 0 : s.count(kind, wave, enough, core, !air, air);
        // A clear lookahead is a lower bound. Never lend time beyond it.
        float left=wave==0?until(state.wave+13):wave<state.wave?0:Math.max(0,until(wave));
        ItemTurret original=kind;
        int base=need;
        Offer line = new Offer("guns", () -> s.gun(core)).block(kind, need);
        float up = 0.8f + 0.1f * need, ready = up + later(line, null);
        // Try cheaper effective alternatives only for a real, late defense bid.
        if(Solo.shells && need > 0 && ready > left){
            for(Block b : content.blocks()){
                if(!(b instanceof ItemTurret t) || t == kind || established && GunRow.starter(t) || t.size > 3 ||
                    (air ? !t.targetAir : !t.targetGround) || Plan.available(t) != null || Solo.ammo(t, core) == null) continue;
                int n = s.count(t, wave, enough, core, !air, air);
                Offer o = new Offer("guns", () -> s.gun(core)).block(t, n);
                float r = 0.8f + 0.1f * n + later(o, null) + (n >= 40 ? 10 : 0);
                if(r >= ready * 0.8f) continue;
                ready = r;
                up = 0.8f + 0.1f * n;
                line = o;
                need = n;
                kind = t;
            }
        }
        sharedTick=state.tick;
        sharedWave=state.wave;
        sharedCore=core;
        sharedMargin=enough;
        shared=new Forecast(wave,air,known,left,established,original,base,kind,need,line,up,ready,GunRow.aim);
        if(IndustryWindow.trace && Auto.board.managed && (state.tick>=traceAt || state.tick<traceAt-600)){
            traceAt=state.tick+600;
            Auto.log("strategy","forecast","wave="+wave+" air="+air+" horizon="+Math.round(left*60)+
                "s need="+need+" ready="+Math.round(ready*60)+"s slack="+Math.round(shared.slack()*60)+"s");
        }
        return shared;
    }

    private double traceAt;

    boolean run(CoreBuild core, float enough){
        this.core = core;
        s.learn();
        var installed = Solo.turrets();
        int guns = installed.size, dry = installed.count(t -> !t.hasAmmo() && Solo.ammo((ItemTurret)t.block, core) != null);
        int empty = GunInvestment.enabled ? installed.count(t -> !t.hasAmmo()) : dry;
        Forecast f=forecast(core,enough);
        GunRow.aim=f.aim;
        int wave=f.wave, need=f.requested;
        boolean established=f.established;
        ItemTurret kind=f.preferred;
        float left=wave==0?99:f.left;

        without.setLength(0);
        Seq<Offer> l = new Seq<>();
        for(String i : new String[]{"copper", "lead", "titanium"}) add(l, mine(content.item(i)));
        add(l, press());
        add(l, smelter());
        add(l, drills());
        add(l, carriers());
        prices(l, kind, need);
        float income = 0;
        for(Item i : content.items()) income += price.get(i, 0f) * s.income(i);
        for(Offer o : l) rate(o, income);
        l.sort(o -> o.wait + o.back);

        //copper pays for everything, its own drills too: as long as next to none comes in nothing else is worth waiting for
        GunRow.comes = s.income(Items.copper);
        if(opening && s.income(Items.copper) < 90){
            Offer first = l.find(o -> o.digs == Items.copper);
            if(first != null && (left > 0.7f || guns >= 2)){
                //two hands dig the first copper, that doesn't count as income yet. They bring enough within a minute or two
                if(first.wait <= 0){
                    if(first.go.get()) return true;
                }else if(first.takes.get(Items.copper, 0f) - have(Items.copper) < 150){
                    if(state.tick < stalled || state.tick - stalled > 60 * 600) stalled = state.tick;
                    if(state.tick - stalled < 60 * 120) return false;
                }
            }
        }

        //never spend the last of what nothing brings in yet: what digs it could not be paid any more
        for(Offer base : l.copy()) if(base.digs != null && base.wait <= 0 && s.income(base.digs) < 25) l.removeAll(o -> o != base && later(base, o) > 90);

        //waves that can be called early: the one worth getting ready for, and all until there in one go
        leap = 0;
        boolean jump = false;
        if(Skip.on() && !f.due() && (need == 0 || left > 2.5f)){
            int n = jump(kind, enough, core);
            if(leap > 0 && n > 0 && n >= need){
                need = n;
                jump = true;
            }
            //growing comes first, but only what is paid back while there are still waves to skip
        }

        // A voluntary jump never extends the natural deadline for industry.
        Offer line;
        float up,ready;
        s.force=null;
        if(jump){
            line=new Offer("guns",()->s.gun(core)).block(kind,need);
            up=.8f+.1f*need;
            ready=up+later(line,null);
            left=99;
        }else{
            line=f.line;
            up=f.up;
            ready=f.ready;
            need=f.need;
            kind=f.kind;
            if(kind!=f.preferred) s.force=kind;
        }
        boolean more = guns < (core.items.get(Items.copper) > Math.min(2500, core.storageCapacity * 0.8f) ? 200 : 120) && dry <= 2 + guns / 4 && (guns < Solo.hands || s.byHand() < Solo.hands), due = !jump && f.due();
        if(state.tick - told > 60 * 60) tell(guns, f.left, f.need, f.kind, f.ready, l);
        if(due && more){
            //what makes the guns come sooner goes before them, as long as that is in time
            for(Offer o : l){
                if(left < 0.4f || o.wait > 2f || o.wait + later(line, o) + o.late + up >= Math.min(ready + (left > ready ? left - ready : 0), Math.max(left, ready - 0.5f))) continue;
                if(o.wait > 0) return false;
                if(o.go.get()) return true;
            }
            if(s.gun(core,GunInvestment.due(wave,need,left,ready))) return true;
        }
        //while guns are being saved for, only what brings its price back before they are due
        float until = due ? Math.max(0.5f, left - up) : jump ? horizon * 0.4f : horizon;
        l.removeAll(o -> o.back > Math.min(until, o.most) || o.wait > 90);
        if(l.any()){
            Offer best = l.first();
            for(Offer o : l){
                if(o.wait > 0) continue;
                //something that can be had at once goes before the better one, if that one comes no later for it
                if(o != best && best.wait > 0 && later(best, o) > best.wait) continue;
                if(o.go.get()) return true;
            }
            if(best.wait > 0 && best.wait < 3f && !due) return false;
        }
        if(s.faster(core)) return true;
        if(jump && !due && more && s.gun(core,new GunInvestment.Request(GunInvestment.Cause.jump,leap,need,left,ready))) return true;
        if(!due && s.bigger(core)) return true;
        //nothing left that pays: what comes in makes the line stronger
        //guns that hands have to feed make it no stronger
        if(!more || due || !s.surplus(core) || GunRow.fed && s.byHand() > 12) return false;
        if(GunInvestment.enabled && (empty > 2+guns/4 || need==0)) return false;
        var extra = new GunInvestment.Request(GunInvestment.Cause.surplus,wave,need,left,ready);
        if(s.gun(core,extra)) return true;
        //the best one waits for something that is short: the rest of the store needn't
        s.force = s.plenty(core);
        if(established && GunRow.starter(s.force)) s.force=null;
        return s.force != null && s.gun(core,extra);
    }

    /** What the hands dig while there is nothing to build: the dearer of the two that they can. */
    @Nullable Item byHand(CoreBuild core){
        Item best = null;
        for(Item i : new Item[]{Items.copper, Items.lead}) if(indexer.hasOre(i) && core.items.get(i) < core.storageCapacity * 0.9f && (best == null || price.get(i, 0f) > price.get(best, 0f))) best = i;
        return best;
    }

    private double surveyAt, leadAt, lastRemoval, yieldUntil;
    private float lastX,lastY;
    private final Seq<Building> sites=new Seq<>();

    void resetIdle(){
        shared=null;
        sharedCore=null;
        traceAt=0;
        surveyAt=leadAt=yieldUntil=0;
        lastRemoval=-1e6;
        sites.clear();
        Auto.board.clearance.reset();
    }

    /** Resolve conflicts before construction. Clear industrial land in
     * short runs between orders. Only unrelated rubble waits for idle time. */
    void survey(CoreBuild core,Board board){
        if(state.tick<surveyAt) return;
        surveyAt=state.tick+240;
        sites.clear();
        boolean opening=Solo.turrets().count(t->t.hasAmmo())<2 ||
            !core.team.data().buildings.contains(b->b instanceof Drill.DrillBuild d && d.dominantItem!=null);
        if(Team.derelict.data().buildings.isEmpty() || core.healthf()<0.9f || opening && !board.clearance.pending() ||
            Groups.unit.contains(u->u.team==state.rules.waveTeam && u.within(core,33*tilesize))){
            Swarm.offer(sites);
            return;
        }
        sites.addAll(board.clearance.survey(core));
        if(opening) sites.removeAll(b->!board.clearance.needed(b));
        if(Swarm.automatic || Swarm.count()>1){
            orderSites(Seat.player.unit());
            Swarm.offer(sites);
        }
    }

    private void orderSites(Unit u){
        boolean recent=state.tick-lastRemoval<240;
        float x=recent?lastX:u.x, y=recent?lastY:u.y;
        sites.sort(b->Auto.board.clearance.rank(b,u,x,y));
    }

    /** A short turn between construction orders. Helpers may keep working
     * on separate ruins while the lead lays a configured machine. */
    boolean prepare(CoreBuild core,boolean idle){
        if(state.tick<leadAt || sites.isEmpty() || !Pilot.queueEmpty() || state.gameOver ||
            Groups.unit.contains(u->u.team==state.rules.waveTeam && u.within(core,33*tilesize))) return false;
        Unit u=Seat.player.unit();
        SiteClearance area=Auto.board.clearance;
        orderSites(u);
        Building anchor=null;
        int orders=0;
        for(int i=0;i<sites.size;i++){
            Building b=sites.get(i);
            boolean needed=area.needed(b), nearby=area.nearby(b);
            if(!idle && !needed && (!nearby || state.tick<yieldUntil)) break;
            if(anchor!=null && (needed!=area.needed(anchor) || !b.within(anchor,7*tilesize))) continue;
            if(!needed && !nearby && !u.within(b,Pilot.buildRange(u)+12*tilesize)) continue;
            if(!area.eligible(b) || !Plan.clearRuin(b)) continue;
            sites.remove(i--);
            if(anchor==null) anchor=b;
            Auto.log("solo","salvage",(needed?"blueprint":nearby?"district":"land")+" removal "+b.block.name+" at "+b.tile.x+","+b.tile.y);
            if(++orders>=4) break;
        }
        if(anchor==null) return false;
        Pilot.digItem=null;
        Pilot.digTile=null;
        lastRemoval=state.tick;
        lastX=anchor.x;
        lastY=anchor.y;
        leadAt=state.tick+10;
        if(!area.needed(anchor)) yieldUntil=state.tick+120;
        return true;
    }

    void idle(CoreBuild core){
        prepare(core,true);
    }

    /** What it reckoned with, once a minute. */
    private void tell(int guns, float left, int need, ItemTurret kind, float ready, Seq<Offer> l){
        told = state.tick;
        StringBuilder b = new StringBuilder();
        if(leap > 0) b.append("jump candidate ").append(leap).append(", natural waves: ");
        b.append(guns).append(" guns hold ").append(need==0?"at least ":"").append(Strings.fixed(left, 1) + " min").append(" (air ").append(Strings.fixed(Math.min(99, s.at(true, state.wave + 3)), 2)).append(", ground ").append(Strings.fixed(Math.min(99, s.at(false, state.wave + 3)), 2)).append(')').append(need == 0 ? "" : ", " + need + " " + kind.name + " could stand in " + (ready > 90 ? "never" : Strings.fixed(ready, 1) + " min")).append(" · worth ");
        float max = 0;
        for(Item i : content.items()) max = Math.max(max, price.get(i, 0f));
        for(String i : new String[]{"copper", "lead", "graphite", "silicon", "titanium"}) b.append(i, 0, 2).append(' ').append(Math.round(100 * price.get(content.item(i), 0f) / Math.max(1e-9f, max))).append(' ').append('(').append(core.items.get(content.item(i))).append('+').append(Math.round(s.income(content.item(i)))).append(") ");
        b.append("· ").append(l.toString(", ", o -> o.name + " " + (o.wait > 0 ? Strings.fixed(Math.min(99, o.wait), 1) + "+" : "") + Strings.fixed(Math.min(99, o.back), 1))).append(without.length() == 0 ? "" : " · not " + without);
        for(var g : Broods.extra()) b.append(" · their factory: ").append(g.unitAmount).append(' ').append(g.type.name).append(" from wave ").append(g.begin).append(", every ").append(g.spacing);
        Auto.log("solo", "main line", b.toString());
    }

    /** When the one could be paid if the other is bought first. */
    private float later(Offer one, @Nullable Offer first){
        float t = 0;
        for(var e : one.takes){
            float miss = e.value - have(e.key) + (first == null ? 0 : first.takes.get(e.key, 0f)), comes = s.income(e.key) + (first == null ? 0 : first.brings.get(e.key, 0f));
            if(miss > 0) t = Math.max(t, comes < 2 ? 999 : miss / comes);
        }
        return t;
    }

    private static void add(Seq<Offer> l, @Nullable Offer o){
        if(o != null) l.add(o);
    }

    // ---- what can be had ----

    /** why something isn't among the offers */
    private final StringBuilder without = new StringBuilder();

    private @Nullable Offer no(String what, String why){
        without.append(without.length() == 0 ? "" : ", ").append(what).append(": ").append(why);
        return null;
    }

    private @Nullable Offer mine(@Nullable Item i){
        if(i == null || !indexer.hasOre(i)) return null;
        if(s.strategy.pending(i)) return no("mine " + i.name,"waiting for a funded grid");
        if(!s.may("mine " + i.name)) return no("mine " + i.name, "refused just now");
        Drill d = s.digger(i, core);
        if(d == null) return no("mine " + i.name, "no drill");
        if(Solo.lode){
            Lode v = s.lode(i, d, core, 6);
            if(v == null){
                s.want(i);
                return no("mine " + i.name, "nothing within reach");
            }
            Offer o = new Offer("mine " + i.name, () -> s.dig(i, v, d, core)).block(d, v.drills).block(Blocks.conveyor, 1.1f * (v.way + v.along) + 3);
            o.late = v.late;
            o.digs = i;
            if(v.out) o.most = Lode.visit;
            return o.brings(i, v.made);
        }
        Tile at = s.field(i, core);
        if(at == null){
            //nothing left on this side: the ground beyond the line is what there is to win, as soon as the line holds
            if(i == Items.copper && s.income(i) < 600) s.starved = true;
            return no("mine " + i.name, "no field");
        }
        Solo.Way w = s.way(i, core, at, d, 6);
        if(w == null) return no("mine " + i.name, "no way in");
        Offer o = new Offer("mine " + i.name, () -> s.dig(i.name, w.drills)).block(d, w.drills).block(Blocks.conveyor, 1.15f * w.length + 6);
        o.late = w.length / 8f / 60f + 0.2f;
        o.digs = i;
        return o.brings(i,w.drills*Spot.perMinute(d,i)*0.8f);
    }

    private @Nullable Offer press(){
        if(!s.starter(core,Items.graphite)) return null;
        if(Auto.board.planned(Blocks.graphitePress) || Auto.board.planned(Blocks.multiPress)) return null;
        Item coal = Items.coal;
        if(!(Blocks.graphitePress instanceof GenericCrafter p) || Plan.available(p) != null || !indexer.hasOre(coal)) return null;
        if(!s.may("press")) return no("press", "refused just now");
        if(!Solo.lode && s.misses.get("press", 0) >= 8) return no("press", "refused too often");
        Drill d = s.digger(coal, core);
        if(Solo.lode && d != null){
            Lode v = s.pressed(d, core);
            if(v == null){
                s.want(coal);
                return no("press", "no coal within reach");
            }
            Offer o = new Offer("press", () -> s.press(core, v, d)).block(p, 1).block(d, v.drills).block(Blocks.conveyor, 1.1f * (v.way + v.along) + 6);
            o.late = v.late + 0.2f;
            if(v.out) o.most = Lode.visit;
            return o.brings(Items.graphite, v.made);
        }
        Tile at = d == null ? null : s.pit(core);
        if(at == null) return no("press", d == null ? "no drill" : "no coal");
        float far = at.dst(core) / tilesize;
        Building line = Solo.presses() == 0 ? null : Solo.join(Items.graphite, core, at, 35);
        if(line != null) far = line.dst(at) / tilesize;
        Offer o = new Offer("press", () -> s.press(core, 99)).block(p, 1).block(d, Onsite.balanced(p, d) + 1).block(Blocks.conveyor, 1.2f * far + 6);
        o.late = far / 8f / 60f + 0.4f;
        return o.brings(Items.graphite, 0.8f * p.outputItem.amount * 3600f / p.craftTime);
    }

    private @Nullable Offer smelter(){
        if(!s.starter(core,Items.silicon)) return null;
        if(Auto.board.planned(Blocks.siliconSmelter) || Auto.board.planned(Blocks.siliconCrucible)) return null;
        if(!(Blocks.siliconSmelter instanceof GenericCrafter m) || Plan.available(m) != null || !indexer.hasOre(Items.coal) || !indexer.hasOre(Items.sand)) return null;
        if(!s.may("smelter")) return no("smelter", "refused just now");
        if(!Solo.lode && s.misses.get("smelter", 0) >= 6) return no("smelter", "refused too often");
        Drill d = s.digger(Items.coal, core);
        Tile at = d == null ? null : s.coal(core);
        if(at == null) return no("smelter", d == null ? "no drill" : "no coal");
        Building line = Solo.join(Items.silicon, core, at, 90);
        float far = (line == null ? at.dst(core) : line.dst(at)) / tilesize;
        Offer o = new Offer("smelter", () -> s.smelt(core)).block(m, 1).block(d, 9).block(Blocks.combustionGenerator, 1).block(Blocks.battery, 1).block(Blocks.conveyor, 1.2f * far + 25);
        o.late = far / 8f / 60f + 0.6f;
        return o.brings(m.outputItem.item, 0.7f * m.outputItem.amount * 3600f / m.craftTime);
    }

    private @Nullable Offer drills(){
        if(!s.may("better drills")) return null;
        Solo.Better b = s.better(core, 6);
        if(b == null) return null;
        Offer o = new Offer("better drills", () -> s.order("better drills", b.old.toString("\n", x -> "build " + b.to.name + " " + x.tile.x + "," + x.tile.y))).block(b.to, b.old.size);
        for(Building x : b.old){
            Drill.DrillBuild k = (Drill.DrillBuild)x;
            Drill was = (Drill)k.block;
            for(ItemStack i : was.requirements) o.takes.increment(i.item, 0f, -i.amount * state.rules.deconstructRefundMultiplier * state.rules.buildCostMultiplier);
            float more = Math.max(0,DrillFlow.capacity(k,b.to)-DrillFlow.capacity(k));
            //coal and sand count as what is made of them
            if(k.dominantItem == Items.coal) o.brings(Items.graphite, more / 2f);
            else if(k.dominantItem == Items.sand) o.brings(Items.silicon, more / 2f);
            else o.brings(k.dominantItem, more);
        }
        return o;
    }

    /** Baseline mining value. An idle factory may later be lent to FlightOrder. */
    private @Nullable Offer carriers(){
        Solo.Hangar h = s.hangar(core);
        if(h == null) return no("carriers", "have them or can't");
        Offer o = new Offer("carriers", h.go);
        for(var e : h.takes) o.takes.put(e.key, e.value);
        o.takes.increment(Items.silicon, 0f, 60);
        o.takes.increment(Items.lead, 0f, 30);
        o.work = h.work;
        o.late = 1.8f;
        o.bonus = 0.08f;
        return o.brings(Items.copper, 40).brings(Items.lead, 25);
    }
}
