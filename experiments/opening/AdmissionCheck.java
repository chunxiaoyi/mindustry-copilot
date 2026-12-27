package claudectl;
import mindustry.content.Blocks;
import arc.struct.ObjectFloatMap;
import static mindustry.Vars.*;
import static claudectl.DepotCheck.*;

/** An actual empty battery, one real unfilled turret and transitions out of
 * both states. Verify the wait policy without commissioning a mine. */
public class AdmissionCheck{
    public static void main(String[] args){
        boolean strict=Boolean.parseBoolean(args[0]);
        start(()->{
            Deed.init();
            Role.now=Role.ALONE;Role.handed=true;
            yard();
            Auto.board.clear();
            Auto.board.managed=true;
            state.rules.waves=state.rules.waveTimer=true;
            var window=Auto.board.window;
            var solo=new Solo();
            expect(strict==OpeningLease.checkDependency,"wrong switch");
            expect(!solo.industrySafe(window),"no guns permit");
            expect(window.hold()==IndustryWindow.Hold.NO_BATTERY,"no battery");
            expect(OpeningLease.mayWait(window.hold())!=strict,"can't wait on own builder");
            world.tile(25,40).setBlock(Blocks.salvo,us,0);
            expect(!solo.industrySafe(window),"dry gun permit");
            expect(window.hold()==IndustryWindow.Hold.LOADING && OpeningLease.mayWait(window.hold()),"dry battery");
            window.notReady(IndustryWindow.Hold.UNSAFE);
            expect(OpeningLease.mayWait(window.hold())!=strict,"other hazard");
            window.close("lost core");
            expect(!OpeningLease.mayWait(window.hold()),"expired reason");
            window.notReady(IndustryWindow.Hold.LOADING);
            window.update(0,100,30,"test",new ObjectFloatMap<>());
            expect(window.open() && window.hold()==IndustryWindow.Hold.OTHER,"updated permit");
            window.reset();
            expect(!window.open() && !OpeningLease.mayWait(window.hold()),"stale reset");
        });
    }
}
