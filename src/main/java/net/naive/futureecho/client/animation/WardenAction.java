package net.naive.futureecho.client.animation;

/**
 * Client-side animation action names for a predicted Warden pose.
 *
 * <p>This enum is deliberately independent of the forecast payload classes so the animation
 * layer can be developed and tested without depending on the network layer. The mapping from a
 * forecast action to this enum belongs at the renderer boundary; keep this list aligned with the
 * vanilla Warden animation states rather than with transport details.</p>
 */
public enum WardenAction {
    /** No predicted action animation; only the idle/walk/head/tendril pose applies. */
    NONE,
    ROAR,
    SNIFF,
    EMERGE,
    DIG,
    MELEE,
    SONIC_BOOM
}
