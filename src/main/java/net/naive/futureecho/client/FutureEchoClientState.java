package net.naive.futureecho.client;

/**
 * Client-side toggle for the Future Echo ghost overlay.
 *
 * <p>Auto-on and wireframe by default, with the ghost head label off by default (the 2026-12-22
 * user decisions). These values are deliberately in-memory for this scoped UX; a later client
 * configuration pass can persist them without changing the renderer's read path.</p>
 */
public final class FutureEchoClientState {
    private static volatile boolean enabled = true;
    private static volatile boolean labelsEnabled = false;
    private static volatile GhostStyleMode styleMode = GhostStyleMode.WIREFRAME;

    private FutureEchoClientState() {}

    public static boolean isEnabled() {
        return enabled;
    }

    /**
     * @return {@code true} when the value changed, so callers can announce only real changes
     */
    public static boolean setEnabled(boolean value) {
        boolean previous = enabled;
        enabled = value;
        return previous != value;
    }

    public static boolean labelsEnabled() {
        return labelsEnabled;
    }

    /**
     * @return {@code true} when the value changed, so callers can announce only real changes
     */
    public static boolean setLabelsEnabled(boolean value) {
        boolean previous = labelsEnabled;
        labelsEnabled = value;
        return previous != value;
    }

    public static GhostStyleMode styleMode() {
        return styleMode;
    }

    /**
     * @return {@code true} when the value changed, so callers can announce only real changes
     */
    public static boolean setStyleMode(GhostStyleMode value) {
        GhostStyleMode previous = styleMode;
        styleMode = value;
        return previous != value;
    }
}
