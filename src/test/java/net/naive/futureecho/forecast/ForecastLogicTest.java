package net.naive.futureecho.forecast;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.naive.futureecho.forecast.WardenForecastTriggers.Kind;
import net.naive.futureecho.forecast.WardenForecastTiming.SonicBoomState;
import org.junit.jupiter.api.Test;

/** Pure timing/gating arithmetic for the hybrid heartbeat + key-event sender. */
class ForecastLogicTest {
    @Test
    void sonicBoomSoundDelayCountsFromStart() {
        SonicBoomState start = WardenForecastTiming.deriveSonicBoomState(true, 34L, false, 0L, true, 60L);
        assertTrue(start.active());
        assertEquals(0, start.elapsedTicks());

        SonicBoomState justBeforeBoom = WardenForecastTiming.deriveSonicBoomState(true, 0L, false, 0L, true, 26L);
        assertTrue(justBeforeBoom.active());
        assertEquals(34, justBeforeBoom.elapsedTicks());
    }

    @Test
    void sonicBoomSoundCooldownCountsToTheEndOfTheAction() {
        SonicBoomState boom = WardenForecastTiming.deriveSonicBoomState(false, 0L, true, 26L, true, 25L);
        assertTrue(boom.active());
        assertEquals(35, boom.elapsedTicks());

        SonicBoomState lastActionTick = WardenForecastTiming.deriveSonicBoomState(false, 0L, true, 1L, true, 0L);
        assertTrue(lastActionTick.active());
        assertEquals(60, lastActionTick.elapsedTicks());

        SonicBoomState ended = WardenForecastTiming.deriveSonicBoomState(false, 0L, true, 0L, false, 0L);
        assertFalse(ended.active());
    }

    @Test
    void meleeCooldownIsNotMistakenForSonicBoom() {
        SonicBoomState melee = WardenForecastTiming.deriveSonicBoomState(false, 0L, false, 0L, true, 18L);
        assertFalse(melee.active());
    }

    @Test
    void roarElapsedUsesThe1_21_1SoundTimers() {
        assertEquals(0, WardenForecastTiming.roarElapsedTicks(true, 25L, false, 0L));
        assertEquals(24, WardenForecastTiming.roarElapsedTicks(true, 1L, false, 0L));
        assertEquals(26, WardenForecastTiming.roarElapsedTicks(false, 0L, true, 59L));
        assertEquals(84, WardenForecastTiming.roarElapsedTicks(false, 0L, true, 0L));
        assertEquals(-1, WardenForecastTiming.roarElapsedTicks(false, 0L, false, 0L));
    }

    @Test
    void emergeElapsedUsesTheEmergingMemoryTtl() {
        assertEquals(0, WardenForecastTiming.emergeElapsedTicks(true, 134L));
        assertEquals(134, WardenForecastTiming.emergeElapsedTicks(true, 0L));
        assertEquals(-1, WardenForecastTiming.emergeElapsedTicks(false, 0L));
    }

    @Test
    void walkFrameIndexFollowsThreeTimesPlaybackAndClamps() {
        assertEquals(0, WardenForecastTiming.walkFrameIndex(-1L, 61));
        assertEquals(0, WardenForecastTiming.walkFrameIndex(0L, 61));
        assertEquals(3, WardenForecastTiming.walkFrameIndex(1L, 61));
        assertEquals(15, WardenForecastTiming.walkFrameIndex(5L, 61));
        assertEquals(60, WardenForecastTiming.walkFrameIndex(20L, 61));
        assertEquals(60, WardenForecastTiming.walkFrameIndex(25L, 61));
        assertEquals(0, WardenForecastTiming.walkFrameIndex(5L, 1));
    }

    @Test
    void samePriorityUsesItsMinimumInterval() {
        assertFalse(WardenForecastTriggers.allows(Kind.PATH_CHANGE, Kind.PATH_CHANGE, 19L));
        assertTrue(WardenForecastTriggers.allows(Kind.PATH_CHANGE, Kind.PATH_CHANGE, 20L));
        assertFalse(WardenForecastTriggers.allows(Kind.ACTIVITY_CHANGE, Kind.ACTIVITY_CHANGE, 9L));
        assertTrue(WardenForecastTriggers.allows(Kind.ACTIVITY_CHANGE, Kind.ACTIVITY_CHANGE, 10L));
    }

    @Test
    void higherPriorityCanOverrideAfterOneTick() {
        assertFalse(WardenForecastTriggers.allows(Kind.POSE_START, Kind.ACTIVITY_CHANGE, 0L));
        assertTrue(WardenForecastTriggers.allows(Kind.POSE_START, Kind.ACTIVITY_CHANGE, 1L));
        assertTrue(WardenForecastTriggers.allows(Kind.SONIC_START, Kind.POSE_START, 1L));
    }

    @Test
    void lowerPriorityStillWaitsForItsInterval() {
        assertFalse(WardenForecastTriggers.allows(Kind.ACTIVITY_CHANGE, Kind.TARGET_CHANGE, 9L));
        assertTrue(WardenForecastTriggers.allows(Kind.ACTIVITY_CHANGE, Kind.TARGET_CHANGE, 10L));
        assertFalse(WardenForecastTriggers.allows(Kind.PATH_CHANGE, Kind.POSE_START, 19L));
        assertTrue(WardenForecastTriggers.allows(Kind.PATH_CHANGE, Kind.POSE_START, 20L));
    }

    @Test
    void prioritiesAreStrictlyOrderedForSelection() {
        assertTrue(Kind.SONIC_START.priority() > Kind.POSE_START.priority());
        assertTrue(Kind.POSE_START.priority() > Kind.TARGET_CHANGE.priority());
        assertTrue(Kind.TARGET_CHANGE.priority() > Kind.ACTIVITY_CHANGE.priority());
        assertTrue(Kind.ACTIVITY_CHANGE.priority() > Kind.PATH_CHANGE.priority());
        assertTrue(Kind.PATH_CHANGE.priority() > Kind.NONE.priority());
    }
}
