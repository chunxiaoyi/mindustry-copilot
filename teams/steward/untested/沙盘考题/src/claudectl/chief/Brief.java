package claudectl.chief;

import mindustry.type.*;
import mindustry.world.*;

import java.util.*;

/** What the texts say, sorted: what is wanted, what is known, what will happen, what is somebody else's. Nothing in here is decided yet. */
class Brief{
    /** A thing as a text names it. Which building it is gets worked out against what is visible. */
    static class Ref{
        boolean marked, person, old, fresh, first, second, untouched, lane, store, gate, core;
        /** 1 left, 2 right, 3 up, 4 down, 5 middle */
        int side;
        Block block;
        int x = -1, y = -1;
        boolean blank(){ return !marked && !lane && !store && !gate && !core && block == null && x < 0 && side == 0 && !first && !second && !old && !fresh; }
        @Override public String toString(){ return (marked ? "marked " : "") + (person ? "theirs " : "") + (old ? "old " : "") + (fresh ? "new " : "") + (first ? "first " : "") + (second ? "second " : "") + (untouched ? "free " : "") + (side > 0 ? "side" + side + " " : "") + (block != null ? block.name : lane ? "lane" : store ? "store" : gate ? "gate" : core ? "core" : "") + (x >= 0 ? "@" + x + "," + y : ""); }
    }

    enum Kind{
        /** so much of an item in the core by a time */ stock,
        /** never (or not at the end) less than this in the core */ keep,
        /** a machine has to turn out so many */ made,
        /** a building has to hold or get so many of an item */ got,
        /** something has to arrive there at all */ flow,
        /** a machine has to go on working */ runs,
        /** a block has to stand */ stand,
        /** all enemies dead, core alive */ kill,
        /** whatever is taken out of the core must be there in time */ paid
    }

    static class Want{
        Kind kind; Item item; Block block; double n; int from = -1, by = -1;
        Ref ref;
        /** what the hand carries counts too; n is on top of what is there now; it holds the whole time, not just at the end */
        boolean carried, more, always;
        String words = "";
        @Override public String toString(){ return kind + " " + (item != null ? item.name : block != null ? block.name : "") + " " + n + (from >= 0 ? " from " + from : "") + (by >= 0 ? " by " + by : "") + (ref != null ? " [" + ref + "]" : "") + (carried ? " +hand" : "") + (more ? " more" : "") + (always ? " always" : ""); }
    }

    /** kinds: holds (n of item, item null: what it makes), fed (n rounds, -1 for ever), unfed, wired, unwired */
    static class Fact{
        String kind; Ref ref; Item item; double n = -1; int choice = -1;
        @Override public String toString(){ return kind + " " + (item == null ? "" : item.name + " ") + n + " [" + ref + "]" + (choice >= 0 ? " of choice " + choice : ""); }
    }

    /** kinds: lost, power (n is the factor), enemy, arrive, taken (out of the core), drain (n a second), off, on */
    static class News{
        String kind; Ref ref; Item item; Block block; UnitType unit; double n = 1; List<Integer> at = new ArrayList<>(); int until = -1; boolean air;
        @Override public String toString(){ return kind + " " + (item != null ? item.name : block != null ? block.name : unit != null ? unit.name : "") + " " + n + " at " + at + (until >= 0 ? " until " + until : "") + " [" + ref + "]"; }
    }

    static class Claim{ Ref ref; boolean strict; int choice = -1; int from = -1; @Override public String toString(){ return "[" + ref + "]" + (strict ? " strict" : "") + (choice >= 0 ? " choice " + choice : ""); } }

    final List<Want> wants = new ArrayList<>();
    final List<Fact> facts = new ArrayList<>();
    final List<News> news = new ArrayList<>();
    final List<Claim> claims = new ArrayList<>();
    final Map<Item, Integer> hand = new LinkedHashMap<>();
    /** nothing we ask for is heard from this tick on */
    int mute = Integer.MAX_VALUE;
    /** sentences nothing was understood of */
    final List<String> puzzling = new ArrayList<>();
    /** the texts speak of a mark, a claim or a call that isn't visible yet */
    boolean waiting;

    @Override public String toString(){ return "wants " + wants + "\n facts " + facts + "\n news " + news + "\n claims " + claims + "\n hand " + hand + (mute < Integer.MAX_VALUE ? " mute " + mute : "") + (waiting ? " WAITING" : "") + (puzzling.isEmpty() ? "" : "\n puzzling " + puzzling); }
}
