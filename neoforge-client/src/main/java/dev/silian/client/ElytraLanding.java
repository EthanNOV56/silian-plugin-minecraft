package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * One safe landing candidate. {@code x/y/z} are the stand position (the block
 * directly above the supporting surface). {@code distance} is the horizontal
 * player distance, {@code below} is how far the stand is below the player
 * feet, {@code flat} means the eight horizontal neighbours expose the same
 * surface height (a plateau rather than a one-block pillar top), and
 * {@code score} is the bounded ordering key (lower is better).
 *
 * <p>Candidates are facts, not a route. L1/L0 still decide whether, when and
 * where to fly; E7's land primitive only glides toward one of these points.
 */
public record ElytraLanding(
        int x,
        int y,
        int z,
        String block,
        double distance,
        double below,
        boolean flat,
        double score) {

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("x", x);
        json.addProperty("y", y);
        json.addProperty("z", z);
        json.addProperty("block", block);
        json.addProperty("distance", distance);
        json.addProperty("below", below);
        json.addProperty("flat", flat);
        json.addProperty("score", score);
        return json;
    }
}
