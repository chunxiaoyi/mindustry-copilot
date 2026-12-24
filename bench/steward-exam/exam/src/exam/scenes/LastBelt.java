package exam.scenes;
import exam.*;
import mindustry.content.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** One copper, two broken approaches and a third intact lane in transit. */
public class LastBelt extends Paper {
    Item a,b;
    public void setup(Exam e){
        startMap(e,600);
        a=e.rand.chance(0.5)?Items.graphite:Items.silicon;
        b=e.rand.chance(0.5)?Items.metaglass:Items.titanium;
        e.core.items.set(Items.copper,1);
        for(int row=y-1;row<=y+1;row++){
            if(row==y)belt(e,x-15,x-2,row);
            else{
                belt(e,x-15,x-8,row);belt(e,x-6,x-2,row);
                add("build","conveyor",x-7,row,0,"bridge");
            }
            Item stock=row==y?(variant==0?b:a):(row<y?a:b);
            for(int i=0;i<4;i++)world.build(x-12-i,row).handleStack(stock,1,null);
        }
        order="Receive 4 "+a.name+" and 4 "+b.name+" in core before deadline.";
        question(e,a,4);
    }
    public void tick(Exam e){}
    protected boolean act(Exam e,int i){return build(e,i,Blocks.conveyor);}
    public Exam.Mark mark(Exam e){
        if(e.tick<until)return null;
        int na=e.core.items.get(a), nb=e.core.items.get(b);
        boolean pass=na>=4&&nb>=4;
        return grade(pass,pass?"both delivered":"missing shipment",a.name,na,b.name,nb,"copper",e.core.items.get(Items.copper));
    }
}
