package net.naive.futureecho;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

/**
 * Small logging helper so every message from this mod is prefixed with {@code [futureecho]}.
 */
public final class FutureEchoLog {
    public static final Logger LOG = LogUtils.getLogger();

    private FutureEchoLog() {}

    public static void info(String fmt, Object... args) {
        LOG.info("[futureecho] " + fmt, args);
    }

    public static void warn(String fmt, Object... args) {
        LOG.warn("[futureecho] " + fmt, args);
    }

    public static void debug(String fmt, Object... args) {
        LOG.debug("[futureecho] " + fmt, args);
    }
}
