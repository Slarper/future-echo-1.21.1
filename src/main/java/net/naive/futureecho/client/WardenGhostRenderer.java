package net.naive.futureecho.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.WardenModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.WardenRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.naive.futureecho.FutureEchoMod;
import net.naive.futureecho.client.animation.GhostWardenAnimations;
import net.naive.futureecho.client.animation.GhostWardenModel;
import net.naive.futureecho.client.animation.GhostWardenPose;
import net.naive.futureecho.client.animation.WardenAction;
import net.naive.futureecho.network.WardenForecastPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Client-side translucent Warden echo renderer for Minecraft 1.21.1.
 *
 * <p>1.21.1 has no {@code ExtractLevelRenderStateEvent}, {@code SubmitCustomGeometryEvent},
 * {@code LevelRenderState}, {@code CameraRenderState} or {@code ContextKey}. The whole render
 * pass therefore happens in one {@link RenderLevelStageEvent} listener at
 * {@link RenderLevelStageEvent.Stage#AFTER_TRANSLUCENT_BLOCKS}. The camera, frustum, partial
 * tick and camera view matrix all come from the event; no per-level render state is cached.</p>
 *
 * <p>At a RenderType-derived stage the level renderer dispatches the event with a {@code null}
 * pose stack, which the event constructor replaces with a fresh identity stack. Coordinates are
 * therefore made camera-relative explicitly: each ghost and label is translated by
 * {@code worldPosition - cameraPosition}. The shader model-view matrix already carries the
 * camera rotation (the same convention the vanilla entity pass uses), so the body is not rotated
 * by the camera. Only the label pre-rotates by the camera orientation to make it face the
 * viewer.</p>
 *
 * <p>The ghost body is submitted through the shared {@code renderBuffers().bufferSource()}; all
 * bodies are submitted first, then all labels, and the buffer source is flushed at the end of
 * the stage. The style seam is one-phase (extract + submit for the same ghost in the same
 * frame), because 1.21.1 has no deferred custom-geometry submit event.</p>
 *
 * <p>Each cached forecast is one ghost. The ghost's predicted pose is replayed over the cached
 * forecast timeline; the model is the entity-free {@code GhostWardenModel} from the animation
 * layer, with one {@code GhostWardenAnimations} instance per Warden UUID. The model is dedicated
 * to ghosts and never touches the live Warden renderer's model. Frames are anchored to the live
 * Warden's interpolated position, and the live entity is found by entity id with a UUID match
 * before anything is drawn.</p>
 *
 * <p>Ghosts bypass the vanilla entity culling pipeline, so this class performs its own frustum,
 * loaded-chunk and (via the cache) lifetime checks. The default wireframe style submits only
 * line contours; the translucent style submits the textured base model. Neither submits emissive
 * layers, shadow, entity name tag, fire, sound, particle or darkness.</p>
 *
 * <p>A depth-tested, camera-facing label ("POSSIBLE FUTURE · 3s PREVIEW") is available above each
 * drawn ghost's head, but it is off by default (2026-12-22 user decision); the client command
 * {@code /futureecho label on} restores it. When enabled it follows the body's fade factor, fades
 * out between 44 and 48 blocks and is not submitted beyond 48 blocks. It uses the normal
 * (depth-tested) text mode, never the see-through text mode, so walls occlude it like the body.</p>
 */
@EventBusSubscriber(modid = FutureEchoMod.MODID, value = Dist.CLIENT)
public final class WardenGhostRenderer {
    /** Hard render cap; the network layer also caps per-player forecasts. */
    public static final int MAX_GHOSTS = 4;

    private static final float FADE_IN_REAL_TICKS = 3.0F;
    private static final float FADE_OUT_REAL_TICKS = 4.0F;

    private static final float TINT_RED = 0.55F;
    private static final float TINT_GREEN = 0.85F;
    private static final float TINT_BLUE = 1.00F;

    private static final float LABEL_MAX_DISTANCE = 48.0F;
    private static final float LABEL_FADE_DISTANCE = 4.0F;
    private static final float LABEL_HEIGHT_OFFSET = 0.4F;
    private static final float LABEL_SCALE = 0.025F;
    private static final int LABEL_PRIMARY_RGB = 0xE6FFFB;
    private static final int LABEL_SECONDARY_RGB = 0x8FE3DC;
    private static final int LABEL_BACKGROUND_RGB = 0x062329;
    private static final float LABEL_BACKGROUND_ALPHA = 0.78F;

    /** Static component; only the uniform alpha changes per frame. */
    private static final Component GHOST_LABEL = Component.translatable("futureecho.ghost_label.primary")
            .withColor(LABEL_PRIMARY_RGB)
            .append(Component.literal(" · ").withColor(LABEL_SECONDARY_RGB))
            .append(Component.translatable("futureecho.ghost_label.preview")
                    .withColor(LABEL_SECONDARY_RGB));

    /** One action-state set per rendered Warden UUID. */
    private static final Map<UUID, GhostWardenAnimations> ANIMATIONS = new HashMap<>();

    /** Client-tick time of each ghost's last rendered action frame (for the two-tick latch). */
    private static final Map<UUID, Double> LAST_ACTION_TICKS = new HashMap<>();

    private static final Object MODEL_LOCK = new Object();

    /** Client tick clock; the render partial tick is added at render time. */
    private static long clientTicks;

    private static ClientLevel lastLevel;

    private static volatile GhostWardenModel ghostModel;

    private WardenGhostRenderer() {}

    @SubscribeEvent
    static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            return;
        }
        if (level != lastLevel) {
            clearGhostState();
            lastLevel = level;
        }
        if (!FutureEchoClientState.isEnabled()) {
            clearGhostState();
            return;
        }

        Collection<WardenForecastCache.Entry> entries = WardenForecastCache.entries();
        if (entries.isEmpty()) {
            clearGhostState();
            return;
        }

        GhostStyle style = FutureEchoClientState.styleMode().style();
        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(true);
        double nowClientTicks = (double) clientTicks + partialTick;

        List<Candidate> candidates = new ArrayList<>();
        for (WardenForecastCache.Entry entry : entries) {
            if (entry.payload().frames().isEmpty() || entry.isExpired(partialTick)) {
                continue;
            }

            Entity entity = level.getEntity(entry.entityId());
            if (!(entity instanceof Warden warden) || warden.isRemoved() || warden.isDeadOrDying()) {
                continue;
            }
            if (!entry.entityUuid().equals(warden.getUUID())) {
                // Entity-id reuse or a replaced live entity: never anchor a stale forecast to it.
                continue;
            }

            candidates.add(new Candidate(entry, warden, warden.distanceToSqr(cameraPos)));
        }

        if (candidates.isEmpty()) {
            clearGhostState();
            return;
        }

        // Up to four ghosts, nearest-to-camera first. The server normally caps forecasts already.
        candidates.sort(
                Comparator.comparingDouble((Candidate candidate) -> candidate.distanceSq())
                        .thenComparingInt(candidate -> candidate.entry().entityId()));

        PoseStack poseStack = event.getPoseStack();
        MultiBufferSource.BufferSource bufferSource = minecraft.renderBuffers().bufferSource();
        List<LabelDraw> labels = new ArrayList<>();
        Set<UUID> kept = new HashSet<>();
        @Nullable ResourceLocation texture = null;

        for (Candidate candidate : candidates) {
            if (kept.size() >= MAX_GHOSTS) {
                break;
            }

            WardenForecastCache.Entry entry = candidate.entry();
            UUID uuid = entry.entityUuid();
            if (kept.contains(uuid)) {
                continue;
            }

            FrameView frame = buildFrame(
                    entry,
                    candidate.warden(),
                    level,
                    event.getFrustum(),
                    partialTick);
            if (frame == null || frame.fade() <= 0.0F) {
                continue;
            }

            GhostWardenAnimations animations =
                    ANIMATIONS.computeIfAbsent(uuid, ignored -> new GhostWardenAnimations());

            WardenForecastPayload.Action action = frame.action();
            boolean bypassAction = GhostVisibility.bypassesOverlap(action);
            if (bypassAction) {
                LAST_ACTION_TICKS.put(uuid, nowClientTicks);
            }
            Double lastActionTicks = LAST_ACTION_TICKS.get(uuid);
            float elapsedSinceLastAction = bypassAction
                    ? 0.0F
                    : lastActionTicks == null
                            ? Float.POSITIVE_INFINITY
                            : (float) (nowClientTicks - lastActionTicks);
            float bodyAlpha = GhostVisibility.bodyAlpha(
                    action,
                    frame.rootDistance(),
                    frame.fade(),
                    style.overlapAlphaFloor(),
                    elapsedSinceLastAction);

            if (GhostVisibility.shouldDrawBody(bodyAlpha)) {
                if (texture == null) {
                    texture = resolveWardenTexture(candidate.warden());
                }
                if (texture != null) {
                    submitBody(
                            style,
                            frame,
                            animations,
                            texture,
                            bodyAlpha,
                            cameraPos,
                            poseStack,
                            bufferSource,
                            event.getModelViewMatrix());
                }
            }

            // The label is independent of the body/live-overlap guard; it is off by default and
            // gated by the client label toggle. Labels are drawn after all bodies.
            labels.add(new LabelDraw(frame));
            kept.add(uuid);
        }

        for (LabelDraw label : labels) {
            submitLabel(poseStack, bufferSource, label.frame(), cameraPos, camera);
        }

        // Drop animation state and action latches for forecasts that vanished, changed UUID, were
        // culled, or did not make the cap.
        ANIMATIONS.keySet().removeIf(uuid -> !kept.contains(uuid));
        LAST_ACTION_TICKS.keySet().removeIf(uuid -> !kept.contains(uuid));

        if (!kept.isEmpty()) {
            // Font, model and text-background submissions live in different render types; flush
            // the shared buffer source so every ghost and label of this frame is drawn.
            bufferSource.endBatch();
        }
    }

    private static void submitBody(
            GhostStyle style,
            FrameView frame,
            GhostWardenAnimations animations,
            ResourceLocation texture,
            float bodyAlpha,
            Vec3 cameraPos,
            PoseStack poseStack,
            MultiBufferSource.BufferSource bufferSource,
            org.joml.Matrix4f cameraView) {
        GhostWardenModel model = ghostModel();
        model.setupAnim(frame.pose(), animations);

        int argb = FastColor.ARGB32.colorFromFloat(bodyAlpha, TINT_RED, TINT_GREEN, TINT_BLUE);
        poseStack.pushPose();
        try {
            poseStack.translate(
                    frame.x() - cameraPos.x,
                    frame.y() - cameraPos.y,
                    frame.z() - cameraPos.z);
            applyLivingTransform(poseStack, frame.bodyRot(), frame.scale());
            Object frameData = style.extract(new GhostStyle.ExtractContext(model, texture));
            style.submit(
                    new GhostStyle.Context(
                            poseStack,
                            bufferSource,
                            model,
                            texture,
                            argb,
                            LightTexture.FULL_BRIGHT,
                            cameraView),
                    frameData);
        } finally {
            // A balanced pose stack is required: the level renderer checks it after the stage.
            poseStack.popPose();
        }
    }

    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Post event) {
        clientTicks++;
    }

    @SubscribeEvent
    static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        clearGhostState();
        lastLevel = null;
    }

    private static void clearGhostState() {
        ANIMATIONS.clear();
        LAST_ACTION_TICKS.clear();
    }

    private static GhostWardenModel ghostModel() {
        GhostWardenModel current = ghostModel;
        if (current != null) {
            return current;
        }
        synchronized (MODEL_LOCK) {
            current = ghostModel;
            if (current == null) {
                // The Warden geometry is static and not resource-pack driven, so it can be baked
                // without an AddLayers listener. The model is still dedicated to ghosts and never
                // shared with the live Warden renderer.
                current = new GhostWardenModel(WardenModel.createBodyLayer().bakeRoot());
                ghostModel = current;
            }
            return current;
        }
    }

    private static @Nullable ResourceLocation resolveWardenTexture(Warden warden) {
        EntityRenderer<? super Warden> renderer = Minecraft.getInstance()
                .getEntityRenderDispatcher()
                .getRenderer(warden);
        return renderer instanceof WardenRenderer wardenRenderer
                ? wardenRenderer.getTextureLocation(warden)
                : null;
    }

    /**
     * Builds the ghost's frame view for this render frame.
     *
     * @return the frame, or {@code null} when the ghost is culled/invalid and should not be
     *         submitted even for its label
     */
    private static @Nullable FrameView buildFrame(
            WardenForecastCache.Entry entry,
            Warden warden,
            ClientLevel level,
            Frustum frustum,
            float partialTick) {
        WardenForecastPayload payload = entry.payload();
        List<WardenForecastPayload.Frame> frames = payload.frames();
        if (frames.isEmpty()) {
            return null;
        }

        // The cache owns the accelerated timeline (three forecast ticks per real tick). The
        // frame index is clamped to the last frame by Entry.futureTicks(partialTick).
        float futureTicks = entry.futureTicks(partialTick);
        int lastFrame = frames.size() - 1;
        int frameA = Mth.floor(futureTicks);
        if (frameA < 0) {
            frameA = 0;
        } else if (frameA > lastFrame) {
            frameA = lastFrame;
        }
        int frameB = Math.min(frameA + 1, lastFrame);
        float blend = frameA == lastFrame ? 0.0F : futureTicks - frameA;

        WardenForecastPayload.Frame a = frames.get(frameA);
        WardenForecastPayload.Frame b = frames.get(frameB);
        WardenForecastPayload.Frame base = frames.get(0);

        float fade = fadeFactor(entry, partialTick);

        // Relative frame offsets, rebased on frame 0 and applied to the live Warden anchor.
        double dx = Mth.lerp(blend, a.dx(), b.dx()) - base.dx();
        double dy = Mth.lerp(blend, a.dy(), b.dy()) - base.dy();
        double dz = Mth.lerp(blend, a.dz(), b.dz()) - base.dz();

        Vec3 anchor = warden.getPosition(partialTick);
        double ghostX = anchor.x + dx;
        double ghostY = anchor.y + dy;
        double ghostZ = anchor.z + dz;

        // The custom submission bypasses vanilla camera/entity culling; use the event frustum.
        AABB cullBox = warden.getBoundingBox().move(dx, dy, dz).inflate(0.75);
        if (!frustum.isVisible(cullBox)) {
            return null;
        }

        // Do not draw a future sample inside an unloaded chunk.
        BlockPos feetPos = BlockPos.containing(ghostX, ghostY, ghostZ);
        if (!level.hasChunk(
                SectionPos.blockToSectionCoord(feetPos.getX()),
                SectionPos.blockToSectionCoord(feetPos.getZ()))) {
            return null;
        }

        float rootDistance = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        WardenForecastPayload.Action frameAction =
                GhostVisibility.actionForVisibility(a.action(), b.action());

        float bodyYaw = Mth.rotLerp(blend, a.bodyYaw(), b.bodyYaw());
        float headYaw = Mth.rotLerp(blend, a.headYaw(), b.headYaw());
        float actionElapsed = a.action() == b.action()
                ? Mth.lerp(blend, (float) a.actionElapsed(), (float) b.actionElapsed())
                : (float) a.actionElapsed();

        GhostWardenPose pose = GhostWardenPose.builder()
                .ageInTicks(payload.entityAge() + futureTicks)
                .limbSwing(Mth.lerp(blend, a.walkPosition(), b.walkPosition()))
                .limbSwingAmount(Mth.lerp(blend, a.walkSpeed(), b.walkSpeed()))
                // WardenModel animates the head relative to the body.
                .headYaw(Mth.wrapDegrees(headYaw - bodyYaw))
                .headPitch(Mth.lerp(blend, a.headPitch(), b.headPitch()))
                .tendrilAnimation(0.0F)
                .action(toWardenAction(a.action()))
                .actionElapsedTicks(actionElapsed)
                .build();

        return new FrameView(
                ghostX,
                ghostY,
                ghostZ,
                bodyYaw,
                warden.getScale(),
                warden.getBbHeight(),
                fade,
                rootDistance,
                frameAction,
                pose);
    }

    /** Body fade factor F; the label intentionally follows F, not the body's base alpha. */
    private static float fadeFactor(WardenForecastCache.Entry entry, float partialTick) {
        float age = entry.realAgeTicks(partialTick);
        float remaining = entry.remainingRealTicks(partialTick);
        return Math.clamp(age / FADE_IN_REAL_TICKS, 0.0F, 1.0F)
                * Math.clamp(remaining / FADE_OUT_REAL_TICKS, 0.0F, 1.0F);
    }

    /**
     * Submits a camera-facing, depth-tested label above the ghost when labels are enabled. The
     * text is in the normal world text mode (not see-through), so walls occlude it. Only the
     * label's alpha changes per frame; its styled component is static. The label fades out over
     * the last four blocks before its 48-block cutoff.
     */
    private static void submitLabel(
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            FrameView frame,
            Vec3 cameraPos,
            Camera camera) {
        if (!FutureEchoClientState.labelsEnabled()) {
            return;
        }

        double labelY = frame.y() + frame.boundingBoxHeight() + LABEL_HEIGHT_OFFSET;
        double distanceSq = cameraPos.distanceToSqr(frame.x(), labelY, frame.z());
        float distanceFade = labelDistanceFade(distanceSq);
        float opacity = GhostVisibility.labelOpacity(true, frame.fade(), distanceFade);
        if (opacity <= 0.01F) {
            return;
        }

        int textColor = FastColor.ARGB32.color(Math.round(255.0F * opacity), 0xFFFFFF);
        int backgroundColor = FastColor.ARGB32.color(
                Math.round(LABEL_BACKGROUND_ALPHA * 255.0F * opacity),
                LABEL_BACKGROUND_RGB);

        Font font = Minecraft.getInstance().font;
        float x = -(font.width(GHOST_LABEL) / 2.0F);
        poseStack.pushPose();
        try {
            poseStack.translate(
                    frame.x() - cameraPos.x,
                    labelY - cameraPos.y,
                    frame.z() - cameraPos.z);
            poseStack.mulPose(camera.rotation());
            poseStack.scale(LABEL_SCALE, -LABEL_SCALE, LABEL_SCALE);
            font.drawInBatch(
                    GHOST_LABEL.getVisualOrderText(),
                    x,
                    0.0F,
                    textColor,
                    true,
                    poseStack.last().pose(),
                    bufferSource,
                    Font.DisplayMode.NORMAL,
                    backgroundColor,
                    LightTexture.FULL_BRIGHT);
        } finally {
            poseStack.popPose();
        }
    }

    /**
     * The normal label distance fade. Returns zero at or beyond the 48-block cutoff and one at or
     * inside 44 blocks. Package-private so the pure label math can be unit tested headlessly.
     */
    static float labelDistanceFade(double distanceSq) {
        float max = LABEL_MAX_DISTANCE * LABEL_MAX_DISTANCE;
        if (distanceSq >= (double) max) {
            return 0.0F;
        }
        return (float) Math.clamp(
                (LABEL_MAX_DISTANCE - Math.sqrt(Math.max(0.0D, distanceSq))) / LABEL_FADE_DISTANCE,
                0.0D,
                1.0D);
    }

    /** Maps the transport action to the transport-independent animation action. */
    static WardenAction toWardenAction(@Nullable WardenForecastPayload.Action action) {
        if (action == null) {
            return WardenAction.NONE;
        }
        return switch (action) {
            case NONE -> WardenAction.NONE;
            case ROAR -> WardenAction.ROAR;
            case SNIFF -> WardenAction.SNIFF;
            case EMERGE -> WardenAction.EMERGE;
            case DIG -> WardenAction.DIG;
            case MELEE -> WardenAction.MELEE;
            case SONIC_BOOM -> WardenAction.SONIC_BOOM;
        };
    }

    /**
     * The LivingEntityRenderer transform for a living, non-sleeping, non-dying Warden. The ghost
     * pose has no sleeping/death/spin/upside-down states, so those branches are not needed.
     */
    private static void applyLivingTransform(PoseStack poseStack, float bodyRot, float scale) {
        poseStack.scale(scale, scale, scale);
        poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - bodyRot));
        poseStack.scale(-1.0F, -1.0F, 1.0F);
        poseStack.translate(0.0F, -1.501F, 0.0F);
    }

    private record FrameView(
            double x,
            double y,
            double z,
            float bodyRot,
            float scale,
            float boundingBoxHeight,
            float fade,
            float rootDistance,
            @Nullable WardenForecastPayload.Action action,
            GhostWardenPose pose) {}

    private record LabelDraw(FrameView frame) {}

    private record Candidate(WardenForecastCache.Entry entry, Warden warden, double distanceSq) {}
}
