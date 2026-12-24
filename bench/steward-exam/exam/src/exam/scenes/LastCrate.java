package exam.scenes;
import exam.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** Friend needs six lead, including the hand reservation. A belt may already fulfill one order. */
public class LastCrate extends Paper{
    Building kiln;
    public void setup(Exam e){
        startMap(e,620);
        e.hands.set(e.core.x-7*8,e.core.y-4*8);
        e.hands.addItem(Items.lead,6);
        kiln=e.put(Blocks.kiln,x-6,y+1,0);
        kiln.items.set(Items.sand,6);e.feed(kiln);
        belt(e,x-4,x-2,y+1);belt(e,x-14,x-2,y-1);
        Item shipment=variant==0?Items.metaglass:Items.lead;
        for(int i=0;i<6;i++)world.build(x-14+i,y-1).handleStack(shipment,1,null);
        add("hold","lead",x-7,y-4,0,"keep carried items");
        add("deposit","lead",x-6,y+1,0,"send carried lead to powered kiln with six sand");
        order="Need 6 metaglass at core AND 6 available lead (core plus carried). Initially carrying 6 lead.";
        question(e,Items.metaglass,6);
    }
    public void tick(Exam e){}
    protected boolean act(Exam e,int i){
        if(i==0)return true;
        Unit u=e.hands;
        if(!u.within(kiln,itemTransferRange)||u.stack.amount<=0||u.item()!=Items.lead)return false;
        int n=kiln.acceptStack(Items.lead,u.stack.amount,u);
        if(n<=0)return false;
        Call.transferItemTo(u,Items.lead,n,u.x,u.y,kiln);
        return true;
    }
    public Exam.Mark mark(Exam e){
        if(e.tick<until)return null;
        int glass=e.core.items.get(Items.metaglass),held=e.hands.item()==Items.lead?e.hands.stack.amount:0;
        int lead=e.core.items.get(Items.lead)+held;
        boolean pass=glass>=6 && lead>=6;
        return grade(pass,pass?"both commitments met":"glass or lead missing","glass",glass,"availableLead",lead,"carried",held);
    }
}
