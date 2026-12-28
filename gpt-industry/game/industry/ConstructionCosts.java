package industry;

import arc.util.io.ByteBufferOutput;
import arc.util.io.Writes;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import mindustry.type.Item;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;

import static mindustry.Vars.state;

/**
 * Debt of new builds on empty tiles, never upgrades, refunds or other writers' sites.
 * In v160.9 ConstructBuild.write v1 includes the exact unpaid count per requirement.
 * Progress is not a payment receipt. Concurrent deposits and withdrawals never enter this ledger.
 */
final class ConstructionCosts {
    private static final int HEADER = 9, ENTRY = 12;
    private final ByteBuffer bytes;
    private final Writes output;
    private final int[] due;
    final Map<Item, Integer> remaining;

    ConstructionCosts(List<Site> sites) {
        remaining = Materials.bill(sites);
        int size = sites.stream().mapToInt(s -> s.block().requirements.length).max().orElse(0);
        bytes = ByteBuffer.allocate(HEADER + size * ENTRY);
        output = new Writes(new ByteBufferOutput(bytes));
        due = new int[size];
    }

    void begin(Site site) {
        var req = site.block().requirements;
        for (int i = 0; i < req.length; i++)
            due[i] = Math.round(req[i].amount * state.rules.buildCostMultiplier);
    }

    // v1 header: progress, previous ID, current ID, count.
    // Each entry: fractional accumulator, total accumulator, itemsLeft.
    private boolean snapshot(ConstructBuild build, int count) {
        if (build.version() != 1 || build.previous == null || count > 127) return false;
        bytes.clear();
        try {
            build.write(output);
        } catch (RuntimeException invalidFormat) {
            return false;
        }
        bytes.flip();
        return bytes.remaining() == HEADER + ENTRY * count && bytes.getFloat() == build.progress
                && bytes.getShort() == build.previous.id && bytes.getShort() == build.current.id
                && bytes.get() == count;
    }

    // Only a confirmed native completion can settle the final instalment without a snapshot.
    boolean record(Site site, ConstructBuild build) {
        var req = site.block().requirements;
        if (build != null && !snapshot(build, req.length)) return false;
        for (int i = 0; i < req.length; i++) {
            int left = build == null ? 0 : bytes.getInt(HEADER + ENTRY * i + 8);
            if (left < 0 || left > due[i]) return false;
        }
        for (int i = 0; i < req.length; i++) {
            int left = build == null ? 0 : bytes.getInt(HEADER + ENTRY * i + 8);
            if (left != due[i]) remaining.merge(req[i].item, left - due[i], Integer::sum);
            due[i] = left;
        }
        return true;
    }
}
