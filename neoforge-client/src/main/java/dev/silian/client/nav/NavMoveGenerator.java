package dev.silian.client.nav;

import java.util.Objects;

/**
 * Generates legal edges from a foot node.
 *
 * <p>A dry standing node uses the M1 land rules:
 *
 * <ul>
 *   <li>a level walk, or a straight sprint when sprint is enabled and the
 *       forward run has clear space;</li>
 *   <li>a one-block jump, when the launch and landing above-head cells are
 *       clear and the landing is standable. A diagonal jump additionally
 *       requires both orthogonal side columns to pass for the foot and the head
 *       at the launch, raised, and landing levels;</li>
 *   <li>drops of 1 through {@link NavSettings#maxFallBlocks()}, when the
 *       destination column is clear through the landing layer and the landing is
 *       standable. A diagonal drop additionally checks the two orthogonal
 *       destination-side columns at every swept level, including the landing
 *       layer.</li>
 * </ul>
 *
 * <p>Level diagonal edges require the two orthogonal launch columns at foot and
 * head height (the classic no-corner-cut rule). The stricter layer checks above
 * apply only when the body also changes height.</p>
 *
 * <p>Opt-in families, all disabled by default except the M1 land rules:
 *
 * <ul>
 *   <li><b>water</b> ({@link NavSettings#allowWater()}): cardinal
 *       {@link NavMove#SWIM} between valid water columns, a same-level shore
 *       exit only from a shallow/surface node, a {@link NavMove#SWIM_UP} onto a
 *       one-block-higher shore, and vertical {@link NavMove#SWIM_UP}/
 *       {@link NavMove#SWIM_DOWN} inside a deep water column. A submerged node
 *       must swim up before walking out; lava is never swimmable; no parkour is
 *       generated from water;</li>
 *   <li><b>parkour</b> ({@link NavSettings#allowParkour()}): flat landing
 *       distances 2/3/4 ({@link NavMove#PARKOUR_1}/2/3), sprint-only
 *       one-block-higher landings at distances 2/3
 *       ({@link NavMove#PARKOUR_UP_1}/2), and a flat landing whose support is
 *       placed before the jump ({@link NavMove#PARKOUR_PLACE}, opt-in through
 *       {@link NavSettings#allowPlace()}). Sprint enables distance 4; without
 *       sprint the limit is distance 3; a soul-sand/magma support
 *       ({@link NavWorld#isSlowParkourLaunch}) limits it to distance 2.
 *       Downward parkour is never generated, a real hole is required, and the
 *       landing must be standable or placeable with clear headroom. Diagonal
 *       parkour is not generated;</li>
 *   <li><b>mining</b> ({@link NavSettings#allowBreak()}): a cardinal
 *       {@link NavMove#MINE} to an adjacent cell when exactly one of its foot
 *       and head cells is a solid obstacle, or a {@link NavMove#MINE_TWO}
 *       when both are solid obstacles. The destination must be standable once
 *       the one or two blocks are removed, the support below must stay solid,
 *       every block must pass {@link NavWorld#canBreak} and be unprotected, and
 *       the mining duration must be finite and non-negative. Liquid targets,
 *       danger, diagonal mining, mining the support below and walls of three or
 *       more blocks are never generated. This is a clean-room subset of
 *       Baritone's {@code MovementTraverse} mining branch;</li>
 *   <li><b>placement</b> ({@link NavSettings#allowPlace()}): a cardinal
 *       {@link NavMove#PLACE} that places one support block below an adjacent
 *       destination (a level bridge or a one-block step-up), the vertical
 *       {@link NavMove#PILLAR} self-scaffold (1x1, optional head break), the
 *       B2b {@link NavMove#BACKPLACE} sneak bridge when the only face is the
 *       support behind the player, and the parkour place landing. Each shape
 *       requires a loaded replaceable cell, a solid face, {@link
 *       NavWorld#canPlace}, no protection and a standable destination after the
 *       block appears; water/lava/danger are rejected. PLACE and BACKPLACE
 *       never place into the player's own column; PILLAR is the only
 *       own-column placement and uses the separate
 *       {@link NavWorld#canPlacePillar} hook;</li>
 *   <li><b>ladder</b> ({@link NavSettings#allowLadder()}): vertical
 *       {@link NavMove#LADDER_UP}/{@link NavMove#LADDER_DOWN} between
 *       ladder/vine cells (including hanging columns) and same-level ladder
 *       mount/dismount; the Baritone {@code LADDER_UP_ONE_COST} and
 *       {@code LADDER_DOWN_ONE_COST} are used;</li>
 *   <li><b>doors</b> ({@link NavSettings#allowDoor()}): a cardinal
 *       {@link NavMove#DOOR} into a closed wooden door column. The edge is an
 *       open operation, not a break; {@link NavWorld#isClosedDoor} and
 *       {@link NavWorld#canOpenDoor} are authoritative. A closed door is never
 *       entered by an ordinary walk/jump/fall/parkour edge.</li>
 * </ul>
 *
 * <p>Every block-operation edge only adds a plan marker: no generated edge
 * mutates the world. The executor owns the operation and live revalidation.
 */
public final class NavMoveGenerator {

    private static final int[][] DIRECTIONS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1},
        {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    private static final int[][] CARDINALS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1}
    };

    /** Largest parkour gap supported by the B2b generator (four-block landing). */
    static final int MAX_PARKOUR_GAP_BLOCKS = 3;

    /** Largest number of destination cells mined by one edge (B2a foot+head). */
    static final int MAX_MINE_BLOCKS = 2;

    /** Receives a generated edge. */
    @FunctionalInterface
    public interface MoveSink {
        void accept(int x, int y, int z, NavMove move, double cost);
    }

    private final NavWorld world;
    private final NavSettings settings;

    /** Creates a generator bound to one immutable world view and settings. */
    public NavMoveGenerator(NavWorld world, NavSettings settings) {
        this.world = Objects.requireNonNull(world, "world");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /** Emits every legal edge from {@code from}. */
    public void generate(NavNode from, MoveSink sink) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(sink, "sink");
        int x = from.x;
        int y = from.y;
        int z = from.z;
        if (NavStanding.isWaterNode(world, x, y, z, settings)) {
            generateSwim(x, y, z, sink);
            return;
        }
        boolean climbable = settings.allowLadder()
                && NavStanding.isClimbableNode(world, x, y, z, settings);
        // The source may be a start-only supported cell (slab/edge support),
        // so it is deliberately not required to be strictly standable here.
        generateLand(x, y, z, sink);
        if (climbable) {
            generateLadder(x, y, z, sink);
        }
    }

    private void generateLand(int x, int y, int z, MoveSink sink) {
        boolean launchHeadroom = NavStanding.isPassableBlock(world, x, y + 2, z);
        boolean currentStandable = settings.allowWater()
                && NavStanding.isStandable(world, x, y, z, settings);
        boolean climbableSource = settings.allowLadder()
                && NavStanding.isClimbableNode(world, x, y, z, settings);
        for (int[] direction : DIRECTIONS) {
            int dx = direction[0];
            int dz = direction[1];
            boolean diagonal = dx != 0 && dz != 0;
            if (diagonal && !settings.allowDiagonal()) {
                continue;
            }
            if (diagonal && !NavStanding.isCornerClear(world, x, y, z, dx, dz)) {
                continue;
            }
            int nx = x + dx;
            int nz = z + dz;

            if (NavStanding.isClosedDoorColumnAt(world, nx, y, nz)) {
                // A closed door cell is entered only through an explicit open
                // operation; no walk/jump/fall/parkour may sweep through it.
                if (!diagonal
                        && settings.allowDoor()
                        && NavStanding.isOpenableDoorColumn(world, settings, nx, y, nz)
                        && NavStanding.isStandable(world, nx, y, nz, settings)) {
                    sink.accept(nx, y, nz, NavMove.DOOR, NavCosts.moveCost(NavMove.DOOR, false));
                }
                continue;
            }

            if (NavStanding.isStandable(world, nx, y, nz, settings)) {
                NavMove move = settings.allowSprint() && !diagonal && canSprint(x, y, z, nx, nz, dx, dz)
                        ? NavMove.SPRINT
                        : NavMove.WALK;
                sink.accept(nx, y, nz, move, NavCosts.moveCost(move, diagonal));
            } else if (!diagonal
                    && settings.allowLadder()
                    && NavStanding.isClimbableNode(world, nx, y, nz, settings)) {
                // Stepping sideways into a ladder/vine: Baritone treats the
                // climbable cell as walkable. Cardinal only.
                sink.accept(nx, y, nz, NavMove.WALK, NavCosts.moveCost(NavMove.WALK, false));
            }

            if (launchHeadroom
                    && !climbableSource
                    && !NavStanding.isClosedDoorColumnAt(world, nx, y + 1, nz)
                    && NavStanding.isPassableBlock(world, nx, y + 3, nz)
                    && (!diagonal
                        || NavStanding.isDiagonalJumpClear(world, x, y, z, dx, dz))
                    && NavStanding.isStandable(world, nx, y + 1, nz, settings)) {
                sink.accept(nx, y + 1, nz, NavMove.JUMP_UP, NavCosts.moveCost(NavMove.JUMP_UP, diagonal));
            }

            int maxFall = Math.min(settings.maxFallBlocks(), 4);
            for (int fall = 1; fall <= maxFall; fall++) {
                int landingY = y - fall;
                if (landingY <= world.minY()) {
                    break;
                }
                if (!NavStanding.isDropColumnClear(world, x, y, z, dx, dz, fall)) {
                    continue;
                }
                if (NavStanding.isClosedDoorColumnAt(world, nx, landingY, nz)) {
                    continue;
                }
                if (NavStanding.isStandable(world, nx, landingY, nz, settings)) {
                    NavMove move = NavMove.fall(fall);
                    sink.accept(nx, landingY, nz, move, NavCosts.moveCost(move, diagonal));
                }
            }

            if (!diagonal && settings.allowWater()
                    && currentStandable
                    && NavStanding.isWaterNode(world, nx, y, nz, settings)) {
                sink.accept(nx, y, nz, NavMove.SWIM, NavCosts.moveCost(NavMove.SWIM, false));
            }

            if (!diagonal && settings.allowParkour() && launchHeadroom) {
                generateParkour(x, y, z, dx, dz, sink);
            }

            if (!diagonal && settings.allowBreak()) {
                generateMine(x, y, z, dx, dz, sink);
            }
            if (!diagonal && settings.allowPlace()) {
                generatePlace(x, y, z, dx, dz, sink);
                if (settings.allowBackplace()) {
                    generateBackplace(x, y, z, dx, dz, sink);
                }
            }
        }
        if (!climbableSource
                && settings.allowLadder()
                && world.isLoaded(x, y - 1, z)
                && world.kindAt(x, y - 1, z) == NavBlockKind.CLIMBABLE) {
            // Standing on top of a ladder and stepping down into the column.
            if (NavStanding.isClimbableNode(world, x, y - 1, z, settings)) {
                sink.accept(x, y - 1, z, NavMove.LADDER_DOWN,
                        NavCosts.moveCost(NavMove.LADDER_DOWN, false));
            } else if (NavStanding.isStandable(world, x, y - 1, z, settings)) {
                sink.accept(x, y - 1, z, NavMove.LADDER_DOWN,
                        NavCosts.moveCost(NavMove.LADDER_DOWN, false));
            }
        }
        if (settings.allowPlace()) {
            generatePillar(x, y, z, sink);
        }
    }

    /**
     * Emits vertical ladder moves from a climbable node. Horizontal ladder
     * entry/exit is covered by the ordinary cardinal walk branch (a climbable
     * cell is dry-passable); this method only adds the one-block up/down
     * traversals that a walk graph cannot express.
     */
    private void generateLadder(int x, int y, int z, MoveSink sink) {
        if (y + 1 <= world.maxY()
                && (NavStanding.isClimbableNode(world, x, y + 1, z, settings)
                    || NavStanding.isStandable(world, x, y + 1, z, settings))) {
            sink.accept(x, y + 1, z, NavMove.LADDER_UP,
                    NavCosts.moveCost(NavMove.LADDER_UP, false));
        }
        if (y - 1 > world.minY()
                && (NavStanding.isClimbableNode(world, x, y - 1, z, settings)
                    || NavStanding.isStandable(world, x, y - 1, z, settings))) {
            sink.accept(x, y - 1, z, NavMove.LADDER_DOWN,
                    NavCosts.moveCost(NavMove.LADDER_DOWN, false));
        }
    }

    /**
     * Emits one cardinal MINE edge when exactly one of the adjacent destination
     * foot/head cells is a solid obstacle, or one MINE_TWO edge when both are
     * solid obstacles. Both are clean-room subsets of Baritone 1.21.x
     * {@code MovementTraverse}'s mining branch: walk cost plus the mining
     * duration(s), without mining the support below.
     */
    private void generateMine(int x, int y, int z, int dx, int dz, MoveSink sink) {
        int nx = x + dx;
        int nz = z + dz;
        if (!world.isLoaded(nx, y, nz) || !world.isLoaded(nx, y + 1, nz)) {
            return;
        }
        boolean footBlocked = !NavStanding.isPassableBlock(world, nx, y, nz);
        boolean headBlocked = !NavStanding.isPassableBlock(world, nx, y + 1, nz);
        if (footBlocked && headBlocked) {
            generateMineTwo(x, y, z, nx, nz, sink);
            return;
        }
        if (!footBlocked && !headBlocked) {
            return;
        }
        int mineY = footBlocked ? y : y + 1;
        if (world.kindAt(nx, mineY, nz) != NavBlockKind.SOLID) {
            // Water, lava, danger, climbable and unloaded sentinels are never
            // mined even if the adapter would allow the block.
            return;
        }
        if (!world.isLoaded(nx, y - 1, nz)
                || world.kindAt(nx, y - 1, nz) != NavBlockKind.SOLID) {
            return;
        }
        if (!world.canBreak(nx, mineY, nz) || world.isProtected(nx, mineY, nz)) {
            return;
        }
        double breakBase = world.breakCost(nx, mineY, nz);
        if (!Double.isFinite(breakBase) || breakBase < 0.0) {
            return;
        }
        if (!NavStanding.isStandableAfterRemoval(world, settings, nx, y, nz, nx, mineY, nz)) {
            return;
        }
        sink.accept(nx, y, nz, NavMove.MINE,
                NavCosts.mineCost(breakBase, settings.breakCostScale()));
    }

    /**
     * Emits the B2a foot+head two-block MINE_TWO edge.
     *
     * <p>Both destination cells must be full {@link NavBlockKind#SOLID}
     * obstacles (never water/lava/danger/climbable), each must pass
     * {@link NavWorld#canBreak}, be unprotected and have a finite mining
     * duration, the support below the destination must stay solid, and the
     * destination must be standable after both are removed. This matches the
     * two {@code positionsToBreak} of Baritone's {@code MovementTraverse}.
     */
    private void generateMineTwo(int x, int y, int z, int nx, int nz, MoveSink sink) {
        if (!world.isLoaded(nx, y, nz) || !world.isLoaded(nx, y + 1, nz)) {
            return;
        }
        if (world.kindAt(nx, y, nz) != NavBlockKind.SOLID
                || world.kindAt(nx, y + 1, nz) != NavBlockKind.SOLID) {
            return;
        }
        if (!world.isLoaded(nx, y - 1, nz)
                || world.kindAt(nx, y - 1, nz) != NavBlockKind.SOLID) {
            return;
        }
        if (!world.canBreak(nx, y, nz) || world.isProtected(nx, y, nz)
                || !world.canBreak(nx, y + 1, nz) || world.isProtected(nx, y + 1, nz)) {
            return;
        }
        double footBreakBase = world.breakCost(nx, y, nz);
        double headBreakBase = world.breakCost(nx, y + 1, nz);
        if (!Double.isFinite(footBreakBase) || footBreakBase < 0.0
                || !Double.isFinite(headBreakBase) || headBreakBase < 0.0) {
            return;
        }
        if (!NavStanding.isStandableAfterRemovals(world, settings, nx, y, nz,
                java.util.List.of(
                        new NavBlockCell(nx, y, nz), new NavBlockCell(nx, y + 1, nz)))) {
            return;
        }
        sink.accept(nx, y, nz, NavMove.MINE_TWO,
                NavCosts.mineTwoCost(
                        footBreakBase, headBreakBase, settings.breakCostScale()));
    }

    /**
     * Emits the B2a vertical PILLAR self-scaffold. The only own-column
     * placement: one throwaway block at the source foot cell, one optional head
     * break, then a one-block jump. Always vertical, so it is generated once per
     * node rather than inside the cardinal loop.
     */
    private void generatePillar(int x, int y, int z, MoveSink sink) {
        NavPillar.Plan plan = NavPillar.plan(world, settings, x, y, z);
        if (plan == null) {
            return;
        }
        double headBreakBase = plan.minesHead() ? plan.headBreakBase() : 0.0;
        sink.accept(x, y + 1, z, NavMove.PILLAR,
                NavCosts.pillarCost(
                        plan.placeSurcharge(),
                        settings.placeCost(),
                        headBreakBase,
                        settings.breakCostScale()));
    }

    /**
     * Emits the two cardinal PLACE shapes: a level one-cell bridge and a
     * one-block step-up whose support is placed below the destination. Both use
     * the destination-under-cell as the placement cell, so the core never
     * places into the player's own column.
     */
    private void generatePlace(int x, int y, int z, int dx, int dz, MoveSink sink) {
        int nx = x + dx;
        int nz = z + dz;

        // Level bridge: destination is a gap column with a missing floor. A
        // destination whose only available face is the source column is the
        // sneak backplace shape, not an ordinary forward bridge.
        if (NavStanding.isPlacementDestination(world, settings, nx, y, nz)
                && !(settings.allowBackplace()
                    && NavStanding.isBackplaceDestination(
                            world, settings, x, y, z, nx, y, nz))) {
            sink.accept(nx, y, nz, NavMove.PLACE,
                    NavCosts.placeCost(world.placeCost(nx, y - 1, nz),
                            settings.placeCost(), NavMove.WALK));
        }

        // One-block step-up: the destination support is missing and is placed
        // at the destination foot level below it (Baritone MovementAscend's
        // placement branch), not under the player (MovementPillar).
        if (NavStanding.isPassableBlock(world, x, y + 2, z)
                && NavStanding.isPlacementDestination(world, settings, nx, y + 1, nz)) {
            sink.accept(nx, y + 1, nz, NavMove.PLACE,
                    NavCosts.placeCost(world.placeCost(nx, y, nz),
                            settings.placeCost(), NavMove.JUMP_UP));
        }
    }

    /**
     * Emits the B2b sneak backplace bridge. This is only legal when no ordinary
     * side face exists: the sole solid face is the support block behind the
     * player, so the bridge must be placed while backing off the gap and
     * sneaking. The placement cell is below the destination, never the player's
     * own foot cell.
     */
    private void generateBackplace(int x, int y, int z, int dx, int dz, MoveSink sink) {
        int nx = x + dx;
        int nz = z + dz;
        if (!NavStanding.isBackplaceDestination(world, settings, x, y, z, nx, y, nz)) {
            return;
        }
        sink.accept(nx, y, nz, NavMove.BACKPLACE,
                NavCosts.backplaceCost(
                        world.placeCost(nx, y - 1, nz), settings.placeCost()));
    }

    /**
     * Emits cardinal swimming edges from a valid water node. The same-level
     * shore exit is limited to a shallow (surface) node; a submerged swimmer
     * must use {@link NavMove#SWIM_UP} first. Diagonal swimming is deliberately
     * omitted, and no parkour edge is ever generated from water.
     */
    private void generateSwim(int x, int y, int z, MoveSink sink) {
        boolean surface = NavStanding.isShallowWaterNode(world, x, y, z, settings);
        for (int[] direction : CARDINALS) {
            int nx = x + direction[0];
            int nz = z + direction[1];
            if (NavStanding.isWaterNode(world, nx, y, nz, settings)) {
                sink.accept(nx, y, nz, NavMove.SWIM, NavCosts.moveCost(NavMove.SWIM, false));
            } else if (surface
                    && !NavStanding.isClosedDoorColumnAt(world, nx, y, nz)
                    && NavStanding.isStandable(world, nx, y, nz, settings)) {
                // Only a shallow/surface node may climb out sideways at its own
                // level; a submerged node must swim up first.
                sink.accept(nx, y, nz, NavMove.SWIM, NavCosts.moveCost(NavMove.SWIM, false));
            }
            if (!NavStanding.isClosedDoorColumnAt(world, nx, y + 1, nz)
                    && NavStanding.isStandable(world, nx, y + 1, nz, settings)) {
                sink.accept(nx, y + 1, nz, NavMove.SWIM_UP,
                        NavCosts.moveCost(NavMove.SWIM_UP, false));
            }
        }
        if (NavStanding.isWaterNode(world, x, y + 1, z, settings)) {
            sink.accept(x, y + 1, z, NavMove.SWIM_UP,
                    NavCosts.moveCost(NavMove.SWIM_UP, false));
        }
        if (NavStanding.isWaterNode(world, x, y - 1, z, settings)) {
            sink.accept(x, y - 1, z, NavMove.SWIM_DOWN,
                    NavCosts.moveCost(NavMove.SWIM_DOWN, false));
        }
    }

    /**
     * Emits the B2b Baritone {@code MovementParkour} subset for one cardinal
     * direction.
     *
     * <p>Distances are landing distances: {@code 2} is a one-cell gap,
     * {@code 3} a two-cell gap and {@code 4} a three-cell gap. The limit is
     * {@code 4} when sprint is enabled, {@code 3} otherwise, and {@code 2} from
     * soul sand/magma (the {@code isSlowParkourLaunch} fact). Only flat and
     * one-block-higher landings are generated; downward parkour is deliberately
     * absent because Baritone's movement never produces one.
     *
     * <p>A flat landing may be standable ground or (when placement is enabled)
     * a replaceable cell whose support is placed before the jump. The ascending
     * branch requires sprint, a solid cell at the launch level in the landing
     * column and a standable foot one block above it.
     */
    private void generateParkour(int x, int y, int z, int dx, int dz, MoveSink sink) {
        if (!settings.allowParkour()) {
            return;
        }
        if (world.kindAt(x, y, z) == NavBlockKind.WATER) {
            return;
        }
        if (world.isLoaded(x, y - 1, z)
                && world.kindAt(x, y - 1, z) == NavBlockKind.CLIMBABLE) {
            // MovementParkour rejects a climbable support: it cannot jump from it.
            return;
        }
        boolean slowLaunch = world.isLoaded(x, y - 1, z)
                && world.isSlowParkourLaunch(x, y - 1, z);
        int maxDistance = slowLaunch
                ? 2
                : (settings.allowSprint() ? MAX_PARKOUR_GAP_BLOCKS + 1 : 3);
        int placeDistance = 0;
        int placeX = 0;
        int placeZ = 0;
        for (int distance = 2; distance <= maxDistance; distance++) {
            int gap = distance - 1;
            if (!NavStanding.isGapClear(world, x, y, z, dx, dz, gap, settings)) {
                break;
            }
            // Baritone checks the y+3 apex only while continuing past an
            // intermediate gap cell, so the first gap cell is exempt.
            boolean apexClear = true;
            for (int step = 2; step <= gap; step++) {
                if (!NavStanding.isPassableBlock(
                        world, x + dx * step, y + 3, z + dz * step)) {
                    apexClear = false;
                    break;
                }
            }
            if (!apexClear) {
                break;
            }
            int landingX = x + dx * distance;
            int landingZ = z + dz * distance;

            if (settings.allowSprint()
                    && distance <= 3
                    && NavStanding.isParkourAscendLanding(world, settings, x, y, z, dx, dz, landingX, landingZ)) {
                NavMove move = distance == 2 ? NavMove.PARKOUR_UP_1 : NavMove.PARKOUR_UP_2;
                sink.accept(landingX, y + 1, landingZ, move,
                        NavCosts.parkourAscendCost(distance));
                return;
            }

            if (!NavStanding.isClosedDoorColumnAt(world, landingX, y, landingZ)
                    && NavStanding.isStandable(world, landingX, y, landingZ, settings)
                    && NavStanding.isParkourLandingClear(world, landingX, y, landingZ, y)
                    && NavStanding.isOvershootSafe(world, landingX + dx, y, landingZ + dz)) {
                NavMove move = switch (distance) {
                    case 2 -> NavMove.PARKOUR_1;
                    case 3 -> NavMove.PARKOUR_2;
                    default -> NavMove.PARKOUR_3;
                };
                sink.accept(landingX, y, landingZ, move, NavCosts.parkourCost(distance));
                return;
            }

            if (settings.allowPlace()
                    && NavStanding.isParkourPlaceLanding(world, settings, x, y, z, dx, dz, landingX, landingZ)) {
                // Baritone records place candidates while scanning farther
                // first and only falls back to them when no standable landing
                // exists; keep the farthest legal place candidate.
                placeDistance = distance;
                placeX = landingX;
                placeZ = landingZ;
            }
        }
        if (placeDistance > 0) {
            sink.accept(placeX, y, placeZ, NavMove.PARKOUR_PLACE,
                    NavCosts.parkourPlaceCost(
                            placeDistance,
                            world.placeCost(placeX, y - 1, placeZ),
                            settings.placeCost()));
        }
    }

    /**
     * Sprint is only marked on a straight level edge with clear space at the
     * current above-head cell, the landing above-head cell, and the cell beyond
     * the landing (foot, head, and above head). This is deliberately
     * conservative: a missed sprint only changes the cost, not legality.
     */
    private boolean canSprint(int x, int y, int z, int nx, int nz, int dx, int dz) {
        int bx = nx + dx;
        int bz = nz + dz;
        return NavStanding.isPassableBlock(world, x, y + 2, z)
                && NavStanding.isPassableBlock(world, nx, y + 2, nz)
                && NavStanding.isPassableColumn(world, bx, y, bz)
                && NavStanding.isPassableBlock(world, bx, y + 2, bz);
    }
}
