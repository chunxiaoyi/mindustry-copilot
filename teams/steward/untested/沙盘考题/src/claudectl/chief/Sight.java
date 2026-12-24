package claudectl.chief;

import java.util.*;

/** What is in front of the reasoner at one moment: texts, a marked tile, choices, visible buildings, the core's stock. Coordinates are tiles, times ticks. */
public class Sight{
    /** Something that may be asked for: a verb, what it is done with, where, and a remark. */
    public record Choice(String verb, String object, int x, int y, int rotation, String info){}
    /** A visible building: rotation -1 where nothing stands, load is the first item on a belt or empty. */
    public record Spot(int x, int y, String block, int rotation, String load){}

    public int at, until;
    /** when the notice was first seen with these words: "in 5 s" counts from there */
    public int noticeSince;
    public String order = "", notice = "";
    /** -1 while nothing is marked */
    public int markX = -1, markY = -1;
    public int coreX, coreY;
    /** the plain part of the request, when it came with one */
    public String askItem;
    public int askAmount;
    public List<Choice> choices = List.of();
    public List<Spot> spots = List.of();
    public Map<String, Integer> core = Map.of();

    Spot spot(int x, int y){
        for(Spot s : spots) if(s.x() == x && s.y() == y) return s;
        return null;
    }
}
