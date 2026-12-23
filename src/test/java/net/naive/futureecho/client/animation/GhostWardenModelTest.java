package net.naive.futureecho.client.animation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.model.WardenModel;
import net.minecraft.client.model.geom.ModelPart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Headless tests for the entity-free ghost animation path.
 *
 * <p>These tests do not boot Minecraft or create a Warden. They build the vanilla Warden model
 * geometry, feed it forecast poses, and inspect the resulting model parts and the per-ghost
 * AnimationState timers. Rendering, network transport and a live client are out of scope.</p>
 */
class GhostWardenModelTest {
    private static final String[] PART_NAMES = {
        "head", "body", "left_arm", "right_arm", "left_leg", "right_leg", "left_tendril", "right_tendril"
    };

    private GhostWardenModel model;
    private GhostWardenAnimations animations;

    @BeforeEach
    void setUp() {
        this.model = new GhostWardenModel(WardenModel.createBodyLayer().bakeRoot());
        this.animations = new GhostWardenAnimations();
    }

    @Test
    void eachActionStartsOnlyItsOwnVanillaAnimationState() {
        for (WardenAction action : WardenAction.values()) {
            this.animations = new GhostWardenAnimations();
            GhostWardenPose pose = GhostWardenPose.builder()
                    .ageInTicks(80.0F)
                    .action(action)
                    .actionElapsedTicks(10.0F)
                    .build();
            this.model.setupAnim(pose, this.animations);

            for (WardenAction candidate : WardenAction.values()) {
                if (candidate == WardenAction.NONE) {
                    continue;
                }
                var state = this.animations.state(candidate);
                if (candidate == action) {
                    assertTrue(state.isStarted(), candidate + " should be started for " + action);
                    assertEquals(500L, state.getAccumulatedTime(), candidate + " should be 10 ticks in");
                } else {
                    assertFalse(state.isStarted(), candidate + " should be stopped for " + action);
                }
            }
        }
    }

    @Test
    void noActionLeavesEveryAnimationStateStopped() {
        this.model.setupAnim(
                GhostWardenPose.builder()
                        .ageInTicks(80.0F)
                        .action(WardenAction.NONE)
                        .actionElapsedTicks(0.0F)
                        .build(),
                this.animations);

        for (WardenAction candidate : WardenAction.values()) {
            if (candidate != WardenAction.NONE) {
                assertFalse(this.animations.state(candidate).isStarted(), candidate + " should be stopped");
            }
        }
    }

    @Test
    void everyPredictedActionChangesThePoseFromNoAction() {
        Map<String, BoneState> idle = poseFor(WardenAction.NONE, 0.0F);

        for (WardenAction action : WardenAction.values()) {
            if (action == WardenAction.NONE) {
                continue;
            }
            // MELEE is only 0.333 s long; one second would be past its end. Use a phase inside it.
            float elapsed = action == WardenAction.MELEE ? 5.0F : 40.0F;
            Map<String, BoneState> predicted = poseFor(action, elapsed);
            assertNotEquals(idle, predicted, action + " should animate the model");
        }
    }

    @Test
    void actionElapsedSelectsThePredictedPhase() {
        Map<String, BoneState> start = poseFor(WardenAction.ROAR, 0.0F);
        Map<String, BoneState> later = poseFor(WardenAction.ROAR, 30.0F);

        assertNotEquals(start, later, "a ROAR 1.5 s in must not look like a fresh ROAR");
    }

    @Test
    void changingThePredictedActionStopsThePreviousAction() {
        this.model.setupAnim(
                GhostWardenPose.builder()
                        .ageInTicks(100.0F)
                        .action(WardenAction.ROAR)
                        .actionElapsedTicks(20.0F)
                        .build(),
                this.animations);
        assertTrue(this.animations.state(WardenAction.ROAR).isStarted());

        this.model.setupAnim(
                GhostWardenPose.builder()
                        .ageInTicks(100.0F)
                        .action(WardenAction.SNIFF)
                        .actionElapsedTicks(5.0F)
                        .build(),
                this.animations);

        assertFalse(this.animations.state(WardenAction.ROAR).isStarted(), "ROAR must not remain latched");
        assertTrue(this.animations.state(WardenAction.SNIFF).isStarted());
        assertEquals(250L, this.animations.state(WardenAction.SNIFF).getAccumulatedTime());
    }

    @Test
    void legacySetupAnimIgnoresTheLiveEntityArgument() {
        GhostWardenPose pose = GhostWardenPose.builder()
                .ageInTicks(100.0F)
                .headYaw(5.0F)
                .headPitch(-10.0F)
                .action(WardenAction.EMERGE)
                .actionElapsedTicks(25.0F)
                .build();
        this.model.setupAnim(pose, this.animations);
        Map<String, BoneState> ghostPose = snapshot();

        // A null entity proves the 1.21.1 WardenModel overload does not dereference a live
        // Warden. If this generated a pose from ageInTicks/head yaw it would differ from the
        // ghost pose (and, on a null argument, it would fail).
        this.model.setupAnim(null, 0.0F, 0.0F, 999.0F, 45.0F, -30.0F);

        assertEquals(ghostPose, snapshot(), "legacy entry point must re-apply the ghost pose");
    }

    @Test
    void tendrilAnimationChangesOnlyTheTendrilPose() {
        Map<String, BoneState> relaxed = poseFor(
                GhostWardenPose.builder()
                        .ageInTicks(10.0F)
                        .tendrilAnimation(0.0F)
                        .build());
        Map<String, BoneState> active = poseFor(
                GhostWardenPose.builder()
                        .ageInTicks(10.0F)
                        .tendrilAnimation(1.0F)
                        .build());

        assertNotEquals(relaxed.get("left_tendril"), active.get("left_tendril"));
        assertEquals(
                -active.get("left_tendril").xRot(),
                active.get("right_tendril").xRot(),
                1.0E-6F,
                "left and right tendrils should rotate in opposite directions");
        assertEquals(0.0F, relaxed.get("left_tendril").xRot(), 0.0F);
        assertEquals(relaxed.get("head"), active.get("head"));
        assertEquals(relaxed.get("body"), active.get("body"));
    }

    @Test
    void untrustedPoseValuesAreSanitized() {
        GhostWardenPose pose = GhostWardenPose.builder()
                .ageInTicks(Float.NaN)
                .limbSwing(Float.POSITIVE_INFINITY)
                .limbSwingAmount(Float.NaN)
                .headYaw(Float.NaN)
                .headPitch(Float.NaN)
                .tendrilAnimation(7.0F)
                .action(WardenAction.ROAR)
                .actionElapsedTicks(-5.0F)
                .build();

        assertEquals(0.0F, pose.ageInTicks());
        assertEquals(0.0F, pose.limbSwing());
        assertEquals(0.0F, pose.limbSwingAmount());
        assertEquals(0.0F, pose.headYaw());
        assertEquals(0.0F, pose.headPitch());
        assertEquals(1.0F, pose.tendrilAnimation());
        assertEquals(0.0F, pose.actionElapsedTicks());
    }

    private Map<String, BoneState> poseFor(WardenAction action, float elapsedTicks) {
        return poseFor(GhostWardenPose.builder()
                .ageInTicks(100.0F)
                .action(action)
                .actionElapsedTicks(elapsedTicks)
                .build());
    }

    private Map<String, BoneState> poseFor(GhostWardenPose pose) {
        this.model.setupAnim(pose, this.animations);
        return snapshot();
    }

    private Map<String, BoneState> snapshot() {
        Map<String, BoneState> bones = new LinkedHashMap<>();
        for (String name : PART_NAMES) {
            ModelPart part = this.model.getAnyDescendantWithName(name)
                    .orElseThrow(() -> new AssertionError("missing Warden model part: " + name));
            bones.put(name, new BoneState(
                    part.x, part.y, part.z,
                    part.xRot, part.yRot, part.zRot,
                    part.xScale, part.yScale, part.zScale));
        }
        return bones;
    }

    private record BoneState(
            float x, float y, float z, float xRot, float yRot, float zRot, float xScale, float yScale, float zScale) {}
}
