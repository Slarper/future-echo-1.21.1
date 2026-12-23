package net.naive.futureecho.wireframe;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.naive.futureecho.FutureEchoLog;
import net.naive.futureecho.FutureEchoMod;

/**
 * Alpha-contour cache for the Warden wireframe style, adapted to 1.21.1.
 *
 * <p>This class owns only texture/mask loading and the per-{@code (root,
 * texture)} contour snapshot cache. It deliberately does not create or animate
 * a dedicated Warden model; R1/R3 own the ghost model and animation state. Pass
 * a posed root to {@link #extract(ModelPart, ResourceLocation)}. The same root
 * instance must be used for the whole lifetime of its cached snapshot.</p>
 *
 * <p>A resource reload invalidates the cache through
 * {@link EntityRenderersEvent.AddLayers}, mirroring the 26.4 reload behavior.
 * The underlying {@link AlphaContourExtractor} samples the active texture's
 * alpha through the model polygons' UVs, including the zero-thickness Warden
 * planes.</p>
 */
@EventBusSubscriber(modid = FutureEchoMod.MODID, value = Dist.CLIENT)
public final class WardenWireframeGeometry {
    /** The vanilla base Warden texture, the same resource WardenRenderer uses. */
    public static final ResourceLocation WARDEN_TEXTURE = AlphaContourExtractor.WARDEN_TEXTURE;

    private static final Object LOCK = new Object();
    private static final Map<SnapshotKey, AlphaContourExtractor.Snapshot> SNAPSHOTS = new HashMap<>();
    private static final Set<SnapshotKey> FAILED = new HashSet<>();

    private WardenWireframeGeometry() {
    }

    /**
     * Rebuilds the ghost-only contour topology after a resource reload by
     * dropping the cached alpha snapshots.
     */
    @SubscribeEvent
    static void onAddLayers(EntityRenderersEvent.AddLayers event) {
        clearCache();
    }

    /** Drops every cached contour snapshot. Safe to call from any thread. */
    public static void clearCache() {
        synchronized (LOCK) {
            SNAPSHOTS.clear();
            FAILED.clear();
        }
    }

    /**
     * Extracts the active Warden alpha contours for a posed root.
     */
    public static List<WireframeExtractor.Segment> extractWarden(ModelPart root) {
        return extract(root, WARDEN_TEXTURE);
    }

    /**
     * Extracts alpha contours for {root} using {texture}. Returns an empty list
     * if the texture cannot be loaded, matching the 26.4 failure policy.
     */
    public static List<WireframeExtractor.Segment> extract(ModelPart root, ResourceLocation texture) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(texture, "texture");

        AlphaContourExtractor.Snapshot snapshot = snapshot(root, texture);
        if (snapshot == null) {
            return List.of();
        }
        return snapshot.extract(root);
    }

    private static AlphaContourExtractor.Snapshot snapshot(ModelPart root, ResourceLocation texture) {
        SnapshotKey key = new SnapshotKey(root, texture);
        synchronized (LOCK) {
            if (FAILED.contains(key)) {
                return null;
            }
            AlphaContourExtractor.Snapshot existing = SNAPSHOTS.get(key);
            if (existing != null) {
                return existing;
            }

            try {
                AlphaContourExtractor.AlphaMask mask = AlphaContourExtractor.loadMask(
                        Minecraft.getInstance().getResourceManager(), texture);
                AlphaContourExtractor.Snapshot built = AlphaContourExtractor.build(root, mask);
                SNAPSHOTS.put(key, built);
                return built;
            } catch (IOException | RuntimeException exception) {
                FAILED.add(key);
                FutureEchoLog.warn(
                        "wireframe: could not build alpha contours for {}: {}",
                        texture,
                        exception.getMessage());
                return null;
            }
        }
    }

    private record SnapshotKey(ModelPart root, ResourceLocation texture) {
    }
}
