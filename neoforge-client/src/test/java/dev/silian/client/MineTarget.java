package dev.silian.client;

import java.util.List;
import net.minecraft.core.Direction;

/**
 * One visible mine candidate plus ordered safe stands and the face used to
 * reach it. The first stand is preferred; the controller may try the next
 * stand when navigation to the first one fails, before discarding the target.
 * surfaceStand is the safe stand to return to after mining from directly above
 * the target; null means no adjacent surface stand exists.
 */
record MineTarget(
        GatherBlock block,
        Direction face,
        List<NavPoint> stands,
        NavPoint surfaceStand,
        double distance) {
    MineTarget {
        stands = List.copyOf(stands);
    }

    /** Preferred stand (backwards-compatible convenience). */
    NavPoint stand() {
        return stands.isEmpty() ? null : stands.get(0);
    }

    NavPoint stand(int index) {
        return index >= 0 && index < stands.size() ? stands.get(index) : null;
    }
}
