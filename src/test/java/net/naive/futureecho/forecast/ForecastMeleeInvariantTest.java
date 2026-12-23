package net.naive.futureecho.forecast;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Source contract for the product invariant: the forecast/sender domain never emits an
 * {@code Action.MELEE}. The renderer supports a future MELEE echo, but it must not originate here.
 */
class ForecastMeleeInvariantTest {
    private static final Path FORECAST_SOURCE = Path.of("src/main/java/net/naive/futureecho/forecast");
    private static final List<String> SOURCES = List.of(
            "WardenForecastEngine.java",
            "WardenForecastSender.java",
            "WardenForecastTriggers.java",
            "WardenIntentSampler.java");

    @Test
    void forecastSourcesNeverEmitMeleeAction() throws IOException {
        for (String name : SOURCES) {
            String source = Files.readString(FORECAST_SOURCE.resolve(name));
            assertFalse(source.contains("Action.MELEE"), name + " must not emit Action.MELEE");
            assertFalse(source.contains("case MELEE"), name + " must not switch on melee as an output");
        }
    }
}
