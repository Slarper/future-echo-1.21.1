package net.naive.futureecho.client.animation;

import java.util.Objects;
import net.minecraft.client.animation.definitions.WardenAnimation;
import net.minecraft.client.model.WardenModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.monster.warden.Warden;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Entity-free Warden model for forecast ghosts.
 *
 * <p>Minecraft 1.21.1 only exposes {@code WardenModel.setupAnim(Warden, ...)}; the model reads
 * the live entity's six animation states, its tick count and its tendril animation directly.
 * 26.4 solved the same problem with a {@code WardenRenderState}, but 1.21.1 has no render state
 * for entities. This subclass therefore adds a ghost-only entry point that takes a
 * {@link GhostWardenPose} and a per-ghost {@link GhostWardenAnimations} instance.</p>
 *
 * <p>The four private vanilla helpers that consume the entity (head look, idle, walk, tendril)
 * are reproduced here, because Java cannot call a superclass's private methods and the vanilla
 * signatures require a {@code Warden}. The six action animations are not copied: they are
 * evaluated through the inherited protected {@code animate(AnimationState, AnimationDefinition,
 * float)} helper using the vanilla {@code WardenAnimation} definitions. This keeps the keyframe
 * data authoritative and limits duplicated math to four small functions.</p>
 *
 * <p>The inherited {@code setupAnim(Warden, ...)} is overridden so it never reads its entity
 * argument. If a renderer first calls {@link #setupAnim(GhostWardenPose, GhostWardenAnimations)},
 * a legacy call re-applies that last ghost pose; otherwise it resets to the rest pose. That makes
 * it impossible for a ghost that only has a model reference to silently show the live Warden's
 * current animation. A fresh {@link GhostWardenModel} is still required per model layer; the
 * per-ghost dynamic state lives in {@link GhostWardenAnimations}.</p>
 *
 * <p>No Access Transformer, mixin or fake entity is involved.</p>
 */
@OnlyIn(Dist.CLIENT)
public final class GhostWardenModel extends WardenModel<Warden> {
    private GhostWardenPose lastPose;
    private GhostWardenAnimations lastAnimations;

    public GhostWardenModel(ModelPart root) {
        super(root);
    }

    /**
     * Applies a predicted pose without consulting any entity.
     *
     * @param pose       forecast pose for this ghost frame
     * @param animations this ghost's vanilla action states, advanced by the vanilla
     *                   {@code animate} helper below
     */
    public void setupAnim(GhostWardenPose pose, GhostWardenAnimations animations) {
        Objects.requireNonNull(pose, "pose");
        Objects.requireNonNull(animations, "animations");

        this.root().getAllParts().forEach(ModelPart::resetPose);

        float ageInTicks = pose.ageInTicks();
        this.animateHeadLookTarget(pose.headYaw(), pose.headPitch());
        this.animateWalk(pose.limbSwing(), pose.limbSwingAmount());
        this.animateIdlePose(ageInTicks);
        this.animateTendrils(pose.tendrilAnimation(), ageInTicks);

        // Advance exactly the predicted action; all other states were stopped just above.
        animations.prepare(pose.action(), ageInTicks, pose.actionElapsedTicks());
        this.animate(animations.state(WardenAction.MELEE), WardenAnimation.WARDEN_ATTACK, ageInTicks);
        this.animate(animations.state(WardenAction.SONIC_BOOM), WardenAnimation.WARDEN_SONIC_BOOM, ageInTicks);
        this.animate(animations.state(WardenAction.DIG), WardenAnimation.WARDEN_DIG, ageInTicks);
        this.animate(animations.state(WardenAction.EMERGE), WardenAnimation.WARDEN_EMERGE, ageInTicks);
        this.animate(animations.state(WardenAction.ROAR), WardenAnimation.WARDEN_ROAR, ageInTicks);
        this.animate(animations.state(WardenAction.SNIFF), WardenAnimation.WARDEN_SNIFF, ageInTicks);

        // Retained only so an accidental legacy setupAnim(Warden, ...) call cannot fall back to
        // the entity path. The normal ghost path is stateless apart from the AnimationStates.
        this.lastPose = pose;
        this.lastAnimations = animations;
    }

    /**
     * Overrides the live-entity entry point. Every parameter, including {@code entity}, is
     * intentionally ignored: this model is fed by forecast data, never by a living Warden.
     */
    @Override
    public void setupAnim(
            Warden entity,
            float limbSwing,
            float limbSwingAmount,
            float ageInTicks,
            float netHeadYaw,
            float headPitch) {
        if (this.lastPose != null && this.lastAnimations != null) {
            this.setupAnim(this.lastPose, this.lastAnimations);
        } else {
            this.root().getAllParts().forEach(ModelPart::resetPose);
        }
    }

    private void animateHeadLookTarget(float yaw, float pitch) {
        this.head.xRot = pitch * (float) (Math.PI / 180.0);
        this.head.yRot = yaw * (float) (Math.PI / 180.0);
    }

    private void animateIdlePose(float ageInTicks) {
        float f = ageInTicks * 0.1F;
        float f1 = Mth.cos(f);
        float f2 = Mth.sin(f);
        this.head.zRot += 0.06F * f1;
        this.head.xRot += 0.06F * f2;
        this.body.zRot += 0.025F * f2;
        this.body.xRot += 0.025F * f1;
    }

    private void animateWalk(float limbSwing, float limbSwingAmount) {
        float f = Math.min(0.5F, 3.0F * limbSwingAmount);
        float f1 = limbSwing * 0.8662F;
        float f2 = Mth.cos(f1);
        float f3 = Mth.sin(f1);
        float f4 = Math.min(0.35F, f);
        this.head.zRot += 0.3F * f3 * f;
        this.head.xRot = this.head.xRot + 1.2F * Mth.cos(f1 + (float) (Math.PI / 2)) * f4;
        this.body.zRot = 0.1F * f3 * f;
        this.body.xRot = 1.0F * f2 * f4;
        this.leftLeg.xRot = 1.0F * f2 * f;
        this.rightLeg.xRot = 1.0F * Mth.cos(f1 + (float) Math.PI) * f;
        this.leftArm.xRot = -(0.8F * f2 * f);
        this.leftArm.zRot = 0.0F;
        this.rightArm.xRot = -(0.8F * f3 * f);
        this.rightArm.zRot = 0.0F;
        this.resetArmPoses();
    }

    private void resetArmPoses() {
        this.leftArm.yRot = 0.0F;
        this.leftArm.z = 1.0F;
        this.leftArm.x = 13.0F;
        this.leftArm.y = -13.0F;
        this.rightArm.yRot = 0.0F;
        this.rightArm.z = 1.0F;
        this.rightArm.x = -13.0F;
        this.rightArm.y = -13.0F;
    }

    private void animateTendrils(float tendrilAnimation, float ageInTicks) {
        float f = tendrilAnimation * (float) (Math.cos((double) ageInTicks * 2.25) * Math.PI * 0.1F);
        this.leftTendril.xRot = f;
        this.rightTendril.xRot = -f;
    }
}
