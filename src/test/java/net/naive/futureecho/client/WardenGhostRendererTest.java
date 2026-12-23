package net.naive.futureecho.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import net.minecraft.resources.ResourceLocation;
import net.naive.futureecho.client.animation.WardenAction;
import net.naive.futureecho.network.WardenForecastPayload;
import org.junit.jupiter.api.Test;

/**
 * Headless tests for the pure parts of the 1.21.1 ghost renderer.
 *
 * <p>No Minecraft client, render target, buffer source or font is bootstrapped here. The camera,
 * frustum, submission and label paths need a real client and are verified separately.</p>
 */
class WardenGhostRendererTest {
    @Test
    void hardCapRemainsFour() {
        assertEquals(4, WardenGhostRenderer.MAX_GHOSTS);
    }

    @Test
    void labelFadesBetweenFortyFourAndFortyEightBlocks() {
        assertEquals(1.0F, WardenGhostRenderer.labelDistanceFade(44.0D * 44.0D), 1.0E-6F);
        assertEquals(0.0F, WardenGhostRenderer.labelDistanceFade(48.0D * 48.0D), 1.0E-6F);
        assertEquals(0.0F, WardenGhostRenderer.labelDistanceFade(60.0D * 60.0D), 1.0E-6F);
        assertEquals(0.5F, WardenGhostRenderer.labelDistanceFade(46.0D * 46.0D), 1.0E-6F);
        assertEquals(1.0F, WardenGhostRenderer.labelDistanceFade(0.0D), 1.0E-6F);
    }

    @Test
    void transportActionsMapOneToOneToAnimationActions() {
        for (WardenForecastPayload.Action action : WardenForecastPayload.Action.values()) {
            assertEquals(action.name(), WardenGhostRenderer.toWardenAction(action).name());
        }
        assertEquals(WardenAction.NONE, WardenGhostRenderer.toWardenAction(null));
    }

    @Test
    void labelTranslationKeysAreShipped() throws Exception {
        try (InputStream in = WardenGhostRendererTest.class.getResourceAsStream(
                "/assets/futureecho/lang/en_us.json")) {
            assertNotNull(in, "en_us.json must be on the test runtime classpath");
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(json.contains("\"futureecho.ghost_label.primary\""));
            assertTrue(json.contains("\"futureecho.ghost_label.preview\""));
        }
    }

    @Test
    void styleModesExposeTheAgreedSeamIdsAndFloors() {
        ResourceLocation translucentId =
                ResourceLocation.fromNamespaceAndPath("futureecho", "translucent");
        ResourceLocation wireframeId =
                ResourceLocation.fromNamespaceAndPath("futureecho", "wireframe");

        assertEquals(translucentId, GhostStyleMode.TRANSLUCENT.style().id());
        assertEquals(0.25F, GhostStyleMode.TRANSLUCENT.style().overlapAlphaFloor());
        assertEquals(wireframeId, GhostStyleMode.WIREFRAME.style().id());
        assertEquals(0.45F, GhostStyleMode.WIREFRAME.style().overlapAlphaFloor());
    }
}
