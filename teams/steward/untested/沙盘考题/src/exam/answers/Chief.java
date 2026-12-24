package exam.answers;

import claudectl.chief.*;
import claudectl.trial.*;
import exam.*;

import java.util.*;

/** Hands the examiner's view to the reasoner and its choice back. Knows nothing about any question. */
public class Chief implements Answer{
    /** one sandbox for all questions of a run */
    private static Trial trial;
    private static final boolean loud = System.getenv("CHIEF_LOG") != null;
    private Exam e;
    private Chooser chooser;
    private Orders orders;

    @Override public void begin(Exam e){
        this.e = e;
        if(trial == null){ trial = new Trial(); trial.warm(); }
        if(e.desk == null){ orders = new Orders(trial, new Hands(e)); return; }
        chooser = new Chooser(trial);
    }

    @Override public void tick(){
        if(orders != null){ String was = orders.thoughts; orders.tick(); if(loud && !was.equals(orders.thoughts)) System.err.println(orders.thoughts); return; }
        Desk.View v = e.desk.view;
        Sight s = new Sight();
        s.at = v.at(); s.until = v.until(); s.order = v.order(); s.notice = v.notice(); s.markX = v.lastX(); s.markY = v.lastY();
        s.coreX = e.ask.x(); s.coreY = e.ask.y();
        if(e.ask.item() != null){ s.askItem = e.ask.item().name; s.askAmount = e.ask.amount(); }
        s.choices = new ArrayList<>();
        for(Desk.Option o : v.options()) s.choices.add(new Sight.Choice(o.verb(), o.object(), o.x(), o.y(), o.rotation(), o.info()));
        s.spots = new ArrayList<>();
        for(Desk.Cell c : v.cells()) s.spots.add(new Sight.Spot(c.x(), c.y(), c.block(), c.rotation(), c.load()));
        s.core = v.core();
        String before = chooser.thoughts;
        int i = -1;
        try{ i = chooser.look(s); }catch(RuntimeException x){ if(loud) x.printStackTrace(); }
        if(loud && !before.equals(chooser.thoughts)) System.err.println(chooser.thoughts);
        if(i >= 0 && i < v.options().size()) e.desk.submit(i);
    }

    /** What the older questions let one do. */
    private record Hands(Exam e) implements Orders.Site{
        @Override public int tick(){ return e.tick; }
        @Override public Orders.Wish wish(){ Exam.Ask a = e.ask; return new Orders.Wish(a.block(), a.item(), a.amount(), a.x(), a.y(), a.rot(), a.deadline()); }
        @Override public mindustry.gen.Unit hands(){ return e.hands; }
        @Override public String offers(){ return e.v.getOrDefault("offer", ""); }
        @Override public void build(mindustry.world.Block b, int x, int y, int rot){ e.build(b, x, y, rot); }
        @Override public void cannot(mindustry.type.Item item, int by, int later){ e.cannot(item, by, later); }
    }
}
