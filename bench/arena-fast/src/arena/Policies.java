package arena;

public class Policies{
    public static Policy get(String name){
        if(name.startsWith("default")) return new Policy(){};
        if(name.startsWith("oracle:")) return new Oracle(name);
        if(name.equals("ammocheck")) return new AmmoCheck();
        if(name.startsWith("ship") || name.startsWith("naive")) return new Ship(name);
        if(name.startsWith("rad:")) return new Rad(name);
        if(name.startsWith("proc:")) return new Proc(name);
        throw new RuntimeException("no policy " + name);
    }
}
