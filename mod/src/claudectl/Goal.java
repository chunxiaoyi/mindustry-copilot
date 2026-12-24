package claudectl;

import arc.struct.*;
import arc.util.*;
import mindustry.type.*;
import mindustry.world.*;

import static mindustry.Vars.*;

/** Something somebody wants, with what it takes to call it done. The only place where a wish has a worth: its steps don't bid on their own. */
public class Goal{
    /** all that is open, the same for every algorithm */
    static final OrderedMap<String, Goal> open = new OrderedMap<>();

    public final String key;
    /** as it was said, and by whom */
    public String words = "", by = "";
    public @Nullable Item item;
    public @Nullable Block block;
    /** so many in the core, or so many more per minute than now; 0 when not said */
    public int amount;
    public float perMinute;
    /** tick by which it has to be there, below 0 when it doesn't matter */
    public double deadline = -1;
    public double since;
    /** 0 to 100, as on the board */
    public float urgency = 60f;
    /** material of the thing itself that isn't paid yet; set aside before anything else is built */
    public final ItemSeq reserve = new ItemSeq();
    /** counts up whenever it is changed, so that an old order can't bring back what was called off */
    public int version = 1;
    public boolean paused;

    public Goal(String key){
        this.key = key;
        since = state.tick;
    }

    /** Ticks to spare when so many are still needed; endless without a deadline. */
    float slack(float ticks){
        return deadline < 0 ? Float.POSITIVE_INFINITY : (float)(deadline - state.tick) - ticks;
    }

    @Override
    public String toString(){
        return words.isEmpty() ? key : words;
    }
}
