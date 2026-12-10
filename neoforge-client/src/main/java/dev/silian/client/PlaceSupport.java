package dev.silian.client;

import net.minecraft.core.Direction;

/**
 * One placement candidate: the supporting block, the face that is clicked and
 * the resulting target cell. {@code hitX/Y/Z} is the click point on the support
 * shape used for reach and line-of-sight checks.
 */
record PlaceSupport(
        int baseX,
        int baseY,
        int baseZ,
        Direction face,
        int x,
        int y,
        int z,
        double hitX,
        double hitY,
        double hitZ) {
    /** Candidate on a full block face, with a full-block centre click point. */
    static PlaceSupport of(int baseX, int baseY, int baseZ, Direction face) {
        int x = baseX + face.getStepX();
        int y = baseY + face.getStepY();
        int z = baseZ + face.getStepZ();
        double hitX = baseX + 0.5 + face.getStepX() * 0.5;
        double hitY = baseY + 0.5 + face.getStepY() * 0.5;
        double hitZ = baseZ + 0.5 + face.getStepZ() * 0.5;
        return new PlaceSupport(baseX, baseY, baseZ, face, x, y, z, hitX, hitY, hitZ);
    }

    GatherBlock target() {
        return new GatherBlock(x, y, z);
    }

    String faceName() {
        return face.getName();
    }
}
