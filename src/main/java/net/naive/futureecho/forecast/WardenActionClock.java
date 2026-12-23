package net.naive.futureecho.forecast;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.monster.warden.Warden;

/**
 * Server-side observation clock for Warden pose actions whose elapsed time is not readable from a
 * 1.21.1 brain memory.
 *
 * <p>The 26.4 sampler derives action elapsed ticks from public {@code AnimationState} data. In
 * 1.21.1 an {@code AnimationState} has neither a public start tick nor an age-relative lookup, and
 * its accumulated time is advanced only by the client model. Emerging and roaring have memory
 * timers, but sniffing and digging do not, so this class records the first tick on which the pose
 * was observed for each Warden. {@link WardenForecastTriggers#poll} calls {@link #observe} every
 * tick, which keeps the clock exact on the normal sender path; an engine-only caller may observe a
 * pose up to its sampling cadence late.</p>
 *
 * <p>This class only reads the entity pose and the public brain memories. It does not tick a
 * brain, mutate an entity, load a chunk or use random.</p>
 */
final class WardenActionClock {
    private record Entry(Pose pose, int startTick) {}

    private static final Map<UUID, Entry> CLOCKS = new HashMap<>();

    private WardenActionClock() {}

    /**
     * Refreshes the clock for one Warden. A new pose starts at the memory-derived tick when a
     * timer exists; otherwise it starts at the current tick.
     */
    static void observe(Warden warden) {
        Pose pose = warden.getPose();
        if (!WardenIntentSampler.isActionPose(pose)) {
            CLOCKS.remove(warden.getUUID());
            return;
        }

        Entry previous = CLOCKS.get(warden.getUUID());
        if (previous != null && previous.pose() == pose) {
            return;
        }

        int memoryElapsed = WardenIntentSampler.memoryElapsedTicks(warden, pose);
        int startTick = warden.tickCount - Math.max(0, memoryElapsed);
        CLOCKS.put(warden.getUUID(), new Entry(pose, startTick));
    }

    /**
     * Elapsed ticks of the currently observed action pose.
     *
     * @return elapsed ticks, or 0 when the pose has not been observed yet (and this call records
     *         the first observation)
     */
    static int elapsedTicks(Warden warden, Pose pose) {
        Entry entry = CLOCKS.get(warden.getUUID());
        if (entry == null || entry.pose() != pose) {
            observe(warden);
            entry = CLOCKS.get(warden.getUUID());
        }
        return entry == null ? 0 : Math.max(0, warden.tickCount - entry.startTick());
    }

    static void prune(UUID wardenUuid) {
        CLOCKS.remove(wardenUuid);
    }

    static void pruneNotIn(Set<UUID> seen) {
        CLOCKS.keySet().removeIf(uuid -> !seen.contains(uuid));
    }

    static void clear() {
        CLOCKS.clear();
    }
}
