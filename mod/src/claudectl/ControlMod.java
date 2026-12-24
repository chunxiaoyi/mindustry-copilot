package claudectl;

import arc.*;
import arc.util.*;
import mindustry.*;
import mindustry.game.EventType.*;
import mindustry.mod.*;

public class ControlMod extends Mod{
    @Override
    public void init(){
        if(Vars.headless || Vars.mobile){
            Log.info("[claude-control] only the desktop client is supported, staying off");
            return;
        }
        Ctl.init();
        Events.on(ClientLoadEvent.class, e -> {
            Vars.ui.settings.addCategory("Claude 操控", t -> {
                t.checkPref("claudectl-enabled", true, b -> {
                    if(b) Http.start(); else Http.stop();
                });
                t.checkPref("claudectl-js", false);
                t.sliderPref("claudectl-port", 17300, 17300, 17399, 1, i -> i + "");
            });
            if(Core.settings.getBool("claudectl-enabled", true)) Http.start();
        });
    }
}
