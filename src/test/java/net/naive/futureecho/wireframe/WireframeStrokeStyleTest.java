package net.naive.futureecho.wireframe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.util.FastColor;
import org.junit.jupiter.api.Test;

class WireframeStrokeStyleTest {
    @Test
    void twelveEightyBySevenTwentyAnd1080pShareTheTwoPointFiveFloor() {
        assertEquals(2.5F, WireframeStrokeStyle.baseLineWidth(1280), 0.0F);
        assertEquals(2.5F, WireframeStrokeStyle.baseLineWidth(1920), 0.0F);
    }

    @Test
    void fourKScalesTheDocumentedWidths() {
        float base = WireframeStrokeStyle.baseLineWidth(3840);

        assertEquals(5.0F, base, 0.0F);
        assertEquals(6.0F, WireframeStrokeStyle.coreWidthPx(base), 0.0F);
        assertEquals(12.0F, WireframeStrokeStyle.edgeWidthPx(base), 0.0F);
    }

    @Test
    void defaultVisualIsThreeAndSixPixelsAt1080p() {
        float base = WireframeStrokeStyle.baseLineWidth(1920);

        assertEquals(3.0F, WireframeStrokeStyle.coreWidthPx(base), 0.0F);
        assertEquals(6.0F, WireframeStrokeStyle.edgeWidthPx(base), 0.0F);
        assertEquals(0xF2FFF8, WireframeStrokeStyle.WHITE_CORE_RGB);
        assertEquals(0x0A2D28, WireframeStrokeStyle.SCULK_EDGE_RGB);
    }

    @Test
    void bothLayersUseTheCallerAlpha() {
        int core = WireframeStrokeStyle.coreColor(128);
        int edge = WireframeStrokeStyle.edgeColor(128);

        assertEquals(128, FastColor.ARGB32.alpha(core));
        assertEquals(128, FastColor.ARGB32.alpha(edge));
        assertEquals(0xF2FFF8, core & 0xFFFFFF);
        assertEquals(0x0A2D28, edge & 0xFFFFFF);
    }
}
