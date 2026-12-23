package net.naive.futureecho.wireframe;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.FastColor;
import org.joml.Matrix4f;

/**
 * The approved default wireframe stroke: a white core and a dark sculk-green
 * wide edge, without an extra glow layer or any post-process.
 *
 * <p>At 1080p (framebuffer width 1920) the base line width is 2.5 px, giving a
 * 3.0 px {@code #F2FFF8} core and a 6.0 px {@code #0A2D28} edge. Both layers use
 * the same alpha, preserving the 26.4 default. Widths scale with framebuffer
 * width using the same floor as 1.21.1's vanilla line shader:
 * {@code max(2.5, framebufferWidth / 1920 * 2.5)}.</p>
 *
 * <p>R3's ghost style owns fade/alpha/overlap policy and the ghost pose. This
 * class only supplies the final visual constants and a convenience submission
 * that turns an ARGB tint into the two stroke layers. It does not animate
 * models or own a render event.</p>
 */
public final class WireframeStrokeStyle {
    public static final int WHITE_CORE_RGB = 0xF2FFF8;
    public static final int SCULK_EDGE_RGB = 0x0A2D28;

    /** 3.0 px core at the 2.5 px 1080p base. */
    public static final float CORE_WIDTH_FACTOR = 1.2F;

    /** 6.0 px edge at the 2.5 px 1080p base. */
    public static final float EDGE_WIDTH_FACTOR = 2.4F;

    /** The 1080p-equivalent floor used by the vanilla line shader. */
    public static final float BASE_LINE_WIDTH_PX = 2.5F;

    public static final float REFERENCE_FRAMEBUFFER_WIDTH = 1920.0F;

    private WireframeStrokeStyle() {
    }

    /**
     * The resolution-aware base line width, in render-target pixels.
     */
    public static float baseLineWidth(int framebufferWidth) {
        int width = Math.max(0, framebufferWidth);
        return Math.max(BASE_LINE_WIDTH_PX, width / REFERENCE_FRAMEBUFFER_WIDTH * BASE_LINE_WIDTH_PX);
    }

    /**
     * The current window's resolution-aware base line width. Call on the render
     * thread while the window exists.
     */
    public static float currentBaseLineWidth() {
        return baseLineWidth(Minecraft.getInstance().getWindow().getWidth());
    }

    public static float coreWidthPx(float baseLineWidth) {
        return baseLineWidth * CORE_WIDTH_FACTOR;
    }

    public static float edgeWidthPx(float baseLineWidth) {
        return baseLineWidth * EDGE_WIDTH_FACTOR;
    }

    public static int coreColor(int alpha) {
        return FastColor.ARGB32.color(alpha, WHITE_CORE_RGB);
    }

    public static int edgeColor(int alpha) {
        return FastColor.ARGB32.color(alpha, SCULK_EDGE_RGB);
    }

    /**
     * Submits the default two-layer stroke using the current window's base line
     * width. The caller owns {@code bufferSource} and must end its batch.
     */
    public static boolean submitDefault(
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            List<WireframeExtractor.Segment> segments,
            int argb,
            Matrix4f cameraView) {
        return submitDefault(poseStack, bufferSource, segments, argb, currentBaseLineWidth(), cameraView);
    }

    /**
     * Submits the default two-layer stroke with an explicitly resolved base
     * line width. The alpha of {@code argb} drives both layers; RGB is ignored.
     * The caller owns {@code bufferSource} and must end its batch.
     */
    public static boolean submitDefault(
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            List<WireframeExtractor.Segment> segments,
            int argb,
            float baseLineWidth,
            Matrix4f cameraView) {
        int alpha = FastColor.ARGB32.alpha(argb);
        return WireframeLineRenderer.submitStroke(
                poseStack,
                bufferSource,
                segments,
                coreColor(alpha),
                coreWidthPx(baseLineWidth),
                edgeColor(alpha),
                edgeWidthPx(baseLineWidth),
                cameraView);
    }
}
