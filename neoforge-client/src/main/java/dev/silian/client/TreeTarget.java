package dev.silian.client;

import com.google.gson.JsonObject;

/** Selected navigation target. Tree targets carry both the trunk and a standable side node. */
public record TreeTarget(
        String kind,
        int trunkX,
        int trunkY,
        int trunkZ,
        int standX,
        int standY,
        int standZ,
        String blockId,
        double distance,
        double angle) {
    static TreeTarget point(int x, int y, int z, double distance) {
        return new TreeTarget("point", x, y, z, x, y, z, null, distance, 0.0);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("kind", kind);
        JsonObject trunk = new JsonObject();
        trunk.addProperty("x", trunkX);
        trunk.addProperty("y", trunkY);
        trunk.addProperty("z", trunkZ);
        json.add("trunk", trunk);
        JsonObject stand = new JsonObject();
        stand.addProperty("x", standX);
        stand.addProperty("y", standY);
        stand.addProperty("z", standZ);
        json.add("stand", stand);
        json.addProperty("block_id", blockId);
        json.addProperty("distance", distance);
        json.addProperty("angle", angle);
        return json;
    }

    @Override
    public String toString() {
        return "TreeTarget[kind=" + kind
                + ", trunk=" + trunkX + "," + trunkY + "," + trunkZ
                + ", stand=" + standX + "," + standY + "," + standZ
                + ", blockId=" + blockId
                + ", distance=" + distance
                + ", angle=" + angle
                + "]";
    }
}
