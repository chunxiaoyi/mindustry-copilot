package claudectl;

import mindustry.game.SpawnGroup;
import static mindustry.Vars.*;

/** G02. Batch numbers are one-based. Natural SpawnGroup indexes are zero-based.
 * Enemy production in Broods is a synthetic schedule in batch numbers. */
final class WorldTimeline{
    private WorldTimeline(){}
    static final boolean trace=Boolean.getBoolean("claudectl.worldForecastTrace");
    static final int ticks=60;

    static int index(SpawnGroup g,int batch){
        return Broods.synthetic(g) ? batch : batch-1;
    }

    // Only bound ordinary timed survival. A campaign objective or destroyed
    // enemy core is not a natural spawn slot or proof that the battle is over.
    static int lastBatch(){
        var r=state.rules;
        return r.waves && r.waveTimer && !r.attackMode && !state.isCampaign() && r.winWave>0
            ? r.winWave-1 : Integer.MAX_VALUE;
    }

    static int count(SpawnGroup g,int batch){
        if(batch<1 || batch>lastBatch() && !Broods.synthetic(g)) return 0;
        return g.getSpawned(index(g,batch));
    }

    static float shield(SpawnGroup g,int batch){
        return batch<1 ? 0 : g.getShield(index(g,batch));
    }

    record Clock(int next,int previous,int last,double firstSeconds,double spacingSeconds){
        int start(){return previous>0 ? previous : next;}
        int through(int ahead){return Math.min(last,next+ahead);}
        double until(int batch){
            if(batch<next) return 0;
            return Math.max(0,firstSeconds+(batch-next)*spacingSeconds);
        }
    }
    static Clock capture(){
        int next=state.wave;
        // Include the last batch while spawning, even before enemies have joined Groups.
        boolean pending=state.enemies>0 || spawner!=null && spawner.isSpawning();
        return new Clock(next,pending && next>1 ? next-1 : 0,lastBatch(),
            state.rules.waveTimer ? Math.max(0,state.wavetime)/ticks : 60,
            state.rules.waveTimer ? Math.max(0,state.rules.waveSpacing)/ticks : 180);
    }
}
