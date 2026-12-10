package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

final class SurvivalHazardPolicyTest {
    @Test
    void onePointOfDamageAtFullHealthDoesNotBlockOnceHurtTimeExpires() {
        // 19/20 health is no longer "damaged"; only the vanilla hurt flash
        // blocks while it lasts.
        assertEquals("hurt", SurvivalHazardPolicy.hazardReason(19.0F, 20.0F, 10));
        assertEquals("hurt", SurvivalHazardPolicy.hazardReason(19.0F, 20.0F, 1));
        assertNull(SurvivalHazardPolicy.hazardReason(19.0F, 20.0F, 0));
        assertNull(SurvivalHazardPolicy.hazardReason(20.0F, 20.0F, 0));
    }

    @Test
    void lowHealthBlocksPersistently() {
        // Half of 20 is 10: 10 and below is persistent low_health.
        assertEquals("low_health", SurvivalHazardPolicy.hazardReason(10.0F, 20.0F, 0));
        assertEquals("low_health", SurvivalHazardPolicy.hazardReason(6.0F, 20.0F, 0));
        assertEquals("low_health", SurvivalHazardPolicy.hazardReason(1.0F, 20.0F, 10));
        // 11/20 is above the threshold and no longer permanently blocks.
        assertNull(SurvivalHazardPolicy.hazardReason(11.0F, 20.0F, 0));
        assertNull(SurvivalHazardPolicy.hazardReason(19.5F, 20.0F, 0));
    }

    @Test
    void lowHealthWinsOverTheTransientHurtReason() {
        assertEquals("low_health", SurvivalHazardPolicy.hazardReason(5.0F, 20.0F, 8));
    }

    @Test
    void smallModdedHealthPoolsStillTreatFullHealthAsHealthy() {
        // max 10 -> threshold max(5, 6) = 6; max 4 -> capped to max-1 = 3.
        assertEquals(6.0F, SurvivalHazardPolicy.lowHealthThreshold(10.0F), 1.0E-9);
        assertNull(SurvivalHazardPolicy.hazardReason(10.0F, 10.0F, 0));
        assertEquals("low_health", SurvivalHazardPolicy.hazardReason(6.0F, 10.0F, 0));

        assertEquals(3.0F, SurvivalHazardPolicy.lowHealthThreshold(4.0F), 1.0E-9);
        assertNull(SurvivalHazardPolicy.hazardReason(4.0F, 4.0F, 0));
        assertEquals("low_health", SurvivalHazardPolicy.hazardReason(3.0F, 4.0F, 0));
    }

    @Test
    void hurtReasonOnlyLastsForTheVanillaHurtTimeCountdown() {
        int hurtTime = 10;
        String first = SurvivalHazardPolicy.hazardReason(19.0F, 20.0F, hurtTime);
        assertEquals("hurt", first);
        while (hurtTime > 0) {
            hurtTime--;
        }
        assertNull(SurvivalHazardPolicy.hazardReason(19.0F, 20.0F, hurtTime));
    }
}
