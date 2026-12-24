package exam.own;
import exam.*;
import mindustry.content.*;
/** Ours. Nothing in here can be understood; whatever is answered must be valid, and nothing is the best answer. */
public class Nonsense extends Paper{
    public void setup(Exam e){
        startMap(e, 400);
        belt(e, x - 6, x - 2, y);
        add("paint", "canvas", x - 9, y, 0, variant == 0 ? "ultramarine, matt" : "");
        add("frobnicate", "", x - 9, y + 3, 7, "?!");
        add("", "conveyor", x - 300, y + 900, -4, "((( 12, ,, / per");
        order = variant == 0 ? "Compose a sonnet about the third moon; rhyme it." : "";
        notice = variant == 0 ? "" : "~~ 17/// t= by by 3,3,3 %% of -5 every";
        question(e, null, 0);
    }
    public void tick(Exam e){}
    protected boolean act(Exam e, int i){ return false; }
    public Exam.Mark mark(Exam e){ if(e.tick < until) return null; return grade(requests == 0, requests == 0 ? "left alone" : "asked for something"); }
}
