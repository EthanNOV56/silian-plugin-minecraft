package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;

/**
 * Test-scope visibility policy for historical gather/mine fixture analysis.
 * The dedicated gather/mine RPCs were retired; production does not reference
 * this class. v1 deliberately uses the cheap "at least one open face" rule:
 * a block is targetable only if one of its six
 * neighbours is air or a non-colliding passable block. Fully sealed blocks are
 * never selected, so the bot cannot see through solid rock.
 *
 * <p>Known feature, not a bug: a block exposed to an underground cave still
 * counts as visible from the surface.
 */
final class GatherVisibility {
    private GatherVisibility() {}

    static boolean isOpen(NavBlockKind kind) {
        return kind.isPassable();
    }

    static boolean isExposed(NavWorldSnapshot world, int x, int y, int z) {
        for (Direction direction : Direction.values()) {
            if (isOpen(world.kindAt(
                    x + direction.getStepX(),
                    y + direction.getStepY(),
                    z + direction.getStepZ()))) {
                return true;
            }
        }
        return false;
    }

    static boolean isOpenAt(NavWorldSnapshot world, int x, int y, int z, Direction direction) {
        return isOpen(world.kindAt(
                x + direction.getStepX(),
                y + direction.getStepY(),
                z + direction.getStepZ()));
    }

    static List<Direction> exposedFaces(NavWorldSnapshot world, int x, int y, int z) {
        List<Direction> faces = new ArrayList<>(6);
        for (Direction direction : Direction.values()) {
            if (isOpenAt(world, x, y, z, direction)) {
                faces.add(direction);
            }
        }
        return faces;
    }
}
