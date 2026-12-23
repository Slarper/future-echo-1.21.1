package net.naive.futureecho.client;

import net.naive.futureecho.wireframe.WireframeGhostStyle;

/**
 * Client-only ghost presentation choices.
 *
 * <p>Wireframe is the default (the 2026-12-22 user decision); translucent remains a selectable
 * alternative. Switching this value never restarts the forecast feed or changes the server.</p>
 */
public enum GhostStyleMode {
    TRANSLUCENT("translucent", "futureecho.command.style.translucent", new TranslucentGhostStyle()),
    WIREFRAME("wireframe", "futureecho.command.style.wireframe", new WireframeGhostStyle());

    private final String commandName;
    private final String feedbackKey;
    private final GhostStyle style;

    GhostStyleMode(String commandName, String feedbackKey, GhostStyle style) {
        this.commandName = commandName;
        this.feedbackKey = feedbackKey;
        this.style = style;
    }

    public String commandName() {
        return this.commandName;
    }

    public String feedbackKey() {
        return this.feedbackKey;
    }

    public GhostStyle style() {
        return this.style;
    }
}
