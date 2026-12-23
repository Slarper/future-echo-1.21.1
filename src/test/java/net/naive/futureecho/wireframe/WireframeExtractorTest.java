package net.naive.futureecho.wireframe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.client.model.WardenModel;
import net.minecraft.client.model.geom.ModelPart;
import org.junit.jupiter.api.Test;

class WireframeExtractorTest {
    @Test
    void extractsTwelveUniqueEdgesFromOneCube() {
        List<WireframeExtractor.Segment> segments = WireframeExtractor.extract(WireframeTestSupport.singleBoxModel());

        assertEquals(12, segments.size());
        for (WireframeExtractor.Segment segment : segments) {
            assertEquals(1.0, segment.lengthSquared(), 1.0E-4, "a 16px cube edge is one block");
        }
    }

    @Test
    void zeroDepthCubeYieldsOnlyItsRectangleOutline() {
        List<WireframeExtractor.Segment> segments = WireframeExtractor.extract(WireframeTestSupport.zeroDepthBoxModel());

        assertEquals(4, segments.size());
    }

    @Test
    void invisiblePartIsSkipped() {
        ModelPart root = WireframeTestSupport.twoChildBoxModel();
        root.getChild("second").visible = false;

        assertEquals(12, WireframeExtractor.extract(root).size());
    }

    @Test
    void skipDrawPartIsSkipped() {
        ModelPart root = WireframeTestSupport.twoChildBoxModel();
        root.getChild("second").skipDraw = true;

        assertEquals(12, WireframeExtractor.extract(root).size());
    }

    @Test
    void partPathFilterCanOmitParts() {
        ModelPart root = WireframeTestSupport.twoChildBoxModel();

        List<WireframeExtractor.Segment> filtered =
                WireframeExtractor.extract(root, path -> path.endsWith("/first"));

        assertEquals(12, filtered.size());
    }

    @Test
    void appliesPartHierarchyTranslation() {
        List<WireframeExtractor.Segment> segments =
                WireframeExtractor.extract(WireframeTestSupport.movedBoxModel(16.0F));

        assertEquals(12, segments.size());
        float minY = Float.POSITIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        for (WireframeExtractor.Segment segment : segments) {
            minY = Math.min(minY, Math.min(segment.y0(), segment.y1()));
            maxY = Math.max(maxY, Math.max(segment.y0(), segment.y1()));
        }
        assertEquals(1.0F, minY, 1.0E-4F);
        assertEquals(2.0F, maxY, 1.0E-4F);
    }

    @Test
    void wardenModelHasTheDocumentedBaseEdgeCount() {
        WardenModel<?> model = new WardenModel<>(WardenModel.createBodyLayer().bakeRoot());

        List<WireframeExtractor.Segment> segments = WireframeExtractor.extract(model.root());

        assertEquals(88, segments.size());
        assertTrue(segments.stream().allMatch(segment -> segment.lengthSquared() > 0.0F));
    }
}
