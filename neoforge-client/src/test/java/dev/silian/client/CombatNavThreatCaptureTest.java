package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.CombatNavThreat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * M5 L2 adapter: only hostile secondaries become navigation threats; players,
 * pets/passives, allowlisted/protected entities, corpses and the primary target
 * are filtered out.
 */
final class CombatNavThreatCaptureTest {

    private static final double PLAYER_X = 0.5;
    private static final double PLAYER_Y = 1.0;
    private static final double PLAYER_Z = 0.5;
    private static final double EYE = 1.62;
    private static final int PRIMARY_ID = 1;

    @Test
    void onlyLiveHostileSecondariesBecomeThreats() {
        UUID playerUuid = UUID.nameUUIDFromBytes("capture-player".getBytes());
        List<CombatTarget> scanned = List.of(
                primary(),                                     // id 1, excluded
                CombatFixtures.zombieAt(2, 2.0, 3.0, false),   // kept
                CombatFixtures.playerTarget(3, playerUuid, 3.0), // player, excluded
                passive(4),                                    // pet/passive, excluded
                allowlistedMonster(5),                         // protected, excluded
                deadMonster(6),                                // corpse, excluded
                CombatFixtures.zombieAt(7, 0.0, 12.0, false),  // beyond 10, excluded
                CombatFixtures.creeperTarget(8, 5.0, 0.5F, false), // kept
                CombatFixtures.rangedWeaponTarget(
                        9, "minecraft:skeleton", 6.0));        // kept

        List<CombatNavThreat> threats = CombatNavThreatCapture.fromScan(
                scanned, PLAYER_X, PLAYER_Y, PLAYER_Z, EYE, PRIMARY_ID, 10.0);

        assertEquals(3, threats.size());
        Set<String> types = threats.stream()
                .map(CombatNavThreat::type)
                .collect(Collectors.toSet());
        assertEquals(Set.of("minecraft:zombie", "minecraft:creeper", "minecraft:skeleton"), types);
        assertTrue(threats.stream().noneMatch(threat -> threat.x() == 0.0),
                "the primary target must not appear as a secondary");
        assertTrue(threats.stream().allMatch(threat -> threat.width() > 0.0
                        && threat.height() > 0.0),
                "body dimensions are captured for the AABB rasterisation");
    }

    @Test
    void theSecondaryListIsBoundedLikeKillAuraMaxTargets() {
        List<CombatTarget> scanned = new java.util.ArrayList<>();
        for (int id = 100; id < 100 + CombatNavThreatCapture.MAX_THREATS + 5; id++) {
            scanned.add(CombatFixtures.zombieAt(id, 0.0, 1.0, false));
        }

        List<CombatNavThreat> threats = CombatNavThreatCapture.fromScan(
                scanned, PLAYER_X, PLAYER_Y, PLAYER_Z, EYE, -1, 10.0);

        assertEquals(CombatNavThreatCapture.MAX_THREATS, threats.size());
    }

    @Test
    void creeperAndRangedBodiesGetTheirAvoidanceEnvelopes() {
        assertEquals(
                CombatCreeperPolicy.NORMAL_BLAST_RADIUS + CombatCreeperPolicy.CRITICAL_MARGIN,
                CombatNavThreatCapture.avoidanceRadius(
                        CombatFixtures.creeperTarget(8, 5.0, 0.5F, false)),
                1.0E-9);
        assertEquals(
                CombatCreeperPolicy.POWERED_BLAST_RADIUS + CombatCreeperPolicy.CRITICAL_MARGIN,
                CombatNavThreatCapture.avoidanceRadius(
                        CombatFixtures.creeperTarget(9, 5.0, 0.5F, true)),
                1.0E-9);
        assertEquals(
                CombatNavThreat.RANGED_AVOIDANCE_RADIUS,
                CombatNavThreatCapture.avoidanceRadius(
                        CombatFixtures.rangedWeaponTarget(
                                10, "minecraft:skeleton", 6.0)),
                1.0E-9);
        assertEquals(
                CombatNavThreat.MELEE_AVOIDANCE_RADIUS,
                CombatNavThreatCapture.avoidanceRadius(
                        CombatFixtures.zombieAt(11, 1.0, 1.0, false)),
                1.0E-9);
    }

    @Test
    void nullEmptyAndInvalidRadiusReturnNoThreats() {
        assertEquals(List.of(), CombatNavThreatCapture.fromScan(
                null, PLAYER_X, PLAYER_Y, PLAYER_Z, EYE, PRIMARY_ID, 10.0));
        assertEquals(List.of(), CombatNavThreatCapture.fromScan(
                List.of(), PLAYER_X, PLAYER_Y, PLAYER_Z, EYE, PRIMARY_ID, 10.0));
        assertEquals(List.of(), CombatNavThreatCapture.fromScan(
                List.of(CombatFixtures.zombieAt(2, 1.0, 1.0, false)),
                PLAYER_X, PLAYER_Y, PLAYER_Z, EYE, PRIMARY_ID, 0.0));
        assertEquals(List.of(), CombatNavThreatCapture.fromScan(
                List.of(CombatFixtures.zombieAt(2, 1.0, 1.0, false)),
                Double.NaN, PLAYER_Y, PLAYER_Z, EYE, PRIMARY_ID, 10.0));
    }

    private static CombatTarget primary() {
        return CombatFixtures.zombieAt(PRIMARY_ID, 0.0, 8.0, false);
    }

    private static CombatTarget passive(int id) {
        return CombatFixtures.target(
                id,
                "minecraft:wolf",
                UUID.nameUUIDFromBytes(("passive-" + id).getBytes()),
                3.0,
                false,
                false,
                false,
                false,
                true,
                10.0F,
                false,
                true,
                false,
                false,
                false);
    }

    private static CombatTarget allowlistedMonster(int id) {
        return CombatFixtures.target(
                id,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes(("allowlisted-" + id).getBytes()),
                3.0,
                false,
                true,
                false,
                true,
                true,
                10.0F,
                false,
                true,
                false,
                false,
                false);
    }

    private static CombatTarget deadMonster(int id) {
        return CombatFixtures.target(
                id,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes(("dead-" + id).getBytes()),
                3.0,
                false,
                true,
                false,
                false,
                false,
                0.0F,
                false,
                true,
                false,
                false,
                false);
    }
}
