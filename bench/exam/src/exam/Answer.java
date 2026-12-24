package exam;

/** What is being examined. It sees the world only through what a player's client would show, builds through its hands, and may speak up. */
public interface Answer{
    void begin(Exam e);
    /** once a tick, before the world moves */
    void tick();
}
