package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * Read-only payload for the {@code views.place} status view. Candidates are
 * generated around the captured player foot/yaw and filtered to the requested
 * yaw-relative sector. {@code support} is the clicked supporting block (null
 * when no support exists), {@code stand} is the existing {@link StandFinder}
 * stand near the target with the target/head cells excluded, and
 * {@code distance} is the existing eye-to-click-point placement distance.
 *
 * <p>M4b2 additive fields: {@code reach} is the effective placement distance
 * bound used by the {@code out_of_range} reason, {@code hotbar} reports whether
 * the requested block item is already carried in the hotbar/offhand, each
 * candidate carries an explicit {@code target} object plus the L2-computed
 * {@code yaw}/{@code pitch} aim angles. The legacy {@code x/y/z} fields stay for
 * source/JSON compatibility; L1 reads them only as the same target.
 *
 * <p>L1 may act only on {@code reason == null}. The actual
 * {@code POST /v1/block/place} still revalidates every world gate; this view
 * is planning data, never a place action.
 */
public record PlaceView(
        String block,
        String direction,
        double reach,
        Hotbar hotbar,
        List<Candidate> candidates,
        boolean truncated) {
    public PlaceView {
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }

    /** Legacy constructor without the additive reach/hotbar facts. */
    public PlaceView(String block, String direction, List<Candidate> candidates, boolean truncated) {
        this(block, direction, 0.0, null, candidates, truncated);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("block", block);
        json.addProperty("direction", direction);
        json.addProperty("reach", reach);
        if (hotbar == null) {
            json.add("hotbar", JsonNull.INSTANCE);
        } else {
            json.add("hotbar", hotbar.toJson());
        }
        JsonArray array = new JsonArray();
        for (Candidate candidate : candidates) {
            array.add(candidate.toJson());
        }
        json.add("candidates", array);
        json.addProperty("truncated", truncated);
        return json;
    }

    /**
     * Read-only hotbar/offhand facts for the requested block item. {@code slot}
     * is the first hotbar slot holding it (null when only the offhand holds it,
     * or when it is absent from both); {@code selected_slot} is the currently
     * carried hotbar index. The place primitive may still move items into the
     * hotbar through the separate equip action, so this is a planning hint.
     */
    public record Hotbar(String item, Integer slot, boolean offhand, int selectedSlot) {
        boolean inHotbar() {
            return offhand || slot != null;
        }

        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("item", item);
            json.addProperty("in_hotbar", inHotbar());
            if (slot == null) {
                json.add("slot", JsonNull.INSTANCE);
            } else {
                json.addProperty("slot", slot);
            }
            json.addProperty("offhand", offhand);
            json.addProperty("selected_slot", selectedSlot);
            return json;
        }
    }

    /** One placement proposal and its read-only safety facts. */
    public record Candidate(
            int x,
            int y,
            int z,
            Direction face,
            NavPoint support,
            NavPoint stand,
            Double distance,
            boolean hasLos,
            String reason,
            Double yaw,
            Double pitch) {
        /** Legacy constructor without the additive aim hint. */
        public Candidate(
                int x,
                int y,
                int z,
                Direction face,
                NavPoint support,
                NavPoint stand,
                Double distance,
                boolean hasLos,
                String reason) {
            this(x, y, z, face, support, stand, distance, hasLos, reason, null, null);
        }

        Candidate withStand(NavPoint stand) {
            return new Candidate(
                    x, y, z, face, support, stand, distance, hasLos, reason, yaw, pitch);
        }

        Candidate withAim(double yaw, double pitch) {
            return new Candidate(
                    x,
                    y,
                    z,
                    face,
                    support,
                    stand,
                    distance,
                    hasLos,
                    reason,
                    round(yaw),
                    round(pitch));
        }

        private static double round(double value) {
            return Math.round(value * 100.0) / 100.0;
        }

        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            JsonObject target = new JsonObject();
            target.addProperty("x", x);
            target.addProperty("y", y);
            target.addProperty("z", z);
            json.add("target", target);
            json.addProperty("face", BlockReachResult.faceName(face));
            if (support == null) {
                json.add("support", JsonNull.INSTANCE);
            } else {
                JsonObject supportJson = new JsonObject();
                supportJson.addProperty("x", support.x());
                supportJson.addProperty("y", support.y());
                supportJson.addProperty("z", support.z());
                json.add("support", supportJson);
            }
            if (stand == null) {
                json.add("stand", JsonNull.INSTANCE);
            } else {
                JsonObject standJson = new JsonObject();
                standJson.addProperty("x", stand.x());
                standJson.addProperty("y", stand.y());
                standJson.addProperty("z", stand.z());
                json.add("stand", standJson);
            }
            if (distance == null) {
                json.add("distance", JsonNull.INSTANCE);
            } else {
                json.addProperty("distance", distance);
            }
            json.addProperty("has_los", hasLos);
            if (yaw == null) {
                json.add("yaw", JsonNull.INSTANCE);
            } else {
                json.addProperty("yaw", yaw);
            }
            if (pitch == null) {
                json.add("pitch", JsonNull.INSTANCE);
            } else {
                json.addProperty("pitch", pitch);
            }
            json.addProperty("reason", reason);
            return json;
        }
    }
}
