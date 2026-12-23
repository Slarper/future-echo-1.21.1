package net.naive.futureecho.network;

import io.netty.buffer.ByteBuf;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.ByIdMap;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import net.naive.futureecho.FutureEchoMod;

/**
 * A compact, self-contained forecast for one Warden.
 *
 * <p>Frame {@code i} is the predicted Warden state at {@code serverTick + i}. The origin is the
 * Warden position at frame 0; each frame stores an offset from that origin. The client's playback
 * is deliberately accelerated: 60 forecast ticks are played in 20 real ticks (3x).</p>
 *
 * <p>The Warden UUID is carried in addition to the entity id. Entity ids are local to one client
 * level and can be reused after an entity dies, so the client verifies the live entity UUID before
 * using the forecast.</p>
 *
 * <p>MC 1.21.1 note: {@code StreamCodec.composite} only supports up to six components, so both the
 * payload (seven fields) and the frame (eleven fields) codecs are written by hand. The encoded
 * wire layout is unchanged from the 26.4 version.</p>
 */
public record WardenForecastPayload(
        int entityId,
        UUID entityUuid,
        long serverTick,
        int entityAge,
        long seed,
        Vec3 origin,
        List<Frame> frames) implements CustomPacketPayload {

    /** Action semantics for the Warden animation states. */
    public enum Action {
        NONE, ROAR, SNIFF, EMERGE, DIG, MELEE, SONIC_BOOM;

        /**
         * VarInt ordinal, matching 26.4 {@code ByteBufCodecs.enumCodec(Action.class, Action::ordinal)}:
         * the same continuous id map with {@code OutOfBoundsStrategy.ZERO}, so an unknown id decodes
         * to {@link #NONE}.
         */
        public static final StreamCodec<ByteBuf, Action> STREAM_CODEC =
                ByteBufCodecs.idMapper(
                        ByIdMap.continuous(Action::ordinal, Action.values(), ByIdMap.OutOfBoundsStrategy.ZERO),
                        Action::ordinal);
    }

    /**
     * One forecast frame.
     *
     * @param dx          x offset from the payload origin
     * @param dy          y offset from the payload origin
     * @param dz          z offset from the payload origin
     * @param bodyYaw     predicted LivingEntity body yaw
     * @param headYaw     predicted LivingEntity head yaw
     * @param headPitch   predicted head pitch
     * @param walkSpeed   predicted WalkAnimationState speed
     * @param walkPosition predicted WalkAnimationState position
     * @param pose        predicted synchronized pose
     * @param action      predicted action, used to select the warden animation state
     * @param actionElapsed ticks elapsed since {@code action} started
     */
    public record Frame(
            float dx,
            float dy,
            float dz,
            float bodyYaw,
            float headYaw,
            float headPitch,
            float walkSpeed,
            float walkPosition,
            Pose pose,
            Action action,
            int actionElapsed) {}

    /** Hard cap on the number of frames in one payload and in one client cache entry. */
    public static final int MAX_FRAMES = 80;

    public static final Type<WardenForecastPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(FutureEchoMod.MODID, "warden_forecast"));

    /**
     * Vec3 codec. 1.21.1 has no {@code Vec3.STREAM_CODEC}; 26.4 encodes three raw doubles, so this
     * uses the same wire format.
     */
    private static final StreamCodec<ByteBuf, Vec3> VEC3_CODEC = new StreamCodec<>() {
        @Override
        public Vec3 decode(ByteBuf input) {
            return new Vec3(input.readDouble(), input.readDouble(), input.readDouble());
        }

        @Override
        public void encode(ByteBuf output, Vec3 value) {
            output.writeDouble(value.x);
            output.writeDouble(value.y);
            output.writeDouble(value.z);
        }
    };

    /** Hand-written because the 11-field composite exceeds 1.21.1's six-component limit. */
    public static final StreamCodec<RegistryFriendlyByteBuf, Frame> FRAME_CODEC =
            new StreamCodec<>() {
                @Override
                public Frame decode(RegistryFriendlyByteBuf input) {
                    return new Frame(
                            ByteBufCodecs.FLOAT.decode(input),
                            ByteBufCodecs.FLOAT.decode(input),
                            ByteBufCodecs.FLOAT.decode(input),
                            ByteBufCodecs.FLOAT.decode(input),
                            ByteBufCodecs.FLOAT.decode(input),
                            ByteBufCodecs.FLOAT.decode(input),
                            ByteBufCodecs.FLOAT.decode(input),
                            ByteBufCodecs.FLOAT.decode(input),
                            Pose.STREAM_CODEC.decode(input),
                            Action.STREAM_CODEC.decode(input),
                            ByteBufCodecs.VAR_INT.decode(input));
                }

                @Override
                public void encode(RegistryFriendlyByteBuf output, Frame frame) {
                    ByteBufCodecs.FLOAT.encode(output, frame.dx());
                    ByteBufCodecs.FLOAT.encode(output, frame.dy());
                    ByteBufCodecs.FLOAT.encode(output, frame.dz());
                    ByteBufCodecs.FLOAT.encode(output, frame.bodyYaw());
                    ByteBufCodecs.FLOAT.encode(output, frame.headYaw());
                    ByteBufCodecs.FLOAT.encode(output, frame.headPitch());
                    ByteBufCodecs.FLOAT.encode(output, frame.walkSpeed());
                    ByteBufCodecs.FLOAT.encode(output, frame.walkPosition());
                    Pose.STREAM_CODEC.encode(output, frame.pose());
                    Action.STREAM_CODEC.encode(output, frame.action());
                    ByteBufCodecs.VAR_INT.encode(output, frame.actionElapsed());
                }
            };

    /**
     * Frame list codec. The wire format is identical to {@code ByteBufCodecs.list(MAX_FRAMES)}
     * (VarInt count followed by that many frames), but the count is validated before the list is
     * allocated. 1.21.1's {@code ByteBufCodecs.readCount} only rejects positive counts above the
     * maximum; it does not reject negative counts.
     */
    public static final StreamCodec<RegistryFriendlyByteBuf, List<Frame>> FRAMES_CODEC =
            new StreamCodec<>() {
                @Override
                public List<Frame> decode(RegistryFriendlyByteBuf input) {
                    int count = VarInt.read(input);
                    if (count < 0 || count > MAX_FRAMES) {
                        throw new DecoderException("Invalid WardenForecast frame count: " + count);
                    }

                    List<Frame> frames = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        frames.add(FRAME_CODEC.decode(input));
                    }
                    return frames;
                }

                @Override
                public void encode(RegistryFriendlyByteBuf output, List<Frame> value) {
                    if (value.size() > MAX_FRAMES) {
                        throw new EncoderException("Too many WardenForecast frames: " + value.size());
                    }

                    VarInt.write(output, value.size());
                    for (Frame frame : value) {
                        FRAME_CODEC.encode(output, frame);
                    }
                }
            };

    /**
     * Wire layout:
     * <pre>
     * entityId      VarInt
     * entityUuid    UUID (UUIDUtil.STREAM_CODEC, 16 bytes)
     * serverTick    VarLong
     * entityAge     VarInt
     * seed          Long
     * origin        Vec3 (three doubles)
     * frames        VarInt count + Frame[] (count <= MAX_FRAMES)
     * </pre>
     *
     * <p>Hand-written because the seven-field composite exceeds 1.21.1's six-component limit.</p>
     */
    public static final StreamCodec<RegistryFriendlyByteBuf, WardenForecastPayload> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public WardenForecastPayload decode(RegistryFriendlyByteBuf input) {
                    int entityId = ByteBufCodecs.VAR_INT.decode(input);
                    UUID entityUuid = UUIDUtil.STREAM_CODEC.decode(input);
                    long serverTick = ByteBufCodecs.VAR_LONG.decode(input);
                    int entityAge = ByteBufCodecs.VAR_INT.decode(input);
                    // 1.21.1 has no ByteBufCodecs.LONG; 26.4's LONG codec is a raw 8-byte long.
                    long seed = input.readLong();
                    Vec3 origin = VEC3_CODEC.decode(input);
                    List<Frame> frames = FRAMES_CODEC.decode(input);
                    return new WardenForecastPayload(
                            entityId,
                            entityUuid,
                            serverTick,
                            entityAge,
                            seed,
                            origin,
                            frames);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf output, WardenForecastPayload value) {
                    ByteBufCodecs.VAR_INT.encode(output, value.entityId());
                    UUIDUtil.STREAM_CODEC.encode(output, value.entityUuid());
                    ByteBufCodecs.VAR_LONG.encode(output, value.serverTick());
                    ByteBufCodecs.VAR_INT.encode(output, value.entityAge());
                    output.writeLong(value.seed());
                    VEC3_CODEC.encode(output, value.origin());
                    FRAMES_CODEC.encode(output, value.frames());
                }
            };

    public WardenForecastPayload {
        frames = List.copyOf(frames);
    }

    @Override
    public Type<WardenForecastPayload> type() {
        return TYPE;
    }
}
