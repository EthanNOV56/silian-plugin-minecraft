package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class HurtFallbackPolicyTest {
    @Test
    void playerSourceAllowsFallbackOnAHurtEdge() {
        assertTrue(HurtFallbackPolicy.canUseNearestPlayer(true, true));
        assertFalse(HurtFallbackPolicy.canUseNearestPlayer(false, true));
    }

    @Test
    void environmentalOrUnknownSourceNeverAllowsFallback() {
        assertFalse(HurtFallbackPolicy.canUseNearestPlayer(true, false));
    }
}
