package net.naive.futureecho.client;

import net.naive.futureecho.network.WardenForecastPayload.Action;

/**
 * Pure body/label visibility policy for a ghost frame.
 *
 * <p>This is the user-approved A policy:</p>
 * <ul>
 *   <li>Only the engine-emitted actions {@code ROAR}, {@code SNIFF}, {@code EMERGE}, {@code DIG}
 *       and {@code SONIC_BOOM} bypass the live-root overlap entirely: the body uses {@code 0.60
 *       * fade}, so an in-place action is visible at zero root distance and uses the forecast
 *       pose. {@code MELEE} is reserved and deliberately does not bypass.</li>
 *   <li>After the last bypass action frame, the bypass latches for {@value #ACTION_LATCH_TICKS}
 *       client ticks and then crossfades back over {@value #ACTION_CROSSFADE_TICKS} client
 *       ticks.</li>
 *   <li>A NONE frame uses {@code fade * lerp(overlapFloor, 0.60, C)} where {@code C} is the
 *       0.15-0.75 m smoothstep overlap ramp. The style floor is the low-alpha shell at full
 *       overlap: 0.25 for translucent and 0.45 for wireframe. The shell is not gated by the old
 *       0.10 entity-cutout floor.</li>
 *   <li>When enabled, the label deliberately uses only global fade and distance fade; action,
 *       root distance, shell floors and style choice are not inputs. Head labels are off by
 *       default since 2026-12-22 (user decision); {@link #labelOpacity(boolean, float, float)}
 *       gates the existing formula behind the client toggle.</li>
 * </ul>
 *
 * <p>The current frame animation uses frame A's action, so visibility uses frame A's action too.
 * A NONE frame has its shell floor, so this policy leaves no body gap at a NONE/action boundary.</p>
 */
final class GhostVisibility {
    /** Normal body alpha at full fade. */
    static final float BASE_ALPHA = 0.60F;

    /** Body-only overlap ramp bounds (metres from the live Warden root). */
    static final float COINCIDENCE_NEAR_DISTANCE = 0.15F;
    static final float COINCIDENCE_FAR_DISTANCE = 0.75F;

    /** Full-bypass hold after the last action frame, in client ticks. */
    static final float ACTION_LATCH_TICKS = 2.0F;

    /** Crossfade from the action bypass back to the NONE shell, in client ticks. */
    static final float ACTION_CROSSFADE_TICKS = 2.0F;

    private GhostVisibility() {}

    /**
     * Effective overlap factor. Only an explicit engine-emitted action bypasses the fade (factor
     * 1); NONE and reserved MELEE keep the smoothstep ramp.
     */
    static float overlapFactor(Action action, float rootDistance) {
        if (bypassesOverlap(action)) {
            return 1.0F;
        }
        return smoothstep(COINCIDENCE_NEAR_DISTANCE, COINCIDENCE_FAR_DISTANCE, rootDistance);
    }

    /**
     * Action-visibility blend for a no-action frame: 1 while the current bypass action or its
     * latch is active, then a smoothstep crossfade to 0. With no action ever recorded, pass
     * {@link Float#POSITIVE_INFINITY} to get 0.
     */
    static float actionBlend(Action action, float elapsedSinceLastAction) {
        if (bypassesOverlap(action)) {
            return 1.0F;
        }
        if (elapsedSinceLastAction <= ACTION_LATCH_TICKS) {
            return 1.0F;
        }
        float t = (elapsedSinceLastAction - ACTION_LATCH_TICKS) / ACTION_CROSSFADE_TICKS;
        if (t >= 1.0F) {
            return 0.0F;
        }
        return 1.0F - smoothstep(0.0F, 1.0F, t);
    }

    /**
     * Final visible body alpha for this frame.
     *
     * @param action                 action that drives the rendered frame
     * @param rootDistance           predicted root distance from the live Warden
     * @param fade                   global fade factor in [0, 1]
     * @param overlapFloor           style-specific NONE-overlap shell floor at full fade
     * @param elapsedSinceLastAction client ticks since the last action frame; ignored when the
     *                               current action is on the bypass allowlist
     * @return visible body alpha; {@code 0} only when the global fade is zero
     */
    static float bodyAlpha(
            Action action,
            float rootDistance,
            float fade,
            float overlapFloor,
            float elapsedSinceLastAction) {
        float clampedFade = Math.clamp(fade, 0.0F, 1.0F);
        if (clampedFade <= 0.0F) {
            return 0.0F;
        }

        float overlap = overlapFactor(action, rootDistance);
        float shell = overlapFloor + (BASE_ALPHA - overlapFloor) * overlap;
        float blend = actionBlend(action, elapsedSinceLastAction);
        float factor = shell + (BASE_ALPHA - shell) * blend;
        return factor * clampedFade;
    }

    /**
     * The old 0.10 body gate is intentionally gone. Only a zero fade hides the body; style shader
     * cutoffs remain the style's concern.
     */
    static boolean shouldDrawBody(float visibleBodyAlpha) {
        return visibleBodyAlpha > 0.0F;
    }

    /**
     * Pure label-opacity formula: global fade times the existing 44-48 block distance fade. Action,
     * root proximity, style and body shell floors are intentionally not inputs.
     */
    static float labelOpacity(float fade, float distanceFade) {
        return fade * distanceFade;
    }

    /**
     * Label gate: the head label is off by default (2026-12-22 user decision) and the client can
     * enable it with {@code /futureecho label on}. When enabled the existing fade/distance formula
     * applies unchanged.
     */
    static float labelOpacity(boolean labelsEnabled, float fade, float distanceFade) {
        return labelsEnabled ? labelOpacity(fade, distanceFade) : 0.0F;
    }

    /**
     * The action that drives visibility for the A/B interpolation frame. The renderer starts the
     * pose and action animations from frame A, so visibility uses frame A. Consulting B as well
     * would anticipate an action before its animation starts; a NONE A frame remains visible
     * through the shell/latch, so this policy creates no body gap at a transition.
     */
    static Action actionForVisibility(Action frameA, Action frameB) {
        return frameA;
    }

    /**
     * The explicit engine-emitted action allowlist for overlap bypass. MELEE exists in the wire
     * enum but the forecast engine never emits it; it must not get the action bypass.
     */
    static boolean bypassesOverlap(Action action) {
        if (action == null) {
            return false;
        }
        return switch (action) {
            case ROAR, SNIFF, EMERGE, DIG, SONIC_BOOM -> true;
            case NONE, MELEE -> false;
        };
    }

    private static float smoothstep(float edge0, float edge1, float value) {
        float t = Math.clamp((value - edge0) / (edge1 - edge0), 0.0F, 1.0F);
        return t * t * (3.0F - 2.0F * t);
    }
}
