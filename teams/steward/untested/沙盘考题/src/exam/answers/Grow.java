package exam.answers;

import exam.*;
import claudectl.chief.*;

/** Expand for any scene: builds every offer first, then what was asked for. Establishes the truth of the siblings together with Wait. */
public class Grow implements Answer{
    @Override public void begin(Exam e){
        for(Orders.Offer o : Orders.Offer.read(e.v.getOrDefault("offer", ""))) e.build(o.block(), o.x(), o.y(), o.rot());
        e.build(e.ask.block(), e.ask.x(), e.ask.y(), e.ask.rot());
    }
    @Override public void tick(){ }
}
