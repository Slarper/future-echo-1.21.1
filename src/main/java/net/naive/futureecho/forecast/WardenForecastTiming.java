package net.naive.futureecho.forecast;

/**
 * Pure timing arithmetic shared by the forecast sampler/engine. Deliberately free of Minecraft
 * imports so it can be unit-tested without a game classpath bootstrap.
 */
final class WardenForecastTiming {
    /** SonicBoom behavior duration: {@code SonicBoom.DURATION = Mth.ceil(60.0F)}. */
    static final int SONIC_BOOM_DURATION = 60;

    /** 1.21.1 {@code WardenAi.EMERGE_DURATION}: {@code Mth.ceil(133.59999F)}. */
    static final int EMERGE_DURATION = 134;

    /** 1.21.1 {@code WardenAi.ROAR_DURATION}: {@code Mth.ceil(84.0F)}. */
    static final int ROAR_DURATION = 84;

    /** Roar's sound-delay memory TTL, from {@code Roar.TICKS_BEFORE_PLAYING_ROAR_SOUND}. */
    private static final int ROAR_SOUND_DELAY = 25;
    /** {@code SonicBoom.TICKS_BEFORE_PLAYING_SOUND = Mth.ceil(34.0)}. */
    private static final int SONIC_BOOM_SOUND_DELAY = 34;
    /** TTL set by SonicBoom at the boom: DURATION - TICKS_BEFORE_PLAYING_SOUND. */
    private static final int SONIC_BOOM_SOUND_COOLDOWN = 26;
    /** Mirrors the client preview's 3x playback (61 frames in 20 real ticks). */
    private static final double FORECAST_TICKS_PER_REAL_TICK = 3.0D;

    private WardenForecastTiming() {}

    /** Public-memory view of a running SonicBoom. */
    record SonicBoomState(boolean active, int elapsedTicks) {
        static final SonicBoomState INACTIVE = new SonicBoomState(false, 0);
    }

    /**
     * Derives SonicBoom's action clock from memory/TTL values.
     *
     * <p>SonicBoom.start sets SOUND_DELAY (TTL 34) and ATTACK_COOLING_DOWN (TTL 60). At the boom
     * (tick 35 under MemorySlot's +1 clear semantic) it sets SOUND_COOLDOWN (TTL 26). The action is
     * active for elapsed 0..60; the animation length is 60 ticks.</p>
     */
    static SonicBoomState deriveSonicBoomState(
            boolean hasSoundDelay,
            long soundDelayTtl,
            boolean hasSoundCooldown,
            long soundCooldownTtl,
            boolean hasAttackCooldown,
            long attackCooldownTtl) {
        if (hasSoundDelay) {
            int elapsed = SONIC_BOOM_SOUND_DELAY - clampTtl(soundDelayTtl, SONIC_BOOM_SOUND_DELAY);
            return new SonicBoomState(true, Math.clamp(elapsed, 0, SONIC_BOOM_DURATION));
        }
        if (hasSoundCooldown && soundCooldownTtl > 0L) {
            int elapsed = 35 + (SONIC_BOOM_SOUND_COOLDOWN
                    - clampTtl(soundCooldownTtl, SONIC_BOOM_SOUND_COOLDOWN));
            return new SonicBoomState(true, Math.clamp(elapsed, 0, SONIC_BOOM_DURATION));
        }
        if (hasAttackCooldown && attackCooldownTtl > 18L) {
            // 18 is MeleeAttack's cooldown; SonicBoom sets 60. The >18 guard distinguishes them.
            int elapsed = SONIC_BOOM_DURATION - clampTtl(attackCooldownTtl, SONIC_BOOM_DURATION);
            return new SonicBoomState(true, Math.clamp(elapsed, 0, SONIC_BOOM_DURATION));
        }
        return SonicBoomState.INACTIVE;
    }

    /**
     * Derives the roar elapsed ticks from the roar memories that 1.21.1 exposes server-side.
     *
     * <p>The 1.21.1 {@code AnimationState} does not expose a start tick or an age-relative
     * duration to the server, so the roar's two memory TTLs are the readable clock:
     * {@code ROAR_SOUND_DELAY} (25 ticks) is set at the start, then
     * {@code ROAR_SOUND_COOLDOWN} (84 - 25 = 59 ticks) takes over for the rest of the action.</p>
     *
     * @return elapsed ticks in {@code [0, ROAR_DURATION]}, or {@code -1} when neither memory is
     *         present
     */
    static int roarElapsedTicks(boolean hasSoundDelay, long soundDelayTtl, boolean hasSoundCooldown, long soundCooldownTtl) {
        if (hasSoundDelay) {
            return Math.clamp(ROAR_SOUND_DELAY - clampTtl(soundDelayTtl, ROAR_SOUND_DELAY), 0, ROAR_DURATION);
        }
        if (hasSoundCooldown) {
            int cooldownDuration = ROAR_DURATION - ROAR_SOUND_DELAY;
            // The cooldown starts one tick after the delay expires, mirroring the +1 clear
            // semantics used by the SonicBoom derivation.
            int elapsed = ROAR_SOUND_DELAY + 1 + (cooldownDuration - clampTtl(soundCooldownTtl, cooldownDuration));
            return Math.clamp(elapsed, 0, ROAR_DURATION);
        }
        return -1;
    }

    /**
     * Derives emerging elapsed ticks from the {@code IS_EMERGING} memory expiry, if present.
     *
     * @return elapsed ticks in {@code [0, EMERGE_DURATION]}, or {@code -1} when the memory is
     *         absent
     */
    static int emergeElapsedTicks(boolean hasEmergingMemory, long emergingTtl) {
        if (!hasEmergingMemory) {
            return -1;
        }
        return Math.clamp(EMERGE_DURATION - clampTtl(emergingTtl, EMERGE_DURATION), 0, EMERGE_DURATION);
    }

    /**
     * Frame the client would be showing after {@code elapsedServerTicks} at the 3x playback rate.
     * The real client clamps at the final frame.
     */
    static int walkFrameIndex(long elapsedServerTicks, int frameCount) {
        if (frameCount <= 1 || elapsedServerTicks <= 0L) {
            return 0;
        }
        long frame = (long) Math.floor(elapsedServerTicks * FORECAST_TICKS_PER_REAL_TICK);
        return (int) Math.min(frameCount - 1L, frame);
    }

    private static int clampTtl(long ttl, int max) {
        if (ttl == Long.MAX_VALUE) {
            return max;
        }
        if (ttl < 0L) {
            return 0;
        }
        return (int) Math.min(ttl, max);
    }
}
