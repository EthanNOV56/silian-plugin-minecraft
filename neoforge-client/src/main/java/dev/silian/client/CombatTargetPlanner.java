package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pure target selection and nearby-player safety rules shared by the PvE and
 * allowlisted-duel modes.
 *
 * <p>PvE never returns a player: the selected profile decides which entity
 * types are legal. {@link CombatTargetProfile#HOSTILE} keeps the historical
 * vanilla hostile allowlist (creepers, neutral mobs, flying mobs, bosses and
 * unknown types are skipped); {@link CombatTargetProfile#PASSIVE} only accepts
 * the ten common farm animals, {@link CombatTargetProfile#CREEPER} only
 * creepers and {@link CombatTargetProfile#TEST_ALL} the union. Villagers, pets,
 * players and unknown types are never candidates. Duel returns only the
 * configured opponent UUID, requires the L2 allowlist fact and is hostile-only.
 * After profile/duel/allowlist/leash filtering, the planner delegates the
 * primary choice to {@link CombatTargetSelector}: a higher threat class
 * (explosion, late draw, melee swing, held ranged weapon) can replace the
 * current target, while same-class candidates keep the current target as
 * hysteresis. The planner itself only supplies the already-filtered candidates
 * and the non-target creeper/player facts.
 */
final class CombatTargetPlanner {
    static final double LEASH_MULTIPLIER = 1.25;
    static final double PLAYER_PAUSE_RADIUS = 6.0;
    static final double PLAYER_STOP_RADIUS = 3.0;
    static final double SWEEP_RADIUS = 3.0;

    /**
     * Explicit PvE allowlist (entity type ids). Unknown/modded hostiles, flying
     * mobs, neutral mobs, bosses, creepers, endermen, piglins and zombified
     * piglins are never added here.
     */
    static final Set<String> PVE_TYPES = Set.of(
            "minecraft:zombie",
            "minecraft:zombie_villager",
            "minecraft:husk",
            "minecraft:drowned",
            "minecraft:skeleton",
            "minecraft:stray",
            "minecraft:bogged",
            "minecraft:spider",
            "minecraft:cave_spider",
            "minecraft:witch",
            "minecraft:pillager",
            "minecraft:vindicator",
            "minecraft:evoker",
            "minecraft:illusioner",
            "minecraft:ravager",
            "minecraft:blaze",
            "minecraft:slime",
            "minecraft:magma_cube",
            "minecraft:silverfish",
            "minecraft:endermite",
            "minecraft:hoglin",
            "minecraft:zoglin",
            "minecraft:wither_skeleton",
            "minecraft:piglin_brute");

    /**
     * Benchmark-only passive profile: common farm animals. Villagers, pets
     * (wolves/cats/parrots), horses' non-listed variants and players are
     * deliberately absent.
     */
    static final Set<String> PASSIVE_TYPES = Set.of(
            "minecraft:cow",
            "minecraft:sheep",
            "minecraft:pig",
            "minecraft:chicken",
            "minecraft:rabbit",
            "minecraft:horse",
            "minecraft:donkey",
            "minecraft:mule",
            "minecraft:llama",
            "minecraft:trader_llama");

    static final String CREEPER_TYPE = "minecraft:creeper";

    private CombatTargetPlanner() {}

    record Plan(
            CombatTarget target,
            int candidates,
            boolean retained,
            double nearestOtherPlayerDistance,
            boolean attackPaused,
            boolean mustStop,
            boolean thirdPartyNearby,
            double nearestCreeperDistance,
            boolean creeperSwelling,
            double nearestOtherCreeperDistance,
            boolean otherCreeperSwelling) {
        static Plan empty() {
            return new Plan(
                    null,
                    0,
                    false,
                    Double.POSITIVE_INFINITY,
                    false,
                    false,
                    false,
                    Double.POSITIVE_INFINITY,
                    false,
                    Double.POSITIVE_INFINITY,
                    false);
        }

        boolean creeperPresent() {
            return Double.isFinite(nearestCreeperDistance);
        }

        boolean otherCreeperPresent() {
            return Double.isFinite(nearestOtherCreeperDistance);
        }
    }

    static Plan plan(
            String mode,
            List<CombatTarget> targets,
            int currentEntityId,
            UUID opponent,
            Set<UUID> allowlist,
            int radius) {
        return plan(mode, targets, currentEntityId, opponent, allowlist, radius, null);
    }

    static Plan plan(
            String mode,
            List<CombatTarget> targets,
            int currentEntityId,
            UUID opponent,
            Set<UUID> allowlist,
            int radius,
            CombatTargetProfile requestedProfile) {
        return plan(
                mode,
                targets,
                currentEntityId,
                opponent,
                allowlist,
                radius,
                requestedProfile,
                0);
    }

    static Plan plan(
            String mode,
            List<CombatTarget> targets,
            int currentEntityId,
            UUID opponent,
            Set<UUID> allowlist,
            int radius,
            CombatTargetProfile requestedProfile,
            int tick) {
        if (targets == null || targets.isEmpty() || radius <= 0) {
            return Plan.empty();
        }
        boolean pve = CombatSpec.MODE_PVE.equals(mode);
        boolean duel = CombatSpec.MODE_DUEL.equals(mode);
        if (!pve && !duel) {
            return Plan.empty();
        }
        CombatTargetProfile profile =
                requestedProfile == null ? CombatTargetProfile.HOSTILE : requestedProfile;
        if (duel && profile != CombatTargetProfile.HOSTILE) {
            return Plan.empty();
        }
        double leash = radius * LEASH_MULTIPLIER;
        List<CombatTarget> candidates =
                legalCandidates(targets, opponent, allowlist, leash, profile, duel);
        double nearestCreeper = Double.POSITIVE_INFINITY;
        boolean creeperSwelling = false;
        double nearestOtherPlayer = Double.POSITIVE_INFINITY;
        for (CombatTarget target : targets) {
            if (target == null || !target.alive()) {
                continue;
            }
            if (target.creeper() && target.distance() <= leash) {
                nearestCreeper = Math.min(nearestCreeper, target.distance());
                creeperSwelling |= target.swelling();
            }
            if (target.player()
                    && target.distance() <= leash
                    && (!duel || target.uuid() == null || !target.uuid().equals(opponent))) {
                nearestOtherPlayer = Math.min(nearestOtherPlayer, target.distance());
            }
        }

        CombatTarget selected;
        boolean retained;
        if (pve) {
            // PvE target commitment: keep the current target while it is
            // alive/legal/fightable; only a body already in attack reach (or a
            // closing melee body that will reach us first) replaces a current
            // target that cannot be attacked. No class priority, creeper focus
            // or line-of-sight gate.
            CombatTarget previous = null;
            for (CombatTarget candidate : targets) {
                if (candidate != null && candidate.entityId() == currentEntityId) {
                    previous = candidate;
                    break;
                }
            }
            selected = PveCombatPolicy.chooseTarget(candidates, previous);
            retained = selected != null && selected.entityId() == currentEntityId;
        } else {
            CombatTargetSelector.Selection selection =
                    CombatTargetSelector.select(candidates, currentEntityId, tick);
            selected = selection.primary();
            retained = selection.retained();
        }

        // Non-target creepers keep the historical 6/4 pause-and-shield rules.
        // The engaged creeper is governed by CombatCreeperPolicy instead.
        double nearestOtherCreeper = Double.POSITIVE_INFINITY;
        boolean otherCreeperSwelling = false;
        int selectedId = selected == null ? Integer.MIN_VALUE : selected.entityId();
        for (CombatTarget target : targets) {
            if (target == null
                    || !target.alive()
                    || !target.creeper()
                    || target.entityId() == selectedId
                    || target.distance() > leash) {
                continue;
            }
            nearestOtherCreeper = Math.min(nearestOtherCreeper, target.distance());
            otherCreeperSwelling |= target.swelling();
        }

        boolean thirdPartyNearby = duel && nearestOtherPlayer <= SWEEP_RADIUS;
        boolean attackPaused = duel ? thirdPartyNearby : nearestOtherPlayer <= PLAYER_PAUSE_RADIUS;
        boolean mustStop = !duel && nearestOtherPlayer <= PLAYER_STOP_RADIUS;
        return new Plan(
                selected,
                candidates.size(),
                retained,
                nearestOtherPlayer,
                attackPaused,
                mustStop,
                thirdPartyNearby,
                nearestCreeper,
                creeperSwelling,
                nearestOtherCreeper,
                otherCreeperSwelling);
    }

    /**
     * Legal target candidates for the active profile and leash. Used by the
     * controller to build {@link CombatFacts#targets()} without a second scan;
     * {@link #plan} uses the same filter.
     */
    static List<CombatTarget> legalCandidates(
            List<CombatTarget> targets,
            UUID opponent,
            Set<UUID> allowlist,
            double leash,
            CombatTargetProfile profile) {
        return legalCandidates(targets, opponent, allowlist, leash, profile, false);
    }

    private static List<CombatTarget> legalCandidates(
            List<CombatTarget> targets,
            UUID opponent,
            Set<UUID> allowlist,
            double leash,
            CombatTargetProfile profile,
            boolean duel) {
        List<CombatTarget> candidates = new ArrayList<>();
        if (targets == null) {
            return candidates;
        }
        for (CombatTarget target : targets) {
            if (target == null || !target.alive()) {
                continue;
            }
            if (!isCandidate(target, duel, opponent, allowlist, leash, profile)) {
                continue;
            }
            candidates.add(target);
        }
        return candidates;
    }

    private static boolean isCandidate(
            CombatTarget target,
            boolean duel,
            UUID opponent,
            Set<UUID> allowlist,
            double leash,
            CombatTargetProfile profile) {
        if (target.distance() > leash) {
            return false;
        }
        if (duel) {
            if (!target.player() || target.uuid() == null || !target.uuid().equals(opponent)) {
                return false;
            }
            if (!target.allowlisted() && (allowlist == null || !allowlist.contains(target.uuid()))) {
                return false;
            }
            return true;
        }
        if (target.player()) {
            return false;
        }
        String type = normalizeType(target.type());
        boolean hostile = profile.allowsHostile()
                && target.monster()
                && (target.creeper() || PVE_TYPES.contains(type));
        boolean creeper = profile.allowsCreeper() && CREEPER_TYPE.equals(type);
        boolean passive = profile.allowsPassive() && PASSIVE_TYPES.contains(type);
        return hostile || creeper || passive;
    }

    static String normalizeType(String type) {
        if (type == null || type.isEmpty()) {
            return "";
        }
        return type.indexOf(':') >= 0 ? type : "minecraft:" + type;
    }
}
