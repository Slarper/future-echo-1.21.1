package net.naive.futureecho.forecast;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.schedule.Activity;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.naive.futureecho.network.WardenForecastPayload;
import net.naive.futureecho.network.WardenForecastPayload.Action;
import net.naive.futureecho.network.WardenForecastPayload.Frame;

/**
 * Intent-continuation forecast for one Warden.
 *
 * <p>The engine continues only what is readable at the sample tick: the current path or a
 * direct-to-current-target fallback, the current action pose for its remaining duration, the
 * current speed modifier, and the current target position. It does not tick a brain, recompute or
 * create a path, load a chunk, or mutate the world. It produces the same frame count (61 boundary
 * samples: frame 0 at {@code serverTick} plus one frame per tick through {@code +60}) regardless of
 * whether the Warden is actually moving.</p>
 *
 * <p>Frame positions are offsets from the frame-0 world position. The client's playback layer
 * anchors them to the live Warden. Frame {@code i} is the predicted state at
 * {@code serverTick + i}.</p>
 */
public final class WardenForecastEngine {
    /** Frame 0 is the sample tick; frames 1..60 cover the next 60 ticks. */
    public static final int FRAME_COUNT = 61;
    private static final int HORIZON_TICKS = FRAME_COUNT - 1;

    /** PathNavigation#followThePath uses mob width / 2 for a mob wider than 0.75. */
    private static final float WAYPOINT_RADIUS = 0.45F;
    private static final double WAYPOINT_Y_TOLERANCE = 1.0D;

    /** Mob.DEFAULT_ATTACK_REACH (private): sqrt(2.04) - 0.6. Warden has no weapon attack-range component. */
    private static final double MELEE_REACH = Math.sqrt(2.04D) - 0.6D;

    /**
     * Mob movement on normal ground. A path-following Mob sets zza to its speed scalar s and
     * moveRelative adds s*s horizontally; drag is 0.6 * 0.91, so
     * v_next = 0.546 * v + s*s and v_inf = 2.2026 * s*s blocks/tick.
     * With the Warden's 0.3 MOVEMENT_SPEED this is 0.99/1.94/5.71 blocks/s for the IDLE (0.5),
     * INVESTIGATE (0.7) and FIGHT (1.2) speed modifiers.
     */
    private static final double HORIZONTAL_DECAY = 0.6D * 0.91D;
    private static final double FRICTION_NORMALIZATION = 0.21600002D / (0.6D * 0.6D * 0.6D);
    private static final double FIGHT_SPEED_MODIFIER = 1.2D;
    private static final float BODY_TURN_PER_TICK = 90.0F;
    private static final float WALK_SMOOTHING = 0.4F;

    /**
     * Synthetic walk-animation phase per Warden UUID. This map is server-only and in memory.
     *
     * <p>The client consumes a 61-frame preview in 20 real ticks (3 forecast ticks per real tick),
     * but AI key-event overrides can replace it earlier. The next preview therefore starts at the
     * frame the previous preview would currently be showing: {@code floor(3 * elapsedServerTicks)},
     * clamped to frame 60. At the normal 20-tick heartbeat that is still frame 60; an override five
     * ticks later starts at frame 15 instead of jumping to the end. This preserves leg-phase
     * continuity for both periodic and early replacements.
     *
     * <p>The real Warden's server-side WalkAnimationState is inert in 1.21.1, so this is the only
     * server-readable synthetic phase. If a future version starts updating it server-side, a
     * non-zero current state is preferred as the seed.
     */
    private static final Map<UUID, WalkPhase> WALK_PHASES = new ConcurrentHashMap<>();
    private static final long MAX_WALK_PHASE_AGE_TICKS = HORIZON_TICKS;

    private WardenForecastEngine() {}

    /** Last committed synthetic walk states for every boundary frame of one preview. */
    private record WalkPhase(long sampleGameTime, float[] speed, float[] position) {}

    private enum Mode {
        IDLE,
        PATH,
        DIRECT_TARGET
    }

    /**
     * Frozen target state. The target's current position and box are the forecast's fixed heuristic;
     * no future target motion is invented.
     */
    private record TargetView(Vec3 feet, Vec3 eye, AABB box) {
        static TargetView of(LivingEntity entity) {
            if (entity == null || !entity.isAlive() || entity.isRemoved()) {
                return null;
            }
            return new TargetView(entity.position(), entity.getEyePosition(), entity.getBoundingBox());
        }
    }

    /**
     * Builds a complete, bounded forecast and commits the synthetic walk phase for the next
     * periodic preview. This is the normal periodic-sender entry point.
     */
    public static WardenForecastPayload build(ServerLevel level, Warden warden) {
        return buildInternal(level, warden, true);
    }

    /**
     * Builds a forecast for an off-cadence viewer event (StartTracking) without replacing the
     * synthetic walk phase. Existing viewers' phase continuity is unaffected by this extra send.
     */
    public static WardenForecastPayload buildImmediate(ServerLevel level, Warden warden) {
        return buildInternal(level, warden, false);
    }

    private static WardenForecastPayload buildInternal(ServerLevel level, Warden warden, boolean commitWalkPhase) {
        WardenIntentSampler.Snapshot state = WardenIntentSampler.sample(level, warden);
        long gameTime = level.getGameTime();
        List<Frame> frames = buildFrames(warden, state, gameTime, commitWalkPhase);
        return new WardenForecastPayload(
                warden.getId(),
                warden.getUUID(),
                gameTime,
                warden.tickCount,
                seed(level, warden),
                state.position(),
                frames);
    }

    /** Drops the per-Warden synthetic walk phase when the Warden dies or leaves the level. */
    public static void prune(UUID wardenUuid) {
        WALK_PHASES.remove(wardenUuid);
    }

    /**
     * An empty frame list is the client's "remove this entity's forecast" signal. It is used on
     * death, where no live entity remains to anchor a future preview.
     */
    public static WardenForecastPayload empty(ServerLevel level, Warden warden) {
        return new WardenForecastPayload(
                warden.getId(),
                warden.getUUID(),
                level.getGameTime(),
                warden.tickCount,
                seed(level, warden),
                warden.position(),
                List.of());
    }

    /** Deterministic, non-RNG seed; the engine must not consume an entity/world random source. */
    private static long seed(ServerLevel level, Warden warden) {
        UUID id = warden.getUUID();
        return id.getMostSignificantBits()
                ^ Long.rotateLeft(id.getLeastSignificantBits(), 17)
                ^ (level.getGameTime() * 0x9E3779B97F4A7C15L);
    }

    private static List<Frame> buildFrames(
            Warden warden,
            WardenIntentSampler.Snapshot snapshot,
            long gameTime,
            boolean commitWalkPhase) {
        UUID wardenUuid = warden.getUUID();
        Vec3 origin = snapshot.position();
        Vec3 position = origin;
        float yRot = snapshot.yRot();
        float bodyYaw = snapshot.yBodyRot();
        float headYaw = snapshot.yHeadRot();
        float pitch = snapshot.xRot();
        Pose pose = snapshot.pose();
        int poseElapsed = Math.max(0, snapshot.poseElapsedTicks());
        int poseLeft = Math.max(0, snapshot.poseRemainingTicks());
        boolean sonicActive = snapshot.sonicActive();
        int sonicElapsed = Math.max(0, snapshot.sonicElapsedTicks());

        double speed = Math.max(0.0D, snapshot.observedHorizontalSpeed());
        double movementAttribute = Math.max(0.0D, snapshot.movementSpeedAttribute());

        Path path = snapshot.path();
        int node = snapshot.pathNextNodeIndex();
        boolean pathValid = path != null && node >= 0 && node < path.getNodeCount();

        TargetView attackTarget = TargetView.of(snapshot.attackTarget());
        TargetView roarTarget = TargetView.of(snapshot.roarTarget());

        // Look target: use the tracked look target if present; otherwise aim at the current target.
        Vec3 lookAt = resolveLookAt(snapshot, attackTarget, roarTarget);

        Mode mode = Mode.IDLE;
        TargetView activeTarget = null;
        boolean actionPose = WardenIntentSampler.isActionPose(pose);

        if (!actionPose) {
            if (pathValid) {
                mode = Mode.PATH;
            } else if (Activity.FIGHT.equals(snapshot.activity())
                    && attackTarget != null
                    && !inMelee(warden, position, attackTarget)) {
                mode = Mode.DIRECT_TARGET;
                activeTarget = attackTarget;
            }
        }

        // Seed the synthetic walk animation. The real server-side WalkAnimationState is not
        // updated in 1.21.1 (calculateEntityAnimation is client-only), so prefer:
        //   1. a non-zero current Warden walk state (only possible if a future/mod updates it),
        //   2. the final walk state of this Warden's last committed preview (continuity across
        //      the client's 20-real-tick playback), if it is recent enough,
        //   3. the observed current horizontal movement, with phase 0.
        float serverWalkSpeed = warden.walkAnimation.speed();
        float serverWalkPosition = warden.walkAnimation.position();
        float walkSpeed;
        float walkPosition;
        WalkPhase previousWalk = WALK_PHASES.get(wardenUuid);
        long previousAge = previousWalk == null ? Long.MAX_VALUE : gameTime - previousWalk.sampleGameTime();

        if (serverWalkSpeed > 1.0E-5F || serverWalkPosition != 0.0F) {
            walkSpeed = serverWalkSpeed;
            walkPosition = serverWalkPosition;
        } else if (previousWalk != null && previousAge >= 0L && previousAge <= MAX_WALK_PHASE_AGE_TICKS) {
            int frameIndex = WardenForecastTiming.walkFrameIndex(previousAge, previousWalk.speed().length);
            walkSpeed = previousWalk.speed()[frameIndex];
            walkPosition = previousWalk.position()[frameIndex];
        } else {
            walkSpeed = (float) Math.min(snapshot.observedHorizontalSpeed() * 4.0F, 1.0F);
            walkPosition = 0.0F;
        }

        List<Frame> frames = new ArrayList<>(FRAME_COUNT);
        Action initialAction = actionForPose(pose);
        int initialActionElapsed = 0;
        if (initialAction != Action.NONE) {
            initialActionElapsed = poseElapsed;
        } else if (sonicActive) {
            initialAction = Action.SONIC_BOOM;
            initialActionElapsed = sonicElapsed;
        }
        frames.add(frame(origin, position, bodyYaw, headYaw, pitch, walkSpeed, walkPosition, pose,
                initialAction, initialActionElapsed));

        for (int tick = 1; tick <= HORIZON_TICKS; tick++) {
            boolean poseEndedThisTick = false;

            // The pose and its action are continued until its sampled remaining duration expires.
            if (WardenIntentSampler.isActionPose(pose)) {
                if (poseLeft > 0) {
                    poseLeft--;
                    actionPose = true;
                } else {
                    Pose endedPose = pose;
                    pose = Pose.STANDING;
                    actionPose = false;
                    poseEndedThisTick = true;

                    // Continue the current intent with the new standing state. Follow the current
                    // path when one exists; otherwise fall back to the current target. Roar always
                    // converts its roar target into the attack target at the end of the roar.
                    if (pathValid) {
                        mode = Mode.PATH;
                        activeTarget = null;
                    } else {
                        TargetView selected = endedPose == Pose.ROARING && roarTarget != null
                                ? roarTarget
                                : attackTarget;
                        if (selected != null && !inMelee(warden, position, selected)) {
                            mode = Mode.DIRECT_TARGET;
                            activeTarget = selected;
                        } else {
                            mode = Mode.IDLE;
                            activeTarget = null;
                        }
                        if (selected != null) {
                            lookAt = selected.eye();
                        }
                    }
                }
            } else {
                actionPose = false;
            }

            boolean locked = actionPose;
            boolean skipMovement = locked || poseEndedThisTick;
            boolean pathMove = false;
            Vec3 moveTarget = null;

            if (!skipMovement) {
                if (mode == Mode.PATH) {
                    if (!pathValid) {
                        mode = Mode.IDLE;
                        activeTarget = null;
                    } else {
                        Vec3 waypoint = path.getEntityPosAtNode(warden, node);
                        if (horizontalDistance(position, waypoint) <= WAYPOINT_RADIUS
                                && Math.abs(position.y - waypoint.y) < WAYPOINT_Y_TOLERANCE) {
                            node++;
                            if (node >= path.getNodeCount()) {
                                // The sampled path ended. Stop; do not fabricate a new path.
                                mode = Mode.IDLE;
                                pathValid = false;
                                activeTarget = null;
                            } else {
                                waypoint = path.getEntityPosAtNode(warden, node);
                            }
                        }
                        if (mode == Mode.PATH) {
                            moveTarget = waypoint;
                            pathMove = true;
                        }
                    }
                } else if (mode == Mode.DIRECT_TARGET) {
                    if (activeTarget == null || inMelee(warden, position, activeTarget)) {
                        mode = Mode.IDLE;
                        activeTarget = null;
                    } else {
                        moveTarget = activeTarget.feet();
                    }
                }
            }

            boolean moving = moveTarget != null;
            if (moving) {
                double modifier = pathMove
                        ? pathSpeedModifier(snapshot, activeTarget)
                        : FIGHT_SPEED_MODIFIER;
                double scalar = modifier * movementAttribute;
                double acceleration = scalar * Math.min(scalar, 1.0D) * FRICTION_NORMALIZATION;
                speed = HORIZONTAL_DECAY * speed + acceleration;
            } else {
                speed = HORIZONTAL_DECAY * speed;
            }

            double moved = 0.0D;
            if (moving) {
                double dx = moveTarget.x - position.x;
                double dz = moveTarget.z - position.z;
                double distance = Math.sqrt(dx * dx + dz * dz);
                if (distance > 1.0E-6D) {
                    // MoveControl#tick rotates the entity yaw toward the path direction at 90
                    // degrees/tick while it has a MOVE_TO target.
                    yRot = yawTurn(yRot, yawTo(dx, dz), BODY_TURN_PER_TICK);
                    // The body follows yRot whenever the Warden moves: Mob#tickHeadTurn calls
                    // BodyRotationControl#clientTick, which sets yBodyRot = yRot while moving.
                    bodyYaw = yRot;

                    double step = Math.min(speed, distance);
                    position = new Vec3(
                            position.x + dx / distance * step,
                            position.y,
                            position.z + dz / distance * step);
                    moved = step;
                    if (pathMove) {
                        // Path nodes carry floor heights. Use a bounded vertical follow instead of
                        // simulating the Warden's jump/step physics; the pathfinder already chose
                        // a walkable route.
                        position = new Vec3(
                                position.x,
                                position.y + Math.clamp(moveTarget.y - position.y, -0.5D, 0.5D),
                                position.z);
                    }
                }
            }

            // Head and pitch track the sampled look target. Head yaw turns at Mob#getHeadRotSpeed
            // (10 deg/tick by default); pitch at Mob#getMaxHeadXRot (40 deg/tick).
            Vec3 eye = new Vec3(position.x, position.y + warden.getEyeHeight(pose), position.z);
            float desiredHeadYaw = bodyYaw;
            float desiredPitch = 0.0F;
            if (lookAt != null) {
                double lx = lookAt.x - position.x;
                double lz = lookAt.z - position.z;
                if (Math.sqrt(lx * lx + lz * lz) > 1.0E-5D) {
                    desiredHeadYaw = yawTo(lx, lz);
                }
                desiredPitch = pitchTo(eye, lookAt);
            }
            headYaw = yawTurn(headYaw, desiredHeadYaw, (float) warden.getHeadRotSpeed());
            pitch = pitchTurn(pitch, desiredPitch, (float) warden.getMaxHeadXRot());
            if (mode == Mode.PATH) {
                float limit = warden.getMaxHeadYRot();
                float diff = Mth.wrapDegrees(headYaw - bodyYaw);
                headYaw = wrapYaw(bodyYaw + Math.clamp(diff, -limit, limit));
            }

            float walkTarget = Math.min((float) moved * 4.0F, 1.0F);
            walkSpeed += (walkTarget - walkSpeed) * WALK_SMOOTHING;
            walkPosition += walkSpeed;

            Action action = actionForPose(pose);
            int actionElapsed = action == Action.NONE ? 0 : poseElapsed + tick;
            if (action == Action.NONE
                    && sonicActive
                    && sonicElapsed + tick <= WardenForecastTiming.SONIC_BOOM_DURATION) {
                // The SonicBoom animation starts at tick s and its damage sound check is at s+35.
                // Frames stay on the animation through elapsed 60, matching its 3.0 s length.
                action = Action.SONIC_BOOM;
                actionElapsed = sonicElapsed + tick;
            }
            frames.add(frame(origin, position, bodyYaw, headYaw, pitch, walkSpeed, walkPosition,
                    pose, action, actionElapsed));
        }

        if (commitWalkPhase && !frames.isEmpty()) {
            float[] speeds = new float[frames.size()];
            float[] positions = new float[frames.size()];
            for (int i = 0; i < frames.size(); i++) {
                Frame frame = frames.get(i);
                speeds[i] = frame.walkSpeed();
                positions[i] = frame.walkPosition();
            }
            WALK_PHASES.put(wardenUuid, new WalkPhase(gameTime, speeds, positions));
        }

        return frames;
    }

    private static Vec3 resolveLookAt(
            WardenIntentSampler.Snapshot snapshot,
            TargetView attackTarget,
            TargetView roarTarget) {
        if (snapshot.lookTarget() != null) {
            return snapshot.lookTarget().currentPosition();
        }
        if (attackTarget != null) {
            return attackTarget.eye();
        }
        if (roarTarget != null) {
            return roarTarget.eye();
        }
        return null;
    }

    private static Frame frame(
            Vec3 origin,
            Vec3 position,
            float bodyYaw,
            float headYaw,
            float pitch,
            float walkSpeed,
            float walkPosition,
            Pose pose,
            Action action,
            int actionElapsed) {
        return new Frame(
                (float) (position.x - origin.x),
                (float) (position.y - origin.y),
                (float) (position.z - origin.z),
                bodyYaw,
                headYaw,
                pitch,
                walkSpeed,
                walkPosition,
                pose,
                action,
                actionElapsed);
    }

    /**
     * The speed modifier starts with the modifier actually handed to the MoveControl. If that is
     * zero, fall back to the WalkTarget memory or the source's activity multiplier for the intent.
     */
    private static double pathSpeedModifier(
            WardenIntentSampler.Snapshot snapshot,
            TargetView activeTarget) {
        if (snapshot.pathSpeedModifier() > 0.0D) {
            return snapshot.pathSpeedModifier();
        }
        if (snapshot.walkTarget() != null) {
            return snapshot.walkTarget().getSpeedModifier();
        }
        if (activeTarget != null || snapshot.attackTarget() != null) {
            return FIGHT_SPEED_MODIFIER;
        }
        return 0.5D;
    }

    /**
     * The Warden's current-melee check. It mirrors Mob#isWithinMeleeAttackRange's default reach
     * using the target box frozen at frame 0. It must not move the entity.
     */
    private static boolean inMelee(Warden warden, Vec3 position, TargetView target) {
        AABB box = warden.getBoundingBox().move(
                position.x - warden.getX(),
                position.y - warden.getY(),
                position.z - warden.getZ()).inflate(MELEE_REACH, 0.0D, MELEE_REACH);
        return box.intersects(target.box());
    }

    private static double horizontalDistance(Vec3 a, Vec3 b) {
        double dx = a.x - b.x;
        double dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static Action actionForPose(Pose pose) {
        return switch (pose) {
            case EMERGING -> Action.EMERGE;
            case ROARING -> Action.ROAR;
            case SNIFFING -> Action.SNIFF;
            case DIGGING -> Action.DIG;
            default -> Action.NONE;
        };
    }

    private static float yawTo(double dx, double dz) {
        return (float) (Mth.atan2(dz, dx) * 180.0F / (float) Math.PI) - 90.0F;
    }

    private static float pitchTo(Vec3 eye, Vec3 lookAt) {
        double dx = lookAt.x - eye.x;
        double dy = lookAt.y - eye.y;
        double dz = lookAt.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        return (float) (-(Mth.atan2(dy, horizontal) * 180.0F / (float) Math.PI));
    }

    private static float yawTurn(float current, float target, float maxStep) {
        float delta = Mth.wrapDegrees(target - current);
        return wrapYaw(current + Math.clamp(delta, -maxStep, maxStep));
    }

    private static float pitchTurn(float current, float target, float maxStep) {
        return Math.clamp(current + Math.clamp(target - current, -maxStep, maxStep), -90.0F, 90.0F);
    }

    private static float wrapYaw(float yaw) {
        float wrapped = yaw % 360.0F;
        if (wrapped < 0.0F) {
            wrapped += 360.0F;
        }
        return wrapped;
    }
}
