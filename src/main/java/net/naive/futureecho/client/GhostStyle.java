package net.naive.futureecho.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.WardenModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.monster.warden.Warden;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Plugin seam for a Future Echo ghost on Minecraft 1.21.1.
 *
 * <p>The renderer owns forecast lifetime, the interaction with the live Warden, fade/tint, the
 * body/live-root overlap policy, camera-relative positioning, the ghost-dedicated model and its
 * animation. A style owns only the visual submission: the wireframe style submits line geometry,
 * while the translucent style submits the textured base model. Styles must never retain a model,
 * pose stack, buffer source or any other per-frame object after {@link #submit} returns.</p>
 *
 * <p>1.21.1 has no level render-state pipeline, so there is no separate deferred submission
 * event. The renderer calls {@link #extract} and then {@link #submit} for the same ghost in the
 * same render stage. A style may use {@link #extract} to build an immutable per-frame payload
 * (for example an immutable contour segment list); the payload is passed straight back to
 * {@link #submit} and then discarded.</p>
 */
public interface GhostStyle {
    /** Stable style id, used by the client-side selection/config plumbing. */
    ResourceLocation id();

    /**
     * Optional extraction phase. The supplied model is the renderer's ghost-dedicated model and
     * is already animated for this ghost frame; a style must not call {@code setupAnim} on it or
     * otherwise mutate it. Return immutable data (for example an immutable segment list) or
     * {@code null} when the style needs no payload.
     */
    default @Nullable Object extract(ExtractContext context) {
        return null;
    }

    /**
     * Style-specific NONE-overlap shell alpha at full fade. The renderer applies the global fade
     * and blends from this floor to the normal base alpha over the 0.15-0.75 m overlap ramp. A
     * current approved engine action bypasses the overlap and uses the normal base alpha instead.
     * A style's shader remains responsible for its own cutout.
     */
    float overlapAlphaFloor();

    /**
     * Submission phase. The pose stack is already camera-relative and carries the living-entity
     * base transform. The style must submit only this ghost's visible geometry into the supplied
     * buffer source and must not retain the context.
     */
    void submit(Context context, @Nullable Object frameData);

    /**
     * Extraction-time context.
     *
     * @param model the renderer's ghost-dedicated, already animated model
     */
    record ExtractContext(WardenModel<Warden> model, ResourceLocation texture) {}

    /**
     * Submission-time context.
     *
     * @param argb final vertex colour; alpha already includes fade-in/fade-out, the tint, the
     *             action-aware body/live-root overlap policy and any style overlap floor
     * @param model the renderer's ghost-dedicated model for textured submission; styles that do
     *              not submit a textured model (wireframe) must not mutate it
     * @param cameraView a copy of the camera view rotation matrix for CPU near-plane clipping;
     *                   styles must copy it if they use it after submission
     */
    record Context(
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            WardenModel<Warden> model,
            ResourceLocation texture,
            int argb,
            int lightCoords,
            @Nullable Matrix4f cameraView) {}
}
