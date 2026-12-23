package net.naive.futureecho.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Guards the client-only ghost defaults and quiet-change toggle semantics.
 *
 * <p>The defaults are asserted before any mutation so the test observes the initial static values.
 * The static state is restored after every case so other test classes are not polluted.</p>
 */
class FutureEchoClientStateTest {
    @AfterEach
    void restoreStaticDefaults() {
        FutureEchoClientState.setEnabled(true);
        FutureEchoClientState.setLabelsEnabled(false);
        FutureEchoClientState.setStyleMode(GhostStyleMode.WIREFRAME);
    }

    @Test
    void defaultsToWireframeLabelsOffAndTogglesReportOnlyRealChanges() {
        assertTrue(FutureEchoClientState.isEnabled(), "ghost overlay is on by default");
        assertSame(GhostStyleMode.WIREFRAME, FutureEchoClientState.styleMode(), "wireframe is the default style");
        assertFalse(FutureEchoClientState.labelsEnabled(), "ghost labels are off by default");

        assertFalse(
                FutureEchoClientState.setStyleMode(GhostStyleMode.WIREFRAME),
                "re-selecting the current style is not a change");
        assertTrue(
                FutureEchoClientState.setStyleMode(GhostStyleMode.TRANSLUCENT),
                "switching to the other style is a change");
        assertSame(GhostStyleMode.TRANSLUCENT, FutureEchoClientState.styleMode());
        assertTrue(FutureEchoClientState.isEnabled(), "a style switch must not change the enabled state");
        assertFalse(
                FutureEchoClientState.setStyleMode(GhostStyleMode.TRANSLUCENT),
                "re-selecting the current style is not a change");
        assertTrue(
                FutureEchoClientState.setStyleMode(GhostStyleMode.WIREFRAME),
                "switching back is a change");

        assertTrue(FutureEchoClientState.setEnabled(false), "disabling is a change");
        assertFalse(FutureEchoClientState.setEnabled(false), "re-disabling is not a change");
        assertFalse(FutureEchoClientState.isEnabled());
        assertTrue(FutureEchoClientState.setEnabled(true), "re-enabling is a change");
        assertTrue(FutureEchoClientState.isEnabled());
        assertSame(
                GhostStyleMode.WIREFRAME,
                FutureEchoClientState.styleMode(),
                "an enabled toggle must not change the style");

        assertTrue(FutureEchoClientState.setLabelsEnabled(true), "enabling labels is a change");
        assertFalse(FutureEchoClientState.setLabelsEnabled(true), "re-enabling labels is not a change");
        assertTrue(FutureEchoClientState.labelsEnabled(), "labels can be restored");
        assertTrue(FutureEchoClientState.isEnabled(), "the label toggle must not change the ghost state");
        assertSame(
                GhostStyleMode.WIREFRAME,
                FutureEchoClientState.styleMode(),
                "the label toggle must not change the style");
        assertTrue(FutureEchoClientState.setLabelsEnabled(false), "disabling labels is a change");
        assertFalse(FutureEchoClientState.setLabelsEnabled(false), "re-disabling labels is not a change");
        assertFalse(FutureEchoClientState.labelsEnabled());
    }
}
