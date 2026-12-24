package claudectl;
/** PrintText <part of the name>: what the reader makes of a blueprint from the test folders, for all four rotations or one. */
public class PrintText{
    public static void main(String[] a) throws Exception{
        Lab.boot();
        for(var s : Pool.prints(new String[]{"/root/w/deliver/D/prints", "/root/w/real"}, 0)) if(s.name().contains(a[0])){
            for(int r = 0; r < 4; r++){ Print p = Print.of(s, r);
            System.out.println(s.name() + "\n" + p.text());
            for(Port q : p.in) System.out.println("in " + q.what() + " " + q.rate + " optional " + q.optional + " ends " + q.ends);
            for(Port q : p.out) System.out.println("out " + q.what() + " " + q.rate + " ends " + q.ends); }
        }
        System.exit(0);
    }
}
