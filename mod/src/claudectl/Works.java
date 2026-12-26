package claudectl;

/**
 * Letting go, on a main line that does it by itself: it has Deed for what is ours, Plan.retract for plans, errands that end
 * with their need, and one way out for stop, errors and leaving. The names stay so that the algorithms needn't change.
 */
public final class Works{
    /** Deed writes down by itself what our own unit finishes. */
    static void listen(){
    }

    /** Takes one order back: off the board and out of the queue. The crew ends its errand once the need is gone. */
    static void withdraw(Board.Need n){
        if(n == null) return;
        if(Auto.board.needs.get(n.key) == n) Auto.board.drop(n.key);
        Plan.retract(n.by, n.key);
    }

    /** Takes back everything an algorithm has asked for. */
    static void withdraw(String by){
        for(Board.Need n : Auto.board.needs.values().toSeq()) if(n.by.equals(by)) withdraw(n);
        Plan.retract(by, null);
    }

    /** The switchboard stops an algorithm that keeps failing. */
    static void round(Algo a, Runnable r){
        r.run();
    }
}
