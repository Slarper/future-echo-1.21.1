package net.naive.futureecho.wireframe;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Vector3f;

/**
 * Extracts unique polygon edges from the currently posed ModelPart tree for
 * Minecraft 1.21.1.
 *
 * <p>All returned coordinates are in the model root's space: the scratch pose
 * stack used here starts at identity and applies only the ModelPart
 * {@code translateAndRotate} transforms. Do not pre-apply the entity/model
 * PoseStack here. The renderer submits these coordinates under that PoseStack.</p>
 *
 * <p>This is the 1.21.1 port of the 26.4 extractor. 1.21.1's
 * {@code ModelPart.Cube#polygons} and polygon/vertex types are not public, so
 * cubes are read through the public {@code Cube#compile} rendering path via
 * {@link CubeGeometry} instead of an access transformer. The resulting edge
 * topology is the same: polygon vertices are deduplicated per cube and only
 * unique non-degenerate edges are emitted.</p>
 *
 * <p>{@link ModelPart#visit} recurses through the hierarchy and applies part
 * transforms. It does not respect {@link ModelPart#visible} or
 * {@link ModelPart#skipDraw}, so this class filters through part paths. Vanilla
 * Warden part names do not contain '/', which is the separator used by the
 * visitor path.</p>
 *
 * <p>The model is not animated here and is not modified. Call the model's
 * animation method for the desired frame immediately before extraction, or
 * keep a ghost-dedicated WardenModel instance. Call once per frame/forecast
 * pose; never cache the returned root-space segments across animation changes.
 * Alpha-contour extraction, which is what the default ghost style uses, lives
 * in {@link AlphaContourExtractor}.</p>
 */
public final class WireframeExtractor {
    /**
     * Coordinates are model blocks. 1e-5 blocks is much smaller than the
     * 1/16-block unit used by Warden's model pixels.
     */
    private static final double POSITION_EPSILON = 1.0E-5;

    /**
     * One undirected line segment in model root space.
     */
    public record Segment(float x0, float y0, float z0, float x1, float y1, float z1) {
        public float lengthSquared() {
            float dx = this.x1 - this.x0;
            float dy = this.y1 - this.y0;
            float dz = this.z1 - this.z0;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    private WireframeExtractor() {
    }

    /**
     * Extracts every rendered cube's unique edges.
     */
    public static List<Segment> extract(ModelPart root) {
        return extract(root, partPath -> true);
    }

    /**
     * @param partPathFilter receives the visitor path such as
     *                       {@code "/bone/body/right_ribcage"}; used to omit
     *                       noisy parts such as tendrils/ribcages.
     */
    public static List<Segment> extract(ModelPart root, Predicate<String> partPathFilter) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(partPathFilter, "partPathFilter");

        List<Segment> segments = new ArrayList<>(128);
        PoseStack modelSpace = new PoseStack();
        PartLookup lookup = new PartLookup(root);

        root.visit(modelSpace, (pose, partPath, cubeIndex, cube) -> {
            if (!partPathFilter.test(partPath)) {
                return;
            }
            if (!lookup.visible(partPath)) {
                return;
            }
            ModelPart owningPart = lookup.part(partPath);
            if (owningPart != null && owningPart.skipDraw) {
                return;
            }
            appendCubeEdges(cube, pose, segments);
        });
        return List.copyOf(segments);
    }

    private static void appendCubeEdges(ModelPart.Cube cube, PoseStack.Pose pose, List<Segment> out) {
        List<CubeGeometry.Face> faces = CubeGeometry.faces(cube, pose);
        Map<PosKey, Integer> vertexIds = new HashMap<>();
        List<Vector3f> vertices = new ArrayList<>(8);
        Set<Long> seenEdges = new HashSet<>();

        for (CubeGeometry.Face face : faces) {
            CubeGeometry.Vertex[] polygonVertices = face.vertices();
            int[] ids = new int[polygonVertices.length];

            for (int i = 0; i < polygonVertices.length; i++) {
                CubeGeometry.Vertex vertex = polygonVertices[i];
                PosKey key = new PosKey(
                        quantize(vertex.x()),
                        quantize(vertex.y()),
                        quantize(vertex.z()));
                ids[i] = vertexIds.computeIfAbsent(key, ignored -> {
                    vertices.add(new Vector3f(vertex.x(), vertex.y(), vertex.z()));
                    return vertices.size() - 1;
                });
            }

            // Polygon order is cyclic. Degenerate planes contain repeated
            // vertices; those become zero-length edges and are skipped. A
            // zero-depth cube has 2-vertex (collapsed) side faces and full
            // front/back faces, whose union is exactly the rectangle outline.
            for (int i = 0; i < ids.length; i++) {
                int a = ids[i];
                int b = ids[(i + 1) % ids.length];
                if (a == b) {
                    continue;
                }

                int lo = Math.min(a, b);
                int hi = Math.max(a, b);
                long edgeKey = ((long) lo << 32) | (hi & 0xFFFFFFFFL);
                if (!seenEdges.add(edgeKey)) {
                    continue;
                }

                Vector3f p0 = vertices.get(lo);
                Vector3f p1 = vertices.get(hi);
                float dx = p1.x() - p0.x();
                float dy = p1.y() - p0.y();
                float dz = p1.z() - p0.z();
                if (dx * dx + dy * dy + dz * dz <= POSITION_EPSILON * POSITION_EPSILON) {
                    continue;
                }
                out.add(new Segment(p0.x(), p0.y(), p0.z(), p1.x(), p1.y(), p1.z()));
            }
        }
    }

    private static long quantize(float blockCoordinate) {
        return Math.round(blockCoordinate / POSITION_EPSILON);
    }

    private record PosKey(long x, long y, long z) {
    }

    /**
     * Path -> part resolution, used only to mirror render()'s visibility rules.
     */
    private static final class PartLookup {
        private final ModelPart root;
        private final Map<String, ModelPart> parts = new HashMap<>();
        private final Map<String, Boolean> visible = new HashMap<>();

        PartLookup(ModelPart root) {
            this.root = root;
            this.parts.put("", root);
        }

        /**
         * @return the owning part, or null if the path cannot be resolved
         *         (unusual part names containing '/'); unresolved paths are
         *         treated as visible.
         */
        ModelPart part(String path) {
            if (this.parts.containsKey(path)) {
                return this.parts.get(path);
            }
            ModelPart current = this.root;
            try {
                for (String name : this.pathNames(path)) {
                    current = current.getChild(name);
                }
            } catch (NoSuchElementException e) {
                current = null;
            }
            this.parts.put(path, current);
            return current;
        }

        boolean visible(String path) {
            return this.visible.computeIfAbsent(path, p -> {
                ModelPart current = this.root;
                if (!current.visible) {
                    return false;
                }
                if (p.isEmpty()) {
                    return true;
                }
                try {
                    for (String name : this.pathNames(p)) {
                        current = current.getChild(name);
                        if (!current.visible) {
                            return false;
                        }
                    }
                } catch (NoSuchElementException e) {
                    return true;
                }
                return true;
            });
        }

        private String[] pathNames(String path) {
            // ModelPart.visit gives "" for the root and "/bone/body/..." for children.
            return path.substring(1).split("/", -1);
        }
    }
}
