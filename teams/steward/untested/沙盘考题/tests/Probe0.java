import arc.*;
import java.lang.reflect.*;

/** Boots the game the way the sandbox does, for tests that need a world of their own. */
public class Probe0{
    static void boot() throws Exception{
        Method m = Class.forName("claudectl.trial.Sandbox").getDeclaredMethod("boot");
        m.setAccessible(true);
        m.invoke(null);
    }
}
