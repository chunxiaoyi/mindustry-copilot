package industry;

import mindustry.world.Tile;

/** The caller supplies the current authority for the specific tile. No priorities here. */
@FunctionalInterface
public interface Access {
    enum State { ALLOWED, FORBIDDEN, WAITING, UNKNOWN }

    record Check(State state, String reason, String review) {
        public Check {
            if (state == null || reason.isBlank() || review.isBlank()) throw new IllegalArgumentException();
        }
        public boolean allowed() { return state == State.ALLOWED; }
    }

    Check OPEN = new Check(State.ALLOWED, "entrusted", "on each action");
    Check at(Tile tile);

    /** Permission to start a line does not imply permission to undo a later removal. */
    default Check rebuild(Site site) {
        return new Check(State.UNKNOWN, "no repair authority", "confirm ownership and purpose");
    }
}
