package net.naive.futureecho.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.VarLong;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.naive.futureecho.network.WardenForecastPayload.Action;
import net.naive.futureecho.network.WardenForecastPayload.Frame;
import org.junit.jupiter.api.Test;

/**
 * Headless codec tests. No game bootstrap is needed: the payload codec only uses enum, UUID,
 * Vec3, and primitive codecs, and the buffer is wrapped with {@link RegistryAccess#EMPTY}.
 *
 * <p>MC 1.21.1's {@code StreamCodec.composite} only supports up to six components, so the payload
 * (seven fields) and frame (eleven fields) codecs are hand-written. These tests lock down the
 * 26.4 wire layout, including the hand-written header, frame, and frame-count handling.</p>
 */
class WardenForecastPayloadCodecTest {
    private static final UUID UUID_A = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
    private static final Vec3 ORIGIN = new Vec3(12.25D, 64.5D, -3.75D);

    @Test
    void roundTripPreservesHeaderUuidAndAllFrames() {
        WardenForecastPayload original = payload(123, UUID_A, frames(61));

        RegistryFriendlyByteBuf buffer = buffer();
        try {
            WardenForecastPayload.STREAM_CODEC.encode(buffer, original);
            WardenForecastPayload decoded = WardenForecastPayload.STREAM_CODEC.decode(buffer);

            assertEquals(original.entityId(), decoded.entityId());
            assertEquals(original.entityUuid(), decoded.entityUuid());
            assertEquals(original.serverTick(), decoded.serverTick());
            assertEquals(original.entityAge(), decoded.entityAge());
            assertEquals(original.seed(), decoded.seed());
            assertEquals(original.origin(), decoded.origin());
            assertEquals(original.frames(), decoded.frames());
            assertEquals(original, decoded);
            assertEquals(0, buffer.readableBytes(), "payload codec must consume exactly its bytes");
        } finally {
            buffer.release();
        }
    }

    @Test
    void roundTripPreservesEmptyFrameList() {
        WardenForecastPayload original = payload(7, UUID_A, List.of());

        RegistryFriendlyByteBuf buffer = buffer();
        try {
            WardenForecastPayload.STREAM_CODEC.encode(buffer, original);
            WardenForecastPayload decoded = WardenForecastPayload.STREAM_CODEC.decode(buffer);

            assertEquals(original.entityId(), decoded.entityId());
            assertEquals(original.entityUuid(), decoded.entityUuid());
            assertTrue(decoded.frames().isEmpty());
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    @Test
    void acceptsAndRoundTripsMaximumFrameCount() {
        WardenForecastPayload original = payload(9, UUID_A, frames(WardenForecastPayload.MAX_FRAMES));

        RegistryFriendlyByteBuf buffer = buffer();
        try {
            WardenForecastPayload.STREAM_CODEC.encode(buffer, original);
            WardenForecastPayload decoded = WardenForecastPayload.STREAM_CODEC.decode(buffer);

            assertEquals(WardenForecastPayload.MAX_FRAMES, decoded.frames().size());
            assertEquals(original, decoded);
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    @Test
    void rejectsNegativeFrameCountBeforeBuildingList() {
        RegistryFriendlyByteBuf buffer = buffer();
        try {
            VarInt.write(buffer, -1);
            DecoderException exception = assertThrows(
                    DecoderException.class,
                    () -> WardenForecastPayload.FRAMES_CODEC.decode(buffer));
            assertTrue(exception.getMessage().contains("-1"));
        } finally {
            buffer.release();
        }
    }

    @Test
    void rejectsFrameCountAboveMaximumBeforeBuildingList() {
        RegistryFriendlyByteBuf buffer = buffer();
        try {
            VarInt.write(buffer, WardenForecastPayload.MAX_FRAMES + 1);
            DecoderException exception = assertThrows(
                    DecoderException.class,
                    () -> WardenForecastPayload.FRAMES_CODEC.decode(buffer));
            assertTrue(exception.getMessage().contains(Integer.toString(WardenForecastPayload.MAX_FRAMES + 1)));
        } finally {
            buffer.release();
        }
    }

    @Test
    void rejectsHugeFrameCountWithoutTryingToAllocateIt() {
        RegistryFriendlyByteBuf buffer = buffer();
        try {
            VarInt.write(buffer, Integer.MAX_VALUE);
            assertThrows(
                    DecoderException.class,
                    () -> WardenForecastPayload.FRAMES_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    void rejectsOversizedFrameListOnEncode() {
        RegistryFriendlyByteBuf buffer = buffer();
        try {
            EncoderException exception = assertThrows(
                    EncoderException.class,
                    () -> WardenForecastPayload.FRAMES_CODEC.encode(
                            buffer, frames(WardenForecastPayload.MAX_FRAMES + 1)));
            assertTrue(exception.getMessage().contains(Integer.toString(WardenForecastPayload.MAX_FRAMES + 1)));
        } finally {
            buffer.release();
        }
    }

    @Test
    void typeIdKeepsTheNamespacedChannel() {
        assertEquals("futureecho:warden_forecast", WardenForecastPayload.TYPE.id().toString());
    }

    @Test
    void actionCodecUsesOrdinalVarIntsWithNoneFallback() {
        RegistryFriendlyByteBuf buffer = buffer();
        try {
            for (Action action : Action.values()) {
                buffer.clear();
                Action.STREAM_CODEC.encode(buffer, action);
                assertEquals(action, Action.STREAM_CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            }

            // The id on the wire is the VarInt ordinal (continuous id map).
            buffer.clear();
            Action.STREAM_CODEC.encode(buffer, Action.SONIC_BOOM);
            assertEquals(Action.SONIC_BOOM.ordinal(), VarInt.read(buffer));
            assertEquals(0, buffer.readableBytes());

            // A remote sender can put any id on the wire; 26.4's enum codec used
            // OutOfBoundsStrategy.ZERO, so unknown ids must decode to NONE, not throw.
            buffer.clear();
            VarInt.write(buffer, Action.values().length + 5);
            assertEquals(Action.NONE, Action.STREAM_CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    /**
     * Encodes the smallest legal payload and reads every field back in wire order. This locks the
     * 26.4 layout (which the hand-written codecs must preserve): VarInt entityId, 16-byte UUID,
     * VarLong serverTick, VarInt entityAge, Long seed, three origin doubles, VarInt frame count,
     * then per frame eight floats, the Pose id, the Action ordinal, and VarInt actionElapsed.
     */
    @Test
    void encodedWireLayoutMatchesThe26Layout() {
        WardenForecastPayload original = new WardenForecastPayload(
                1,
                UUID_A,
                0L,
                0,
                0L,
                Vec3.ZERO,
                List.of(new Frame(
                        0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F,
                        Pose.STANDING, Action.NONE, 0)));

        RegistryFriendlyByteBuf buffer = buffer();
        try {
            WardenForecastPayload.STREAM_CODEC.encode(buffer, original);

            assertEquals(1, VarInt.read(buffer), "entityId");
            assertEquals(UUID_A, UUIDUtil.STREAM_CODEC.decode(buffer), "entityUuid");
            assertEquals(0L, VarLong.read(buffer), "serverTick");
            assertEquals(0, VarInt.read(buffer), "entityAge");
            assertEquals(0L, buffer.readLong(), "seed");
            assertEquals(0.0D, buffer.readDouble(), "origin.x");
            assertEquals(0.0D, buffer.readDouble(), "origin.y");
            assertEquals(0.0D, buffer.readDouble(), "origin.z");
            assertEquals(1, VarInt.read(buffer), "frame count");

            for (int i = 0; i < 8; i++) {
                assertEquals(0.0F, buffer.readFloat(), "frame float " + i);
            }
            assertEquals(Pose.STANDING.id(), VarInt.read(buffer), "frame pose id");
            assertEquals(Action.NONE.ordinal(), VarInt.read(buffer), "frame action ordinal");
            assertEquals(0, VarInt.read(buffer), "frame actionElapsed");
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
    }

    private static WardenForecastPayload payload(int entityId, UUID uuid, List<Frame> frames) {
        return new WardenForecastPayload(
                entityId,
                uuid,
                1_234_567_890L,
                456,
                -9_876_543_210L,
                ORIGIN,
                frames);
    }

    private static List<Frame> frames(int count) {
        List<Frame> frames = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            frames.add(new Frame(
                    i * 0.125F,
                    -i * 0.25F,
                    i * 0.0625F,
                    i * 5.0F,
                    -i * 3.0F,
                    i * 0.5F,
                    i * 0.01F,
                    i * 0.5F,
                    Pose.values()[i % Pose.values().length],
                    Action.values()[i % Action.values().length],
                    i * 2));
        }
        return frames;
    }

    private static RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(),
                RegistryAccess.EMPTY,
                ConnectionType.NEOFORGE);
    }
}
