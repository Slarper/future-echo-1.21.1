package net.naive.futureecho.client;

import net.naive.futureecho.FutureEchoMod;
import net.naive.futureecho.network.WardenForecastPayload;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * Client-only lifecycle glue for the Warden forecast channel.
 *
 * <p>The payload handler is registered by the common {@code FutureEchoNetwork} (1.21.1 has no
 * handler-less registration or client handler event) and calls {@link #handle(WardenForecastPayload)}
 * on the client main thread. The listeners only feed {@link WardenForecastCache}; rendering is
 * deliberately left to a later client renderer.</p>
 */
@EventBusSubscriber(modid = FutureEchoMod.MODID, value = Dist.CLIENT)
public final class WardenForecastClient {
    private WardenForecastClient() {}

    /**
     * Receives one decoded forecast on the client main thread. Entry point for the client-bound
     * payload handler registered in {@code FutureEchoNetwork}.
     */
    public static void handle(WardenForecastPayload payload) {
        WardenForecastCache.accept(payload);
    }

    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Post event) {
        WardenForecastCache.tick();
    }

    @SubscribeEvent
    static void onClientLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        WardenForecastCache.clear();
    }

    @SubscribeEvent
    static void onClientRespawn(ClientPlayerNetworkEvent.Clone event) {
        WardenForecastCache.clear();
    }
}
