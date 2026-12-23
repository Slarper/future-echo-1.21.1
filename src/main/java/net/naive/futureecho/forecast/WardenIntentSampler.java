package net.naive.futureecho.forecast;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.behavior.PositionTracker;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.WalkTarget;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/**
 * Read-only snapshot of the Warden state that the forecast is allowed to continue.
 *
 * <p>This class deliberately contains no AI calls, no pathfinding and no randomness. It only reads
 * the live brain memories, the current navigation path, poses/animations, and the two movement
 * scalars needed for the speed model. Every value is used as the starting point of the forecast;
 * the forecast never samples a future tick.</p>
 *
 * <p>1.21.1 exposes the four pose actions through {@link Pose} and their brain memories, but not
 * through a server-readable animation clock: {@code AnimationState} has no public start tick or
 * age-relative time, and its accumulated time is advanced by the client model only. Emerging and
 * roaring elapsed ticks are therefore reconstructed from their memory TTLs. Sniffing and digging
 * have no equivalent timer memory, so a small server-side observation clock records when the pose
 * was first seen; the sender/trigger poll refreshes it every tick. SonicBoom timing is
 * reconstructed from the public sound-delay/sound-cooldown/attack-cooldown memories. Attack and
 * sonic-boom animation states are started by entity events 4/62, which the server never handles;
 * SonicBoom timing does not need them. MeleeAttack has no readable pre-damage start and is never
 * emitted.</p>
 */
public final class WardenIntentSampler {
    /** 1.21.1 {@code WardenAi.EMERGE_DURATION}; the pose is set by finalizeSpawn. */
    private static final int EMERGING_DURATION = WardenForecastTiming.EMERGE_DURATION;
    /** 1.21.1 {@code WardenAi.ROAR_DURATION} = {@code Mth.ceil(84.0F)}. */
    private static final int ROAR_DURATION = WardenForecastTiming.ROAR_DURATION;
    /** 1.21.1 {@code WardenAi.SNIFFING_DURATION} is private: {@code Mth.ceil(83.2F)}. */
    private static final int SNIFFING_DURATION = 84;
    /** 1.21.1 {@code WardenAi.DIGGING_DURATION} is private: {@code Mth.ceil(100.0F)}. */
    private static final int DIGGING_DURATION = 100;


    /**
     * Future ticks that still show the pose when the animation has just started (elapsed 0).
     * finalizeSpawn sets the pose at tickCount 0; the Emerging behavior (duration 134, stop when
     * {@code timestamp > endTimestamp}) stops at tick 136, so ticks 1..135 are still Emerge.
     */
    private static final int EMERGING_FUTURE_TICKS = EMERGING_DURATION + 1;

    /**
     * Future ticks that still show Sniffing at elapsed 0. TryToSniff sets the pose one tick before
     * the Sniffing behavior (duration 84, stop at pose tick + 86); future pose ticks are 1..85.
     */
    private static final int SNIFFING_FUTURE_TICKS = SNIFFING_DURATION + 1;

    private WardenIntentSampler() {}

    /**
     * The state at the sample tick. {@code targetPosition} and target views are captured by the
     * engine at frame 0 and never re-read.
     */
    public record Snapshot(
            Vec3 position,
            float yRot,
            float yBodyRot,
            float yHeadRot,
            float xRot,
            Pose pose,
            Activity activity,
            int poseElapsedTicks,
            int poseRemainingTicks,
            Path path,
            int pathNextNodeIndex,
            double pathSpeedModifier,
            WalkTarget walkTarget,
            PositionTracker lookTarget,
            LivingEntity attackTarget,
            LivingEntity roarTarget,
            double movementSpeedAttribute,
            float observedHorizontalSpeed,
            boolean sonicActive,
            int sonicElapsedTicks) {}


    public static Snapshot sample(ServerLevel level, Warden warden) {
        Brain<Warden> brain = warden.getBrain();
        Pose pose = warden.getPose();

        Path path = warden.getNavigation().getPath();
        if (path != null && path.isDone()) {
            // A finished path gives no remaining navigation intent.
            path = null;
        }

        // 1.21.1 has no server-readable animation clock. Record/refresh the local observation
        // clock before reading the elapsed pose time.
        WardenActionClock.observe(warden);
        int poseElapsed = poseElapsedTicks(warden, pose);
        int poseRemaining = poseRemainingTicks(warden, pose, poseElapsed);

        WardenForecastTiming.SonicBoomState sonic = sonicBoomState(warden);
        Path finalPath = path;
        return new Snapshot(
                warden.position(),
                warden.getYRot(),
                warden.yBodyRot,
                warden.getYHeadRot(),
                warden.getXRot(),
                pose,
                brain.getActiveNonCoreActivity().orElse(null),
                poseElapsed,
                poseRemaining,
                path,
                finalPath != null ? finalPath.getNextNodeIndex() : 0,
                finalPath != null ? warden.getMoveControl().getSpeedModifier() : 0.0D,
                brain.getMemory(MemoryModuleType.WALK_TARGET).orElse(null),
                brain.getMemory(MemoryModuleType.LOOK_TARGET).orElse(null),
                brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null),
                brain.getMemory(MemoryModuleType.ROAR_TARGET).orElse(null),
                warden.getAttributeValue(Attributes.MOVEMENT_SPEED),
                observedHorizontalSpeed(warden),
                sonic.active(),
                sonic.elapsedTicks());
    }

    private static float observedHorizontalSpeed(Warden warden) {
        double dx = warden.getX() - warden.xo;
        double dz = warden.getZ() - warden.zo;
        return (float) Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * Reconstructs the SonicBoom action clock without the client-only sonic animation state.
     *
     * <p>SonicBoom.start sets {@code SONIC_BOOM_SOUND_DELAY} (TTL 34) and
     * {@code ATTACK_COOLING_DOWN} (TTL 60). At the boom it sets {@code SONIC_BOOM_SOUND_COOLDOWN}
     * (TTL 26). The arithmetic lives in {@link WardenForecastTiming} so it can be unit-tested.</p>
     */
    static WardenForecastTiming.SonicBoomState sonicBoomState(Warden warden) {
        Brain<Warden> brain = warden.getBrain();
        return WardenForecastTiming.deriveSonicBoomState(
                brain.hasMemoryValue(MemoryModuleType.SONIC_BOOM_SOUND_DELAY),
                ttl(brain, MemoryModuleType.SONIC_BOOM_SOUND_DELAY),
                brain.hasMemoryValue(MemoryModuleType.SONIC_BOOM_SOUND_COOLDOWN),
                ttl(brain, MemoryModuleType.SONIC_BOOM_SOUND_COOLDOWN),
                brain.hasMemoryValue(MemoryModuleType.ATTACK_COOLING_DOWN),
                ttl(brain, MemoryModuleType.ATTACK_COOLING_DOWN));
    }

    private static long ttl(Brain<?> brain, MemoryModuleType<?> type) {
        long ttl = brain.getTimeUntilExpiry(type);
        return ttl == Long.MAX_VALUE ? Long.MAX_VALUE : Math.max(0L, ttl);
    }

    /**
     * Elapsed ticks of the current server-readable pose action.
     *
     * <p>Emerging and roaring elapsed ticks come from their brain-memory TTLs. Sniffing and
     * digging come from {@link WardenActionClock}, which records the first tick on which the pose
     * was observed. The clock is exact only while the server ticks it; the trigger poll runs every
     * tick, so the normal sender path keeps it current.</p>
     */
    private static int poseElapsedTicks(Warden warden, Pose pose) {
        if (!isActionPose(pose)) {
            return 0;
        }
        int memoryElapsed = memoryElapsedTicks(warden, pose);
        if (memoryElapsed >= 0) {
            return memoryElapsed;
        }
        return WardenActionClock.elapsedTicks(warden, pose);
    }

    /**
     * Memory-derived elapsed ticks for the actions that expose a timer, or {@code -1} when the
     * action has no readable timer.
     */
    static int memoryElapsedTicks(Warden warden, Pose pose) {
        Brain<Warden> brain = warden.getBrain();
        return switch (pose) {
            case EMERGING -> WardenForecastTiming.emergeElapsedTicks(
                    brain.hasMemoryValue(MemoryModuleType.IS_EMERGING),
                    ttl(brain, MemoryModuleType.IS_EMERGING));
            case ROARING -> WardenForecastTiming.roarElapsedTicks(
                    brain.hasMemoryValue(MemoryModuleType.ROAR_SOUND_DELAY),
                    ttl(brain, MemoryModuleType.ROAR_SOUND_DELAY),
                    brain.hasMemoryValue(MemoryModuleType.ROAR_SOUND_COOLDOWN),
                    ttl(brain, MemoryModuleType.ROAR_SOUND_COOLDOWN));
            default -> -1;
        };
    }

    private static int poseRemainingTicks(Warden warden, Pose pose, int elapsedTicks) {
        if (!isActionPose(pose)) {
            return 0;
        }

        int duration = switch (pose) {
            case EMERGING -> EMERGING_DURATION;
            case ROARING -> ROAR_DURATION;
            case SNIFFING -> SNIFFING_DURATION;
            case DIGGING -> DIGGING_DURATION;
            default -> 0;
        };
        int futureTicksAtStart = switch (pose) {
            case EMERGING -> EMERGING_FUTURE_TICKS;
            case SNIFFING -> SNIFFING_FUTURE_TICKS;
            default -> duration;
        };
        // Number of future ticks that still show the pose when the animation has just started,
        // minus the ticks already elapsed. Sniffing has a one-tick TryToSniff lead and Emerging
        // starts its animation in finalizeSpawn before the first AI tick.
        return Math.max(0, futureTicksAtStart - elapsedTicks);
    }

    /** The server-readable Warden actions. */
    public static boolean isActionPose(Pose pose) {
        return pose == Pose.EMERGING || pose == Pose.ROARING || pose == Pose.SNIFFING || pose == Pose.DIGGING;
    }
}
