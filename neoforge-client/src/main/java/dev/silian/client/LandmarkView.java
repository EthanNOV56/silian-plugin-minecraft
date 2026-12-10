package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Additive read-only {@code views.landmark} payload.
 *
 * <p>Every landmark is a bounded fact for L1: a stable {@code kind}, one
 * anchor, the {@code source} that produced it, the signature counts behind it,
 * and a {@code confidence} in {@code [0,1]}. The view never navigates, never
 * computes a long-distance path, never calls {@code /locate}, never reads a
 * seed and never asks the server for structure data. A
 * {@code source=map_component} landmark comes from the
 * {@code minecraft:map_decorations} component of a map item the client already
 * holds; it is the only source allowed to carry {@code structure_id}. Other
 * landmarks only carry block/entity signature evidence, so an absent
 * {@code structure_id} is meaningful and is never guessed.
 *
 * <p>{@code reason} is {@code not_found} only when the requested kinds produced
 * no landmark at all; {@code truncated} means the {@code max} cap dropped
 * landmarks, while {@code scan_truncated} means the bounded capture hit one of
 * its internal cell/section caps (evidence is then a lower bound).
 */
record LandmarkView(
        double radius,
        int max,
        List<String> kinds,
        int matched,
        boolean truncated,
        boolean scanTruncated,
        int chunks,
        int sections,
        int paletteHits,
        int cells,
        int villagers,
        int mapItems,
        String reason,
        List<Landmark> landmarks) {

    static final String SOURCE_MAP_COMPONENT = "map_component";
    static final String SOURCE_BLOCK_SIGNATURE = "block_signature";

    LandmarkView {
        kinds = kinds == null ? List.of() : List.copyOf(kinds);
        landmarks = landmarks == null ? List.of() : List.copyOf(landmarks);
    }

    static LandmarkView empty(StatusQuery.Landmark spec) {
        return new LandmarkView(
                spec.radius(),
                spec.max(),
                spec.kinds(),
                0,
                false,
                false,
                0,
                0,
                0,
                0,
                0,
                0,
                "not_found",
                List.of());
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("radius", radius);
        json.addProperty("max", max);
        JsonArray kindArray = new JsonArray();
        for (String kind : kinds) {
            kindArray.add(kind);
        }
        json.add("kinds", kindArray);
        json.addProperty("matched", matched);
        json.addProperty("truncated", truncated);
        json.addProperty("scan_truncated", scanTruncated);
        JsonObject scanned = new JsonObject();
        scanned.addProperty("chunks", chunks);
        scanned.addProperty("sections", sections);
        scanned.addProperty("palette_hits", paletteHits);
        scanned.addProperty("cells", cells);
        scanned.addProperty("villagers", villagers);
        scanned.addProperty("map_items", mapItems);
        json.add("scanned", scanned);
        json.addProperty("reason", reason);
        JsonArray array = new JsonArray();
        for (Landmark landmark : landmarks) {
            array.add(landmark.toJson());
        }
        json.add("landmarks", array);
        return json;
    }

    static LandmarkView from(
            StatusQuery.Landmark spec,
            LandmarkScanner.Result result,
            int chunks,
            int sections,
            int paletteHits,
            int cells,
            int villagers,
            int mapItems,
            boolean scanTruncated) {
        return new LandmarkView(
                spec.radius(),
                spec.max(),
                spec.kinds(),
                result.matched(),
                result.truncated(),
                scanTruncated,
                chunks,
                sections,
                paletteHits,
                cells,
                villagers,
                mapItems,
                result.landmarks().isEmpty() ? "not_found" : null,
                result.landmarks());
    }
}

/**
 * One landmark anchor. {@code y} is null and {@code dimension} is null only for
 * exploration-map landmarks: the map-decorations component stores the target
 * block X/Z but not Y or the dimension. Signature landmarks always know both
 * because they were read from the current loaded dimension.
 */
record LandmarkAnchor(int x, Integer y, int z, String dimension) {
    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("x", x);
        if (y == null) {
            json.add("y", JsonNull.INSTANCE);
        } else {
            json.addProperty("y", y);
        }
        json.addProperty("z", z);
        if (dimension == null) {
            json.add("dimension", JsonNull.INSTANCE);
        } else {
            json.addProperty("dimension", dimension);
        }
        return json;
    }
}

/**
 * One landmark fact. {@code distance_basis} is {@code 3d} when the anchor has a
 * known Y and {@code horizontal} for map-component anchors; L1 must not treat
 * the horizontal form as a walkable distance. {@code within_radius} is a fact
 * about the requested bounded scan radius, not a claim that navigation can
 * reach the anchor.
 */
record Landmark(
        String kind,
        String source,
        LandmarkAnchor anchor,
        double distance,
        String distanceBasis,
        boolean withinRadius,
        double confidence,
        int evidenceCount,
        JsonObject evidence,
        String structureId) {

    static final String DISTANCE_3D = "3d";
    static final String DISTANCE_HORIZONTAL = "horizontal";

    Landmark {
        if (LandmarkKind.byId(kind) == null) {
            throw new IllegalArgumentException("unknown landmark kind: " + kind);
        }
        if (!LandmarkView.SOURCE_MAP_COMPONENT.equals(source)
                && !LandmarkView.SOURCE_BLOCK_SIGNATURE.equals(source)) {
            throw new IllegalArgumentException("unknown landmark source: " + source);
        }
        if (structureId != null && !LandmarkView.SOURCE_MAP_COMPONENT.equals(source)) {
            throw new IllegalArgumentException(
                    "structure_id is only allowed for map_component landmarks");
        }
        if (anchor == null) {
            throw new IllegalArgumentException("landmark anchor is required");
        }
        if (!Double.isFinite(confidence) || confidence < 0.0 || confidence > 1.0) {
            throw new IllegalArgumentException("confidence must be in [0,1]");
        }
        evidence = evidence == null ? new JsonObject() : (JsonObject) evidence.deepCopy();
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("kind", kind);
        json.addProperty("source", source);
        json.add("anchor", anchor.toJson());
        json.addProperty("distance", distance);
        json.addProperty("distance_basis", distanceBasis);
        json.addProperty("within_radius", withinRadius);
        json.addProperty("confidence", confidence);
        json.addProperty("evidence_count", evidenceCount);
        json.add("evidence", evidence);
        if (structureId != null) {
            json.addProperty("structure_id", structureId);
        }
        return json;
    }
}
