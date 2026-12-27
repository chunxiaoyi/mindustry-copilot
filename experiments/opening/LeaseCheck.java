package claudectl;

/** Check the isolated reapproval rule. No future production or transit is credited. */
public class LeaseCheck{
    public static void main(String[] args){
        int n=0;
        for(int a=0;a<=64;a+=8) for(int b=0;b<=96;b+=8)
            for(int before=0;before<=96;before+=6) for(int now=0;now<=96;now+=6){
                int r=OpeningLease.protect(a,b,before,now);
                if(r<a || r>Math.max(a,b) || b-r>Math.max(0,now-before) ||
                   now<=before && r!=Math.max(a,b) ||
                   now>before && r>a && r!=b-now+before) throw new AssertionError();
                n++;
            }
        System.out.println("Opening reapproval checks passed "+n);
    }
}
