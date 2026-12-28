package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.gen.Unit;
import mindustry.type.Item;

/** A short-lived intention to use the next deliveries to expand their source.
 * Never a payment, external floor, or executable order. */
final class ExpansionCapital {
    private record Saving(FactoryLibrary.Module design, FactorySurvey.Preview offer, int due, int free, long checkAt) {
        Item item() { return design.output(); }
    }

    private Saving saving;
    private long retryAfter;

    void clear() { saving=null; }
    void built(Item item) { if (saving!=null && saving.item()==item) clear(); }
    boolean waiting() { return saving!=null; }

    // Only an expansion that has already failed its ordinary funding pass
    // can ask this question. Change availability for exactly one input.
    void consider(FactoryLibrary.Module first, List<FactoryLibrary.Module> alternatives,
                  Unit unit, Access access, Materials.Funding funds, double flow,
                  SurveyTurns turns, FactoryGround ground, Consumer<String> log) {
        Item item=first.output();
        int room=funds.payer.storageCapacity-funds.payer.items.get(item);
        long now=turns.clock();
        if (saving!=null || now<retryAfter || room<=0 || flow<=0 ||
                funds.payer.items.get(item)<funds.floors.getOrDefault(item,0)) return;
        var sandbox=new Materials.Funding(unit,funds.payer,access,funds.floors);
        var survey=new FactorySurvey(unit,access,sandbox,turns,ground,log);
        var designs=new ArrayList<FactoryLibrary.Module>();
        designs.add(first);
        for (var m:alternatives) if (m.output()==item && m.legal()) designs.add(m);
        double best=0;
        for (var m:designs) {
            var proposal=survey.potential(m,Map.of(item,room));
            if (proposal==null) continue;
            var sites=proposal.sites();
            var bill=Materials.bill(sites);
            int due=bill.getOrDefault(item,0);
            int needed=due-funds.free(item);
            if (needed<=0 || needed>room || bill.entrySet().stream().anyMatch(e ->
                    e.getKey()!=item && e.getValue()>funds.free(e.getKey()))) continue;
            turns.evidence.record(now,log,funds,"preview",m.id(),sites.get(0).tile(),bill);
            double wait=needed/flow;
            // Use the same minute of production as the normal near-term bid.
            // A forecast is a deadline for review, never permission to spend.
            double value=proposal.rate()/(proposal.rate()/proposal.near()+wait/60);
            if (value>best) {
                best=value;
                saving=new Saving(m,proposal,due,funds.free(item),now+3600);
            }
        }
        if (saving!=null) log.accept("expansion saving="+saving.design.id()+" item="+item+
                " due="+saving.due+" free="+funds.free(item)+" review="+saving.checkAt);
    }

    FactorySurvey.Hint ready(Unit u, Access access, Materials.Funding funds, long now,
                                Consumer<String> log) {
        if (saving==null) return null;
        var p=saving;
        int free=funds.free(p.item());
        if ((now>=p.checkAt && free<=p.free) || !p.design.legal() ||
                p.offer.sites().stream().anyMatch(s->!s.free(u.team,access))) {
            log.accept("expansion release="+p.design.id()+" free="+funds.free(p.item()));
            clear();
            retryAfter=now+3600;
            return null;
        }
        if (free<p.due) {
            // Require actual accumulation, not payment within an arbitrary
            // minute. Stop waiting when an entire interval shows no progress.
            if (now>=p.checkAt) saving=new Saving(p.design,p.offer,p.due,free,now+3600);
            return null;
        }
        log.accept("expansion recheck="+p.design.id()+" free="+funds.free(p.item()));
        clear();
        return p.offer.hint();
    }

    Materials.Funding protect(Unit u, WorkArea area, Materials.Funding funds) {
        if (saving==null) return funds;
        // Apply only to later discretionary work. Never displace an existing
        // commitment, a first plant, or a higher-priority recovery project.
        var adjusted=new HashMap<>(funds.floors);
        adjusted.merge(saving.item(),saving.due,Integer::sum);
        area.avoid(saving.offer.sites());
        return new Materials.Funding(u,funds.payer,area,adjusted);
    }
}
