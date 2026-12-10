package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

final class ElytraSpecTest {
    @Test
    void glideRequiresAtLeastOneLookControl() {
        ClientException failure = assertThrows(
                ClientException.class,
                () -> new ElytraGlideSpec(null, null, 500).validate());
        assertEquals(400, failure.httpStatus());
        assertEquals("invalid_control", failure.code());
    }

    @Test
    void glideBoundsPitchYawAndDuration() {
        assertEquals(
                "invalid_pitch",
                assertThrows(
                                ClientException.class,
                                () -> new ElytraGlideSpec(91.0F, null, 500).validate())
                        .code());
        assertEquals(
                "invalid_pitch",
                assertThrows(
                                ClientException.class,
                                () -> new ElytraGlideSpec(-91.0F, null, 500).validate())
                        .code());
        assertEquals(
                "invalid_pitch",
                assertThrows(
                                ClientException.class,
                                () -> new ElytraGlideSpec(Float.NaN, null, 500).validate())
                        .code());
        assertEquals(
                "invalid_yaw_delta",
                assertThrows(
                                ClientException.class,
                                () -> new ElytraGlideSpec(null, 181.0F, 500).validate())
                        .code());
        assertEquals(
                "invalid_duration_ms",
                assertThrows(
                                ClientException.class,
                                () -> new ElytraGlideSpec(0.0F, null, 99).validate())
                        .code());
        assertEquals(
                "invalid_duration_ms",
                assertThrows(
                                ClientException.class,
                                () -> new ElytraGlideSpec(0.0F, null, 5_001).validate())
                        .code());
    }

    @Test
    void glideAcceptsBoundedControlsIndependently() {
        assertDoesNotThrow(() -> new ElytraGlideSpec(-90.0F, null, 100).validate());
        assertDoesNotThrow(() -> new ElytraGlideSpec(90.0F, 0.0F, 5_000).validate());
        assertDoesNotThrow(() -> new ElytraGlideSpec(null, -180.0F, 500).validate());
        assertDoesNotThrow(() -> new ElytraGlideSpec(null, 180.0F, 500).validate());
    }

    @Test
    void landDefaultsToFiveSecondsAndEnforcesBounds() {
        assertEquals(5_000, new ElytraLandSpec().durationMs());
        assertDoesNotThrow(() -> new ElytraLandSpec(100).validate());
        assertDoesNotThrow(() -> new ElytraLandSpec(15_000).validate());
        assertEquals(
                "invalid_duration_ms",
                assertThrows(
                                ClientException.class,
                                () -> new ElytraLandSpec(99).validate())
                        .code());
        assertEquals(
                "invalid_duration_ms",
                assertThrows(
                                ClientException.class,
                                () -> new ElytraLandSpec(15_001).validate())
                        .code());
    }

    @Test
    void scanOptionsDefaultsAndValidation() {
        ElytraScanOptions defaults = ElytraScanOptions.defaults();
        assertEquals(6.0, defaults.radius());
        assertEquals(32, defaults.depth());
        assertEquals(4, defaults.maxCandidates());
        assertThrows(
                IllegalArgumentException.class,
                () -> new ElytraScanOptions(1.0, 32, 4));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ElytraScanOptions(6.0, 3, 4));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ElytraScanOptions(6.0, 32, 9));
        assertFalse(Double.isNaN(defaults.radius()));
    }
}
