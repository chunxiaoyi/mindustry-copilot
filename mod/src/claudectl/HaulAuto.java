package claudectl;

import arc.struct.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.blocks.logic.LogicBlock.*;
import mindustry.world.blocks.logic.*;

import static mindustry.Vars.*;

/** Idle small units carry what is short. The thinking is in {@link Haul}; this ties it to the board, the player and the server. */
public class HaulAuto extends Algo{
    private Haul.Manager man;
    private long carried, since;
    private final ObjectSet<String> asked = new ObjectSet<>();
    /** needs on the board with our name on them */
    private final Seq<Board.Need> taken = new Seq<>();
    private static final String me = "small carriers";
    /** the army wants every gun, also the small ones */
    private boolean away;

    HaulDemand demand(){
        if(!on || away || man==null) return HaulDemand.none(carried);
        var d=man.demand;
        int busy=man.team.data().units.count(man::assigned);
        return new HaulDemand(d.production(),d.defense(),d.urgency(),d.tripTicks(),busy,man.delivered,d.available());
    }

    boolean assigned(Unit u){ return man!=null && man.assigned(u); }

    boolean permitsFlights(){
        return on && !away && man!=null && !man.refused && man.maxPosts>0 && man.strays.isEmpty() &&
            !man.posts.contains(p->p.at!=null && (!p.holds() || !p.at.enabled || Haul.off(p.at)));
    }

    boolean needsPost(mindustry.world.blocks.storage.CoreBlock.CoreBuild core){
        return man==null || !man.posts.contains(p->p.core==core && p.at!=null && p.holds());
    }

    HaulAuto(){
        super("haul", 60, "idle small units carry shells and materials from the core to where they are short");
        //a friend took our processor or its switch down: that is an answer
        arc.Events.on(BlockBuildBeginEvent.class, e -> {
            if(man == null || !e.breaking || e.team != player.team() || e.unit == null || e.unit == player.unit()) return;
            if(man.posts.contains(p -> Math.abs(p.x - e.tile.x) <= 2 && Math.abs(p.y - e.tile.y) <= 1)){
                man.refused = true;
                Auto.log(name, "somebody takes the processor at " + e.tile.x + "," + e.tile.y + " down", "carry no more on this map (auto haul again)");
            }
        });
    }

    private Haul.Manager man(){
        if(man != null && man.team == player.team()) return man;
        return man = new Haul.Manager(player.team(), new Haul.Manager.Out(){
            @Override
            public void write(LogicBuild p, byte[] config){
                var owner=man;
                var post=owner.posts.find(q->q.at==p);
                if(post==null) return;
                String sent=post.sent;
                Gate.run(() -> {
                    if(owner.posts.contains(post,true) && post.sent==sent && post.holds() && post.sent!=null)
                        Call.tileConfig(player,p,config);
                });
            }

            @Override
            public boolean reserved(Building b){
                if(Pilot.targets.containsKey(b)) return true;
                // Managed unit factories accept two batches even while idle.
                // Only the production controller knows which batch was ordered.
                return Auto.board.managed && (b.block instanceof mindustry.world.blocks.units.UnitFactory ||
                    b.block instanceof mindustry.world.blocks.units.Reconstructor);
            }

            @Override
            public void received(Haul.Want w,long amount){
                SupplyNetwork.received(w.b,w.item,amount);
            }

            @Override
            public boolean mine(Building b){
                return Deed.holds(b,name);
            }

            @Override
            public void ask(String key, Seq<BuildPlan> plans, float urgency, String why){
                Board.Need n = Auto.board.post(name, key, Board.Kind.BUILD, plans.first().x, plans.first().y, urgency, 60 * 20, why);
                n.plans.clear();
                n.plans.addAll(plans);
                asked.add(key);
            }

            @Override
            public void done(String key){
                Auto.board.drop(key);
                asked.remove(key);
            }

            @Override
            public boolean personal(Unit u){
                return Herd.personal(u);
            }

            @Override
            public void arrived(LogicBuild p){
                Deed.take(p, name);
            }

            @Override
            public void log(String saw, String did){
                Auto.log(name, saw, did);
            }
        });
    }

    @Override
    public void run(Board board){
        boolean lent = Army.instance != null && Army.instance.callsAll();
        if(lent && !away) stop();
        away = lent;
        if(lent) return;
        Haul.Manager m = man();
        //what others want by hand comes along
        m.extra.clear();
        for(Board.Need n : board.all(Board.Kind.SUPPLY)){
            Slice.breathe();
            Building b = world.build(n.x, n.y);
            if(n.by.equals(name)) continue;
            if(b == null || n.item == null || b.team != player.team()) continue;
            if(m.out.reserved(b) && !n.by.equals("cmd")) continue;
            Haul.Want w = Haul.supply(b, n.item, board.urgency(n));
            if(w == null) continue;
            m.extra.add(w);
            boolean served = m.posts.contains(p -> p.at != null && !p.resting && !Haul.off(p.at) && p.holds() &&
                p.served.contains(w.key()) && player.team().data().units.contains(u->u.controller() instanceof mindustry.ai.types.LogicAI l && l.controller==p.at));
            if(n.taken == null && served){
                n.taken = me;
                taken.add(n);
            }else if(me.equals(n.taken) && !served) n.taken = null;
        }
        m.tick();
        carried=m.delivered;
        //guns under fire: small carriers would only die there, a unit from the core has armour and costs nothing
        for(Haul.Want w : m.unsafe){
            if(!(w.b instanceof mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild g)) continue;
            float full = g.totalAmmo / (float)((mindustry.world.blocks.defense.turrets.ItemTurret)g.block).maxAmmo;
            String key = "haul:hand:" + g.tile.x + "," + g.tile.y;
            if(full >= 0.5f){
                board.drop(key);
                continue;
            }
            Board.Need n = board.post(name, key, Board.Kind.SUPPLY, g.tile.x, g.tile.y, full < 0.15f ? 70 : 45, 60 * 15, w.item.name + " for a " + g.block.name + " that enemy guns reach, small carriers would die there");
            n.item = w.item;
            n.amount = Math.max(1, (((mindustry.world.blocks.defense.turrets.ItemTurret)g.block).maxAmmo - g.totalAmmo) / w.each);
        }
        if(m.state != null && m.look.shortOf() > 0 && player.team().core()!=null) board.post(name, "haul:none", Board.Kind.TELL, (int)(player.team().core().x / tilesize), (int)(player.team().core().y / tilesize), 20, 60 * 15, m.look.shortOf() + " machines wait for items and nobody carries: " + m.state);
    }

    /** Another world, as a rule; if it is still the same one, the processors stop too. */
    @Override
    public void reset(){
        stop();
        man = null;
        away = false;
        carried = 0;
        since = (long)state.tick;
    }

    /** Works after an error too, and twice in a row. The processors stay ours, so that switching on again goes on with them. */
    @Override
    public void stop(){
        unpost();
        if(man != null) man.stop();
    }

    /** They are meant to go on while we are away: a base that everybody has left still needs its shells. */
    @Override
    public void leave(){
        unpost();
    }

    private void unpost(){
        for(Board.Need n : taken) if(me.equals(n.taken)) n.taken = null;
        taken.clear();
        for(String k : asked) Auto.board.drop(k);
        asked.clear();
        for(Board.Need n : Auto.board.all(null)) if(n.by.equals(name)) Auto.board.drop(n.key);
    }

    @Override
    public String set(String words){
        if(words.equals("again")){
            if(man != null) man.refused = false;
            return "may put its processor up again";
        }
        if(words.equals("adopt")){
            int n = man().adopt();
            return n == 0 ? "no processor with a program of mine stands about" : "took over " + n + " processor" + (n > 1 ? "s" : "");
        }
        if(words.startsWith("posts ")){
            man().maxPosts = Integer.parseInt(words.substring(6).trim());
            return "at most " + man.maxPosts + " processors for each core";
        }
        return null;
    }

    @Override
    public String line(){
        if(man == null) return null;
        String old = man.strays.isEmpty() ? "" : man.strays.toString(" and ", l -> "a processor with my program from before @ " + l.tile.x + "," + l.tile.y) + " still at work, not touched (auto haul adopt takes it over)";
        if(man.state != null) return man.state + (old.isEmpty() ? "" : "; " + old);
        StringBuilder s = new StringBuilder(old);
        for(Haul.Manager.Post p : man.posts){
            int n = 0;
            for(Unit u : player.team().data().units) if(u.controller() instanceof mindustry.ai.types.LogicAI l && l.controller == p.at) n++;
            s.append(s.length() == 0 ? "" : "; ").append(p.at == null ? "processor wanted @ " + p.x + "," + p.y : n + " " + (p.type == null ? "units" : p.type.name) + " under way for " + p.served.size + " places, processor @ " + p.x + "," + p.y + (Haul.off(p.at) ? " (its switch is off)" : ""));
        }
        if(s.length() == 0) return "nothing is short that small units could bring";
        if(man.risky > 0) s.append(", ").append(man.risky).append(" places left to stronger hands because enemy guns reach the way there");
        if(man.fallen > 0) s.append(", ").append(man.fallen).append(" shot down so far");
        float min = (float)((state.tick - since) / 3600);
        return s + (carried > 0 && min > 0.5f ? ", " + (int)(carried / min) + " items a minute" : "");
    }
}
