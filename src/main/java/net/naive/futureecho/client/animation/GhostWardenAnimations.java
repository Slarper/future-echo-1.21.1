package net.naive.futureecho.client.animation;

import net.minecraft.world.entity.AnimationState;

/**
 * Per-ghost vanilla {@link AnimationState} set for the six Warden action animations.
 *
 * <p>One instance belongs to exactly one ghost. A model can be shared because it holds no
 * per-ghost animation state; this object is the equivalent of the six animation-state fields on
 * a live {@code Warden} (or on the 26.4 {@code WardenRenderState}), but it is populated from a
 * forecast pose instead of from an entity.</p>
 *
 * <p>Preparation is intentionally stateless per frame: all states are stopped and only the
 * predicted action is started at {@code ageInTicks - actionElapsedTicks}. Starting at that
 * offset makes the vanilla keyframe animation evaluate the predicted phase, exactly as the 26.4
 * ghost renderer does with {@code state.xxxAnimationState.start(state.ageInTicks - elapsed)}.
 * Rebuilding the start tick every frame also avoids stale accumulation when a new forecast
 * replaces the previous one.</p>
 */
public final class GhostWardenAnimations {
    private final AnimationState roar = new AnimationState();
    private final AnimationState sniff = new AnimationState();
    private final AnimationState emerge = new AnimationState();
    private final AnimationState digging = new AnimationState();
    private final AnimationState attack = new AnimationState();
    private final AnimationState sonicBoom = new AnimationState();

    /**
     * Stops every action and starts the one that matches {@code action}.
     *
     * <p>The states are not advanced here; {@link GhostWardenModel} calls the vanilla
     * {@code animate} helper afterwards, which advances and evaluates the started state using
     * the same age-in-ticks value.</p>
     */
    public void prepare(WardenAction action, float ageInTicks, float actionElapsedTicks) {
        stopAll();
        if (action == null || action == WardenAction.NONE) {
            return;
        }

        int startTick = Math.round(ageInTicks - actionElapsedTicks);
        state(action).start(startTick);
    }

    /** Stops all six action animations. */
    public void stopAll() {
        roar.stop();
        sniff.stop();
        emerge.stop();
        digging.stop();
        attack.stop();
        sonicBoom.stop();
    }

    /**
     * Returns the vanilla state for an action. Package-private because callers outside this
     * package should drive the model, not mutate animation timers directly.
     */
    AnimationState state(WardenAction action) {
        return switch (action) {
            case ROAR -> roar;
            case SNIFF -> sniff;
            case EMERGE -> emerge;
            case DIG -> digging;
            case MELEE -> attack;
            case SONIC_BOOM -> sonicBoom;
            case NONE -> throw new IllegalArgumentException("NONE has no animation state");
        };
    }
}
