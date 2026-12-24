package claudectl.trial;

import java.io.*;
import java.util.*;

/**
 * A small situation and what could be done in it: everything the sandbox needs to play it forward. Plain data, so that it can cross a pipe.
 * Coordinates are tiles of the small world, times are ticks from its start.
 */
public class Scenario implements Serializable{
    private static final long serialVersionUID = 1;

    /** One building that stands at the start. `state` is what Building.writeAll wrote (then items may stay null), `config` what TypeIO.writeObject wrote. */
    public record Put(String block, int x, int y, int rot, String team, Map<String, Integer> items, byte[] state, byte revision, byte[] config) implements Serializable{}

    /**
     * One unit, x and y in world units. As: "hands" builds and carries for us, "still" stays where it is and shoots, "march" walks straight at the nearest core and shoots,
     * "ai" is what the game gives its type.
     */
    public record Crew(String type, String team, float x, float y, float health, String item, int amount, String as) implements Serializable{}

    /**
     * Something that happens at a tick, either to the world (Scenario.events) or by our hand (Option.acts).
     * To the world: put (name at x,y), kill (x,y), fill (n of item name into x,y), feed (x,y is kept topped up: name one item or null for all it eats, n in all or -1 for ever, key shares one stock),
     * starve (ends a feed), pour (n of item name on the belt at x,y, one each `every`), core (n of item name in or out of the core), drain (n of item name a second out of the core until `every`, unpaid ones stay owed),
     * owe (n of item name wanted out of the core at once, unpaid ones stay owed), see (what was really there, see Sandbox.see), wire (whatever stands at x,y from then on gets power from the source called key), power (source key can give n power units a tick), enemy (n units of type name at x,y, key as in Crew), switch (x,y on when n is 1; key "px,py" names the processor that holds it).
     * By our hand: build (name), remove, rotate (rot), config (config), give (n of item name from the hand into x,y), take (n of item name from x,y into the hand), mine (item name until the core and the hand hold n, then hand it in),
     * supply (item name mined and brought to x,y for ever), all of the above are allowed too.
     */
    public record Act(int at, String what, String name, int x, int y, int rot, double n, int every, String key, byte[] config) implements Serializable{
        public static Act of(int at, String what, String name, int x, int y, int rot, double n){ return new Act(at, what, name, x, y, rot, n, 0, null, null); }
        public static Act of(int at, String what, int x, int y){ return of(at, what, null, x, y, 0, 0); }
        public Act key(String k){ return new Act(at, what, name, x, y, rot, n, every, k, config); }
        public Act every(int e){ return new Act(at, what, name, x, y, rot, n, e, key, config); }
        public Act config(byte[] c){ return new Act(at, what, name, x, y, rot, n, every, key, c); }
        public Act at(int t){ return new Act(t, what, name, x, y, rot, n, every, key, config); }
    }

    /** One way to go on. In a row: each step waits until the one before is done; otherwise every step starts at its own time. */
    public record Option(String name, List<Act> acts, boolean inRow) implements Serializable{}

    /**
     * What to write down. core (item name in the core), carried (item name in the hand), holds (item name in the building at x,y; for a turret its ammo from that item), made (rounds finished by the machine at x,y),
     * stands (block name at x,y, 1 or 0), health (of the building at x,y), enemies (alive), coreHealth, owed (item name still unpaid by drains), missing (item name the unfinished plans still need beyond the stock),
     * plans (left to build), carries (items on the belt at x,y).
     */
    public record Probe(String what, String name, int x, int y) implements Serializable{}

    public int width, height;
    /** names used by the tile layers; the layers are empty for bare ground */
    public String[] palette = {};
    public short[] floor = {}, overlay = {}, wall = {};
    public String ground = "stone";
    public final List<Put> builds = new ArrayList<>();
    public final List<Crew> crew = new ArrayList<>();
    /** what the first core of our team holds; null leaves what the buildings' states say */
    public Map<String, Integer> core;
    public String team = "sharded", foes = "crux";
    /** Rules as JsonIO writes them, null for plain ones without waves */
    public String rules;
    /** where the region was cut from, in tiles: positions inside the buildings' states are moved by this much */
    public int fromX, fromY;
    /** wave number and ticks to the next one; only used with rules that have waves */
    public int wave = 1;
    public float waveTime = -1;
    public final List<Act> events = new ArrayList<>();
    public final List<Option> options = new ArrayList<>();
    public final List<Probe> probes = new ArrayList<>();
    /** how far to play, and every how many ticks the probes are read */
    public int horizon = 600, every = 5;
    /** real time the whole request may take; options that don't fit come back as cut */
    public int budgetMs = 8000;
    /** dice; the same for every option, so that they differ by what is done and nothing else */
    public int seed = 1;

    /** What came out. series[probe][k] is the reading after k * every ticks. */
    public static class Run implements Serializable{
        private static final long serialVersionUID = 1;
        public String name, error;
        public boolean cut;
        public int[][] series;
        public float ms;
        public int every;

        /** the reading at a tick, the last one when that is beyond the end */
        public int at(int probe, int tick){ int[] s = series[probe]; return s.length == 0 ? 0 : s[Math.min(Math.max(tick / every, 0), s.length - 1)]; }
        public int end(int probe){ int[] s = series[probe]; return s.length == 0 ? 0 : s[s.length - 1]; }
        /** the lowest reading from a tick on, up to another */
        public int least(int probe, int from, int to){
            int l = Integer.MAX_VALUE;
            for(int t = from; t <= to; t += every) l = Math.min(l, at(probe, t));
            return l == Integer.MAX_VALUE ? at(probe, from) : l;
        }
        /** first tick from which the reading is at least n, -1 when it never is */
        public int first(int probe, int n){
            int[] s = series[probe];
            for(int k = 0; k < s.length; k++) if(s[k] >= n) return k * every;
            return -1;
        }
    }

    public static class Result implements Serializable{
        private static final long serialVersionUID = 1;
        public final List<Run> runs = new ArrayList<>();
        public String error;
        public float ms;
    }
}
