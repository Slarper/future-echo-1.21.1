package net.naive.futureecho.forecast;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.pathfinder.Path;

/**
 * Polls Warden intent at 20 Hz and turns semantic changes into a single key event.
 *
 * <p>This intentionally does not look at sensor scans, {@code WALK_TARGET} writes, path node
 * index advances or every brain tick. It reads only:
 * <ul>
 *     <li>the non-core activity;</li>
 *     <li>the attack target id;</li>
 *     <li>the path's target block position (not its node index);</li>
 *     <li>server-readable pose action starts;</li>
 *     <li>the transition into a running SonicBoom (derived from public memories).</li>
 * </ul>
 *
 * <p>Events are coalesced to the highest-priority change in one tick. A per-Warden gate uses the
 * previous event priority and a minimum interval: a higher-priority event can replace a recent
 * lower-priority one after one tick, while same/lower priority events are held to their interval.
 * The heartbeat sender remains separately responsible for the 20-tick fallback.
 *
 * <p>Server thread only; one static state map. It performs no entity/world mutation and no RNG.
 */
final class WardenForecastTriggers {
    /** Semantic event classes, in ascending priority order. */
    enum Kind {
        NONE(0, 0),
        PATH_CHANGE(10, 20),
        ACTIVITY_CHANGE(20, 10),
        TARGET_CHANGE(30, 10),
        POSE_START(40, 10),
        SONIC_START(50, 1);

        private final int priority;
        private final int minIntervalTicks;

        Kind(int priority, int minIntervalTicks) {
            this.priority = priority;
            this.minIntervalTicks = minIntervalTicks;
        }

        int priority() {
            return this.priority;
        }

        int minIntervalTicks() {
            return this.minIntervalTicks;
        }
    }

    private static final class State {
        Activity activity;
        int attackTargetId;
        boolean pathPresent;
        BlockPos pathTarget;
        Pose pose;
        boolean sonicActive;
        long lastEventTick = Long.MIN_VALUE;
        Kind lastEventKind = Kind.NONE;

        State(
                Activity activity,
                int attackTargetId,
                boolean pathPresent,
                BlockPos pathTarget,
                Pose pose,
                boolean sonicActive) {
            this.activity = activity;
            this.attackTargetId = attackTargetId;
            this.pathPresent = pathPresent;
            this.pathTarget = pathTarget;
            this.pose = pose;
            this.sonicActive = sonicActive;
        }
    }

    private static final Map<UUID, State> STATES = new HashMap<>();

    private WardenForecastTriggers() {}

    /**
     * Updates the observed state and returns the strongest semantic change since the previous
     * tick. The first observation of a Warden (and after a prune) initializes silently.
     */
    static Kind poll(Warden warden, long tick) {
        // 1.21.1 has no server-readable animation clock; refresh the pose observation clock on
        // the same every-tick poll that detects semantic changes.
        WardenActionClock.observe(warden);
        Brain<Warden> brain = warden.getBrain();
        Activity activity = brain.getActiveNonCoreActivity().orElse(null);
        LivingEntity target = brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null);
        int attackTargetId = target == null ? -1 : target.getId();

        Path path = warden.getNavigation().getPath();
        if (path != null && path.isDone()) {
            path = null;
        }
        boolean pathPresent = path != null;
        BlockPos pathTarget = path == null ? null : path.getTarget().immutable();

        Pose pose = warden.getPose();
        boolean sonicActive = WardenIntentSampler.sonicBoomState(warden).active();
        UUID uuid = warden.getUUID();
        State state = STATES.get(uuid);

        if (state == null) {
            STATES.put(uuid, new State(activity, attackTargetId, pathPresent, pathTarget, pose, sonicActive));
            return Kind.NONE;
        }

        Kind result = Kind.NONE;
        if (sonicActive && !state.sonicActive) {
            result = stronger(result, Kind.SONIC_START);
        }
        if (pose != state.pose && WardenIntentSampler.isActionPose(pose)) {
            result = stronger(result, Kind.POSE_START);
        }
        if (attackTargetId != state.attackTargetId) {
            result = stronger(result, Kind.TARGET_CHANGE);
        }
        if (!Objects.equals(activity, state.activity)) {
            result = stronger(result, Kind.ACTIVITY_CHANGE);
        }
        if (pathPresent != state.pathPresent || !Objects.equals(pathTarget, state.pathTarget)) {
            result = stronger(result, Kind.PATH_CHANGE);
        }

        state.activity = activity;
        state.attackTargetId = attackTargetId;
        state.pathPresent = pathPresent;
        state.pathTarget = pathTarget;
        state.pose = pose;
        state.sonicActive = sonicActive;
        return result;
    }

    /**
     * Whether the per-Warden event gate allows this event. A higher-priority event can override a
     * recent lower-priority one after one tick; same/lower priorities use their interval.
     */
    static boolean allows(UUID uuid, Kind kind, long tick) {
        if (kind == Kind.NONE) {
            return false;
        }
        State state = STATES.get(uuid);
        if (state == null) {
            return false;
        }
        if (state.lastEventKind == Kind.NONE || state.lastEventTick == Long.MIN_VALUE) {
            return true;
        }
        long since = tick - state.lastEventTick;
        if (since < 0L) {
            return false;
        }
        return allows(kind, state.lastEventKind, since);
    }

    /** Pure priority/interval rule, package-private for tests. */
    static boolean allows(Kind kind, Kind lastKind, long ticksSinceLastEvent) {
        if (kind == Kind.NONE) {
            return false;
        }
        long required = kind.priority() > lastKind.priority()
                ? 1L
                : kind.minIntervalTicks();
        return ticksSinceLastEvent >= required;
    }

    static void markEmitted(UUID uuid, Kind kind, long tick) {
        State state = STATES.get(uuid);
        if (state != null) {
            state.lastEventKind = kind;
            state.lastEventTick = tick;
        }
    }

    static void prune(UUID uuid) {
        STATES.remove(uuid);
        WardenActionClock.prune(uuid);
    }

    static void pruneNotIn(Set<UUID> seen) {
        STATES.keySet().removeIf(uuid -> !seen.contains(uuid));
        WardenActionClock.pruneNotIn(seen);
    }

    static void clear() {
        STATES.clear();
        WardenActionClock.clear();
    }

    private static Kind stronger(Kind a, Kind b) {
        return b.priority() > a.priority() ? b : a;
    }
}
