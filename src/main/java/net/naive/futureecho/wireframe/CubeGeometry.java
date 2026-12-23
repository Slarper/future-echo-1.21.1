package net.naive.futureecho.wireframe;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.model.geom.ModelPart;

/**
 * Reads the visible polygons of a model cube through the public rendering API.
 *
 * <p>In 1.21.1 {@code ModelPart.Cube#polygons} is private and both
 * {@code Polygon} and {@code Vertex} are package-private, so the 26.4 geometry
 * extractor cannot read them directly. {@link ModelPart.Cube#compile} is public
 * and is the exact path vanilla uses to submit those polygons. This class passes
 * it a recording {@link VertexConsumer}, which captures the same position and UV
 * stream without an access transformer or reflection.</p>
 *
 * <p>{@code Cube#compile} converts model-pixel positions to model blocks (it
 * divides by 16) and applies the supplied pose. The captured coordinates are
 * therefore model-root block coordinates when the part visitor pose is supplied,
 * or cube-local block coordinates when an identity pose is supplied. Every
 * polygon in 1.21.1 has four vertices, so the recorded stream is grouped in
 * groups of four.</p>
 */
final class CubeGeometry {
    /** 1.21.1 {@code ModelPart.Cube} creates exactly one four-vertex polygon per visible face. */
    static final int VERTICES_PER_FACE = 4;

    private CubeGeometry() {
    }

    /** One recorded polygon vertex in model block units with normalized texture coordinates. */
    record Vertex(float x, float y, float z, float u, float v) {
    }

    /** One recorded polygon. */
    record Face(Vertex[] vertices) {
        Face {
            Objects.requireNonNull(vertices, "vertices");
            if (vertices.length != VERTICES_PER_FACE) {
                throw new IllegalArgumentException(
                        "A 1.21.1 model polygon must have " + VERTICES_PER_FACE + " vertices, had " + vertices.length);
            }
        }
    }

    /**
     * Records the polygons {@code cube} would render under {@code pose}.
     *
     * @param cube the cube to read
     * @param pose the pose vanilla would apply, or an identity pose for cube-local coordinates
     * @return immutable faces in submission order
     */
    static List<Face> faces(ModelPart.Cube cube, PoseStack.Pose pose) {
        Objects.requireNonNull(cube, "cube");
        Objects.requireNonNull(pose, "pose");
        Recorder recorder = new Recorder();
        cube.compile(pose, recorder, 0, 0, 0);
        return recorder.faces();
    }

    /**
     * Records the 11-argument {@code addVertex} overload used by
     * {@code ModelPart.Cube#compile}. The other mutators are required by the
     * interface but are never used by that path.
     */
    private static final class Recorder implements VertexConsumer {
        private final List<Vertex> vertices = new ArrayList<>(24);

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            throw new UnsupportedOperationException("Cube#compile must use the full vertex overload");
        }

        @Override
        public void addVertex(
                float x,
                float y,
                float z,
                int color,
                float u,
                float v,
                int packedOverlay,
                int packedLight,
                float normalX,
                float normalY,
                float normalZ) {
            this.vertices.add(new Vertex(x, y, z, u, v));
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float normalX, float normalY, float normalZ) {
            return this;
        }

        List<Face> faces() {
            int faceCount = this.vertices.size() / VERTICES_PER_FACE;
            List<Face> result = new ArrayList<>(faceCount);
            for (int faceIndex = 0; faceIndex < faceCount; faceIndex++) {
                Vertex[] faceVertices = new Vertex[VERTICES_PER_FACE];
                for (int i = 0; i < VERTICES_PER_FACE; i++) {
                    faceVertices[i] = this.vertices.get(faceIndex * VERTICES_PER_FACE + i);
                }
                result.add(new Face(faceVertices));
            }
            return List.copyOf(result);
        }
    }
}
