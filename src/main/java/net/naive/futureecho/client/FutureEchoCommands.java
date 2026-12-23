package net.naive.futureecho.client;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.naive.futureecho.FutureEchoMod;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;

/**
 * Client-only {@code /futureecho on|off|status|style|label} commands.
 *
 * <p>No permission gate: these commands only change this client's local ghost overlay and never
 * touch the server forecast feed or any world state.</p>
 */
@EventBusSubscriber(modid = FutureEchoMod.MODID, value = Dist.CLIENT)
public final class FutureEchoCommands {
    private FutureEchoCommands() {}

    @SubscribeEvent
    static void register(RegisterClientCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("futureecho")
                .executes(context -> status(context.getSource()))
                .then(Commands.literal("on")
                        .executes(context -> setEnabled(true)))
                .then(Commands.literal("off")
                        .executes(context -> setEnabled(false)))
                .then(Commands.literal("status")
                        .executes(context -> status(context.getSource())))
                .then(Commands.literal("label")
                        .then(Commands.literal("on")
                                .executes(context -> setLabels(true)))
                        .then(Commands.literal("off")
                                .executes(context -> setLabels(false))))
                .then(Commands.literal("style")
                        .then(Commands.literal(GhostStyleMode.TRANSLUCENT.commandName())
                                .executes(context -> setStyle(GhostStyleMode.TRANSLUCENT)))
                        .then(Commands.literal(GhostStyleMode.WIREFRAME.commandName())
                                .executes(context -> setStyle(GhostStyleMode.WIREFRAME)))));
    }

    private static int setEnabled(boolean enabled) {
        if (FutureEchoClientState.setEnabled(enabled)) {
            // The visual contract uses the action bar for state changes; status is the chat report.
            Minecraft.getInstance().gui.setOverlayMessage(
                    Component.translatable(enabled ? "futureecho.command.on" : "futureecho.command.off"),
                    false);
        }
        return 1;
    }

    private static int setLabels(boolean enabled) {
        if (FutureEchoClientState.setLabelsEnabled(enabled)) {
            Minecraft.getInstance().gui.setOverlayMessage(
                    Component.translatable(enabled
                            ? "futureecho.command.label.on"
                            : "futureecho.command.label.off"),
                    false);
        }
        return 1;
    }

    private static int setStyle(GhostStyleMode mode) {
        if (FutureEchoClientState.setStyleMode(mode)) {
            Minecraft.getInstance().gui.setOverlayMessage(
                    Component.translatable(mode.feedbackKey()),
                    false);
        }
        return 1;
    }

    private static int status(CommandSourceStack source) {
        boolean enabled = FutureEchoClientState.isEnabled();
        int cachedForecasts = WardenForecastCache.entries().size();

        source.sendSuccess(
                () -> Component.translatable(
                        "futureecho.command.status.state",
                        Component.translatable(enabled
                                ? "futureecho.command.state.on"
                                : "futureecho.command.state.off")),
                false);
        source.sendSuccess(
                () -> Component.translatable(
                        "futureecho.command.status.forecasts",
                        cachedForecasts,
                        WardenGhostRenderer.MAX_GHOSTS),
                false);
        source.sendSuccess(
                () -> Component.translatable("futureecho.command.status.note"),
                false);
        return 1;
    }
}
