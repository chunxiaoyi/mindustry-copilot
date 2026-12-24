package exam;
import java.util.*;
/** Immutable observation. Coordinates are tiles. Commands are requests, not direct writes. */
public final class Desk{
    public record Option(String verb, String object, int x, int y, int rotation, String info) implements java.io.Serializable {}
    public record Cell(int x, int y, String block, int rotation, String load) implements java.io.Serializable {}
    public record View(int at, int until, String order, String notice, int lastX, int lastY,
                       List<Option> options, List<Cell> cells, Map<String,Integer> core) implements java.io.Serializable {}
    public final View view;
    int selected = -1;
    Desk(View v){ view=v; }
    /** Submit at most once per frame. No action is also allowed. */
    public void submit(int index){
        if(index<0 || index>=view.options().size() || selected!=-1) throw new IllegalArgumentException("one valid request per frame");
        selected=index;
    }
}
