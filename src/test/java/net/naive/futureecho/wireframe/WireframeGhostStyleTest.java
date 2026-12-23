package net.naive.futureecho.wireframe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import net.minecraft.client.model.WardenModel;
import net.minecraft.world.entity.monster.warden.Warden;
import net.naive.futureecho.client.GhostStyle;
import org.junit.jupiter.api.Test;

class WireframeGhostStyleTest {
    @Test
    void styleKeepsTheAgreedIdAndOverlapFloor() {
        WireframeGhostStyle style = new WireframeGhostStyle();

        assertEquals(WireframeGhostStyle.ID, style.id());
        assertEquals(0.45F, style.overlapAlphaFloor(), 0.0F);
    }

    @Test
    void nullOrEmptyPayloadDoesNotSubmitGeometry() {
        WireframeGhostStyle style = new WireframeGhostStyle();
        WireframeTestSupport.RecordingBufferSource buffers = new WireframeTestSupport.RecordingBufferSource();
        WardenModel<Warden> model = new WardenModel<>(WardenModel.createBodyLayer().bakeRoot());
        GhostStyle.Context context = new GhostStyle.Context(
                new PoseStack(),
                buffers,
                model,
                WardenWireframeGeometry.WARDEN_TEXTURE,
                0x80FFFFFF,
                0,
                null);

        style.submit(context, null);
        style.submit(context, List.of());

        assertTrue(buffers.requested.isEmpty());
    }
}
