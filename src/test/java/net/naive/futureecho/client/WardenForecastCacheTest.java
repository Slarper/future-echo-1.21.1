package net.naive.futureecho.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import net.naive.futureecho.network.WardenForecastPayload;
import net.naive.futureecho.network.WardenForecastPayload.Action;
import net.naive.futureecho.network.WardenForecastPayload.Frame;
import org.junit.jupiter.api.Test;

/**
 * Tests the cache's pure validation and timing helpers without bootstrapping Minecraft.
 *
 * <p>{@code accept}/{@code tick} need a live client level, but {@code isValid} is a pure static
 * method and {@link WardenForecastCache.Entry} timing only depends on its payload plus the real
 * age. Both are reached through reflection so production code does not need test-only hooks.</p>
 */
class WardenForecastCacheTest {
    private static final UUID UUID_A = UUID.fromString("01234567-89ab-cdef-0123-456789abcdef");
    private static final Vec3 ORIGIN = new Vec3(1.5D, 64.0D, -2.5D);

    private static final Method IS_VALID;
    private static final Constructor<WardenForecastCache.Entry> ENTRY_CONSTRUCTOR;
    private static final Field REAL_AGE_TICKS;

    static {
        try {
            IS_VALID = WardenForecastCache.class.getDeclaredMethod("isValid", WardenForecastPayload.class);
            IS_VALID.setAccessible(true);

            ENTRY_CONSTRUCTOR = WardenForecastCache.Entry.class.getDeclaredConstructor(WardenForecastPayload.class);
            ENTRY_CONSTRUCTOR.setAccessible(true);

            REAL_AGE_TICKS = WardenForecastCache.Entry.class.getDeclaredField("realAgeTicks");
            REAL_AGE_TICKS.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Test
    void acceptsValidPayload() throws Exception {
        assertTrue(isValid(payload(7, 61)));
    }

    @Test
    void enforcesV1FrameCountContract() throws Exception {
        assertTrue(isValid(payload(7, WardenForecastCache.V1_FRAME_COUNT)));
        assertFalse(isValid(payload(7, WardenForecastCache.V1_FRAME_COUNT - 1)));
        assertFalse(isValid(payload(7, WardenForecastCache.V1_FRAME_COUNT + 1)));
        assertFalse(isValid(payload(7, WardenForecastCache.MAX_FRAMES)));
        assertFalse(isValid(payload(7, WardenForecastCache.MAX_FRAMES + 1)));
    }

    @Test
    void requiresFrameZeroToBeTheOrigin() throws Exception {
        for (int axis = 0; axis < 3; axis++) {
            List<Frame> frames = new ArrayList<>(validFrames(61));
            Frame first = frames.get(0);
            float[] values = {
                    first.dx(), first.dy(), first.dz(),
                    first.bodyYaw(), first.headYaw(), first.headPitch(),
                    first.walkSpeed(), first.walkPosition()
            };
            values[axis] = 0.125F;
            frames.set(0, frame(values, first.pose(), first.action(), first.actionElapsed()));

            WardenForecastPayload payload = new WardenForecastPayload(
                    7, UUID_A, 100L, 20, 1L, ORIGIN, frames);
            assertFalse(isValid(payload), "nonzero frame-0 offset on axis " + axis);
        }

        List<Frame> frames = validFrames(61);
        assertTrue(isValid(new WardenForecastPayload(
                7, UUID_A, 100L, 20, 1L, ORIGIN, frames)));
    }

    @Test
    void rejectsInvalidEntityIdentity() throws Exception {
        assertFalse(isValid(new WardenForecastPayload(
                0, UUID_A, 100L, 20, 1L, ORIGIN, validFrames(61))));
        assertFalse(isValid(new WardenForecastPayload(
                -1, UUID_A, 100L, 20, 1L, ORIGIN, validFrames(61))));
        assertFalse(isValid(new WardenForecastPayload(
                7, null, 100L, 20, 1L, ORIGIN, validFrames(61))));
    }

    @Test
    void rejectsNonFiniteOrigin() throws Exception {
        assertFalse(isValid(payloadWithOrigin(new Vec3(Double.NaN, 64.0D, 0.0D))));
        assertFalse(isValid(payloadWithOrigin(new Vec3(0.0D, Double.POSITIVE_INFINITY, 0.0D))));
        assertFalse(isValid(payloadWithOrigin(new Vec3(0.0D, 64.0D, Double.NEGATIVE_INFINITY))));
    }

    @Test
    void rejectsNullOrigin() throws Exception {
        assertFalse(isValid(new WardenForecastPayload(
                7, UUID_A, 100L, 20, 1L, null, validFrames(61))));
    }

    @Test
    void rejectsNonFiniteValuesInEveryFrameFloat() throws Exception {
        float[] base = {0.5F, -0.5F, 0.25F, 10.0F, -20.0F, 30.0F, 0.2F, 1.5F};
        float[] badValues = {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};

        for (int field = 0; field < base.length; field++) {
            for (float bad : badValues) {
                float[] values = base.clone();
                values[field] = bad;
                WardenForecastPayload payload = payloadWithFrameAt(1, frame(values, Pose.STANDING, Action.NONE, 0));
                assertFalse(isValid(payload), "float field " + field + " with " + bad);
            }
        }
    }

    @Test
    void enforcesFrameOffsetBound() throws Exception {
        assertTrue(isValid(payloadWithFrameAt(1, frame(new float[]{256.0F, -256.0F, 256.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F},
                Pose.STANDING, Action.NONE, 0))));
        assertTrue(isValid(payloadWithFrameAt(1, frame(new float[]{-256.0F, 256.0F, -256.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F},
                Pose.STANDING, Action.NONE, 0))));

        for (int axis = 0; axis < 3; axis++) {
            float[] values = new float[8];
            values[axis] = Math.nextUp(WardenForecastCache.MAX_FRAME_OFFSET);
            assertFalse(isValid(payloadWithFrameAt(1, frame(values, Pose.STANDING, Action.NONE, 0))));

            values = new float[8];
            values[axis] = -Math.nextUp(WardenForecastCache.MAX_FRAME_OFFSET);
            assertFalse(isValid(payloadWithFrameAt(1, frame(values, Pose.STANDING, Action.NONE, 0))));
        }
    }

    @Test
    void rejectsNullPoseOrAction() throws Exception {
        assertFalse(isValid(payloadWithFrameAt(1, frame(new float[8],
                null, Action.NONE, 0))));
        assertFalse(isValid(payloadWithFrameAt(1, frame(new float[8],
                Pose.STANDING, null, 0))));
    }

    @Test
    void rejectsNegativeActionElapsed() throws Exception {
        assertFalse(isValid(payloadWithFrameAt(1, frame(new float[8],
                Pose.STANDING, Action.NONE, -1))));
    }

    @Test
    void acceptsEmptyFramesOnlyAsAClearSignal() throws Exception {
        WardenForecastPayload clear = new WardenForecastPayload(
                7, UUID_A, 100L, 20, 1L, ORIGIN, List.of());
        assertTrue(isValid(clear));
    }

    @Test
    void sixtyOneSamplesPlayInTwentyRealTicksAndClampAtTheLastFrame() throws Exception {
        WardenForecastCache.Entry entry = newEntry(payload(7, 61));

        assertEquals(20.0F, entry.expiresAtRealTicks(), 0.0001F);
        assertEquals(0.0F, entry.futureTicks(0.0F), 0.0001F);
        assertEquals(1.5F, entry.futureTicks(0.5F), 0.0001F);
        assertEquals(0.0F, entry.realAgeTicks(0.0F), 0.0001F);
        assertEquals(0.5F, entry.realAgeTicks(0.5F), 0.0001F);

        setRealAge(entry, 19);
        assertEquals(19, entry.realAgeTicks());
        assertEquals(19.5F, entry.realAgeTicks(0.5F), 0.0001F);
        assertEquals(57.0F, entry.futureTicks(0.0F), 0.0001F);
        assertEquals(58.5F, entry.futureTicks(0.5F), 0.0001F);
        assertFalse(entry.isExpired());
        assertFalse(entry.isExpired(0.5F));
        assertEquals(0.5F, entry.remainingRealTicks(0.5F), 0.0001F);

        setRealAge(entry, 20);
        assertEquals(60.0F, entry.futureTicks(0.0F), 0.0001F);
        assertEquals(60.0F, entry.futureTicks(0.5F), 0.0001F);
        assertTrue(entry.isExpired());
        assertTrue(entry.isExpired(0.5F));
        assertEquals(0.0F, entry.remainingRealTicks(0.5F), 0.0001F);

        setRealAge(entry, 25);
        assertEquals(60.0F, entry.futureTicks(0.0F), 0.0001F);
    }

    @Test
    void entryTimingUsesFinalBoundarySampleAsExpiration() throws Exception {
        assertEquals(20.0F, newEntry(payload(7, 61)).expiresAtRealTicks(), 0.0001F);
        assertEquals(0.0F, newEntry(payload(7, 0)).expiresAtRealTicks(), 0.0001F);
        assertEquals(0.0F, newEntry(payload(7, 0)).futureTicks(0.5F), 0.0001F);
    }

    private static boolean isValid(WardenForecastPayload payload) throws Exception {
        return (boolean) IS_VALID.invoke(null, payload);
    }

    private static WardenForecastCache.Entry newEntry(WardenForecastPayload payload) throws Exception {
        return ENTRY_CONSTRUCTOR.newInstance(payload);
    }

    private static void setRealAge(WardenForecastCache.Entry entry, int age) throws Exception {
        REAL_AGE_TICKS.setInt(entry, age);
    }

    private static WardenForecastPayload payload(int entityId, int frameCount) {
        return new WardenForecastPayload(
                entityId,
                UUID_A,
                100L,
                20,
                1L,
                ORIGIN,
                validFrames(frameCount));
    }

    private static WardenForecastPayload payloadWithOrigin(Vec3 origin) {
        return new WardenForecastPayload(
                7, UUID_A, 100L, 20, 1L, origin, validFrames(61));
    }

    private static WardenForecastPayload payloadWithFrameAt(int index, Frame frame) {
        List<Frame> frames = new ArrayList<>(validFrames(WardenForecastCache.V1_FRAME_COUNT));
        frames.set(index, frame);
        return new WardenForecastPayload(
                7, UUID_A, 100L, 20, 1L, ORIGIN, frames);
    }

    private static List<Frame> validFrames(int count) {
        List<Frame> frames = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            frames.add(frame(
                    new float[]{i * 0.1F, -i * 0.1F, i * 0.05F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F},
                    Pose.values()[i % Pose.values().length],
                    Action.values()[i % Action.values().length],
                    i));
        }
        return frames;
    }

    private static Frame frame(float[] values, Pose pose, Action action, int actionElapsed) {
        return new Frame(
                values[0], values[1], values[2],
                values[3], values[4], values[5],
                values[6], values[7],
                pose, action, actionElapsed);
    }
}
