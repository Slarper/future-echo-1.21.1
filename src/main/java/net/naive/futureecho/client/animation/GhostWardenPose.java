package net.naive.futureecho.client.animation;

import java.util.Objects;

/**
 * One entity-free, renderer-facing snapshot of a predicted Warden pose.
 *
 * <p>The values mirror the inputs that {@code WardenModel} normally reads from a live
 * {@code Warden}: age, walk phase/speed, head look, tendril intensity and the active action with
 * its elapsed time. Nothing here references an entity, a level, a brain or an AI inventory, so a
 * ghost can display a predicted ROAR/SNIFF/EMERGE/DIG/MELEE/SONIC_BOOM phase without creating or
 * ticking a fake Warden.</p>
 *
 * <p>Values come from a forecast and are therefore treated as untrusted display data. Non-finite
 * values degrade to zero, a negative action elapsed time is clamped to zero and the tendril
 * intensity is clamped to {@code [0, 1]}. The action elapsed time is what puts the animation at
 * the predicted phase instead of restarting it at tick zero.</p>
 */
public record GhostWardenPose(
        float ageInTicks,
        float limbSwing,
        float limbSwingAmount,
        float headYaw,
        float headPitch,
        float tendrilAnimation,
        WardenAction action,
        float actionElapsedTicks) {

    public GhostWardenPose {
        Objects.requireNonNull(action, "action");

        ageInTicks = finiteOrZero(ageInTicks);
        limbSwing = finiteOrZero(limbSwing);
        limbSwingAmount = finiteOrZero(limbSwingAmount);
        headYaw = finiteOrZero(headYaw);
        headPitch = finiteOrZero(headPitch);
        tendrilAnimation = Math.clamp(finiteOrZero(tendrilAnimation), 0.0F, 1.0F);
        actionElapsedTicks = Math.max(0.0F, finiteOrZero(actionElapsedTicks));
    }

    /** A neutral, action-free pose used when no forecast data is available yet. */
    public static GhostWardenPose neutral() {
        return new GhostWardenPose(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, WardenAction.NONE, 0.0F);
    }

    public static Builder builder() {
        return new Builder();
    }

    private static float finiteOrZero(float value) {
        return Float.isFinite(value) ? value : 0.0F;
    }

    /** Small builder so renderer code does not have to pass seven positional floats. */
    public static final class Builder {
        private float ageInTicks;
        private float limbSwing;
        private float limbSwingAmount;
        private float headYaw;
        private float headPitch;
        private float tendrilAnimation;
        private WardenAction action = WardenAction.NONE;
        private float actionElapsedTicks;

        private Builder() {}

        public Builder ageInTicks(float ageInTicks) {
            this.ageInTicks = ageInTicks;
            return this;
        }

        public Builder limbSwing(float limbSwing) {
            this.limbSwing = limbSwing;
            return this;
        }

        public Builder limbSwingAmount(float limbSwingAmount) {
            this.limbSwingAmount = limbSwingAmount;
            return this;
        }

        public Builder headYaw(float headYaw) {
            this.headYaw = headYaw;
            return this;
        }

        public Builder headPitch(float headPitch) {
            this.headPitch = headPitch;
            return this;
        }

        public Builder tendrilAnimation(float tendrilAnimation) {
            this.tendrilAnimation = tendrilAnimation;
            return this;
        }

        public Builder action(WardenAction action) {
            this.action = action;
            return this;
        }

        public Builder actionElapsedTicks(float actionElapsedTicks) {
            this.actionElapsedTicks = actionElapsedTicks;
            return this;
        }

        public GhostWardenPose build() {
            return new GhostWardenPose(
                    ageInTicks,
                    limbSwing,
                    limbSwingAmount,
                    headYaw,
                    headPitch,
                    tendrilAnimation,
                    action,
                    actionElapsedTicks);
        }
    }
}
