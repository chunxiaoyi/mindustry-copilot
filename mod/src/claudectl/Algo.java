package claudectl;

/** One small algorithm that works by itself inside the match, with its own switch. It sees the game, posts needs on the board and takes what it can do. */
public abstract class Algo{
    /** short word for the switch, and what it does in one line */
    public final String name, what;
    /** ticks between two runs */
    public final int every;
    /** own switch, kept over matches and restarts; nothing runs while the main switch is off */
    public boolean on;
    /** false while something is known to be wrong with it: then it stays off until somebody switches it on */
    protected boolean ready = true;
    int errors, rounds, failures, halts;
    long spent, worst;
    long next;

    protected Algo(String name, int every, String what){
        this.name = name;
        this.every = every;
        this.what = what;
    }

    /** One round. Runs on the game's own thread between two ticks, so keep it under a few milliseconds. */
    public abstract void run(Board board);

    /** Another map was loaded: forget everything. */
    public void reset(){}

    /** It was switched off: give back what it holds (units, stopped machines). */
    public void stop(){}

    /**
     * We are about to leave the server. What needs us is given back, as when it is switched off; an algorithm whose work is
     * meant to go on without us (a processor that feeds turrets) says so by doing less here.
     */
    public void leave(){
        stop();
    }

    /** Further words after `auto <name>`, for own settings. @return what to print, null when the words mean nothing here */
    public String set(String words){
        return null;
    }

    /** One line for `auto`: what it does right now. Null when there is nothing to say. */
    public String line(){
        return null;
    }
}
