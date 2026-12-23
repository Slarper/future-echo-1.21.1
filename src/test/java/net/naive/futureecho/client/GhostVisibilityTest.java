package net.naive.futureecho.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import net.naive.futureecho.network.WardenForecastPayload.Action;
import org.junit.jupiter.api.Test;

/** Pure tests for the action-aware overlap/shell/latch visibility policy (A). */
class GhostVisibilityTest {
    private static final float EPSILON = 1.0E-6F;
    private static final float TRANSLUCENT_SHELL_FLOOR = 0.25F;
    private static final float WIREFRAME_SHELL_FLOOR = 0.45F;
    private static final float NO_PRIOR_ACTION = Float.POSITIVE_INFINITY;
    private static final EnumSet<Action> APPROVED_ACTIONS = EnumSet.of(
            Action.ROAR,
            Action.SNIFF,
            Action.EMERGE,
            Action.DIG,
            Action.SONIC_BOOM);

    @Test
    void approvedActionsBypassOverlapAtRootZero() {
        for (Action action : APPROVED_ACTIONS) {
            assertEquals(1.0F, GhostVisibility.overlapFactor(action, 0.0F), EPSILON, action.name());
            float alpha = GhostVisibility.bodyAlpha(
                    action, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, 0.0F);
            assertEquals(GhostVisibility.BASE_ALPHA, alpha, EPSILON, action.name());
            assertTrue(GhostVisibility.shouldDrawBody(alpha), action.name());
        }
    }

    @Test
    void noneActionAtOverlapUsesTheShellInsteadOfZero() {
        assertEquals(0.0F, GhostVisibility.overlapFactor(Action.NONE, 0.0F), EPSILON);
        assertEquals(
                TRANSLUCENT_SHELL_FLOOR,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION),
                EPSILON);
        assertEquals(
                WIREFRAME_SHELL_FLOOR,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, WIREFRAME_SHELL_FLOOR, NO_PRIOR_ACTION),
                EPSILON);
        assertTrue(GhostVisibility.shouldDrawBody(
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION)));
    }

    @Test
    void noneActionKeepsTheDistanceRampAboveTheShell() {
        assertEquals(1.0F, GhostVisibility.overlapFactor(Action.NONE, 0.75F), EPSILON);
        assertEquals(
                GhostVisibility.BASE_ALPHA,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.75F, 1.0F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION),
                EPSILON);

        float previous = -1.0F;
        for (float distance : new float[] {0.0F, 0.15F, 0.30F, 0.50F, 0.65F, 0.75F, 1.0F}) {
            float alpha = GhostVisibility.bodyAlpha(
                    Action.NONE, distance, 1.0F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION);
            assertTrue(alpha >= previous, "alpha must not decrease at " + distance);
            previous = alpha;
        }
    }

    @Test
    void fadeScalesActionAndShellAndTheOldCutoutGateIsGone() {
        assertEquals(
                0.30F,
                GhostVisibility.bodyAlpha(
                        Action.SONIC_BOOM, 0.0F, 0.5F, TRANSLUCENT_SHELL_FLOOR, 0.0F),
                EPSILON);
        assertEquals(
                0.125F,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 0.5F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION),
                EPSILON);
        assertTrue(GhostVisibility.shouldDrawBody(
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 0.5F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION)));

        assertFalse(GhostVisibility.shouldDrawBody(
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 0.0F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION)));

        // The approved policy removes the old 0.10 renderer gate: positive shells are submitted.
        float translucentBelowOldGate = GhostVisibility.bodyAlpha(
                Action.NONE, 0.0F, 0.3F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION);
        assertEquals(0.075F, translucentBelowOldGate, EPSILON);
        assertTrue(GhostVisibility.shouldDrawBody(translucentBelowOldGate));
        float wireframeBelowOldGate = GhostVisibility.bodyAlpha(
                Action.NONE, 0.0F, 0.2F, WIREFRAME_SHELL_FLOOR, NO_PRIOR_ACTION);
        assertEquals(0.09F, wireframeBelowOldGate, EPSILON);
        assertTrue(GhostVisibility.shouldDrawBody(wireframeBelowOldGate));

        assertEquals(
                GhostVisibility.BASE_ALPHA,
                GhostVisibility.bodyAlpha(
                        Action.ROAR, 0.0F, 2.0F, TRANSLUCENT_SHELL_FLOOR, 0.0F),
                EPSILON);
    }

    @Test
    void actionLatchHoldsTwoTicksThenCrossfadesBack() {
        assertEquals(2.0F, GhostVisibility.ACTION_LATCH_TICKS, EPSILON);
        assertEquals(2.0F, GhostVisibility.ACTION_CROSSFADE_TICKS, EPSILON);

        assertEquals(
                GhostVisibility.BASE_ALPHA,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, 0.0F),
                EPSILON);
        assertEquals(
                GhostVisibility.BASE_ALPHA,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, 2.0F),
                EPSILON);
        assertEquals(
                0.425F,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, 3.0F),
                EPSILON);
        assertEquals(
                0.525F,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, WIREFRAME_SHELL_FLOOR, 3.0F),
                EPSILON);
        assertEquals(
                TRANSLUCENT_SHELL_FLOOR,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, 4.0F),
                EPSILON);
        assertEquals(
                TRANSLUCENT_SHELL_FLOOR,
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION),
                EPSILON);
    }

    @Test
    void unapprovedValuesDoNotBypassOverlap() {
        for (Action action : Action.values()) {
            if (APPROVED_ACTIONS.contains(action)) {
                continue;
            }
            assertEquals(0.0F, GhostVisibility.overlapFactor(action, 0.0F), EPSILON, action.name());
            assertEquals(
                    0.0F,
                    GhostVisibility.actionBlend(action, NO_PRIOR_ACTION),
                    EPSILON,
                    action.name());
            assertEquals(
                    TRANSLUCENT_SHELL_FLOOR,
                    GhostVisibility.bodyAlpha(
                            action, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION),
                    EPSILON,
                    action.name());
        }
    }

    @Test
    void actionToNoneTransitionLatchesThenCrossfades() {
        assertEquals(1.0F, GhostVisibility.actionBlend(Action.SONIC_BOOM, 100.0F), EPSILON);
        assertEquals(1.0F, GhostVisibility.actionBlend(Action.NONE, 0.0F), EPSILON);
        assertEquals(1.0F, GhostVisibility.actionBlend(Action.NONE, 2.0F), EPSILON);
        assertEquals(0.5F, GhostVisibility.actionBlend(Action.NONE, 3.0F), EPSILON);
        assertEquals(0.0F, GhostVisibility.actionBlend(Action.NONE, 4.0F), EPSILON);
        assertEquals(0.0F, GhostVisibility.actionBlend(Action.NONE, NO_PRIOR_ACTION), EPSILON);
    }

    @Test
    void labelOpacityOnlyUsesTheEnableGateAndFadeTimesDistanceFade() {
        assertEquals(0.25F, GhostVisibility.labelOpacity(0.5F, 0.5F), EPSILON);
        assertEquals(0.0F, GhostVisibility.labelOpacity(0.0F, 1.0F), EPSILON);
        assertEquals(0.75F, GhostVisibility.labelOpacity(1.0F, 0.75F), EPSILON);
        assertEquals(0.0F, GhostVisibility.labelOpacity(false, 1.0F, 1.0F), EPSILON, "default-off gate");
        assertEquals(1.0F, GhostVisibility.labelOpacity(true, 1.0F, 1.0F), EPSILON, "restored label");
        assertEquals(0.25F, GhostVisibility.labelOpacity(true, 0.5F, 0.5F), EPSILON);
    }

    @Test
    void actionForVisibilityUsesTheAnimationDrivingFrameA() {
        assertEquals(
                Action.NONE,
                GhostVisibility.actionForVisibility(Action.NONE, Action.SONIC_BOOM));
        assertEquals(
                Action.SONIC_BOOM,
                GhostVisibility.actionForVisibility(Action.SONIC_BOOM, Action.NONE));
        assertTrue(GhostVisibility.shouldDrawBody(
                GhostVisibility.bodyAlpha(
                        Action.NONE, 0.0F, 1.0F, TRANSLUCENT_SHELL_FLOOR, NO_PRIOR_ACTION)));
    }
}
