package claudectl;
import static claudectl.OpeningChoice.*;

/** Independent oracles for the available action set. Runs without the engine. */
public final class ChoiceCheck{
    static int n;
    static void require(boolean b){
        if(!b)throw new AssertionError("decision check "+n);
        n++;
    }
    public static void main(String[] args){
        for(int flags=0;flags<32;flags++) for(double w:new double[]{0,2,3,4,Double.NaN}) {
            boolean m=(flags&1)!=0,d=(flags&2)!=0,s=(flags&4)!=0,x=(flags&8)!=0,f=(flags&16)!=0;
            var o=new Offers(m,d,s,x,f,w,3);
            boolean valid=m && w>0;
            boolean both=valid && d && !x && f && w>3;
            require(choose(Policy.COORDINATE,o)==(both?Action.BOTH:valid?Action.MINE:Action.NORMAL));
            require(choose(Policy.SUPPLY,o)==(valid?Action.MINE:Action.NORMAL));
            require(choose(Policy.STORAGE,o)==(d?Action.VAULT:Action.NORMAL));
            require(choose(Policy.CLOSURE,o)==(s?Action.SEAL:Action.NORMAL));
            require(choose(Policy.PAUSE,o)==Action.WAIT);
            for(var p:Policy.values()) require(o.permits(choose(p,o)));
        }
        require(window(80,10,40)==0);
        require(window(85,10,40)==5);
        require(window(200,18,60)==30);
        require(window(120,Double.NaN,10)==0);
        require(window(120,10,-1)==0);
        require(!new Offers(true,true,true,false,true,9,Double.NaN).permits(Action.BOTH));
        System.out.println("Opening decision checks passed "+n);
    }
}
