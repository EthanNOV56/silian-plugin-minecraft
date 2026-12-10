package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;

/**
 * Additive multi-target reach response for {@code views.reach}. Candidates are
 * already ranked, bounded and visible (the live body injects the line-of-sight
 * predicate) by {@link ReachCandidatesPlanner}; coordinates are for L1 planning
 * only and must not be forwarded to L0. An empty list is a normal no-candidate
 * result, never a visibility error.
 *
 * <p>{@code filtered} is additive diagnostics: each reachable-but-rejected
 * target carries the same distance/score facts as a candidate plus a stable
 * {@code reason} ({@code player_too_far|out_of_reach|not_returnable|direction|
 * not_visible} or the planner's unreachable reason). {@code not_visible} means
 * the stand/face pair failed the injected line-of-sight predicate; an exposed
 * face is not necessarily a visible one. {@code max_walk} and {@code reach} echo
 * the effective bounds so a caller can explain why a candidate is missing.
 * Legacy callers that only read {@code candidates/truncated} are unaffected.
 */
public record ReachCandidatesResult(
        List<Candidate> candidates,
        boolean truncated,
        List<Rejected> filtered,
        double maxWalk,
        double reach) {
    public ReachCandidatesResult {
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        filtered = filtered == null ? List.of() : List.copyOf(filtered);
    }

    /** Legacy constructor: no filtered diagnostics, default bounds. */
    public ReachCandidatesResult(List<Candidate> candidates, boolean truncated) {
        this(
                candidates,
                truncated,
                List.of(),
                ReachCandidatesPlanner.DEFAULT_MAX_WALK,
                ReachCandidatesPlanner.DEFAULT_REACH);
    }

    public int filteredCount() {
        return filtered.size();
    }

    /** Stable filter reason counts, in first-seen order. */
    public Map<String, Integer> filteredReasons() {
        Map<String, Integer> reasons = new LinkedHashMap<>();
        for (Rejected rejected : filtered) {
            reasons.merge(rejected.reason(), 1, Integer::sum);
        }
        return reasons;
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("max_walk", maxWalk);
        json.addProperty("reach", reach);
        JsonArray array = new JsonArray();
        for (Candidate candidate : candidates) {
            array.add(candidate.toJson());
        }
        json.add("candidates", array);
        json.addProperty("truncated", truncated);
        json.addProperty("filtered_count", filtered.size());
        JsonArray filteredArray = new JsonArray();
        for (Rejected rejected : filtered) {
            filteredArray.add(rejected.toJson());
        }
        json.add("filtered", filteredArray);
        JsonObject reasons = new JsonObject();
        for (Map.Entry<String, Integer> entry : filteredReasons().entrySet()) {
            reasons.addProperty(entry.getKey(), entry.getValue());
        }
        json.add("filtered_reasons", reasons);
        return json;
    }

    /**
     * One ranked reach option. {@code distance} is the existing eye-to-block
     * centre distance; {@code stand_distance} repeats it explicitly for
     * diagnostics, {@code player_distance} is the actual foot-to-stand-centre
     * distance included in {@code score}.
     */
    public record Candidate(
            String block,
            int x,
            int y,
            int z,
            NavPoint stand,
            Direction face,
            double distance,
            Boolean returnable,
            double score,
            double playerDistance,
            double standDistance) {
        /**
         * Legacy constructor kept for source compatibility with old tests and
         * pre-diagnostic callers; it reports no player distance.
         */
        public Candidate(
                String block,
                int x,
                int y,
                int z,
                NavPoint stand,
                Direction face,
                double distance,
                Boolean returnable,
                double score) {
            this(block, x, y, z, stand, face, distance, returnable, score, 0.0, distance);
        }

        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("block", block);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            JsonObject standJson = new JsonObject();
            standJson.addProperty("x", stand.x());
            standJson.addProperty("y", stand.y());
            standJson.addProperty("z", stand.z());
            json.add("stand", standJson);
            json.addProperty("face", BlockReachResult.faceName(face));
            json.addProperty("distance", distance);
            json.addProperty("stand_distance", standDistance);
            json.addProperty("player_distance", playerDistance);
            if (returnable != null) {
                json.addProperty("returnable", returnable);
            }
            json.addProperty("score", score);
            // Accepted candidates have no rejection reason; filtered[] carries
            // the non-null stable reason token.
            json.add("reason", JsonNull.INSTANCE);
            return json;
        }
    }

    /**
     * One rejected reach target for diagnostics. Stand/distance/score are null
     * when the underlying plan was unreachable and never produced a stand.
     */
    public record Rejected(
            String block,
            int x,
            int y,
            int z,
            NavPoint stand,
            Direction face,
            Double standDistance,
            Double playerDistance,
            Double score,
            String reason) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("block", block);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            if (stand == null) {
                json.add("stand", JsonNull.INSTANCE);
            } else {
                JsonObject standJson = new JsonObject();
                standJson.addProperty("x", stand.x());
                standJson.addProperty("y", stand.y());
                standJson.addProperty("z", stand.z());
                json.add("stand", standJson);
            }
            json.addProperty("face", BlockReachResult.faceName(face));
            json.addProperty("distance", standDistance);
            json.addProperty("stand_distance", standDistance);
            json.addProperty("player_distance", playerDistance);
            json.addProperty("score", score);
            json.addProperty("reason", reason);
            return json;
        }
    }
}
