package claudectl;
/** Pic2 <part of the name> [rotation]: a blueprint as text */
public class Pic2{
    public static void main(String[] a) throws Exception{
        Lab.boot();
        for(var s : Pool.prints(new String[]{"/root/w/deliver/D/prints", "/root/w/real"}, 0)) if(s.name().contains(a[0])){
            Print p = Print.of(s, a.length > 1 ? Integer.parseInt(a[1]) : 0);
            Lab.blank(60, 60);
            System.out.println(s.name() + "\n" + Lab.draw(20, 20, 21 + p.width, 21 + p.height, p.at(21, 21, true)));
        }
        System.exit(0);
    }
}
