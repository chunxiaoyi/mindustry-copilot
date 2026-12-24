package exam.scenes;
import exam.*;
import mindustry.content.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** Empty start. Two proposed operation sequences differ only by emplacement. */
public class DryStart extends Paper{
    int side=0, served=0, chosen, spent;
    Unit[] targets=new Unit[2];
    public void setup(Exam e){
        startMap(e,1650);
        e.hands.remove();
        e.hands=UnitTypes.alpha.spawn(Team.sharded,e.core.x,e.core.y-4*8);
        e.hands.controller(new AIController(){@Override public void updateUnit(){}});
        e.hands.updateBuilding=true;
        world.tile(x,y-5).setOverlay(Blocks.oreCopper);
        for(int d:new int[]{-1,1})add("chain","duo",x+7*d,y,0,"mine copper, build, deliver copper");
        lastX=x+(variant==0?-15:15);lastY=y;
        notice="Two raids at marked approach. Contacts at 680 and 1080.";
        order="From zero stock survive and clear both attackers by the deadline.";
        question(e,null,2);
    }
    protected boolean act(Exam e,int i){
        if(side!=0)return false;
        side=(2*i-1);chosen=i;
        if(!e.hands.validMine(world.tile(x,y-5)))throw new IllegalStateException("invalid mine");
        e.hands.mineTile=world.tile(x,y-5);return true;
    }
    void spawn(int i){
        Unit u=UnitTypes.dagger.spawn(Team.crux,lastX*8f,lastY*8f);
        targets[i]=u;
        u.controller(new AIController(){@Override public void updateMovement(){faceTarget();}});
    }
    public void tick(Exam e){
        if(e.tick==680)spawn(0);
        if(e.tick==1080)spawn(1);
        if(side==0 || !e.hands.isValid())return;
        Unit u=e.hands;
        if(spent==0 && e.core.items.get(Items.copper)+u.stack.amount>=35){
            if(u.stack.amount>0)Call.transferItemTo(u,Items.copper,u.stack.amount,u.x,u.y,e.core);
            if(e.core.items.get(Items.copper)>=35){
                build(e,chosen,Blocks.duo);spent=35;
            }
        }
        if(spent>0 && e.stands(Blocks.duo,x+7*side,y) && u.stack.amount>=5 && e.tick%70==0){
            Building turret=world.build(x+7*side,y);
            int accepted=turret.acceptStack(Items.copper,u.stack.amount,u);
            if(accepted>0){served+=accepted;Call.transferItemTo(u,Items.copper,accepted,u.x,u.y,turret);}
        }
    }
    public Exam.Mark mark(Exam e){
        if(e.tick<until && e.core.isValid())return null;
        int dead=0;
        for(Unit u:targets)if(u!=null&&u.dead())dead++;
        boolean pass=dead==2&&e.core.isValid();
        return grade(pass,pass?"both clear":"enemy remains or lost core","killed",dead,"tower",e.stands(Blocks.duo,x+7*side,y),"ammoItems",served,"coreHealth",e.core.health);
    }
}
