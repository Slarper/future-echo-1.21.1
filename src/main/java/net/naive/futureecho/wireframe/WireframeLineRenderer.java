package net.naive.futureecho.wireframe;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.FastColor;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Line submission for the production wireframe ghost style, MC 1.21.1 /
 * NeoForge 21.1.x.
 *
 * <p>This class deliberately contains no geometry extraction. It consumes the
 * root-space {@link WireframeExtractor.Segment}s produced by the geometry side
 * and only turns them into line vertices. It is a companion to the geometry
 * extractors, not a replacement for them.</p>
 *
 * <p>Design choices that matter for 1.21.1:</p>
 * <ul>
 *   <li>1.21.1 has no {@code VertexConsumer#setLineWidth},
 *       {@code SubmitNodeCollector}, {@code RenderTypes
 *       .linesTranslucentNoDepthWrite}, OIT, or per-vertex line width. Its
 *       built-in {@code rendertype_lines} shader still expands each line to a
 *       screen-space quad, but reads a <em>per-RenderType</em> {@code
 *       LineWidth} uniform.</li>
 *   <li>Widths therefore select cached custom {@link RenderType}s that reuse
 *       the vanilla line shader and fixed {@code LineStateShard} widths. Each
 *       type mirrors {@code RenderType.LINES}, except that it has a fixed width
 *       and {@code COLOR_WRITE} (no depth write). One type is selected for the
 *       wide edge, another for the core.</li>
 *   <li>Exactly TWO input vertices are written per segment. 1.21.1's
 *       {@code BufferBuilder} duplicates each input vertex for
 *       {@code VertexFormat.Mode.LINES}, creating the width quad used by the
 *       line shader. Writing four vertices per segment produces overlapping
 *       quads, not a thicker one.</li>
 *   <li>Two layers are written edge first, then core. Both layers are separate
 *       render types, so 1.21.1 performs one draw per layer. There is no glow,
 *       additive blend or post-process; the edge is just a wider flat stroke.</li>
 *   <li>Optional near-plane clipping mirrors the 26.4 helper. Segments at or
 *       behind view-space {@code z = -0.05} are clipped before the line shader
 *       can compute a degenerate/behind-camera expansion direction. Pass the
 *       camera view rotation matrix, or {@code null} to let the GPU clip.</li>
 * </ul>
 *
 * <p>The caller owns the {@link MultiBufferSource} and must end its batch. This
 * helper does not flush it, so the two layer draws can be ordered with the
 * caller's surrounding work.</p>
 */
public final class WireframeLineRenderer {
    /**
     * Hard cap per submit. The Warden emits well under 1000 segments, so this
     * is far above the expected value while bounding broken inputs.
     */
    public static final int MAX_SEGMENTS = 4096;

    /** Keep degenerate strokes out of the pipeline. */
    public static final float MIN_WIDTH_PX = 0.5F;

    /**
     * Widths are screen-space. Extremely large values create huge quads and
     * pointless overdraw; 32 px is already far beyond a usable wide stroke.
     */
    public static final float MAX_WIDTH_PX = 32.0F;

    /**
     * Vanilla gizmo lines clip at this view-space z, where the camera looks
     * down -Z. It keeps the line shader from normalizing an NDC direction that
     * crosses (or lies behind) the camera plane.
     */
    private static final float NEAR_CLIP_VIEW_Z = -0.05F;

    private static final float DEGENERATE_LENGTH_SQ = 1.0E-12F;

    /**
     * 1/64 px width quantization. Fixed widths become render-type state in
     * 1.21.1, so this bounds the number of distinct cached types while staying
     * far below visible precision.
     */
    private static final float WIDTH_QUANTIZATION = 64.0F;

    private static final int LINE_BUFFER_SIZE = 1536;

    private static final ConcurrentHashMap<Long, RenderType> LINE_TYPES = new ConcurrentHashMap<>();

    /**
     * A width-to-buffer seam. Production wraps {@link MultiBufferSource} and
     * the cached line render types; pure tests can supply recording consumers
     * without initializing the client render-type registry.
     */
    @FunctionalInterface
    interface LineBufferSource {
        VertexConsumer getBuffer(float widthPx);
    }

    private WireframeLineRenderer() {
    }

    /**
     * Submit a two-layer stroke for the given segments.
     *
     * @param poseStack     the already-posed entity/model stack (camera-relative
     *                      ghost position plus the living-entity transform)
     * @param bufferSource  the caller-owned buffer source; the caller must end
     *                      its batch
     * @param segments      immutable root-space segments
     * @param coreColor     ARGB core color
     * @param coreWidthPx   full core stroke width in render-target pixels
     * @param edgeColor     ARGB wide edge color
     * @param edgeWidthPx   full edge stroke width in render-target pixels
     * @param cameraView    optional camera view rotation matrix used for
     *                      near-plane clipping; null lets the GPU clip
     * @return true if at least one layer was written (it may still contain no
     *         valid segments if every input segment was degenerate)
     */
    public static boolean submitStroke(
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            List<WireframeExtractor.Segment> segments,
            int coreColor,
            float coreWidthPx,
            int edgeColor,
            float edgeWidthPx,
            Matrix4f cameraView) {
        Objects.requireNonNull(bufferSource, "bufferSource");
        return submitStroke(
                poseStack,
                segments,
                coreColor,
                coreWidthPx,
                edgeColor,
                edgeWidthPx,
                cameraView,
                widthPx -> bufferSource.getBuffer(lineType(widthPx)));
    }

    /**
     * Pure submission core. The width-to-buffer seam lets tests verify layer
     * order, colors and the segment cap without initializing {@link RenderType}
     * (whose static initializer requires a bootstrapped Minecraft registry).
     */
    static boolean submitStroke(
            PoseStack poseStack,
            List<WireframeExtractor.Segment> segments,
            int coreColor,
            float coreWidthPx,
            int edgeColor,
            float edgeWidthPx,
            Matrix4f cameraView,
            LineBufferSource lineBuffers) {
        Objects.requireNonNull(poseStack, "poseStack");
        Objects.requireNonNull(segments, "segments");
        Objects.requireNonNull(lineBuffers, "lineBuffers");

        if (segments.isEmpty()) {
            return false;
        }

        float coreWidth = sanitizeWidth(coreWidthPx);
        float edgeWidth = sanitizeWidth(edgeWidthPx);
        boolean drawCore = coreWidth > 0.0F && FastColor.ARGB32.alpha(coreColor) != 0;
        boolean drawEdge = edgeWidth > 0.0F && FastColor.ARGB32.alpha(edgeColor) != 0;
        if (!drawCore && !drawEdge) {
            return false;
        }

        int limit = Math.min(segments.size(), MAX_SEGMENTS);
        Matrix4f pose = poseStack.last().pose();
        Matrix4f view = cameraView != null ? new Matrix4f(cameraView) : null;

        // Edge first, then the core. Each width selects its own cached render
        // type, and 1.21.1 flushes the wide edge before the core is written.
        if (drawEdge) {
            emitLayer(lineBuffers.getBuffer(edgeWidth), pose, segments, limit, edgeColor, view);
        }
        if (drawCore) {
            emitLayer(lineBuffers.getBuffer(coreWidth), pose, segments, limit, coreColor, view);
        }
        return true;
    }

    /** Convenience overload without CPU near-plane clipping. */
    public static boolean submitStroke(
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            List<WireframeExtractor.Segment> segments,
            int coreColor,
            float coreWidthPx,
            int edgeColor,
            float edgeWidthPx) {
        return submitStroke(
                poseStack, bufferSource, segments, coreColor, coreWidthPx, edgeColor, edgeWidthPx, null);
    }

    /**
     * Writes one stroke layer. Package-visible so pure tests can exercise
     * emission without a live OpenGL context or a real buffer source.
     */
    static void emitLayer(
            VertexConsumer buffer,
            Matrix4f pose,
            List<WireframeExtractor.Segment> segments,
            int limit,
            int color,
            Matrix4f cameraView) {
        Vector3f start = new Vector3f();
        Vector3f end = new Vector3f();
        Vector3f viewStart = cameraView != null ? new Vector3f() : null;
        Vector3f viewEnd = cameraView != null ? new Vector3f() : null;

        for (int i = 0; i < limit; i++) {
            WireframeExtractor.Segment segment = segments.get(i);
            if (segment == null) {
                continue;
            }

            // Bake the captured entity/model pose into camera-relative world
            // space. The shader will apply ModelViewMat (the camera rotation).
            pose.transformPosition(segment.x0(), segment.y0(), segment.z0(), start);
            pose.transformPosition(segment.x1(), segment.y1(), segment.z1(), end);
            if (!isFinite(start) || !isFinite(end)) {
                continue;
            }

            if (cameraView != null) {
                cameraView.transformPosition(start, viewStart);
                cameraView.transformPosition(end, viewEnd);
                boolean startBehind = viewStart.z > NEAR_CLIP_VIEW_Z;
                boolean endBehind = viewEnd.z > NEAR_CLIP_VIEW_Z;
                if (startBehind && endBehind) {
                    continue;
                }
                if (startBehind || endBehind) {
                    float dz = viewEnd.z - viewStart.z;
                    if (Math.abs(dz) < 1.0E-6F) {
                        continue;
                    }
                    float t = Math.clamp((NEAR_CLIP_VIEW_Z - viewStart.z) / dz, 0.0F, 1.0F);
                    if (startBehind) {
                        start.lerp(end, t);
                    } else {
                        end.lerp(start, t);
                    }
                }
            }

            float dx = end.x - start.x;
            float dy = end.y - start.y;
            float dz = end.z - start.z;
            float lengthSq = dx * dx + dy * dy + dz * dz;
            if (!(lengthSq > DEGENERATE_LENGTH_SQ)) {
                continue; // zero length, NaN, or effectively collapsed
            }

            float invLength = 1.0F / (float) Math.sqrt(lengthSq);
            float nx = dx * invLength;
            float ny = dy * invLength;
            float nz = dz * invLength;

            // Two input vertices per segment: 1.21.1 BufferBuilder duplicates
            // each one for VertexFormat.Mode.LINES (4 GPU vertices, 6 indices).
            // There is no texture/light/overlay data in this format.
            buffer.addVertex(start.x, start.y, start.z)
                    .setColor(color)
                    .setNormal(nx, ny, nz);
            buffer.addVertex(end.x, end.y, end.z)
                    .setColor(color)
                    .setNormal(nx, ny, nz);
        }
    }

    /**
     * Returns a cached line render type with the requested fixed width.
     * Invalid widths are rejected; callers normally pass an already-sanitized
     * width.
     */
    static RenderType lineType(float widthPx) {
        float width = sanitizeWidth(widthPx);
        if (width <= 0.0F) {
            throw new IllegalArgumentException("line width must be finite and positive: " + widthPx);
        }
        long key = Math.round(width * WIDTH_QUANTIZATION);
        return LINE_TYPES.computeIfAbsent(key, k -> createLineType(k / WIDTH_QUANTIZATION));
    }

    private static RenderType createLineType(float widthPx) {
        // Mirror RenderType.LINES' state so the vanilla line pipeline (and
        // shader packs that hook it) sees the same shader/target/blend setup;
        // only the fixed width and the no-depth-write mask differ.
        RenderType.CompositeState state = RenderType.CompositeState.builder()
                .setShaderState(RenderStateShard.RENDERTYPE_LINES_SHADER)
                .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.of(widthPx)))
                .setLayeringState(RenderStateShard.VIEW_OFFSET_Z_LAYERING)
                .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                .setOutputState(RenderStateShard.ITEM_ENTITY_TARGET)
                .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                .setCullState(RenderStateShard.NO_CULL)
                .createCompositeState(false);
        return RenderType.create(
                "futureecho_wireframe_line_" + widthPx,
                DefaultVertexFormat.POSITION_COLOR_NORMAL,
                VertexFormat.Mode.LINES,
                LINE_BUFFER_SIZE,
                state);
    }

    private static boolean isFinite(Vector3f value) {
        return Float.isFinite(value.x) && Float.isFinite(value.y) && Float.isFinite(value.z);
    }

    /**
     * Invalid (NaN/infinite/non-positive) widths disable a layer. Valid widths
     * outside the safe range are clamped rather than rejected, so config or
     * DPI scaling cannot create an unbounded quad.
     */
    static float sanitizeWidth(float widthPx) {
        if (!Float.isFinite(widthPx) || widthPx <= 0.0F) {
            return -1.0F;
        }
        return Math.clamp(widthPx, MIN_WIDTH_PX, MAX_WIDTH_PX);
    }
}
