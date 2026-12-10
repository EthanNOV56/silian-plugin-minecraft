package dev.silian.client;

import java.util.List;
import net.minecraft.core.Direction;

/**
 * Client-thread world gates used by the L2 single-block break primitive. The
 * break controller owns no navigation, pickup or inventory behaviour, so these
 * are the only extra world reads it needs beyond {@link GatherBody}'s shared
 * break session.
 */
interface BreakBody extends GatherBody {
    /** Registered block id at the target, or null when the chunk is not loaded. */
    String blockIdAt(GatherBlock block) throws ClientException;

    /** Vanilla destroy speed (hardness); a negative value means unbreakable. */
    float destroySpeed(GatherBlock block) throws ClientException;

    /** Distance from the player's eye to the block centre. */
    double distanceFromEye(GatherBlock block) throws ClientException;

    /**
     * Open exposed faces ordered by the distance from the player's eye to the
     * face centre. Empty when every neighbouring cell is sealed. Exposure is a
     * candidate set, not proof of visibility; the controller still checks
     * {@link #hasLineOfSight(GatherBlock, Direction)} on these faces.
     */
    List<Direction> exposedFaces(GatherBlock block) throws ClientException;

    /**
     * Whether the current player's eye can actually see the centre of the given
     * target face. The live body casts an outline clip that must hit the target
     * block; MISS or a wall/other block in between is not visible. The default
     * {@code true} preserves fake and legacy bodies that do not model a level;
     * the live {@code MinecraftGatherBody} overrides it. This is a mining
     * sightline check, not a full entity/attack ray.
     */
    default boolean hasLineOfSight(GatherBlock block, Direction face) {
        return true;
    }

    /** True when any of the six neighbours is lava or fire. */
    boolean hazardAdjacent(GatherBlock block) throws ClientException;
}
