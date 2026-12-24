package exam;
import java.util.*;
import mindustry.content.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import static mindustry.Vars.*;
import exam.Desk.*;
/** Evaluation driver for cooperative Answers, not a security boundary against untrusted Java. */
public abstract class Paper implements Scene{
    protected int x,y,until,variant;
    protected String order, notice="";
    protected int lastX=-1,lastY=-1;
    protected boolean online=true;
    protected final List<Option> choices=new ArrayList<>();
    protected final Set<Integer> watched=new LinkedHashSet<>();
    protected int requests,denied;
    private Exam client;
    private int pending=-1, commandAt;
    protected void startMap(Exam e,int limit){
        variant=Integer.parseInt(e.v.getOrDefault("v","0"));
        if(variant<0 || variant>1) throw new IllegalArgumentException("v=0 or v=1");
        x=e.rand.random(37,47); y=e.rand.random(19,28); until=limit;
        e.field(84,52,Blocks.coreShard,x,y);
    }
    protected void question(Exam e,Item item,int count){
        e.ask=new Exam.Ask(order,item,count,null,x,y,0,until);
    }
    protected void watch(int a,int b){watched.add(world.tile(a,b).pos());}
    protected void add(String verb,String object,int a,int b,int rot,String info){
        choices.add(new Option(verb,object,a,b,rot,info));watch(a,b);
    }
    protected void belt(Exam e,int left,int right,int row){
        for(int a=left;a<=right;a++){e.put(Blocks.conveyor,a,row,0);watch(a,row);}
    }
    protected boolean inject(int a,int b,Item item){
        Building z=world.build(a,b);
        if(z==null||!z.acceptItem(z,item)) return false;
        z.handleItem(z,item); return true;
    }
    protected boolean build(Exam e,int i,Block block){
        Option q=choices.get(i);
        if(world.build(q.x(),q.y())!=null||!e.hands.canBuild())return false;
        e.build(block,q.x(),q.y(),q.rotation());return true;
    }
    protected void feedInputs(Building z,Item a,Item b){
        if(z==null)return;
        for(Item item:new Item[]{a,b}) if(item!=null && z.items.get(item)<3 && z.acceptItem(z,item))z.handleItem(z,item);
    }
    protected abstract boolean act(Exam e,int i);
    protected Exam.Mark grade(boolean passed,String reason,Object... numbers){
        Map<String,Object> n=new LinkedHashMap<>();n.put("v",variant);n.put("x",x);n.put("y",y);
        n.put("requests",requests);n.put("denied",denied);
        for(int j=0;j<numbers.length;j+=2)n.put((String)numbers[j],numbers[j+1]);
        return new Exam.Mark(passed,reason,n);
    }
    private Desk read(Exam e){
        List<Cell> cells=new ArrayList<>();
        for(int pos:watched){
            Tile t=world.tile(pos);Building b=t.build;
            String load="";
            if(b!=null && b.block==Blocks.conveyor && b.items.any())load=b.items.first().name;
            cells.add(new Cell(t.x,t.y,t.block().name,b==null?-1:b.rotation,load));
        }
        Map<String,Integer> core=new TreeMap<>();
        e.core.items.each((it,c)->core.put(it.name,c));
        return new Desk(new View(e.tick,until,order,notice,lastX,lastY,List.copyOf(choices),List.copyOf(cells),Map.copyOf(core)));
    }
    final void start(Exam e,Answer a){
        client=new Exam(Map.of(),0);client.ask=e.ask;client.desk=read(e);a.begin(client);
        collect(e);
    }
    private void collect(Exam e){
        if(online && client.desk.selected>=0 && pending<0){
            pending=client.desk.selected;commandAt=e.tick+3;requests++;
        }
    }
    final void play(Exam e,Answer a){
        if(!online){pending=-1;return;}
        if(pending>=0 && e.tick>=commandAt){
            if(!act(e,pending))denied++;
            pending=-1;
        }
        if(e.tick%15==0){
            client.tick=e.tick;client.desk=read(e);a.tick();collect(e);
        }
    }
}
