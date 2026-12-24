package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class CrewWire extends Game{
    final Board book=new Board();
    final Crew crew=new Crew();
    Board.Need n;
    void plan(BuildPlan p,String author){
        n=book.post(author,"test",p.breaking?Board.Kind.REMOVE:Board.Kind.BUILD,p.x,p.y,83,600,"test");
        n.plans.add(p);
    }
    void supply(Building b){
        n=book.post("ammo","test",Board.Kind.SUPPLY,b.tileX(),b.tileY(),80,600,"test");n.item=Items.copper;
    }
    void start(){crew.run(book);}
    void cancel(boolean stop){
        if(stop)crew.stop();else{book.drop("test");crew.run(book);}
    }
    boolean held(){return n.taken!=null;}
}
