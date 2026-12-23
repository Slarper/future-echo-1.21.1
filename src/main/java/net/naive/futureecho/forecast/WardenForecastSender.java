package net.naive.futureecho.forecast;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.naive.futureecho.FutureEchoMod;
import net.naive.futureecho.network.FutureEchoNetwork;
import net.naive.futureecho.network.WardenForecastPayload;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Server-side delivery for the Warden forecast.
 *
 * <p>One forecast is built per Warden per send tick. Each nearby player receives at most the four
 * nearest Wardens. A player must already be tracking the Warden, have negotiated the optional
 * channel, be alive, and be within {@link #MAX_DISTANCE} blocks. Spectators, the dead/dying, and
 * dead/dying/no-AI Wardens are skipped. Periodic sending and off-cadence StartTracking bursts use
 * the same four-nearest selection rule.</p>
 *
 * <p>In addition to the 20-tick heartbeat, a once-per-tick semantic poll emits an immediate
 * replacement when a Warden's activity, attack target, path target, pose action or SonicBoom state
 * changes (see {@link WardenForecastTriggers}). Those events are coalesced and gated per Warden.
 * The heartbeat remains the fallback; it is not replaced by the event stream.</p>
 *
 * <p>The sender only reads loaded entities ({@code ServerLevel#getEntities} over the level's
 * loaded entity list) and never pathfinds, loads a chunk, ticks a brain, or uses a random source.
 * It keeps the set of Wardens that have a live client forecast so it can send an empty clear when
 * a Warden becomes ineligible (NoAI, dead/dying, removal) or the server tick rate is frozen.</p>
 */
@EventBusSubscriber(modid = FutureEchoMod.MODID)
public final class WardenForecastSender {
    private static final int SEND_INTERVAL_TICKS = 20;
    private static final double MAX_DISTANCE = 64.0D;
    private static final double MAX_DISTANCE_SQR = MAX_DISTANCE * MAX_DISTANCE;
    private static final int MAX_WARDENS_PER_PLAYER = 4;

    /** Wardens for which at least one live client forecast has been sent. Server thread only. */
    private static final Map<UUID, Warden> FORECASTED = new HashMap<>();

    /**
     * Players waiting for an off-cadence immediate refresh. StartTracking can fire many times in
     * one tracking pass; deferring the refresh to the next ServerTickEvent.Post lets us batch the
     * burst and apply the same four-nearest cap as the periodic sender.
     */
    private static final Set<ServerPlayer> PENDING_START_TRACKING = new LinkedHashSet<>();

    private WardenForecastSender() {}

    @SubscribeEvent
    static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();

        if (server.tickRateManager().isFrozen()) {
            // A frozen server has no meaningful next-tick timeline. Drop previously sent previews
            // immediately rather than leaving stale predictions on clients.
            clearAllForecasted();
            PENDING_START_TRACKING.clear();
            WardenForecastTriggers.clear();
            return;
        }

        // A Warden can become NoAI or dead/dying between periodic sends. Clear those previews as
        // soon as the state is visible, rather than waiting up to 20 ticks for the next refresh.
        clearIneligibleForecasted();
        processPendingStartTracking();

        long tick = server.getTickCount();
        Map<Warden, WardenForecastTriggers.Kind> triggers = pollTriggers(server, tick);

        if (tick % SEND_INTERVAL_TICKS == 0) {
            // The 1 Hz heartbeat. Semantically changed levels are included in this snapshot; no
            // duplicate override is sent on the same tick.
            sendForecasts(server, null);
            return;
        }

        if (triggers.isEmpty()) {
            return;
        }

        Set<Warden> allowed = new HashSet<>();
        for (Map.Entry<Warden, WardenForecastTriggers.Kind> entry : triggers.entrySet()) {
            if (WardenForecastTriggers.allows(entry.getKey().getUUID(), entry.getValue(), tick)) {
                allowed.add(entry.getKey());
            }
        }
        if (allowed.isEmpty()) {
            return;
        }

        Set<Warden> sent = sendForecasts(server, allowed);
        for (Warden warden : sent) {
            WardenForecastTriggers.Kind kind = triggers.get(warden);
            if (kind != null) {
                WardenForecastTriggers.markEmitted(warden.getUUID(), kind, tick);
            }
        }
    }

    /**
     * Polls every loaded Warden each tick. Ineligible Wardens lose their semantic tracker, so a
     * later return to eligibility starts from a fresh baseline rather than emitting a stale change.
     */
    private static Map<Warden, WardenForecastTriggers.Kind> pollTriggers(
            MinecraftServer server, long tick) {
        Map<Warden, WardenForecastTriggers.Kind> triggered =
                new IdentityHashMap<>();
        Set<UUID> seen = new HashSet<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Warden warden : level.getEntities(EntityTypeTest.forClass(Warden.class), ignored -> true)) {
                UUID uuid = warden.getUUID();
                if (!isEligibleWarden(warden)) {
                    WardenForecastTriggers.prune(uuid);
                    continue;
                }
                seen.add(uuid);
                WardenForecastTriggers.Kind kind = WardenForecastTriggers.poll(warden, tick);
                if (kind != WardenForecastTriggers.Kind.NONE) {
                    triggered.put(warden, kind);
                }
            }
        }
        WardenForecastTriggers.pruneNotIn(seen);
        return triggered;
    }

    /**
     * Sends the current forecast for each player's four nearest tracked eligible Wardens. When
     * {@code allowed} is non-null, only those Wardens are emitted, but the four-nearest ranking is
     * still computed over all eligible tracked Wardens so event overrides keep the same cap.
     *
     * @return the Wardens for which at least one client accepted a payload
     */
    private static Set<Warden> sendForecasts(MinecraftServer server, Set<Warden> allowed) {
        Set<Warden> sent = new HashSet<>();
        if (allowed != null && allowed.isEmpty()) {
            return sent;
        }

        Map<ServerPlayer, List<Warden>> candidates = collectCandidates(server);
        if (candidates.isEmpty()) {
            return sent;
        }

        // Build at most one payload per Warden, even when several players are in range.
        Map<Warden, WardenForecastPayload> payloads = new IdentityHashMap<>();
        for (Map.Entry<ServerPlayer, List<Warden>> entry : candidates.entrySet()) {
            ServerPlayer player = entry.getKey();
            List<Warden> wardens = entry.getValue();
            wardens.sort(Comparator.comparingDouble(warden -> player.distanceToSqr(warden)));

            int limit = Math.min(MAX_WARDENS_PER_PLAYER, wardens.size());
            for (int i = 0; i < limit; i++) {
                Warden warden = wardens.get(i);
                if (allowed != null && !allowed.contains(warden)) {
                    continue;
                }
                if (!isEligibleWarden(warden)) {
                    continue;
                }
                if (!(warden.level() instanceof ServerLevel level)) {
                    continue;
                }

                WardenForecastPayload payload = payloads.get(warden);
                if (payload == null) {
                    payload = WardenForecastEngine.build(level, warden);
                    payloads.put(warden, payload);
                }
                if (FutureEchoNetwork.sendToPlayer(player, payload)) {
                    FORECASTED.put(warden.getUUID(), warden);
                    sent.add(warden);
                }
            }
        }
        return sent;
    }

    private static Map<ServerPlayer, List<Warden>> collectCandidates(MinecraftServer server) {
        Map<ServerPlayer, List<Warden>> candidates = new HashMap<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Warden warden : level.getEntities(EntityTypeTest.forClass(Warden.class), WardenForecastSender::isEligibleWarden)) {
                for (ServerPlayer player : level.getChunkSource().chunkMap.getPlayersWatching(warden)) {
                    if (!canSendForecast(player, warden)) {
                        continue;
                    }
                    candidates.computeIfAbsent(player, ignored -> new ArrayList<>()).add(warden);
                }
            }
        }
        return candidates;
    }

    /**
     * StartTracking is batched to the next tick. A full tracking pass can fire dozens of these
     * events for one player; rebuilding a per-Warden preview for each event would defeat the
     * four-nearest cap. The deferred pass recomputes the player's four nearest tracked Wardens.
     *
     * <p>The queued player is committed on the next ServerTickEvent.Post, so the delay is at most
     * one server tick rather than the up-to-20-tick periodic wait.</p>
     */
    @SubscribeEvent
    static void onStartTracking(PlayerEvent.StartTracking event) {
        if (!(event.getTarget() instanceof Warden warden)) {
            return;
        }
        if (!isEligibleWarden(warden)) {
            return;
        }

        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        if (!canSendForecast(player, warden)) {
            return;
        }
        if (!(warden.level() instanceof ServerLevel level)) {
            return;
        }
        if (level.getServer().tickRateManager().isFrozen()) {
            return;
        }

        PENDING_START_TRACKING.add(player);
    }

    private static void processPendingStartTracking() {
        if (PENDING_START_TRACKING.isEmpty()) {
            return;
        }

        List<ServerPlayer> players = new ArrayList<>(PENDING_START_TRACKING);
        PENDING_START_TRACKING.clear();
        for (ServerPlayer player : players) {
            if (!isRecipientAvailable(player) || player.isSpectator() || !FutureEchoNetwork.canReceiveForecast(player)) {
                continue;
            }
            if (!(player.level() instanceof ServerLevel level)) {
                continue;
            }

            List<Warden> wardens = trackedEligibleWardens(level, player);
            wardens.sort(Comparator.comparingDouble(warden -> player.distanceToSqr(warden)));
            int limit = Math.min(MAX_WARDENS_PER_PLAYER, wardens.size());
            for (int i = 0; i < limit; i++) {
                Warden warden = wardens.get(i);
                WardenForecastPayload payload = WardenForecastEngine.buildImmediate(level, warden);
                if (FutureEchoNetwork.sendToPlayer(player, payload)) {
                    FORECASTED.put(warden.getUUID(), warden);
                }
            }
        }
    }

    /** All alive, not-dying, AI-enabled, in-range Wardens the player is currently tracking. */
    private static List<Warden> trackedEligibleWardens(ServerLevel level, ServerPlayer player) {
        List<Warden> wardens = new ArrayList<>();
        for (Warden warden : level.getEntities(EntityTypeTest.forClass(Warden.class), WardenForecastSender::isEligibleWarden)) {
            if (player.distanceToSqr(warden) > MAX_DISTANCE_SQR) {
                continue;
            }
            if (!level.getChunkSource().chunkMap.getPlayersWatching(warden).contains(player)) {
                continue;
            }
            wardens.add(warden);
        }
        return wardens;
    }

    private static void clearIneligibleForecasted() {
        if (FORECASTED.isEmpty()) {
            return;
        }

        var iterator = FORECASTED.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Warden> entry = iterator.next();
            Warden warden = entry.getValue();
            if (isEligibleWarden(warden)) {
                continue;
            }
            iterator.remove();
            if (warden.level() instanceof ServerLevel level) {
                sendClear(level, warden);
            }
        }
    }

    private static void clearAllForecasted() {
        if (FORECASTED.isEmpty()) {
            return;
        }

        List<Warden> wardens = new ArrayList<>(FORECASTED.values());
        FORECASTED.clear();
        for (Warden warden : wardens) {
            if (warden.level() instanceof ServerLevel level) {
                sendClear(level, warden);
            }
        }
    }

    private static void sendClear(ServerLevel level, Warden warden) {
        WardenForecastPayload clear = null;
        for (ServerPlayer player : level.getChunkSource().chunkMap.getPlayersWatching(warden)) {
            if (!isRecipientAvailable(player) || !FutureEchoNetwork.canReceiveForecast(player)) {
                continue;
            }
            if (clear == null) {
                clear = WardenForecastEngine.empty(level, warden);
            }
            FutureEchoNetwork.sendToPlayer(player, clear);
        }
    }

    private static boolean isEligibleWarden(Warden warden) {
        // isAlive() alone is not enough here: LivingEntity#isAlive only checks removal/health,
        // while isDeadOrDying also exposes the death flag. NoAI Wardens do not continue AI intent.
        return !warden.isRemoved()
                && warden.isAlive()
                && !warden.isDeadOrDying()
                && !warden.isNoAi();
    }

    private static boolean isRecipientAvailable(ServerPlayer player) {
        return !player.isRemoved() && !player.isDeadOrDying();
    }

    private static boolean canSendForecast(ServerPlayer player, Warden warden) {
        return isRecipientAvailable(player)
                && !player.isSpectator()
                && FutureEchoNetwork.canReceiveForecast(player)
                && player.distanceToSqr(warden) <= MAX_DISTANCE_SQR;
    }

    /**
     * Drops the synthetic walk phase and the remembered forecast entry as soon as a Warden leaves
     * the level, covering removals that are not deaths (for example the end of the digging action)
     * and chunk/dimension unload. A best-effort clear is attempted first for any client that is
     * still watching.
     */
    @SubscribeEvent
    static void onWardenLeave(EntityLeaveLevelEvent event) {
        if (!(event.getEntity() instanceof Warden warden) || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }
        WardenForecastEngine.prune(warden.getUUID());
        WardenForecastTriggers.prune(warden.getUUID());
        if (FORECASTED.remove(warden.getUUID()) != null) {
            sendClear(level, warden);
        }
    }

    /**
     * Send the cheap empty-frame clear signal on death so clients do not keep rendering a forecast
     * for a Warden that is gone. A canceled LivingDeathEvent means the Warden did not die; it must
     * not clear the live preview.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    static void onWardenDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof Warden warden)) {
            return;
        }
        if (event.isCanceled()) {
            return;
        }
        if (!(warden.level() instanceof ServerLevel level)) {
            return;
        }

        WardenForecastEngine.prune(warden.getUUID());
        WardenForecastTriggers.prune(warden.getUUID());
        FORECASTED.remove(warden.getUUID());
        sendClear(level, warden);
    }
}
