package net.naive.futureecho.wireframe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.model.WardenModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.core.Direction;
import net.minecraft.util.FastColor;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

class AlphaContourExtractorTest {
    private static final int TEXTURE_SIZE = 64;

    @Test
    void fullyOpaqueNorthFaceContoursToItsRectangle() {
        ModelPart root = WireframeTestSupport.singleFaceModel(Direction.NORTH, TEXTURE_SIZE, TEXTURE_SIZE);
        int[] pixels = new int[TEXTURE_SIZE * TEXTURE_SIZE];
        Arrays.fill(pixels, 0xFFFFFFFF);
        AlphaContourExtractor.AlphaMask mask =
                AlphaContourExtractor.alphaMaskFromArgb(pixels, TEXTURE_SIZE, TEXTURE_SIZE);

        AlphaContourExtractor.Snapshot snapshot = AlphaContourExtractor.build(root, mask);

        assertEquals(4, snapshot.segmentCount());
        List<WireframeExtractor.Segment> segments = snapshot.extract(root);
        assertEquals(4, segments.size());
        for (WireframeExtractor.Segment segment : segments) {
            assertEquals(0.0F, segment.z0(), 1.0E-4F);
            assertEquals(0.0F, segment.z1(), 1.0E-4F);
        }
    }

    @Test
    void transparentHoleAddsItsOwnBoundary() {
        ModelPart root = WireframeTestSupport.singleFaceModel(Direction.NORTH, TEXTURE_SIZE, TEXTURE_SIZE);
        int[] pixels = new int[TEXTURE_SIZE * TEXTURE_SIZE];
        Arrays.fill(pixels, 0xFFFFFFFF);
        for (int y = 22; y < 26; y++) {
            for (int x = 22; x < 26; x++) {
                pixels[y * TEXTURE_SIZE + x] = 0x00000000;
            }
        }
        AlphaContourExtractor.AlphaMask mask =
                AlphaContourExtractor.alphaMaskFromArgb(pixels, TEXTURE_SIZE, TEXTURE_SIZE);

        AlphaContourExtractor.Snapshot snapshot = AlphaContourExtractor.build(root, mask);

        assertEquals(8, snapshot.segmentCount());
    }

    @Test
    void entityCutoffMatchesTheEntityShaderThreshold() {
        AlphaContourExtractor.AlphaMask below = maskWithAlpha(25);
        AlphaContourExtractor.AlphaMask atThreshold = maskWithAlpha(26);

        assertFalse(below.opaqueAt(0, 0));
        assertTrue(atThreshold.opaqueAt(0, 0));
    }

    @Test
    void nativeImagePathReadsTheHighAlphaByte() {
        try (NativeImage image = new NativeImage(2, 2, true)) {
            image.setPixelRGBA(0, 0, FastColor.ABGR32.color(255, 0, 0, 0));
            image.setPixelRGBA(1, 0, FastColor.ABGR32.color(26, 0, 0, 0));
            image.setPixelRGBA(0, 1, FastColor.ABGR32.color(25, 0, 0, 0));
            image.setPixelRGBA(1, 1, FastColor.ABGR32.color(0, 0, 0, 0));

            AlphaContourExtractor.AlphaMask mask = AlphaContourExtractor.alphaMaskFromNativeImage(image);

            assertTrue(mask.opaqueAt(0, 0));
            assertTrue(mask.opaqueAt(1, 0));
            assertFalse(mask.opaqueAt(0, 1));
            assertFalse(mask.opaqueAt(1, 1));
        }
    }

    @Test
    void snapshotRejectsADifferentRoot() {
        ModelPart root = WireframeTestSupport.singleFaceModel(Direction.NORTH, TEXTURE_SIZE, TEXTURE_SIZE);
        ModelPart other = WireframeTestSupport.singleFaceModel(Direction.NORTH, TEXTURE_SIZE, TEXTURE_SIZE);
        int[] pixels = new int[TEXTURE_SIZE * TEXTURE_SIZE];
        Arrays.fill(pixels, 0xFFFFFFFF);
        AlphaContourExtractor.AlphaMask mask =
                AlphaContourExtractor.alphaMaskFromArgb(pixels, TEXTURE_SIZE, TEXTURE_SIZE);
        AlphaContourExtractor.Snapshot snapshot = AlphaContourExtractor.build(root, mask);

        assertTrue(snapshot.isFor(root));
        assertThrows(IllegalArgumentException.class, () -> snapshot.extract(other));
    }

    @Test
    void vanillaWardenTextureProducesTheDocumentedContourCountWhenResourcesAreAvailable() throws Exception {
        try (InputStream input = AlphaContourExtractorTest.class.getResourceAsStream(
                "/assets/minecraft/textures/entity/warden/warden.png")) {
            Assumptions.assumeTrue(input != null, "vanilla client resources are not on this test classpath");
            try (NativeImage image = NativeImage.read(input)) {
                WardenModel<?> model = new WardenModel<>(WardenModel.createBodyLayer().bakeRoot());
                AlphaContourExtractor.AlphaMask mask = AlphaContourExtractor.alphaMaskFromNativeImage(image);

                AlphaContourExtractor.Snapshot snapshot = AlphaContourExtractor.build(model.root(), mask);

                assertEquals(184, snapshot.segmentCount());
            }
        }
    }

    private static AlphaContourExtractor.AlphaMask maskWithAlpha(int alpha) {
        int[] pixels = {FastColor.ARGB32.color(alpha, 0xFFFFFF)};
        return AlphaContourExtractor.alphaMaskFromArgb(pixels, 1, 1);
    }
}
