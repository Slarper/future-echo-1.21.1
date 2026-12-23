package net.naive.futureecho;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

/**
 * Future Echo for Minecraft 1.21.1 / NeoForge 21.1.x.
 *
 * <p>This is the 1.21.1 port entrypoint. Feature modules register themselves through
 * {@code @EventBusSubscriber}; the forecast/network/client work is being ported incrementally
 * against the blank scaffold baseline on {@code main}.</p>
 */
@Mod(FutureEchoMod.MODID)
public class FutureEchoMod {
    public static final String MODID = "futureecho";

    public FutureEchoMod(IEventBus modBus) {
        FutureEchoLog.info("FutureEchoMod constructed (modid={})", MODID);
    }
}
