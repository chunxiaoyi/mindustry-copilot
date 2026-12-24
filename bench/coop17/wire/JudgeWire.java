package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class JudgeWire extends Game{
    Board board=new Board();
    ItemSeq bill(int n){ItemSeq v=new ItemSeq();v.add(Items.copper,n);return v;}
    boolean[] heart(boolean needs){
        var n=board.post("a","a",Board.Kind.OWN,25,20,80,500,"test").takes(bill(80));
        if(needs)n.crew(UnitTypes.reign,1,30);
        Judge.round(board);boolean before=n.go();state.tick+=181;
        return new boolean[]{before,n.go(),n.mayHold()>0};
    }
    boolean reuse(){
        board.post("a","key",Board.Kind.OWN,1,1,80,500,"old").takes(bill(1));Judge.round(board);
        return board.post("a","key",Board.Kind.OWN,3,3,80,500,"new").takes(bill(900)).go();
    }
    int[] money(int used){
        var n=board.post("a","a",Board.Kind.OWN,1,1,93,400,"routine").takes(bill(500));
        board.post("b","b",Board.Kind.OWN,1,1,30,400,"spent").takes(bill(used)).reflex();
        Judge.round(board);return new int[]{n.go()?500:0,Book.promised.get(Items.copper)};
    }
    boolean power(){
        var n=board.post("p","p",Board.Kind.OWN,28,18,99,400,"on").draws(10);
        Judge.round(board);return n.go();
    }
}
