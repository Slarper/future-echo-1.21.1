package net.naive.futureecho;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * Trivial scaffold smoke test: proves the test source set can load a main mod class and that
 * the mod identity matches the metadata. No Minecraft client or server is bootstrapped.
 */
class ScaffoldSmokeTest {
    @Test
    void modIdMatchesMetadata() {
        assertEquals("futureecho", FutureEchoMod.MODID);
    }
}
