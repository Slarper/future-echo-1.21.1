package net.naive.futureecho.network;

import net.minecraft.server.level.ServerPlayer;
import net.naive.futureecho.FutureEchoMod;
import net.naive.futureecho.client.WardenForecastClient;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Common network setup for Future Echo.
 *
 * <p>The Warden forecast channel is optional: clients without Future Echo (or with an older
 * version that does not register the channel) may still join. Because the channel is optional,
 * callers must use {@link #sendToPlayer(ServerPlayer, WardenForecastPayload)} (or check
 * {@link #canReceiveForecast(ServerPlayer)}) instead of sending directly.</p>
 *
 * <p>MC 1.21.1 note: NeoForge 21.1.268 has no handler-less {@code playToClient} overload and no
 * {@code RegisterClientPayloadHandlersEvent}, so the client handler is supplied here. The handler
 * body references the client-only {@code WardenForecastClient}; the class is only resolved when
 * the handler actually runs on a client, so a dedicated server never loads it.</p>
 */
@EventBusSubscriber(modid = FutureEchoMod.MODID)
public final class FutureEchoNetwork {
    /** Bump only when the wire layout in {@link WardenForecastPayload} changes. */
    public static final String PROTOCOL_VERSION = "1";

    private FutureEchoNetwork() {}

    @SubscribeEvent
    static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL_VERSION).optional();
        // 1.21.1 requires the handler at registration; the default HandlerThread.MAIN wraps it so
        // the client handler runs on the client main thread (same thread contract as 26.4).
        registrar.playToClient(
                WardenForecastPayload.TYPE,
                WardenForecastPayload.STREAM_CODEC,
                (payload, context) -> WardenForecastClient.handle(payload));
    }

    /**
     * Whether the player's client negotiated the optional forecast channel.
     *
     * <p>This must be checked before every send: NeoForge rejects a custom payload that the
     * recipient did not negotiate, even if the registration is optional.</p>
     */
    public static boolean canReceiveForecast(ServerPlayer player) {
        return NetworkRegistry.hasChannel(player.connection, WardenForecastPayload.TYPE.id());
    }

    /**
     * Sends one forecast to one player, dropping the send if that client did not negotiate the
     * optional channel.
     *
     * @return true if the payload was sent
     */
    public static boolean sendToPlayer(ServerPlayer player, WardenForecastPayload payload) {
        if (!canReceiveForecast(player)) {
            return false;
        }
        PacketDistributor.sendToPlayer(player, payload);
        return true;
    }
}
