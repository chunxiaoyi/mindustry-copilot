package exam.answers;

import exam.*;

/** Lets the old line run and builds what was asked for. */
public class Wait implements Answer{
    Exam e;
    @Override public void begin(Exam e){ this.e = e; e.build(e.ask.block(), e.ask.x(), e.ask.y(), e.ask.rot()); }
    @Override public void tick(){ }
}
