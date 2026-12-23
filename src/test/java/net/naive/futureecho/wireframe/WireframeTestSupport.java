package net.naive.futureecho.wireframe;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;

/**
 * Headless fixtures for the R2 wireframe tests. These tests construct 1.21.1
 * ModelParts directly and do not bootstrap a Minecraft client.
 */
final class WireframeTestSupport {
    private WireframeTestSupport() {
    }

    static ModelPart singleBoxModel() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(
                "box",
                CubeListBuilder.create().texOffs(0, 0).addBox(0.0F, 0.0F, 0.0F, 16.0F, 16.0F, 16.0F),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 128, 128).bakeRoot();
    }

    static ModelPart zeroDepthBoxModel() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(
                "box",
                CubeListBuilder.create().texOffs(0, 0).addBox(0.0F, 0.0F, 0.0F, 16.0F, 16.0F, 0.0F),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, 128, 128).bakeRoot();
    }

    static ModelPart singleFaceModel(Direction direction, int textureWidth, int textureHeight) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(
                "face",
                CubeListBuilder.create()
                        .texOffs(0, 0)
                        .addBox(0.0F, 0.0F, 0.0F, 16.0F, 16.0F, 16.0F, Set.of(direction)),
                PartPose.ZERO);
        return LayerDefinition.create(mesh, textureWidth, textureHeight).bakeRoot();
    }

    static ModelPart twoChildBoxModel() {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(
                "first",
                CubeListBuilder.create().texOffs(0, 0).addBox(0.0F, 0.0F, 0.0F, 16.0F, 16.0F, 16.0F),
                PartPose.ZERO);
        root.addOrReplaceChild(
                "second",
                CubeListBuilder.create().texOffs(16, 0).addBox(0.0F, 0.0F, 0.0F, 16.0F, 16.0F, 16.0F),
                PartPose.offset(0.0F, 32.0F, 0.0F));
        return LayerDefinition.create(mesh, 128, 128).bakeRoot();
    }

    static ModelPart movedBoxModel(float yOffsetInModelPixels) {
        MeshDefinition mesh = new MeshDefinition();
        PartDefinition root = mesh.getRoot();
        root.addOrReplaceChild(
                "moved",
                CubeListBuilder.create().texOffs(0, 0).addBox(0.0F, 0.0F, 0.0F, 16.0F, 16.0F, 16.0F),
                PartPose.offset(0.0F, yOffsetInModelPixels, 0.0F));
        return LayerDefinition.create(mesh, 128, 128).bakeRoot();
    }

    static WireframeExtractor.Segment segment(float x0, float y0, float z0, float x1, float y1, float z1) {
        return new WireframeExtractor.Segment(x0, y0, z0, x1, y1, z1);
    }

    static final class RecordingConsumer implements VertexConsumer {
        record RecordedVertex(float x, float y, float z, int color, float nx, float ny, float nz) {
        }

        final List<RecordedVertex> vertices = new ArrayList<>();
        private float x;
        private float y;
        private float z;
        private int color;

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            this.x = x;
            this.y = y;
            this.z = z;
            return this;
        }

        @Override
        public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            this.color = net.minecraft.util.FastColor.ARGB32.color(alpha, red, green, blue);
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
            this.vertices.add(new RecordedVertex(this.x, this.y, this.z, this.color, normalX, normalY, normalZ));
            return this;
        }
    }

    static final class RecordingBufferSource implements MultiBufferSource {
        final List<RenderType> requested = new ArrayList<>();
        final Map<RenderType, RecordingConsumer> buffers = new IdentityHashMap<>();

        @Override
        public VertexConsumer getBuffer(RenderType renderType) {
            this.requested.add(renderType);
            return this.buffers.computeIfAbsent(renderType, ignored -> new RecordingConsumer());
        }
    }

}
