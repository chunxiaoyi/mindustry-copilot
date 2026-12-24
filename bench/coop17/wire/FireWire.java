package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class FireWire extends Game{
    Firewatch guard=new Firewatch();Board board=new Board();
    String key="fireguard:31,22";
    @SuppressWarnings("unchecked")
    void request()throws Exception{
        Hose.Spot s=new Hose.Spot();s.block=(mindustry.world.blocks.defense.turrets.LiquidTurret)Blocks.wave;s.x=31;s.y=22;
        for(int x=28;x<=30;x++)s.plans.add(new BuildPlan(x,22,0,Blocks.conduit));
        s.plans.add(new BuildPlan(31,22,0,Blocks.wave));
        var f=Firewatch.class.getDeclaredField("asked");f.setAccessible(true);
        ((Seq<Hose.Spot>)f.get(guard)).add(s);
        board.post("fireguard",key,Board.Kind.BUILD,31,22,77,1000,"water").plans=s.plans;
    }
    boolean pending()throws Exception{
        var m=Firewatch.class.getDeclaredMethod("keep",Board.class);m.setAccessible(true);m.invoke(guard,board);
        return board.get(key)!=null;
    }
}
