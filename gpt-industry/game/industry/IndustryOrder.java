package industry;

import java.util.List;
import mindustry.gen.Building;
import mindustry.type.Item;

/** One payable footprint. Splitting construction does not duplicate the
 * production forecast or commission the grid ahead of physical completion. */
record IndustryOrder(Item item, Building receiver, List<Site> sites, double rate,
                     GeoPower.Plan grid, int equipment, FactoryLibrary.Module design, Building second,
                     FactoryLibrary.Module feeder, Airframe training) {
    IndustryOrder(Item item, Building receiver, List<Site> sites, double rate,
                  GeoPower.Plan grid, int equipment, FactoryLibrary.Module design, Building second,
                  FactoryLibrary.Module feeder) {
        this(item,receiver,sites,rate,grid,equipment,design,second,feeder,null);
    }
    IndustryOrder(Item item, Building receiver, List<Site> sites, double rate,
                  GeoPower.Plan grid, int equipment, FactoryLibrary.Module design, Building second) {
        this(item,receiver,sites,rate,grid,equipment,design,second,null);
    }
    IndustryOrder(Item item, Building receiver, List<Site> sites, double rate,
                  GeoPower.Plan grid, int equipment, FactoryLibrary.Module design) {
        this(item,receiver,sites,rate,grid,equipment,design,null);
    }

    boolean receivesAt(Building port) { return port==receiver || second!=null && port==second; }
    String blueprint() { return design==null ? null : design.id(); }

    static IndustryOrder reinforcement(GeoPower.Plan plan,Building payer) {
        return new IndustryOrder(null,payer,plan.sites(),0,plan,plan.sites().size(),null);
    }

    boolean infrastructure() { return item==null; }
    boolean powerOnly() { return infrastructure() && training==null; }

    String drillRecord() {
        var drills=new java.util.StringJoiner("/").setEmptyValue("-");
        for (var s:sites) if (s.block() instanceof mindustry.world.blocks.production.Drill)
            drills.add(s.block().name+"@"+s.tile().x+","+s.tile().y);
        return " drillSites="+drills;
    }

    String plantRecord() {
        var machines=new java.util.StringJoiner("/");
        for (var site:sites) if (site.block() instanceof mindustry.world.blocks.production.GenericCrafter machine
                && machine.outputItem!=null && machine.outputItem.item==item)
            machines.add(site.tile().x+","+site.tile().y);
        long turbines=sites.stream().filter(s -> s.block()==mindustry.content.Blocks.steamGenerator).count();
        var source=feeder!=null ? feeder : design.integrated();
        var upstream=new java.util.StringJoiner("/");
        if (source!=null) for (var site:sites)
            if (site.block() instanceof mindustry.world.blocks.production.GenericCrafter c
                    && c.outputItem!=null && c.outputItem.item==source.output())
                upstream.add(site.tile().x+","+site.tile().y);
        return " whole="+design.whole()+" machines="+machines+" turbines="+turbines+
               (source==null ? "" : " upstream="+source.id()+" upstreamWhole="+source.whole()+
                       " upstreamMachines="+upstream)+
               (grid==null ? "" : " generation="+grid.generation()+" demand="+grid.demand()+
                " assigned="+grid.assigned());
    }
    IndustryOrder {
        if (training!=null) {
            if (item!=null || design!=null || grid==null || sites.size()<training.tier())
                throw new IllegalArgumentException("invalid unit line");
            var first=sites.get(0).tile();
            var stage=training.stages().get(0);
            if (!training.at(first.x-stage.x(),first.y-stage.y()).equals(sites.subList(0,training.tier())))
                throw new IllegalArgumentException("unit blueprint changed");
        }
        if (sites.stream().skip(training==null ? 0 : training.tier()).anyMatch(s ->
                s.block() instanceof mindustry.world.blocks.units.UnitBlock))
            throw new IllegalArgumentException("unverified unit factory");
        // The expansion path has no handmade factory fallback, even during shortages.
        if (design==null) {
            if (sites.stream().anyMatch(s -> s.block() instanceof mindustry.world.blocks.production.GenericCrafter)
                    && !(grid!=null && sites.containsAll(grid.sites()) && WaterPower.verified(grid.sites())
                         && sites.stream().allMatch(s -> !(s.block() instanceof mindustry.world.blocks.production.GenericCrafter)
                                || grid.sites().contains(s))))
                throw new IllegalArgumentException("factory requires an approved blueprint");
        } else if (feeder!=null && (!feeder.whole() || !design.whole() || feeder.oil()==null ||
                !feeder.ports().isEmpty() || design.ports().stream().noneMatch(p->p.item()==feeder.output()) ||
                sites.size()<design.parts().size()+feeder.parts().size())) {
            throw new IllegalArgumentException("unmatched upstream");
        } else if (design.output()!=item || sites.size()<design.parts().size()) {
            throw new IllegalArgumentException("unmatched factory");
        }
    }
    static IndustryOrder mine(MineSurvey.Line line) {
        var plant = line.plant();
        return new IndustryOrder(line.item(), line.receiver(), line.sites(), line.rate(),
                plant == null ? null : plant.grid(), plant == null ? 0 : plant.equipment(), null);
    }
}
