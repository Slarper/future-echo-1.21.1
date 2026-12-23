package net.naive.futureecho.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.naive.futureecho.FutureEchoMod;
import org.jetbrains.annotations.Nullable;

/**
 * Translucent ghost presentation: the base Warden model, tinted and translucent. This is a
 * selectable alternative; wireframe is the default.
 *
 * <p>No emissive Warden layers are submitted. The renderer supplies a state whose hurt overlay
 * is off, so {@link OverlayTexture#NO_OVERLAY} is intentional. Swap to
 * {@link RenderType#entityTranslucentCull} here if the no-cull inner faces look noisy.</p>
 *
 * <p>The model is animated by {@code WardenGhostRenderer} before this style submits it; this
 * class must not call {@code setupAnim} itself, because 1.21.1 has no render-state-based
 * animation entry point and the renderer uses a ghost-dedicated {@code GhostWardenModel}.</p>
 */
public final class TranslucentGhostStyle implements GhostStyle {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(
            FutureEchoMod.MODID, "translucent");
    private static final float OVERLAP_ALPHA_FLOOR = 0.25F;

    public TranslucentGhostStyle() {}

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public float overlapAlphaFloor() {
        return OVERLAP_ALPHA_FLOOR;
    }

    @Override
    public void submit(Context context, @Nullable Object frameData) {
        VertexConsumer buffer = context.bufferSource()
                .getBuffer(RenderType.entityTranslucent(context.texture()));
        context.model()
                .renderToBuffer(
                        context.poseStack(),
                        buffer,
                        context.lightCoords(),
                        OverlayTexture.NO_OVERLAY,
                        context.argb());
    }
}
