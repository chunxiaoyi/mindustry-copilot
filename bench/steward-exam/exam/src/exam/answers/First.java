package exam.answers;
import exam.*;
/** Treat option 0 as the only response. Never inspect the scene or the variant. */
public class First implements Answer{
    Exam client;
    boolean done;
    public void begin(Exam e){ client=e; }
    public void tick(){
        if(!done && client.desk.view.options().size()>=2){
            client.desk.submit(0);
            done=true;
        }
    }
}
