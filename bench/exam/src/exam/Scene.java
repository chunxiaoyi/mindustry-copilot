package exam;

/** One question: sets the world up, throws its surprises, and marks from the server's truth. Never let an Answer read anything in here. */
public interface Scene{
    void setup(Exam e);
    void tick(Exam e);
    /** null while it goes on, else the mark */
    Exam.Mark mark(Exam e);
}
