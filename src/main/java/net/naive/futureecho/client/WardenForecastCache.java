package net.naive.futureecho.client;

import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.phys.Vec3;
import net.naive.futureecho.network.WardenForecastPayload;

/**
 * Client-side store of the latest Warden forecast, keyed by entity id.
 *
 * <p>This class owns the real-time playback age. A payload contains up to
 * {@link WardenForecastPayload#MAX_FRAMES} forecast frames, one per server tick. A v1 forecast
 * carries 61 boundary samples (frames 0..60), which are played at 3 forecast ticks per real tick;
 * the final frame is therefore reached at exactly 20 real ticks. The age stored here is in
 * <b>real client ticks</b>, not forecast ticks.</p>
 *
 * <p><b>v1 frame contract:</b> a non-empty forecast must contain exactly
 * {@link #V1_FRAME_COUNT} frames and frame 0 must have zero offsets. An empty frame list is the
 * clear/removal signal. {@link #MAX_FRAMES} (80) remains the wire-codec hard cap for forward
 * compatibility, but the v1 cache rejects nonzero lists of any other length.</p>
 *
 * <p>All access is expected on the client main/render thread. The payload handler, client tick,
 * logout/respawn events, and renderer all run on that thread, so the internal map is a plain
 * {@link HashMap}. The rendered entry is live: its age continues to advance even after the
 * collection returned by {@link #entries()} was obtained.</p>
 */
public final class WardenForecastCache {
    /** Mirrors the wire cap; malformed payloads above this are dropped. */
    public static final int MAX_FRAMES = WardenForecastPayload.MAX_FRAMES;

    /** v1 non-empty forecasts carry exactly this many boundary samples (frames 0..60). */
    public static final int V1_FRAME_COUNT = 61;

    /** Maximum absolute per-axis frame offset accepted by the client. */
    public static final float MAX_FRAME_OFFSET = 256.0F;

    /** Forecast ticks advanced per real client tick. */
    public static final float FORECAST_TICKS_PER_REAL_TICK = 3.0F;

    /** How long a missing/removed/mismatched entity id is tolerated after a payload arrives. */
    public static final int MISSING_ENTITY_GRACE_TICKS = 20;

    /** Real ticks after expiration before an otherwise-live entry is removed. */
    public static final int EXPIRED_ENTRY_GRACE_TICKS = 20;

    /** Maximum number of forecasts retained for one client level. */
    public static final int MAX_ENTRIES = 64;

    /** Maximum incoming payloads processed per client tick (invalid attempts count). */
    public static final int MAX_ACCEPTS_PER_TICK = 32;

    private static final Map<Integer, Entry> CACHE = new HashMap<>();
    private static ClientLevel lastLevel;
    private static int acceptsThisTick;

    private WardenForecastCache() {}

    /**
     * A single cached forecast. Instances are owned by the cache; renderers should obtain them
     * through {@link WardenForecastCache#get(int)} or {@link WardenForecastCache#entries()}.
     */
    public static final class Entry {
        private final WardenForecastPayload payload;
        private int realAgeTicks;
        private int missingEntityTicks;

        private Entry(WardenForecastPayload payload) {
            this.payload = payload;
        }

        /** The complete immutable payload, including all frames. */
        public WardenForecastPayload payload() {
            return payload;
        }

        /** Entity id used to look up the live entity. */
        public int entityId() {
            return payload.entityId();
        }

        /** UUID the renderer should verify against the live entity. */
        public UUID entityUuid() {
            return payload.entityUuid();
        }

        /** Real client ticks elapsed since this payload was accepted. */
        public int realAgeTicks() {
            return realAgeTicks;
        }

        /** Real client age including the render partial tick. */
        public float realAgeTicks(float partialTick) {
            return this.realAgeTicks + partialTick;
        }

        /** Number of forecast frames currently stored. */
        public int frameCount() {
            return payload.frames().size();
        }

        /**
         * Forecast-tick position for rendering.
         *
         * <p>On receipt this returns 0. Each real tick advances it by
         * {@link WardenForecastCache#FORECAST_TICKS_PER_REAL_TICK} (3), so 61 boundary samples
         * (frames 0..60) reach the final frame at exactly 20 real ticks. The result is clamped to
         * the final frame index. The supplied {@code partialTick} is added to the real age before
         * scaling.</p>
         */
        public float futureTicks(float partialTick) {
            int frames = payload.frames().size();
            if (frames <= 0) {
                return 0.0F;
            }
            float future = realAgeTicks(partialTick) * FORECAST_TICKS_PER_REAL_TICK;
            return Math.max(0.0F, Math.min(future, frames - 1));
        }

        /**
         * Real ticks after receipt at which the final stored boundary sample is reached.
         *
         * <p>This is {@code (frameCount - 1) / 3}, so a 61-frame forecast (frames 0..60) expires
         * after exactly 20 real ticks. It is deliberately not {@code frameCount / 3}, which would
         * expire one frame too early.</p>
         */
        public float expiresAtRealTicks() {
            int frames = payload.frames().size();
            if (frames <= 0) {
                return 0.0F;
            }
            return (frames - 1) / FORECAST_TICKS_PER_REAL_TICK;
        }

        /** Whether the real-time forecast horizon has elapsed (including partial tick). */
        public boolean isExpired() {
            return this.realAgeTicks >= expiresAtRealTicks();
        }

        /** Whether the real-time forecast horizon has elapsed at the supplied partial tick. */
        public boolean isExpired(float partialTick) {
            return realAgeTicks(partialTick) >= expiresAtRealTicks();
        }

        /** Real ticks remaining until expiration, clamped at zero. */
        public float remainingRealTicks(float partialTick) {
            return Math.max(0.0F, expiresAtRealTicks() - realAgeTicks(partialTick));
        }
    }

    /**
     * Accepts a newly received payload.
     *
     * <p>Malformed payloads are dropped. A payload with an older {@code serverTick} than the
     * cached prediction is ignored. Otherwise it replaces the previous entry for the entity id
     * and starts with age 0; predictions are independent and are not stitched together.</p>
     *
     * <p>An empty frame list removes an entry only when the cached entry has the same UUID.
     * This prevents a stale clear for a dead Warden from deleting a new Warden that reused the
     * same entity id. A non-empty forecast is rejected when the locally present Warden with the
     * same UUID is already dead or dying. New entity ids are also rejected once
     * {@link #MAX_ENTRIES} is reached, and at most {@link #MAX_ACCEPTS_PER_TICK} payloads are
     * examined per client tick.</p>
     */
    public static void accept(WardenForecastPayload payload) {
        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null || payload == null) {
            return;
        }
        ensureLevel(level);

        if (acceptsThisTick >= MAX_ACCEPTS_PER_TICK) {
            return;
        }
        acceptsThisTick++;

        if (!isValid(payload)) {
            return;
        }

        Entry old = CACHE.get(payload.entityId());
        if (old != null && payload.serverTick() < old.payload().serverTick()) {
            return;
        }

        if (payload.frames().isEmpty()) {
            if (old != null && old.entityUuid().equals(payload.entityUuid())) {
                CACHE.remove(payload.entityId());
            }
            return;
        }

        if (isDeadOrDying(level, payload.entityId(), payload.entityUuid())) {
            return;
        }

        if (old == null && CACHE.size() >= MAX_ENTRIES) {
            return;
        }

        CACHE.put(payload.entityId(), new Entry(payload));
    }

    /**
     * Advances all real-time ages by one client tick, prunes invalid/dead entity ids and removes
     * expired entries after {@link #EXPIRED_ENTRY_GRACE_TICKS}. Expired forecasts are retained
     * during the grace period so the renderer can fade them and so a slightly late replacement
     * packet does not leave a gap.
     */
    public static void tick() {
        acceptsThisTick = 0;

        Minecraft minecraft = Minecraft.getInstance();
        ClientLevel level = minecraft.level;
        if (level == null) {
            clear();
            return;
        }
        ensureLevel(level);

        Iterator<Entry> iterator = CACHE.values().iterator();
        while (iterator.hasNext()) {
            Entry entry = iterator.next();
            entry.realAgeTicks++;

            if (entry.realAgeTicks > entry.expiresAtRealTicks() + EXPIRED_ENTRY_GRACE_TICKS) {
                iterator.remove();
                continue;
            }

            Entity entity = level.getEntity(entry.entityId());
            if (entity instanceof Warden warden && entry.entityUuid().equals(warden.getUUID())) {
                if (!warden.isAlive() || warden.isDeadOrDying()) {
                    iterator.remove(); // a live but dead/dying Warden has no future to preview
                    continue;
                }
                entry.missingEntityTicks = 0;
                continue;
            }

            entry.missingEntityTicks++;
            if (entry.missingEntityTicks > MISSING_ENTITY_GRACE_TICKS) {
                iterator.remove();
            }
        }
    }

    /** Returns the cached entry for an entity id, if present. */
    public static Optional<Entry> get(int entityId) {
        return Optional.ofNullable(CACHE.get(entityId));
    }

    /**
     * Returns a snapshot of the currently cached entries. The entries themselves are live; their
     * ages and validity continue to change as {@link #tick()} runs.
     */
    public static Collection<Entry> entries() {
        return List.copyOf(CACHE.values());
    }

    /** Removes every cached forecast. Called on logout/respawn and on client-level changes. */
    public static void clear() {
        CACHE.clear();
        lastLevel = null;
        acceptsThisTick = 0;
    }

    private static void ensureLevel(ClientLevel level) {
        if (level != lastLevel) {
            CACHE.clear();
            acceptsThisTick = 0;
            lastLevel = level;
        }
    }

    /**
     * Whether the currently loaded entity for this id is the same Warden and is already dead or
     * dying. A matching UUID is required so a reused entity id does not reject a new Warden's
     * forecast.
     */
    private static boolean isDeadOrDying(ClientLevel level, int entityId, UUID entityUuid) {
        Entity entity = level.getEntity(entityId);
        return entity instanceof Warden warden
                && entityUuid.equals(warden.getUUID())
                && (!warden.isAlive() || warden.isDeadOrDying());
    }

    /**
     * Defensive client-side validation of an untrusted payload. A payload that fails any check is
     * ignored as a whole. v1 accepts an empty clear signal or exactly {@link #V1_FRAME_COUNT}
     * frames; frame 0 must be the origin (zero offsets).
     */
    private static boolean isValid(WardenForecastPayload payload) {
        if (payload.entityId() <= 0 || payload.entityUuid() == null) {
            return false;
        }

        Vec3 origin = payload.origin();
        if (origin == null
                || !Double.isFinite(origin.x)
                || !Double.isFinite(origin.y)
                || !Double.isFinite(origin.z)) {
            return false;
        }

        List<WardenForecastPayload.Frame> frames = payload.frames();
        if (frames == null || frames.size() > MAX_FRAMES) {
            return false;
        }
        if (!frames.isEmpty() && frames.size() != V1_FRAME_COUNT) {
            return false;
        }

        for (WardenForecastPayload.Frame frame : frames) {
            if (frame == null) {
                return false;
            }
            if (!Float.isFinite(frame.dx())
                    || !Float.isFinite(frame.dy())
                    || !Float.isFinite(frame.dz())
                    || !Float.isFinite(frame.bodyYaw())
                    || !Float.isFinite(frame.headYaw())
                    || !Float.isFinite(frame.headPitch())
                    || !Float.isFinite(frame.walkSpeed())
                    || !Float.isFinite(frame.walkPosition())) {
                return false;
            }
            if (Math.abs(frame.dx()) > MAX_FRAME_OFFSET
                    || Math.abs(frame.dy()) > MAX_FRAME_OFFSET
                    || Math.abs(frame.dz()) > MAX_FRAME_OFFSET) {
                return false;
            }
            if (frame.pose() == null || frame.action() == null || frame.actionElapsed() < 0) {
                return false;
            }
        }

        if (!frames.isEmpty()) {
            WardenForecastPayload.Frame first = frames.get(0);
            if (first.dx() != 0.0F || first.dy() != 0.0F || first.dz() != 0.0F) {
                return false;
            }
        }
        return true;
    }
}
