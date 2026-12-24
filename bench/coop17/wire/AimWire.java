package claudectl;
import arc.struct.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import static mindustry.Vars.*;

class AimWire extends Game{
    Board board=new Board();
    Aim aim;
    void ask(){
        //炮在用例里已经登记了凭据，所以用默认的「只管自己的炮」
        arc.Core.settings.put("claudectl-aim-all",false);aim=new Aim();aim.run(board);
    }
    /**
     * 新版 Aim 先盖空的处理器，盖好再写程序，所以派工以后它自己也要一轮轮继续跑（真游戏里每秒一轮）。
     * Crew 先走一步，和旧接线一样：第一次派工之前 Aim 没有机会重查。
     * 这个擂台走时间时没有 player，Deed 听不了完工事件，所以由接线在完工时替它登记，登记给谁和真游戏一样看是为谁盖的。
     */
    void dispatch()throws Exception{
        Seq<BuildPlan> asked=new Seq<>();
        for(Board.Need n:board.all(null))asked.addAll(n.plans);
        Crew crew=new Crew();
        for(int i=0;i<45;i++){
            crew.run(board);
            if(i%3==2)aim.run(board);
            ticks(20);
            for(BuildPlan p:asked.copy()){
                Building b=world.build(p.x,p.y);
                if(b==null||b.block!=p.block)continue;
                SessionWire.take(b,"aim");asked.remove(p);
            }
        }
    }
    boolean offered(){return board.all(null).size>0;}
}
