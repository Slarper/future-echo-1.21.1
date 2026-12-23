package net.naive.futureecho.wireframe;

import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.naive.futureecho.FutureEchoMod;
import net.naive.futureecho.client.GhostStyle;
import org.jetbrains.annotations.Nullable;

/**
 * Production wireframe ghost style for Minecraft 1.21.1.
 *
 * <p>The ghost is drawn solely as alpha-masked line contours extracted from the Warden's real
 * texture UVs; it never submits the textured base model or the Warden's emissive layers. R3 owns
 * the ghost-dedicated model and has already animated it before calling {@link #extract}; this
 * style must not call {@code setupAnim} or mutate the model.</p>
 *
 * <p>Lines use the 1.21.1 custom line render types in {@link WireframeLineRenderer}, with a thin
 * white core and a wider dark sculk-green edge. This is a flat subtitle-style stroke, not a glow
 * or bloom. Widths scale from the window's line-width base; the final target is 3.0 px core and
 * 6.0 px edge at 1080p (base 2.5 px). Both layers use the renderer's A-policy alpha from
 * {@link Context#argb()}.</p>
 */
public final class WireframeGhostStyle implements GhostStyle {
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(
            FutureEchoMod.MODID, "wireframe");

    private static final float OVERLAP_ALPHA_FLOOR = 0.45F;

    public WireframeGhostStyle() {
    }

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public float overlapAlphaFloor() {
        return OVERLAP_ALPHA_FLOOR;
    }

    /**
     * Extracts immutable root-space alpha-contour segments for the already-animated ghost model.
     * The {@link WardenWireframeGeometry} cache stores only the local contour topology; the
     * current pose is applied on every extraction. R3 owns the animation and must run it before
     * this call.
     */
    @Override
    public @Nullable Object extract(ExtractContext context) {
        return WardenWireframeGeometry.extract(context.model().root(), context.texture());
    }

    @Override
    public void submit(Context context, @Nullable Object frameData) {
        if (!(frameData instanceof List<?> rawSegments) || rawSegments.isEmpty()) {
            return;
        }

        @SuppressWarnings("unchecked")
        List<WireframeExtractor.Segment> segments = (List<WireframeExtractor.Segment>) rawSegments;

        WireframeStrokeStyle.submitDefault(
                context.poseStack(),
                context.bufferSource(),
                segments,
                context.argb(),
                context.cameraView());
    }
}
