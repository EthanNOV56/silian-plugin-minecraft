package dev.silian.client;

import com.google.gson.JsonObject;
import java.util.Locale;
import net.minecraft.core.Direction;

/**
 * Read-only answer to "where can I stand to reach this block?". A reachable
 * result carries the foot position, the selected exposed face and the
 * eye-to-block-centre distance; an unreachable result carries one of
 * {@link BlockReachPlanner}'s soft reasons and leaves all positional fields
 * null so callers never act on a partial plan.
 *
 * <p>{@code returnable}/{@code pathLength} are additive: they are present only
 * when the caller requested {@code check_return}. An unchecked plan leaves both
 * null and serializes neither key, so old clients and old responses are
 * unchanged. {@code no_return} marks {@code returnable=false}; a successful
 * checked plan ships {@code true} plus the BFS path length.
 */
public record BlockReachResult(
        String block,
        int x,
        int y,
        int z,
        boolean reachable,
        NavPoint stand,
        Direction face,
        Double distance,
        String error,
        Boolean returnable,
        Integer pathLength) {

    static BlockReachResult reachable(
            String block, GatherBlock target, NavPoint stand, Direction face, double distance) {
        return reachable(block, target, stand, face, distance, null, null);
    }

    static BlockReachResult reachable(
            String block,
            GatherBlock target,
            NavPoint stand,
            Direction face,
            double distance,
            Boolean returnable,
            Integer pathLength) {
        return new BlockReachResult(
                block,
                target.x(),
                target.y(),
                target.z(),
                true,
                stand,
                face,
                distance,
                null,
                returnable,
                pathLength);
    }

    static BlockReachResult unreachable(String block, GatherBlock target, String error) {
        return new BlockReachResult(
                block, target.x(), target.y(), target.z(), false, null, null, null, error, null, null);
    }

    /** All stands within reach exist but none has a bounded return path. */
    static BlockReachResult noReturn(String block, GatherBlock target) {
        return new BlockReachResult(
                block, target.x(), target.y(), target.z(), false, null, null, null, "no_return", false, null);
    }

    static String faceName(Direction face) {
        return face == null ? null : face.name().toLowerCase(Locale.ROOT);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        JsonObject target = new JsonObject();
        target.addProperty("id", block);
        target.addProperty("x", x);
        target.addProperty("y", y);
        target.addProperty("z", z);
        json.add("block", target);
        json.addProperty("reachable", reachable);
        if (stand == null) {
            json.add("stand", com.google.gson.JsonNull.INSTANCE);
        } else {
            JsonObject standJson = new JsonObject();
            standJson.addProperty("x", stand.x());
            standJson.addProperty("y", stand.y());
            standJson.addProperty("z", stand.z());
            json.add("stand", standJson);
        }
        json.addProperty("face", faceName(face));
        json.addProperty("distance", distance);
        json.addProperty("error", error);
        if (returnable != null) {
            json.addProperty("returnable", returnable);
        }
        if (pathLength != null) {
            json.addProperty("path_length", pathLength);
        }
        return json;
    }
}
