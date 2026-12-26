package claudectl;

import mindustry.world.blocks.defense.turrets.*;
import mindustry.world.blocks.storage.CoreBlock.*;

import static mindustry.Vars.*;

/** Calls the next wave as soon as the turrets have strength to spare: whoever wins like that wins in a fraction of the time. */
public class Skip extends Algo{
    /** so many times what the hardest of the waves ahead needs, as Solo reckons it */
    static float spare = Float.parseFloat(System.getProperty("claudectl.spare", "1.5"));
    /** waves called early in this match */
    static int called;
    private double last = -1e9;

    private static Skip now;
    /** the wave that ends the match, set by whoever runs it */
    static int goal;

    static boolean on(){
        return now != null && now.on && state.rules.waves && state.rules.waveTimer && !Boolean.getBoolean("claudectl.nojump");
    }

    static int end(){
        return state.rules.winWave > 0 ? state.rules.winWave : goal > 0 ? goal : Integer.MAX_VALUE;
    }

    Skip(){
        super("skip", 60, "calls the next wave early while the turrets have strength to spare");
        on = false;
        now = this;
    }

    @Override
    public void reset(){
        called = 0;
        last = -1e9;
    }

    @Override
    public String line(){
        return called == 0 ? null : called + " waves called early";
    }

    @Override
    public void run(Board board){
        CoreBuild core = player.team().core();
        if(core == null || !state.rules.waves || !state.rules.waveTimer || state.gameOver || state.rules.winWave > 0 && state.wave >= state.rules.winWave) return;
        //the clock is nearly there by itself, or the last one is still on its way
        if(state.wavetime < 60 * 10 || state.tick - last < 60 * 12 && state.tick >= last) return;
        Solo solo = Solo.now;
        if(solo == null || core.health < core.maxHealth * 0.7f) return;
        if(!(on() && solo.leaps()) && (state.enemies > state.wave / 8 || !solo.spare(spare))) return;
        last = state.tick;
        called++;
        Auto.log(name, "wave " + state.wave + " called", Math.round(state.wavetime / 60f) + " s early");
        logic.runWave();
    }
}
