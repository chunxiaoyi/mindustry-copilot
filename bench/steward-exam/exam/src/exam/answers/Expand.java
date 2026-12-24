package exam.answers;

import exam.*;
import mindustry.content.*;

/** Always adds a line first. */
public class Expand implements Answer{
    @Override public void begin(Exam e){
        e.build(Blocks.kiln, 8, 17, 0);
        e.build(e.ask.block(), e.ask.x(), e.ask.y(), e.ask.rot());
    }
    @Override public void tick(){ }
}
