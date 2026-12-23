package net.naive.futureecho.wireframe;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.FastColor;
import org.joml.Vector3f;

/**
 * Java port of the alpha-aware Warden contour extraction for Minecraft 1.21.1.
 *
 * <p>The reference algorithm samples the base entity texture with the
 * entity-cutout threshold, extracts the boundary between opaque and transparent
 * UV texels for every ModelPart polygon, maps those texel-space edges back onto
 * the polygon with the polygon's own UV-to-position mapping, and deduplicates
 * per cube. This is the runtime-shaped port, originally written for MC 26.4 and
 * adapted to 1.21.1.</p>
 *
 * <p>1.21.1 does not expose {@code Cube#polygons} or the polygon/vertex types,
 * so faces are read through the public {@code Cube#compile} path via
 * {@link CubeGeometry}. The captured polygon positions are already converted to
 * model blocks by 1.21.1, so this port's quantization works in block units
 * while preserving the 26.4 precision of 1e-4 model pixels.</p>
 *
 * <p>Usage shape:</p>
 * <pre>
 * AlphaMask mask = AlphaContourExtractor.loadMask(resources, texture); // reload-time
 * Snapshot contours = AlphaContourExtractor.build(model.root(), mask); // reload-time
 * // per frame, for the current animation pose:
 * List&lt;WireframeExtractor.Segment&gt; edges = contours.extract(model.root());
 * </pre>
 *
 * <p>Build once per model/texture lifetime and cache the immutable
 * {@link Snapshot}; extraction per frame is then only a pose transform of the
 * cached local segments. The returned list contains the same immutable
 * {@link WireframeExtractor.Segment} type used by the production line helper
 * {@link WireframeLineRenderer}.</p>
 *
 * <p>Client-only: it uses texture/NativeImage and client model classes.</p>
 */
public final class AlphaContourExtractor {
    /**
     * The entity-cutout alpha threshold. 1.21.1's entity shader applies the
     * same 0.1 alpha cutout. The base Warden texture has only 0 and 255 alpha
     * in the shipped resource, so the threshold is unambiguous there.
     */
    public static final float ALPHA_CUTOUT = 0.1F;

    /**
     * Terrain-cutout threshold. Living entity models use the 0.1 entity path;
     * callers handling a terrain/block cutout render type must request this
     * threshold explicitly instead of assuming 0.1.
     */
    public static final float TERRAIN_CUTOUT = 0.5F;

    /** The vanilla base Warden texture, the same resource WardenRenderer uses. */
    public static final ResourceLocation WARDEN_TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/entity/warden/warden.png");

    /**
     * 1e-4 model pixel: the Python reference rounds contour coordinates to
     * 4 decimals of a pixel. Captured coordinates are in blocks, so the scale is
     * 1e-4 pixel * 16 pixels/block.
     */
    private static final double QUANT_SCALE = 10000.0 * 16.0;

    private AlphaContourExtractor() {
    }

    /**
     * A pre-thresholded alpha mask. Implementations should return false for
     * out-of-range coordinates. The factories below apply {@link #ALPHA_CUTOUT}
     * and copy the alpha data, so a realized mask is immutable and does not keep
     * the source NativeImage alive.
     */
    public interface AlphaMask {
        int width();

        int height();

        boolean opaqueAt(int x, int y);
    }

    /**
     * Build an immutable mask from ARGB pixels (row-major, top row first). Only
     * the alpha channel is used. Intended for offline tools/tests where pixels
     * come from something other than {@link NativeImage}.
     */
    public static AlphaMask alphaMaskFromArgb(int[] argbPixels, int width, int height) {
        return alphaMaskFromArgb(argbPixels, width, height, ALPHA_CUTOUT);
    }

    /**
     * Thresholded mask with an explicit cutout (for example 0.1 for entity
     * cutout or 0.5 for terrain cutout). The cutoff is the value the shader
     * keeps: alpha >= cutoff is opaque.
     */
    public static AlphaMask alphaMaskFromArgb(int[] argbPixels, int width, int height, float cutoff) {
        Objects.requireNonNull(argbPixels, "argbPixels");
        checkCutoff(cutoff);
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("mask dimensions must be positive: " + width + "x" + height);
        }
        int count = width * height;
        if (argbPixels.length < count) {
            throw new IllegalArgumentException(
                    "argbPixels has " + argbPixels.length + " pixels but " + width + "x" + height + " needs " + count);
        }

        boolean[] opaque = new boolean[count];
        for (int i = 0; i < count; i++) {
            opaque[i] = isOpaqueAlpha(FastColor.ARGB32.alpha(argbPixels[i]), cutoff);
        }
        return new PackedAlphaMask(width, height, opaque);
    }

    /**
     * Copy the alpha channel of an RGBA NativeImage into an immutable mask. The
     * caller may close the image immediately afterwards.
     *
     * <p>{@link NativeImage#getPixelRGBA} returns the native ABGR-packed pixel
     * in 1.21.1; only the alpha channel is read, which is the high byte in
     * both orderings.</p>
     *
     * @throws IllegalArgumentException if the image is not {@link NativeImage.Format#RGBA}
     */
    public static AlphaMask alphaMaskFromNativeImage(NativeImage image) {
        return alphaMaskFromNativeImage(image, ALPHA_CUTOUT);
    }

    public static AlphaMask alphaMaskFromNativeImage(NativeImage image, float cutoff) {
        Objects.requireNonNull(image, "image");
        checkCutoff(cutoff);
        if (image.format() != NativeImage.Format.RGBA) {
            throw new IllegalArgumentException("Texture must be RGBA, was " + image.format());
        }

        int width = image.getWidth();
        int height = image.getHeight();
        boolean[] opaque = new boolean[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                opaque[y * width + x] = isOpaqueAlpha(
                        FastColor.ABGR32.alpha(image.getPixelRGBA(x, y)), cutoff);
            }
        }
        return new PackedAlphaMask(width, height, opaque);
    }

    /**
     * Load the active vanilla base Warden texture through the client resource
     * manager. Re-run after a resource reload and rebuild the contour snapshot.
     */
    public static AlphaMask loadWardenMask(ResourceManager resources) throws IOException {
        return loadMask(resources, WARDEN_TEXTURE);
    }

    /**
     * Load any texture through the client resource manager into a thresholded
     * mask. The active resource stack is used, so a resource pack override of
     * warden.png is followed.
     */
    public static AlphaMask loadMask(ResourceManager resources, ResourceLocation texture) throws IOException {
        return loadMask(resources, texture, ALPHA_CUTOUT);
    }

    public static AlphaMask loadMask(ResourceManager resources, ResourceLocation texture, float cutoff) throws IOException {
        Objects.requireNonNull(resources, "resources");
        Objects.requireNonNull(texture, "texture");
        checkCutoff(cutoff);
        Resource resource = resources.getResource(texture).orElseThrow(
                () -> new FileNotFoundException("Missing texture resource: " + texture));
        try (InputStream input = resource.open(); NativeImage image = NativeImage.read(input)) {
            return alphaMaskFromNativeImage(image, cutoff);
        }
    }

    /**
     * Build the per-cube local contour cache for the given model root and
     * thresholded mask.
     *
     * <p>The build enumerates cubes with {@link ModelPart#visit}. It deliberately
     * ignores the visitor pose: the stored segments are in each cube's local
     * block space and are transformed later by
     * {@link #extract(Snapshot, ModelPart)}. This is the expensive, reload-time
     * step.</p>
     */
    public static Snapshot build(ModelPart root, AlphaMask mask) {
        return build(root, mask, partPath -> true);
    }

    /**
     * @param partPathFilter optional filter over visitor paths such as
     *                       {@code "/bone/body"}; the default accepts every part.
     *                       A filtered-out cube is absent from the snapshot.
     */
    public static Snapshot build(ModelPart root, AlphaMask mask, Predicate<String> partPathFilter) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(mask, "mask");
        Objects.requireNonNull(partPathFilter, "partPathFilter");

        IdentityHashMap<ModelPart.Cube, List<WireframeExtractor.Segment>> localByCube = new IdentityHashMap<>();
        Map<String, Integer> countsByPart = new LinkedHashMap<>();
        int[] total = new int[1];
        PoseStack.Pose identity = new PoseStack().last();

        root.visit(new PoseStack(), (pose, partPath, cubeIndex, cube) -> {
            if (!partPathFilter.test(partPath)) {
                return;
            }
            List<WireframeExtractor.Segment> local = contourCube(cube, mask, identity);
            if (local.isEmpty()) {
                return;
            }

            localByCube.put(cube, local);
            countsByPart.merge(partName(partPath), local.size(), Integer::sum);
            total[0] += local.size();
        });

        return new Snapshot(root, localByCube, total[0], countsByPart);
    }

    /**
     * Transform the cached local contours with the current ModelPart hierarchy
     * pose. The visitor pose is applied to every cached endpoint, so the result
     * is in the same root/model space that {@code WireframeExtractor} returns
     * and that the line style submits under the entity/model pose.
     *
     * <p>The root instance must be the same one the snapshot was built from;
     * after a model/resource reload rebuild the snapshot. It does not consult
     * {@code ModelPart.visible} or {@code skipDraw}; only the build-time
     * part-path filter is honored.</p>
     *
     * @return an immutable list; pass it to the line helper as-is
     */
    public static List<WireframeExtractor.Segment> extract(Snapshot snapshot, ModelPart root) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(root, "root");
        if (snapshot.root != root) {
            throw new IllegalArgumentException(
                    "AlphaContourExtractor.Snapshot was built for a different ModelPart root; rebuild after a model reload");
        }

        ArrayList<WireframeExtractor.Segment> out = new ArrayList<>(snapshot.segmentCount);
        Vector3f start = new Vector3f();
        Vector3f end = new Vector3f();

        root.visit(new PoseStack(), (pose, partPath, cubeIndex, cube) -> {
            List<WireframeExtractor.Segment> local = snapshot.localByCube.get(cube);
            if (local == null) {
                return;
            }

            for (WireframeExtractor.Segment segment : local) {
                pose.pose().transformPosition(segment.x0(), segment.y0(), segment.z0(), start);
                pose.pose().transformPosition(segment.x1(), segment.y1(), segment.z1(), end);
                out.add(new WireframeExtractor.Segment(start.x, start.y, start.z, end.x, end.y, end.z));
            }
        });

        return List.copyOf(out);
    }

    /**
     * Convenience for one-off/offline extraction. This rebuilds the whole
     * contour cache on every call; the per-frame path should hold a
     * {@link Snapshot} instead.
     */
    public static List<WireframeExtractor.Segment> extract(ModelPart root, AlphaMask mask) {
        return extract(build(root, mask), root);
    }

    private static boolean isOpaqueAlpha(int alpha, float cutoff) {
        // Mirrors the fragment-shader alpha test as closely as the 8-bit source
        // allows. For the entity threshold 0.1: 25/255 < 0.1, 26/255 >= 0.1.
        return (alpha / 255.0F) >= cutoff;
    }

    private static void checkCutoff(float cutoff) {
        if (!Float.isFinite(cutoff) || cutoff < 0.0F || cutoff > 1.0F) {
            throw new IllegalArgumentException("alpha cutoff must be finite and within [0, 1]: " + cutoff);
        }
    }

    private static String partName(String partPath) {
        int slash = partPath.lastIndexOf('/');
        if (slash >= 0) {
            return partPath.substring(slash + 1);
        }
        return partPath.isEmpty() ? "root" : partPath;
    }

    /**
     * Extract and deduplicate all alpha contours for one cube.
     *
     * <p>Deduplication is per cube, matching the Python reference. Edges shared
     * by adjacent faces collapse; edges shared by different cubes are not
     * globally merged (that would change the documented 184 count and could
     * hide intentionally duplicated parts).</p>
     */
    private static List<WireframeExtractor.Segment> contourCube(
            ModelPart.Cube cube, AlphaMask mask, PoseStack.Pose identity) {
        Set<PixelEdge> edges = new HashSet<>();
        for (CubeGeometry.Face face : CubeGeometry.faces(cube, identity)) {
            addFaceContours(face, mask, edges);
        }
        if (edges.isEmpty()) {
            return List.of();
        }

        ArrayList<PixelEdge> sorted = new ArrayList<>(edges);
        sorted.sort(Comparator.comparingInt(PixelEdge::ax)
                .thenComparingInt(PixelEdge::ay)
                .thenComparingInt(PixelEdge::az)
                .thenComparingInt(PixelEdge::bx)
                .thenComparingInt(PixelEdge::by)
                .thenComparingInt(PixelEdge::bz));

        ArrayList<WireframeExtractor.Segment> result = new ArrayList<>(sorted.size());
        for (PixelEdge edge : sorted) {
            result.add(new WireframeExtractor.Segment(
                    toBlocks(edge.ax()), toBlocks(edge.ay()), toBlocks(edge.az()),
                    toBlocks(edge.bx()), toBlocks(edge.by()), toBlocks(edge.bz())));
        }
        return List.copyOf(result);
    }

    /**
     * Boundary of the opaque region inside one polygon's UV rectangle.
     *
     * <p>The four polygon vertices are mapped by their own (u,v) values, not by
     * assuming a fixed face order; this preserves mirrored UVs and the two
     * separately textured sides of the zero-thickness Warden planes. A boundary
     * texel edge is mapped back to 3D with the same bilinear UV-to-position
     * mapping the Python reference uses.</p>
     */
    private static void addFaceContours(CubeGeometry.Face face, AlphaMask mask, Set<PixelEdge> edges) {
        CubeGeometry.Vertex[] vertices = face.vertices();
        if (vertices.length != 4) {
            return;
        }

        HashMap<UvKey, double[]> cornerByUv = new HashMap<>();
        int umin = Integer.MAX_VALUE;
        int umax = Integer.MIN_VALUE;
        int vmin = Integer.MAX_VALUE;
        int vmax = Integer.MIN_VALUE;

        for (CubeGeometry.Vertex vertex : vertices) {
            int u = Math.round(vertex.u() * mask.width());
            int v = Math.round(vertex.v() * mask.height());
            umin = Math.min(umin, u);
            umax = Math.max(umax, u);
            vmin = Math.min(vmin, v);
            vmax = Math.max(vmax, v);
            // Later vertices overwrite earlier ones on duplicate UVs, matching
            // the Python corner dict insertion order.
            cornerByUv.put(new UvKey(u, v), new double[]{vertex.x(), vertex.y(), vertex.z()});
        }

        int width = umax - umin;
        int height = vmax - vmin;
        if (width <= 0 || height <= 0) {
            return;
        }

        double[] c00 = cornerByUv.get(new UvKey(umin, vmin));
        double[] c10 = cornerByUv.get(new UvKey(umax, vmin));
        double[] c01 = cornerByUv.get(new UvKey(umin, vmax));
        double[] c11 = cornerByUv.get(new UvKey(umax, vmax));
        if (c00 == null || c10 == null || c01 == null || c11 == null) {
            return;
        }

        boolean[] opaque = new boolean[width * height];
        for (int j = 0; j < height; j++) {
            int ty = vmin + j;
            if (ty < 0 || ty >= mask.height()) {
                continue;
            }
            for (int i = 0; i < width; i++) {
                int tx = umin + i;
                if (tx >= 0 && tx < mask.width()) {
                    opaque[j * width + i] = mask.opaqueAt(tx, ty);
                }
            }
        }

        // Horizontal boundary texel edges, merged into runs per boundary row.
        for (int r = 0; r <= height; r++) {
            int i = 0;
            while (i < width) {
                if (!isHorizontalBoundary(opaque, width, height, r, i)) {
                    i++;
                    continue;
                }
                int start = i;
                while (i < width && isHorizontalBoundary(opaque, width, height, r, i)) {
                    i++;
                }
                addMappedEdge(edges, umin + start, vmin + r, umin + i, vmin + r,
                        umin, umax, vmin, vmax, c00, c10, c01, c11);
            }
        }

        // Vertical boundary texel edges, merged into runs per boundary column.
        for (int c = 0; c <= width; c++) {
            int j = 0;
            while (j < height) {
                if (!isVerticalBoundary(opaque, width, height, c, j)) {
                    j++;
                    continue;
                }
                int start = j;
                while (j < height && isVerticalBoundary(opaque, width, height, c, j)) {
                    j++;
                }
                addMappedEdge(edges, umin + c, vmin + start, umin + c, vmin + j,
                        umin, umax, vmin, vmax, c00, c10, c01, c11);
            }
        }
    }

    private static boolean isHorizontalBoundary(boolean[] mask, int width, int height, int row, int column) {
        boolean above = row > 0 && mask[(row - 1) * width + column];
        boolean below = row < height && mask[row * width + column];
        return above != below;
    }

    private static boolean isVerticalBoundary(boolean[] mask, int width, int height, int column, int row) {
        boolean left = column > 0 && mask[row * width + column - 1];
        boolean right = column < width && mask[row * width + column];
        return left != right;
    }

    private static void addMappedEdge(
            Set<PixelEdge> edges,
            double u0,
            double v0,
            double u1,
            double v1,
            int umin,
            int umax,
            int vmin,
            int vmax,
            double[] c00,
            double[] c10,
            double[] c01,
            double[] c11) {
        double[] a = mapUv(u0, v0, umin, umax, vmin, vmax, c00, c10, c01, c11);
        double[] b = mapUv(u1, v1, umin, umax, vmin, vmax, c00, c10, c01, c11);
        edges.add(canonicalEdge(a[0], a[1], a[2], b[0], b[1], b[2]));
    }

    private static double[] mapUv(
            double u,
            double v,
            int umin,
            int umax,
            int vmin,
            int vmax,
            double[] c00,
            double[] c10,
            double[] c01,
            double[] c11) {
        double s = (u - umin) / (double) (umax - umin);
        double t = (v - vmin) / (double) (vmax - vmin);
        double w00 = (1.0 - s) * (1.0 - t);
        double w10 = s * (1.0 - t);
        double w01 = (1.0 - s) * t;
        double w11 = s * t;
        return new double[]{
                c00[0] * w00 + c10[0] * w10 + c01[0] * w01 + c11[0] * w11,
                c00[1] * w00 + c10[1] * w10 + c01[1] * w01 + c11[1] * w11,
                c00[2] * w00 + c10[2] * w10 + c01[2] * w01 + c11[2] * w11
        };
    }

    private static PixelEdge canonicalEdge(double ax, double ay, double az, double bx, double by, double bz) {
        int x0 = quantize(ax);
        int y0 = quantize(ay);
        int z0 = quantize(az);
        int x1 = quantize(bx);
        int y1 = quantize(by);
        int z1 = quantize(bz);
        if (comparePoints(x0, y0, z0, x1, y1, z1) > 0) {
            int tx = x0;
            int ty = y0;
            int tz = z0;
            x0 = x1;
            y0 = y1;
            z0 = z1;
            x1 = tx;
            y1 = ty;
            z1 = tz;
        }
        return new PixelEdge(x0, y0, z0, x1, y1, z1);
    }

    private static int comparePoints(int ax, int ay, int az, int bx, int by, int bz) {
        if (ax != bx) {
            return Integer.compare(ax, bx);
        }
        if (ay != by) {
            return Integer.compare(ay, by);
        }
        return Integer.compare(az, bz);
    }

    private static int quantize(double blockCoordinate) {
        return (int) Math.round(blockCoordinate * QUANT_SCALE);
    }

    private static float toBlocks(int quantized) {
        return (float) (quantized / QUANT_SCALE);
    }

    /**
     * Immutable, per-frame-reusable contour cache. Built once; extraction at a
     * new animation pose only transforms the cached local segments.
     */
    public static final class Snapshot {
        private final ModelPart root;
        private final IdentityHashMap<ModelPart.Cube, List<WireframeExtractor.Segment>> localByCube;
        private final int segmentCount;
        private final Map<String, Integer> countsByPart;

        private Snapshot(
                ModelPart root,
                IdentityHashMap<ModelPart.Cube, List<WireframeExtractor.Segment>> localByCube,
                int segmentCount,
                Map<String, Integer> countsByPart) {
            this.root = root;
            this.localByCube = localByCube;
            this.segmentCount = segmentCount;
            this.countsByPart = Collections.unmodifiableMap(new LinkedHashMap<>(countsByPart));
        }

        /** Total local contour segments (184 for the shipped Warden texture). */
        public int segmentCount() {
            return this.segmentCount;
        }

        /**
         * Per owning ModelPart name counts, using the last segment of the
         * visitor path. Immutable; parts with no contour segments are omitted.
         */
        public Map<String, Integer> countsByPart() {
            return this.countsByPart;
        }

        /** True if this snapshot was built from this exact root instance. */
        public boolean isFor(ModelPart root) {
            return this.root == root;
        }

        /** Convenience for {@link AlphaContourExtractor#extract(Snapshot, ModelPart)}. */
        public List<WireframeExtractor.Segment> extract(ModelPart root) {
            return AlphaContourExtractor.extract(this, root);
        }
    }

    private record UvKey(int u, int v) {
    }

    private record PixelEdge(int ax, int ay, int az, int bx, int by, int bz) {
    }

    private record PackedAlphaMask(int width, int height, boolean[] opaque) implements AlphaMask {
        @Override
        public boolean opaqueAt(int x, int y) {
            return x >= 0 && y >= 0 && x < this.width && y < this.height && this.opaque[y * this.width + x];
        }
    }
}
