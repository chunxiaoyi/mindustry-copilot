package claudectl;
import static claudectl.ProductionBudget.*;

public class ProductionBudgetCheck{
    private static void check(boolean b,String reason){
        if(!b) throw new AssertionError(reason);
    }
    public static void main(String[] args){
        check(minutes(90,100,10,1000,0,false)==0,"exact payment at zero inflow");
        check(minutes(90,120,10,1000,-5,false)==0,"declining stock is enough now");
        check(minutes(90,95,10,1000,-5,false)==Econ.never,"declining stock cannot fill a deficit");
        check(minutes(90,100,10,1000,0,true)==Econ.never,"future step needs margin");
        check(minutes(90,109,10,1000,0,true)==0,"future margin available");
        check(minutes(90,10,11,100,50,false)==Econ.never,"reserve shares capacity");
        check(ticks(minutes(60,5,15,100,35,false))==7200,"reserve deficit and units");
        check(ticks(Econ.never)==Econ.never,"sentinel conversion");
        check(!retained(90,120,10,-5,5) && retained(90,120,10,-5,4),"concurrent consumption");
        System.out.println("Production budget checks passed");
    }
}
