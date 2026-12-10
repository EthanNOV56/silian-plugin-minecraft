package dev.silian.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Shared outline-clip visibility check for block interactions. The clip starts
 * at the real eye position and must hit the expected block, so a sealed or
 * occluded block cannot be used even when it is within interaction range.
 */
final class BlockSight {
    /**
     * Distance the clip endpoint is pulled from the target face centre toward
     * the block centre. {@code level.clip} treats an endpoint exactly on a
     * block boundary as a precision edge case and can report a miss even when
     * the face is visible; 0.01 is well inside any full block, so it makes the
     * endpoint unambiguous without letting the ray skip an occluding wall.
     */
    static final double CLIP_INSET = 0.01;

    private BlockSight() {}

    static boolean hasLineOfSight(Level level, Entity viewer, Vec3 target, BlockPos expectedHit) {
        return viewer != null && hasLineOfSight(level, viewer, viewer.getEyePosition(), target, expectedHit);
    }

    /**
     * Visibility from an explicit eye position, used for hypothetical reach
     * stands that are not the player's current position. The viewer entity is
     * still the real player so vanilla clip semantics stay unchanged.
     */
    static boolean hasLineOfSight(
            Level level, Entity viewer, Vec3 eye, Vec3 target, BlockPos expectedHit) {
        if (level == null || viewer == null || eye == null || target == null) {
            return false;
        }
        Vec3 clipTarget = insetTowardCenter(target, expectedHit);
        HitResult hit = level.clip(new ClipContext(
                eye, clipTarget, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, viewer));
        return hit.getType() == HitResult.Type.BLOCK
                && ((BlockHitResult) hit).getBlockPos().equals(expectedHit);
    }

    /**
     * Pure snapshot line-of-sight check used by read-only status views.
     *
     * <p>The ray is a bounded Amanatides-Woo voxel traversal from the captured
     * eye position to the selected face centre. Every entered cell except the
     * target itself must be non-transparent; leaves are deliberately
     * transparent, matching the navigation DDA rule. This variant answers a
     * bounded snapshot fact; the live break/placement gates use the
     * {@code level.clip} overloads, so visibility is enforced against real
     * block shapes as an execution gate, not only reported as a fact.
     */
    static boolean hasLineOfSight(
            NavBlockView world, NavPlayerState eye, GatherBlock target, Direction face) {
        if (world == null || eye == null || target == null || face == null) {
            return false;
        }
        if (!world.isWithin(target.x(), target.y(), target.z())) {
            return false;
        }
        double startX = eye.x();
        double startY = eye.eyeY();
        double startZ = eye.z();
        double endX = target.x() + 0.5 + face.getStepX() * 0.5;
        double endY = target.y() + 0.5 + face.getStepY() * 0.5;
        double endZ = target.z() + 0.5 + face.getStepZ() * 0.5;
        double dx = endX - startX;
        double dy = endY - startY;
        double dz = endZ - startZ;
        if (dx * dx + dy * dy + dz * dz < 1.0E-9) {
            return true;
        }
        int x = floor(startX);
        int y = floor(startY);
        int z = floor(startZ);
        int targetX = target.x();
        int targetY = target.y();
        int targetZ = target.z();
        if (!world.isWithin(x, y, z)) {
            return false;
        }
        if (x == targetX && y == targetY && z == targetZ) {
            return true;
        }
        if (world.kindAt(x, y, z).isOpaque()) {
            return false;
        }
        int stepX = Integer.compare(targetX, x);
        int stepY = Integer.compare(targetY, y);
        int stepZ = Integer.compare(targetZ, z);
        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);
        double tMaxX = stepX == 0
                ? Double.POSITIVE_INFINITY
                : Math.abs((stepX > 0 ? x + 1.0 - startX : startX - x) / dx);
        double tMaxY = stepY == 0
                ? Double.POSITIVE_INFINITY
                : Math.abs((stepY > 0 ? y + 1.0 - startY : startY - y) / dy);
        double tMaxZ = stepZ == 0
                ? Double.POSITIVE_INFINITY
                : Math.abs((stepZ > 0 ? z + 1.0 - startZ : startZ - z) / dz);
        for (int step = 0; step < MAX_RAY_STEPS; step++) {
            double t = Math.min(Math.min(tMaxX, tMaxY), tMaxZ);
            if (!Double.isFinite(t) || t > 1.0 + 1.0E-9) {
                return false;
            }
            if (tMaxX <= t + 1.0E-12) {
                x += stepX;
                tMaxX += tDeltaX;
            }
            if (tMaxY <= t + 1.0E-12) {
                y += stepY;
                tMaxY += tDeltaY;
            }
            if (tMaxZ <= t + 1.0E-12) {
                z += stepZ;
                tMaxZ += tDeltaZ;
            }
            if (x == targetX && y == targetY && z == targetZ) {
                return true;
            }
            if (!world.isWithin(x, y, z) || world.kindAt(x, y, z).isOpaque()) {
                return false;
            }
        }
        return false;
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    /** Hard traversal bound for the bounded status/reach distances (at most 8). */
    private static final int MAX_RAY_STEPS = 64;

    /**
     * Moves the clip endpoint {@link #CLIP_INSET} toward the expected block
     * centre so an endpoint on the exact face boundary ends up inside the
     * block. The offset never exceeds the remaining distance and never moves
     * more than {@link #CLIP_INSET}, so an endpoint outside the block stays
     * outside. A target already at the centre (or within one inset of it) is
     * returned unchanged; aim and distance calculations keep using the
     * original face centre.
     */
    static Vec3 insetTowardCenter(Vec3 target, BlockPos expectedHit) {
        if (target == null || expectedHit == null) {
            return target;
        }
        Vec3 center = Vec3.atCenterOf(expectedHit);
        Vec3 toCenter = center.subtract(target);
        double distanceSqr = toCenter.lengthSqr();
        if (distanceSqr <= CLIP_INSET * CLIP_INSET) {
            return target;
        }
        double distance = Math.sqrt(distanceSqr);
        return target.add(toCenter.scale(Math.min(CLIP_INSET, distance) / distance));
    }
}
