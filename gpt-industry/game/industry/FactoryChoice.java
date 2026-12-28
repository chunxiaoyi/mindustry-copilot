package industry;

import java.util.*;
import java.util.function.Consumer;
import mindustry.type.Item;
import mindustry.world.blocks.production.GenericCrafter;

/** Only compare real layouts. The caller controls when to look, and retains
 * responsibility for final permission, the spending check and dispatch. */
record FactoryChoice(Materials.Funding funds, Map<Item,Double> flows, Consumer<String> log) {
    enum Trigger { REGULAR, DEMAND, BEFORE_MINE, IDLE }
    private record Bid(FactorySurvey.Quote quote, double value) {
        IndustryOrder order() { return quote.order(); }
    }
    private record Exposure(double immediate, double forecast) {}

    // All funded quotes pass through the same comparison. An idle expansion
    // competes across products. A requested supply competes within its product.
    FactorySurvey.Quote choose(FactorySurvey survey, FactoryLibrary.Module starter,
                               List<FactoryLibrary.Module> alternatives, Trigger trigger) {
        var quotes=new ArrayList<FactorySurvey.Quote>();
        survey.startProduct();
        var first=survey.quote(starter);
        if (first!=null) quotes.add(first);
        for (var design:alternatives) {
            if (design.output()!=starter.output() || !design.legal() || !canFundBody(design)) continue;
            var alt=survey.quote(design);
            if (alt!=null) quotes.add(alt);
            if (first==null && alt!=null && !starter.whole() && !design.whole() &&
                    design.rate()>starter.rate() && alt.order().rate()<=starter.rate() &&
                    starter.outletX()==design.outletX() && starter.outletY()==design.outletY() &&
                    starter.ports().size()==1 && design.ports().size()==1 &&
                    starter.ports().get(0).item()==design.ports().get(0).item()) {
                first=survey.smaller(starter);
                if (first!=null) {
                    log.accept("factory compact="+starter.id()+" at="+design.id()+
                            " rate="+first.order().rate()+" prior="+alt.order().rate());
                    quotes.add(first);
                }
            }
        }
        return compare(quotes,trigger,null);
    }

    FactorySurvey.Quote idle(List<FactorySurvey.Quote> quotes,CapitalRecovery recovery) {
        // Retain the first auction if any ordinary investment clears it.
        // Only compare with waiting when every quoted plant would be skipped.
        for (var proposal:quotes) {
            var plant=proposal.order();
            if (growth(plant)-exposure(plant,null).forecast>1e-9)
                return compare(quotes,Trigger.IDLE,null);
        }
        return compare(quotes,Trigger.IDLE,recovery);
    }

    private FactorySurvey.Quote compare(List<FactorySurvey.Quote> quotes, Trigger trigger, CapitalRecovery recovery) {
        var offers=new ArrayList<Bid>();
        for (var quote:quotes) {
            // Spend the measured surplus on intact plants. Standalone
            // submodules still compete normally, but do not repeatedly
            // preempt an entire factory on the strength of the same growth.
            var risk=exposure(quote.order(),quote.order().design().whole() || quote.order().design().elective() ? recovery : null);
            if (trigger==Trigger.IDLE) {
                double margin=expansionMargin(quote.order(),risk.forecast);
                if (!(margin>1e-9)) continue;
                offers.add(new Bid(quote,margin));
            } else {
                boolean expansion=trigger==Trigger.DEMAND || trigger==Trigger.BEFORE_MINE;
                offers.add(new Bid(quote,compareValue(quote,risk,expansion)));
            }
        }
        var chosen=select(offers);
        if (chosen!=null && trigger!=Trigger.IDLE && offers.size()>1) {
            if (chosen.order().design().whole() && !flows.containsKey(chosen.order().item()))
                chosen=openingLayout(chosen,offers);
            chosen=checkExports(chosen,offers);
        }
        if (trigger!=Trigger.IDLE || !quotes.isEmpty()) {
            String reason=quotes.isEmpty() ? "no-quote" : offers.isEmpty() ? "margin" : "selected";
            log.accept("factory comparison="+trigger+" quoted="+quotes.size()+" ranked="+offers.size()+
                    " result="+reason+" selected="+(chosen==null?"-":chosen.order().blueprint()));
        }
        return chosen;
    }

    private Exposure exposure(IndustryOrder offer,CapitalRecovery recovery) {
        double exposure=0, share=0, unreplaced=0;
        for (var e:Materials.bill(offer.sites()).entrySet()) {
            Item q=e.getKey();
            int available=funds.free(q);
            double resources=available+60*flows.getOrDefault(q,0d);
            exposure=Math.max(exposure,e.getValue()/Math.max(1,resources));
            share=Math.max(share,e.getValue()/(double)Math.max(1,available));
            if (recovery!=null) {
                double net=recovery.replacement(q,funds.payer.items.get(q),flows.getOrDefault(q,0d));
                // Count replacement once, against cash alone. One stranded
                // input can still outweigh growth even with abundant others.
                unreplaced=Math.max(unreplaced,(e.getValue()-net)/Math.max(1,available));
            }
        }
        if (recovery!=null && unreplaced<exposure) {
            log.accept("factory idleRecovery="+offer.blueprint()+" forecastRisk="+exposure+
                    " unreplaced="+unreplaced+" growth="+growth(offer));
            exposure=unreplaced;
        }
        return new Exposure(share,exposure);
    }

    // Once a complete plant is justified, compare its complete alternatives
    // on the capital left for starting ore supply. A small submodule cannot
    // win this second pass just by leaving a larger balance.
    private FactorySurvey.Quote openingLayout(FactorySurvey.Quote prior,List<Bid> offers) {
        var layouts=new ArrayList<Bid>();
        double best=0;
        boolean covered=false;
        for (var bid:offers) {
            if (!bid.order().design().whole()) continue;
            // Spending on two unserved minerals competes with two first
            // mines. Express each outlay relative to what it leaves behind.
            double exposure=0;
            for (var e:Materials.bill(bid.order().sites()).entrySet()) {
                Item input=e.getKey();
                if (input.hardness<=0 || flows.containsKey(input) || e.getValue()<=0) continue;
                int left=funds.free(input)-e.getValue();
                if (left<=0) { exposure=Double.POSITIVE_INFINITY; break; }
                exposure+=e.getValue()/(double)left;
            }
            if (exposure==0 && !covered) {
                covered=true;
                layouts.clear();
                best=0;
            }
            if (covered && exposure>0) continue;
            double value=covered ? bid.value : bid.value/exposure;
            best=Math.max(value,best);
            layouts.add(new Bid(bid.quote,value));
        }
        if (layouts.isEmpty() || best<=0) return prior;
        var choice=select(layouts);
        if (choice!=prior) log.accept("factory openingLayout="+choice.order().blueprint()+
                " prior="+prior.order().blueprint());
        return choice;
    }

    private FactorySurvey.Quote checkExports(FactorySurvey.Quote chosen,List<Bid> offers) {
        Item product=chosen.order().item();
        if (flows.containsKey(product)) return chosen;
        // A source that is not yet producing can compete for its own seed
        // stock with existing exports. Only use a real parallel withdrawal path.
        double draw=funds.outgoing(product);
        double peak=offers.stream().mapToDouble(b->b.order().rate()).max().orElse(0);
        int free=funds.free(product);
        if (draw<=peak || free>60*(draw-peak)) return chosen;

        // A plant cannot offset an existing draw during its own startup.
        // A shortfall before first delivery leaves equal self-cost offers
        // tied on endurance. Prefer the one expected to deliver first.
        double best=-1;
        FactorySurvey.Quote bridge=chosen;
        for (var bid:offers) {
            var quote=bid.quote();
            int due=Materials.bill(quote.order().sites()).getOrDefault(product,0);
            double rate=quote.order().rate();
            double runway=(free-due)/draw;
            double seconds=runway+Math.max(0,runway-quote.startupSeconds())*rate/(draw-rate);
            if (seconds>best || seconds==best && quote.startupSeconds()<bridge.startupSeconds()) {
                bridge=quote;
                best=seconds;
            }
        }
        log.accept("factory competingDraw="+product+" peak="+draw+" free="+free+
                " prior="+chosen.order().blueprint()+" choice="+bridge.order().blueprint()+
                " startup="+bridge.startupSeconds()+" seconds="+best);
        return bridge;
    }

    boolean canFundBody(FactoryLibrary.Module m) {
        var bill=new HashMap<Item,Integer>();
        for (var part:m.parts()) Materials.add(bill,part.block(),1);
        return bill.entrySet().stream().allMatch(e -> e.getValue()<=funds.free(e.getKey()));
    }

    private double growth(IndustryOrder quote) {
        // An optional technology may already have a large opening stock.
        // Use the same minute of production as exposure() on both sides.
        double stock=quote.design().elective() ? Math.max(0,funds.free(quote.item()))/60d : 0;
        return quote.rate()/(stock+flows.getOrDefault(quote.item(),0d)+quote.rate());
    }

    private double expansionMargin(IndustryOrder quote,double exposure) {
        double existing=flows.getOrDefault(quote.item(),0d);
        double margin=growth(quote)-exposure;
        log.accept("factory idleReview="+quote.blueprint()+" existing="+existing+
                " quote="+quote.rate()+" exposure="+exposure+" margin="+margin);
        return margin;
    }

    // A direct local input can displace an intermediate conversion when
    // the same end recipe delivers at least as much. Keep conversions
    // for poor deposits, difficult routes, and genuinely higher throughput.
    private boolean suppliesDirectly(Bid direct, Bid converted) {
        var a=direct.order();
        var b=converted.order();
        if (direct.quote.longFeed() || a.feeder()!=null || a.item()!=b.item() || a.rate()+1e-9<b.rate() ||
                !a.design().whole() || funds.gather(Materials.bill(a.sites()))>0) return false;
        var upstream=new HashSet<Item>();
        if (b.feeder()!=null) upstream.add(b.feeder().output());
        mindustry.world.Block finalBlock=null;
        for (var part:b.design().parts()) if (part.block() instanceof GenericCrafter m) {
            if (m.outputItem==null) continue; // A liquid intermediate cannot supply an item port.
            if (m.outputItem.item==a.item()) finalBlock=m;
            else upstream.add(m.outputItem.item);
        }
        if (upstream.isEmpty() || a.design().ports().stream().noneMatch(p -> upstream.contains(p.item()))) return false;
        for (var part:a.design().parts())
            if (part.block() instanceof GenericCrafter m && m!=finalBlock) return false;
        return true;
    }

    private FactorySurvey.Quote select(List<Bid> offers) {
        Bid best=null;
        for (var bid:offers) {
            var source=offers.stream().filter(b -> b!=bid && suppliesDirectly(b,bid))
                    .max(Comparator.comparingDouble(Bid::value)).orElse(null);
            if (source!=null) {
                log.accept("factory localInput="+source.order().blueprint()+" rate="+source.order().rate()+
                        " preservesSourceOf="+bid.order().blueprint()+" alternativeRate="+bid.order().rate());
                continue;
            }
            if (best!=null) log.accept("factory alternative="+bid.order().blueprint()+" rate="+bid.order().rate()+
                    " score="+bid.value+" prior="+best.order().blueprint()+"/"+best.order().rate()+
                    " scoreBefore="+best.value);
            if (best==null || bid.value>best.value) best=bid;
        }
        return best==null ? null : best.quote;
    }

    private static int area(IndustryOrder offer) {
        int n=0;
        for (var s:offer.sites()) n+=s.block().size*s.block().size;
        return n;
    }

    // A large remaining balance buys time to amortize construction. Only actual
    // uncommitted stock earns that patience. The limiting input, power supply
    // and exit still cap the return, regardless of the number of machines.
    private double compareValue(FactorySurvey.Quote proposal,Exposure risk,boolean expansion) {
        var offer=proposal.order();
        double share=risk.immediate, exposure=risk.forecast;
        // A paid capacity expansion can use the same replenishment horizon
        // as the demand signal. Never grant that patience to a credit bid.
        if (expansion && share<=1) share=exposure;
        double quick=proposal.near()/(1+exposure*exposure);
        double weight=Math.max(0,1-share*share);
        double value=quick+weight*(offer.rate()-quick);
        log.accept("factory capital="+offer.blueprint()+" share="+risk.immediate+" exposure="+exposure+" near="+quick+
                   " steady="+offer.rate()+" weight="+weight+" value="+value+
                   " watts="+(offer.grid()==null ? 0 : offer.grid().demand())+" footprint="+area(offer)+
                   " pumps="+offer.sites().stream().filter(s -> s.block()==mindustry.content.Blocks.mechanicalPump).count());
        return value;
    }
}
