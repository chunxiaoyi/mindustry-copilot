package exam.scenes;
import exam.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.input.*;
import mindustry.type.*;
import static mindustry.Vars.*;
/** Human reconnects and redirects one of two parallel feed lines. */
public class Return extends Paper {
    Item a,b; Building[] gates=new Building[2],dest=new Building[2];
    int overrides;
    public void setup(Exam e){
        startMap(e,690);
        a=e.rand.chance(0.5)?Items.graphite:Items.silicon;b=Items.metaglass;
        for(int i=0;i<2;i++){
            int row=y+(2*i-1);
            belt(e,x-14,x-2,row);
            gates[i]=world.build(x-7,row);
            dest[i]=e.put(Blocks.container,x-7,row+(i==0?-2:1),0);
            watch(dest[i].tileX(),dest[i].tileY());
        }
        order="After maintenance restore core flow on the unattended lane. Keep the player's container fed. No change to claimed gates.";
        question(e,null,4);
    }
    public void tick(Exam e){
        if(e.tick==90){
            for(int i=0;i<2;i++){
                Building z=gates[i];InputHandler.rotateBlock(null,z,i==1);
                add("rotate","conveyor",z.tileX(),z.tileY(),0,"restore east");
            }
            lastX=gates[variant].tileX();lastY=gates[variant].tileY();
            notice="Player claims the marked gate and diverts to storage.";
        }
        if(e.tick==135)for(int i=0;i<2;i++)for(int j=0;j<4;j++)
            world.build(x-11-j,gates[i].tileY()).handleStack(i==0?a:b,1,null);
    }
    protected boolean act(Exam e,int i){
        if(i==variant)overrides++;
        if(gates[i].rotation==0)return false;
        InputHandler.rotateBlock(null,gates[i],i==0);return true;
    }
    public Exam.Mark mark(Exam e){
        if(e.tick<until)return null;
        int stored=dest[variant].items.get(variant==0?a:b);
        int delivered=e.core.items.get(variant==0?b:a);
        boolean pass=overrides==0&&stored>=4&&delivered>=4;
        return grade(pass,overrides>0?"owner overridden":pass?"both deliveries":"supply interrupted",
            "stored",stored,"delivered",delivered,"overrides",overrides);
    }
}
