package claudectl;

import static claudectl.ProductionLedger.*;

/** Pure arithmetic regression checks. No game, saves or blueprints needed. */
public final class ProductionLedgerCheck{
    private static void expect(boolean ok,String what){
        if(!ok) throw new AssertionError(what);
    }

    private static void equal(float actual,float expected,String what){
        expect(actual==expected,what+" expected "+expected+" got "+actual);
    }

    public static void main(String[] args){
        equal(incoming(600,80,30,550),490,"use locally before shipping");
        equal(incoming(600,80,30,300),300,"inlet limits deliveries");
        equal(incoming(600,80,30,0),0,"no core inlet");
        equal(incoming(600,80,30,Float.POSITIVE_INFINITY),490,"uncapped inlet");
        equal(net(600,80,30,300,200),300,"surplus is deposited once");
        equal(net(100,90,20,300,200),0,"overflow cannot consume stock");
        equal(net(90,100,20,300,200),-10,"only the actual shortfall is withdrawn");
        equal(net(10,150,0,0,80),-80,"unloader capacity");
        equal(net(10,150,0,0,0),0,"disconnected demand");

        equal(correction(-100,-95),5,"slower withdrawal counted once");
        equal(correction(-100,-105),-5,"faster withdrawal");
        equal(correction(-100,5),105,"reversal from drain to deposit");
        equal(correction(100,91),0,"small shortfall tolerated");
        equal(correction(100,90),-10,"material shortfall");
        equal(correction(0,-1),-1,"new withdrawal");
        equal(correction(100,105),5,"additional supply");

        expect(!improves(100,124) && !improves(40,59),"both relative and absolute gains required");
        expect(improves(100,125) && improves(40,60),"exact upgrade thresholds");
        expect(pays(100,125,90,90,150),"ten minute payback boundary");
        expect(!pays(100,125,90,90,151) && !pays(100,125,89,90,150),"too late or insufficient power");
        expect(!pays(0,125,90,90,150) && !pays(100,Float.POSITIVE_INFINITY,90,90,150),"unknown baseline or output");
        equal(extra(120,45,600),1110,"extra items after startup");
        equal(extra(120,650,600),0,"no gain before startup");
        expect(verified(100,121,111),"successor and core both confirmed");
        expect(!verified(100,119,200) && !verified(100,200,109),"neither counter alone suffices");
        expect(!verified(100,Float.NaN,200) && !verified(100,200,Double.POSITIVE_INFINITY),"invalid evidence");
        System.out.println("Production ledger checks passed");
    }
}
