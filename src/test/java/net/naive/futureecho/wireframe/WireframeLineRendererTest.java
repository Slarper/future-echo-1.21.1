package net.naive.futureecho.wireframe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class WireframeLineRendererTest {
    private static final int CORE_COLOR = 0xFF00FF00;
    private static final int EDGE_COLOR = 0xFF0000FF;

    @Test
    void emitsTwoInputVerticesPerSegment() {
        WireframeTestSupport.RecordingConsumer consumer = new WireframeTestSupport.RecordingConsumer();

        WireframeLineRenderer.emitLayer(
                consumer,
                new PoseStack().last().pose(),
                List.of(WireframeTestSupport.segment(0.0F, 0.0F, 0.0F, 1.0F, 0.0F, 0.0F)),
                1,
                0xFF112233,
                null);

        assertEquals(2, consumer.vertices.size());
        WireframeTestSupport.RecordingConsumer.RecordedVertex start = consumer.vertices.get(0);
        WireframeTestSupport.RecordingConsumer.RecordedVertex end = consumer.vertices.get(1);
        assertEquals(0.0F, start.x(), 0.0F);
        assertEquals(1.0F, end.x(), 0.0F);
        assertEquals(0xFF112233, start.color());
        assertEquals(1.0F, start.nx(), 0.0F);
        assertEquals(0.0F, start.ny(), 0.0F);
        assertEquals(0.0F, start.nz(), 0.0F);
        assertEquals(start.nx(), end.nx(), 0.0F);
        assertEquals(start.ny(), end.ny(), 0.0F);
        assertEquals(start.nz(), end.nz(), 0.0F);
    }

    @Test
    void appliesThePoseBeforeComputingTheNormal() {
        PoseStack poseStack = new PoseStack();
        poseStack.translate(10.0F, 20.0F, 30.0F);
        WireframeTestSupport.RecordingConsumer consumer = new WireframeTestSupport.RecordingConsumer();

        WireframeLineRenderer.emitLayer(
                consumer,
                poseStack.last().pose(),
                List.of(WireframeTestSupport.segment(0.0F, 0.0F, 0.0F, 1.0F, 0.0F, 0.0F)),
                1,
                0xFFFFFFFF,
                null);

        assertEquals(2, consumer.vertices.size());
        assertEquals(10.0F, consumer.vertices.get(0).x(), 0.0F);
        assertEquals(20.0F, consumer.vertices.get(0).y(), 0.0F);
        assertEquals(30.0F, consumer.vertices.get(0).z(), 0.0F);
        assertEquals(11.0F, consumer.vertices.get(1).x(), 0.0F);
        assertEquals(1.0F, consumer.vertices.get(0).nx(), 0.0F);
    }

    @Test
    void skipsDegenerateAndNonFiniteSegments() {
        WireframeTestSupport.RecordingConsumer consumer = new WireframeTestSupport.RecordingConsumer();
        List<WireframeExtractor.Segment> segments = Arrays.asList(
                WireframeTestSupport.segment(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F),
                WireframeTestSupport.segment(Float.NaN, 0.0F, 0.0F, 1.0F, 0.0F, 0.0F),
                null,
                WireframeTestSupport.segment(0.0F, 0.0F, 0.0F, 1.0F, 0.0F, 0.0F));

        WireframeLineRenderer.emitLayer(
                consumer, new PoseStack().last().pose(), segments, segments.size(), 0xFFFFFFFF, null);

        assertEquals(2, consumer.vertices.size());
    }

    @Test
    void clipsCrossingSegmentsAtTheNearPlane() {
        WireframeTestSupport.RecordingConsumer consumer = new WireframeTestSupport.RecordingConsumer();

        WireframeLineRenderer.emitLayer(
                consumer,
                new PoseStack().last().pose(),
                List.of(WireframeTestSupport.segment(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, -1.0F)),
                1,
                0xFFFFFFFF,
                new org.joml.Matrix4f());

        assertEquals(2, consumer.vertices.size());
        assertEquals(-0.05F, consumer.vertices.get(0).z(), 1.0E-5F);
        assertEquals(-1.0F, consumer.vertices.get(1).z(), 0.0F);
    }

    @Test
    void skipsSegmentsEntirelyBehindTheCamera() {
        WireframeTestSupport.RecordingConsumer consumer = new WireframeTestSupport.RecordingConsumer();

        WireframeLineRenderer.emitLayer(
                consumer,
                new PoseStack().last().pose(),
                List.of(WireframeTestSupport.segment(0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 1.0F)),
                1,
                0xFFFFFFFF,
                new org.joml.Matrix4f());

        assertTrue(consumer.vertices.isEmpty());
    }

    @Test
    void submitWritesTheWideEdgeBeforeTheCore() {
        WireframeTestSupport.RecordingConsumer edge = new WireframeTestSupport.RecordingConsumer();
        WireframeTestSupport.RecordingConsumer core = new WireframeTestSupport.RecordingConsumer();
        List<Float> widths = new ArrayList<>();
        List<WireframeExtractor.Segment> segments =
                List.of(WireframeTestSupport.segment(0.0F, 0.0F, 0.0F, 1.0F, 0.0F, 0.0F));

        boolean submitted = WireframeLineRenderer.submitStroke(
                new PoseStack(),
                segments,
                CORE_COLOR,
                3.0F,
                EDGE_COLOR,
                6.0F,
                null,
                width -> {
                    widths.add(width);
                    return width == 6.0F ? edge : core;
                });

        assertTrue(submitted);
        assertEquals(List.of(6.0F, 3.0F), widths);
        assertEquals(2, edge.vertices.size());
        assertEquals(2, core.vertices.size());
        assertEquals(EDGE_COLOR, edge.vertices.get(0).color());
        assertEquals(CORE_COLOR, core.vertices.get(0).color());
    }

    @Test
    void submitCapsTheSegmentCount() {
        WireframeTestSupport.RecordingConsumer edge = new WireframeTestSupport.RecordingConsumer();
        WireframeTestSupport.RecordingConsumer core = new WireframeTestSupport.RecordingConsumer();
        List<WireframeExtractor.Segment> segments = new ArrayList<>();
        for (int i = 0; i < WireframeLineRenderer.MAX_SEGMENTS + 5; i++) {
            segments.add(WireframeTestSupport.segment(0.0F, 0.0F, 0.0F, 1.0F, 0.0F, 0.0F));
        }

        WireframeLineRenderer.submitStroke(
                new PoseStack(),
                segments,
                CORE_COLOR,
                3.0F,
                EDGE_COLOR,
                6.0F,
                null,
                width -> width == 6.0F ? edge : core);

        assertEquals(WireframeLineRenderer.MAX_SEGMENTS * 2, edge.vertices.size());
        assertEquals(WireframeLineRenderer.MAX_SEGMENTS * 2, core.vertices.size());
    }

    @Test
    void emptyAndFullyTransparentStrokesAreRejected() {
        List<Integer> calls = new ArrayList<>();
        WireframeLineRenderer.LineBufferSource provider = width -> {
            calls.add(1);
            return new WireframeTestSupport.RecordingConsumer();
        };

        assertFalse(WireframeLineRenderer.submitStroke(
                new PoseStack(), List.of(), CORE_COLOR, 3.0F, EDGE_COLOR, 6.0F, null, provider));
        assertFalse(WireframeLineRenderer.submitStroke(
                new PoseStack(),
                List.of(WireframeTestSupport.segment(0.0F, 0.0F, 0.0F, 1.0F, 0.0F, 0.0F)),
                0x00000000,
                3.0F,
                0x00000000,
                6.0F,
                null,
                provider));
        assertTrue(calls.isEmpty());
    }

    @Test
    void widthsAreClampedAndInvalidWidthsDisabled() {
        assertEquals(-1.0F, WireframeLineRenderer.sanitizeWidth(Float.NaN), 0.0F);
        assertEquals(-1.0F, WireframeLineRenderer.sanitizeWidth(0.0F), 0.0F);
        assertEquals(-1.0F, WireframeLineRenderer.sanitizeWidth(-3.0F), 0.0F);
        assertEquals(0.5F, WireframeLineRenderer.sanitizeWidth(0.1F), 0.0F);
        assertEquals(3.0F, WireframeLineRenderer.sanitizeWidth(3.0F), 0.0F);
        assertEquals(32.0F, WireframeLineRenderer.sanitizeWidth(100.0F), 0.0F);
    }
}
