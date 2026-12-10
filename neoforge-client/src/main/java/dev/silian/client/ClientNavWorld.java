package dev.silian.client;

import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavWorld;
import java.util.Objects;

/**
 * Read-only adapter from the client's immutable {@link NavWorldSnapshot} to the
 * clean-room M2 {@link NavWorld}.
 *
 * <p>The adapter never loads chunks, never mutates the world and never touches
 * the v1 navigation controller or status views. It answers only from the
 * snapshot captured on the client thread. The snapshot range is the existing v1
 * capture range (the caller passes {@code captureSnapshot(maxDistance)}, whose
 * box is {@code maxDistance + 4} horizontally and {@code y +/- 16}); cells
 * outside that box are unloaded.
 *
 * <p>Mapping is intentionally conservative:
 *
 * <ul>
 *   <li>{@code AIR}/{@code PASSABLE} become {@code PASSABLE};</li>
 *   <li>{@code SOLID}, {@code OBSTACLE}, {@code LOG} and {@code LEAVES} become
 *       {@code SOLID} (the v1 classifier treats all of them as non-passable);</li>
 *   <li>{@code WATER} becomes {@code WATER}; the M2 core only allows entering it
 *       when {@code allowWater} is enabled;</li>
 *   <li>{@code WATER_SOLID} (a waterlogged block with a collision shape, such as
 *       stairs, slabs, chests or mangrove roots) becomes {@code SOLID}. It is a
 *       real obstacle/support, never a swimmable water node, so M2 cannot plan
 *       through it;</li>
 *   <li>{@code LAVA} becomes {@code LAVA}, which the core always treats as
 *       dangerous and impassable;</li>
 *   <li>{@code FIRE}, {@code CACTUS} and {@code POWDER_SNOW} become
 *       {@code DANGER};</li>
 *   <li>{@code UNLOADED} is reported as not loaded and {@code kindAt} returns
 *       the conservative {@code SOLID} sentinel.</li>
 * </ul>
 *
 * <p>B4a maps a dry-passable ladder/vine cell to {@code CLIMBABLE} from the
 * captured {@link NavCellFlags#CLIMBABLE} bit. Scaffolding and any other
 * climbable block with a collision shape keep their coarse obstacle kind, so
 * the core only ever sees a genuinely passable climb column. The live
 * {@link MinecraftNavBody#playerState()} already samples {@code onClimbable};
 * the follower uses it to start/continue a ladder jump.
 *
 * <p><b>M4b1a/B2a block-operation facts.</b> The {@link NavWorld} hook defaults
 * are implemented from the bounded facts captured with the snapshot:
 * {@link NavCellFlags} (fluid source/flow, replaceability, block entity, full
 * block, door/bed/sign, falling block, unbreakable, Baritone-style
 * {@code avoidBreaking}) plus the best-hotbar normalized Baritone
 * {@code strVsBlock} ({@code (toolSpeed + Efficiency) / hardness / 30|100}).
 * The base mining cost is {@code 1/strVsBlock + 2} exactly once; it does not
 * include {@link NavSettings#breakCostScale()}. Placement is a pure replaceable-air hook:
 * it requires a placeable inventory block, a Baritone place-against face among
 * the four sides and below, no fluid on the placement cell, its headroom or its
 * five faces, no player/entity AABB overlap for the cell or the cell above, and
 * an explicit {@code allowPlace} opt-in. B4b replaces the coarse full-block face
 * check with {@link #canPlaceAgainst} and the pure
 * {@link PlacementRules} truth table (shape-full cube or glass/stained glass,
 * reference shape exclusions, world-border margin), rejects block entity,
 * falling-block, double-plant, thick-snow, waterlogged and fluid targets with
 * stable reasons, and reads the concrete hotbar/offhand throwaway set from
 * {@link NavPlaceInventory} (E1 {@code InventorySnapshot}, no menu-slot
 * geometry). The coarse {@code hasPlaceableBlock} boolean remains only as the
 * legacy fallback for a snapshot without inventory detail. {@link #placeCost}
 * stays {@code 0} because the fixed 20-tick Baritone placement penalty belongs
 * to {@link NavSettings#placeCost()}.
 *
 * <p><b>B2a pillar self-placement.</b> {@link #canPlacePillar} shares the whole
 * placement policy but permits the player's own AABB at the exact foot cell;
 * {@link #canPlace} keeps rejecting it, so only
 * {@link dev.silian.client.nav.NavMove#PILLAR} can acquire a support block in
 * the player's column. The real-client place-under-self/jump ordering and
 * server acceptance are not verified in B2a.
 *
 * <p><b>B4a live door/ladder/backplace facts.</b> The same captured flag word
 * now carries the door open/wooden/iron state and the climbable bit:
 *
 * <ul>
 *   <li>{@link #isClosedDoor} is the authoritative closed-wooden-door fact for
 *       both the lower and the upper cell; iron/other doors return
 *       {@code false};</li>
 *   <li>{@link #canOpenDoor} requires the explicit {@code allow_door} setting,
 *       both loaded cells of the same closed wooden door id, and no live door
 *       operation for iron/other doors. Reach, line of sight, the real
 *       interaction result and the post-open state belong to the live
 *       {@code MinecraftNavBlockOps.openDoor} adapter; the A* snapshot only
 *       carries the openable fact;</li>
 *   <li>{@link #canPlaceBackplace} shares the whole placement policy but permits
 *       the player's own AABB at the destination foot cell above the placement
 *       cell, which is the expected sneak-backplace shape. The placement cell
 *       itself, other entities, replaceability, faces, fluid and protection are
 *       unchanged; the core still never targets the player's own column;</li>
 *   <li>a door cell is not reported as {@code isProtected}: opening is not a
 *       break/build operation. The door remains unbreakable because
 *       {@link #canBreak} rejects the {@link NavCellFlags#CRITICAL} door flag
 *       directly, and the cell below a door stays protected by the home guard's
 *       supported-block rule.</li>
 * </ul>
 *
 * <p><b>Known limitation: partial collision.</b> The M2 core models full-block
 * occupancy only. {@code OBSTACLE} cells (carpets, snow layers, slabs, stairs,
 * ...) and {@code WATER_SOLID} cells are mapped to {@code SOLID} because they
 * are genuine obstacles/supports, but the cell directly above a partial block
 * can look standable even when the real collision shape leaves no room for a
 * body there. The M2b2 engine handles the start case by consulting the raw
 * snapshot kind ({@code OBSTACLE}/{@code WATER_SOLID}) before enabling the
 * start-only supported-cell tolerance, but it still follows the coarse route
 * and does not revalidate partial collisions against the live player AABB for
 * intermediate nodes; that remains a documented M2b2 boundary. This adapter is
 * planning-only: it is wired for {@code engine=v2} point requests and never
 * mutates the world.
 */
final class ClientNavWorld implements NavWorld {

    /** Baritone's public default block-break additional penalty, in ticks. */
    static final double BREAK_ADDITIONAL_PENALTY = NavMiningFacts.ADDITIONAL_PENALTY;

    private static final int[][] BREAK_FLUID_CHECKS = {
        {0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private static final int[][] PLACE_AGAINST_CHECKS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}
    };

    private final NavWorldSnapshot snapshot;
    private final NavPlayerState player;
    private final NavEntityBoxes entities;
    private final boolean hasPlaceableBlock;
    private final NavPlaceInventory placeInventory;
    private final boolean allowBreak;
    private final boolean allowPlace;
    private final boolean allowDoor;
    private final HomeGuard homeGuard;

    /** Legacy constructor: every M4b1a hook is disabled. */
    ClientNavWorld(NavWorldSnapshot snapshot) {
        this(Objects.requireNonNull(snapshot, "snapshot"),
                null,
                NavEntityBoxes.empty(),
                false,
                NavPlaceInventory.empty(),
                false,
                false,
                false,
                null);
    }

    private ClientNavWorld(
            NavWorldSnapshot snapshot,
            NavPlayerState player,
            NavEntityBoxes entities,
            boolean hasPlaceableBlock,
            NavPlaceInventory placeInventory,
            boolean allowBreak,
            boolean allowPlace,
            boolean allowDoor,
            HomeGuard homeGuard) {
        this.snapshot = Objects.requireNonNull(snapshot, "snapshot");
        this.player = player;
        this.entities = Objects.requireNonNull(entities, "entities");
        this.hasPlaceableBlock = hasPlaceableBlock;
        this.placeInventory = Objects.requireNonNull(placeInventory, "placeInventory");
        this.allowBreak = allowBreak;
        this.allowPlace = allowPlace;
        this.allowDoor = allowDoor;
        this.homeGuard = homeGuard;
    }

    /** Wraps the world half of a captured navigation snapshot; new hooks stay off. */
    static ClientNavWorld of(NavSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        return new ClientNavWorld(snapshot.world());
    }

    /**
     * Wraps a captured snapshot with explicit settings and home policy.
     *
     * <p>There is deliberately no two-argument convenience factory: M4b1b must
     * pass the {@link HomeGuard} built from the owner's
     * {@code protect_home}/{@code home_radius} policy and the task override
     * hook, never an implicit radius-16 default.
     */
    static ClientNavWorld of(NavSnapshot snapshot, NavSettings settings, HomeGuard homeGuard) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(settings, "settings");
        return new ClientNavWorld(
                snapshot.world(),
                snapshot.player(),
                snapshot.entities(),
                snapshot.hasPlaceableBlock(),
                snapshot.placeInventory(),
                settings.allowBreak(),
                settings.allowPlace(),
                settings.allowDoor(),
                Objects.requireNonNull(homeGuard, "homeGuard"));
    }

    @Override
    public dev.silian.client.nav.NavBlockKind kindAt(int x, int y, int z) {
        if (!isLoaded(x, y, z)) {
            return dev.silian.client.nav.NavBlockKind.SOLID;
        }
        dev.silian.client.nav.NavBlockKind mapped = map(snapshot.kindAt(x, y, z));
        if (mapped == dev.silian.client.nav.NavBlockKind.PASSABLE
                && NavCellFlags.has(snapshot.flagsAt(x, y, z), NavCellFlags.CLIMBABLE)) {
            return dev.silian.client.nav.NavBlockKind.CLIMBABLE;
        }
        return mapped;
    }

    @Override
    public boolean isLoaded(int x, int y, int z) {
        return snapshot.isWithin(x, y, z)
                && snapshot.kindAt(x, y, z) != NavBlockKind.UNLOADED;
    }

    @Override
    public int minY() {
        return snapshot.minY();
    }

    @Override
    public int maxY() {
        return snapshot.maxY();
    }

    /**
     * M4b1a break eligibility.
     *
     * <p>Only a loaded, full-cube non-fluid obstacle with a sampled normalized
     * Baritone {@code strVsBlock} above zero may be mined. Block entities, doors, beds, signs, liquid
     * sources, ice/infested blocks, unbreakable blocks, the player's own support
     * footprint, a cell supporting a falling block and any cell whose adjacent
     * source/flowing fluid could spill into the new air cell are rejected. This
     * is the adapter-side authority that keeps waterlogged and partial cells
     * un-mined even though the coarse core kind is {@code SOLID}.
     */
    @Override
    public boolean canBreak(int x, int y, int z) {
        if (!allowBreak || !isLoaded(x, y, z)) {
            return false;
        }
        NavBlockKind raw = snapshot.kindAt(x, y, z);
        if (raw == NavBlockKind.WATER
                || raw == NavBlockKind.WATER_SOLID
                || raw == NavBlockKind.LAVA
                || raw == NavBlockKind.FIRE
                || raw == NavBlockKind.CACTUS
                || raw == NavBlockKind.POWDER_SNOW
                || raw == NavBlockKind.UNLOADED) {
            return false;
        }
        if (map(raw) != dev.silian.client.nav.NavBlockKind.SOLID) {
            return false;
        }
        int flags = snapshot.flagsAt(x, y, z);
        if (NavCellFlags.any(flags, NavCellFlags.UNBREAKABLE)
                || NavCellFlags.any(flags, NavCellFlags.AVOID_BREAKING)
                || NavCellFlags.any(flags, NavCellFlags.CRITICAL)
                || NavCellFlags.any(flags, NavCellFlags.FLUID)
                || !NavCellFlags.has(flags, NavCellFlags.FULL_BLOCK)) {
            // Fail closed for partial blocks: the coarse core treats a slab or
            // fence as SOLID, but M4b1a only authorizes full-cube mining.
            return false;
        }
        if (!(snapshot.strVsBlockAt(x, y, z) > 0.0F)) {
            return false;
        }
        if (homeGuard != null && homeGuard.isProtected(x, y, z)) {
            return false;
        }
        if (isPlayerSupport(x, y, z)) {
            return false;
        }
        if (NavCellFlags.any(snapshot.flagsAt(x, y + 1, z), NavCellFlags.FALLING_BLOCK)) {
            return false;
        }
        return !fluidWouldSpillInto(x, y, z);
    }

    /**
     * Baritone base mining duration in ticks:
     * {@code 1 / strVsBlock + 2}, where the captured
     * {@code strVsBlock = (toolSpeed + Efficiency) / hardness / 30|100}.
     *
     * <p>Eligibility is {@link #canBreak}'s job. The value is intentionally not
     * multiplied by {@link NavSettings#breakCostScale()}; the core applies that
     * multiplier exactly once. Unknown/zero normalized speed returns
     * {@code 0.0} so a caller that skipped {@link #canBreak} still fails closed.
     */
    @Override
    public double breakCost(int x, int y, int z) {
        if (!isLoaded(x, y, z)) {
            return 0.0;
        }
        return NavMiningFacts.breakCost(snapshot.strVsBlockAt(x, y, z));
    }

    /**
     * M4b1a placement eligibility.
     *
     * <p>The target must be a loaded, non-fluid, replaceable cell; the cell above
     * must be loaded; the placement must be explicitly enabled and not protected;
     * the inventory must hold at least one placeable block; at least one of the
     * four horizontal neighbours or the cell below must be a full block (glass
     * included); none of the five placement faces may carry a source/flowing
     * fluid; the cell above must also be fluid-free; and neither the target nor
     * the cell above may overlap the captured player or entity AABBs.
     */
    @Override
    public boolean canPlace(int x, int y, int z) {
        return placeBlocker(x, y, z) == null;
    }

    /**
     * B2a pillar-only placement eligibility.
     *
     * <p>Identical to {@link #canPlace} except for the player AABB rule: the
     * pillar placement cell is the player's own foot cell, so the player's own
     * box is expected to overlap the target and the cell above it. That overlap
     * is allowed only for this hook; ordinary {@link #canPlace} still rejects
     * it, so no bridge or step-up PLACE can target the player's own column.
     * Every other placement rule is unchanged, including the home guard,
     * replaceability, inventory, full-block face, fluid and other-entity
     * checks. This is planning-only: the real-client place-under-self/jump
     * ordering and server acceptance are not verified on a real client in B2a.
     */
    @Override
    public boolean canPlacePillar(int x, int y, int z) {
        return placeBlocker(x, y, z, true, false) == null;
    }

    /**
     * B4a sneak-backplace placement eligibility.
     *
     * <p>Shares {@link #canPlace} exactly, with one documented relaxation: the
     * player's own AABB may overlap the destination foot cell above the
     * placement cell. That is the shape the backplace executor creates when the
     * player is still at the gap edge and places the support behind itself; the
     * placement cell itself is still rejected if the player's box overlaps it,
     * and other entities must be clear in both cells. The core never calls this
     * hook for the player's own column and still requires the source support to
     * be the only placement face.
     */
    @Override
    public boolean canPlaceBackplace(int x, int y, int z) {
        return placeBlocker(x, y, z, false, true) == null;
    }

    /**
     * B4b diagnostic form of {@link #canPlace}: returns the first stable
     * rejection token, or {@code null} when the placement cell is legal.
     *
     * <p>The order is target, headroom, protection, inventory, place-against
     * face, face fluids, player/entity collision. It is the same order the
     * boolean hook uses, so a test or a later status view can report exactly why
     * a candidate was rejected. The tokens are documented in
     * {@link PlacementRules}.
     */
    String placeBlocker(int x, int y, int z) {
        return placeBlocker(x, y, z, false, false);
    }

    private String placeBlocker(
            int x, int y, int z, boolean allowOwnFootCell, boolean allowPlayerAtDestination) {
        if (!allowPlace) {
            return "place_disabled";
        }
        PlacementRules.CellFacts target = PlacementRules.CellFacts.of(snapshot, x, y, z);
        String targetReason = PlacementRules.targetRejection(target);
        if (targetReason != null) {
            return targetReason;
        }
        NavBlockKind raw = snapshot.kindAt(x, y, z);
        if (raw == NavBlockKind.FIRE
                || raw == NavBlockKind.CACTUS
                || raw == NavBlockKind.POWDER_SNOW) {
            return "target_danger";
        }
        if (raw == NavBlockKind.WATER_SOLID) {
            return PlacementRules.TARGET_WATERLOGGED;
        }
        if (raw == NavBlockKind.WATER || raw == NavBlockKind.LAVA) {
            // Capture normally sets the fluid flags, but a legacy/fake snapshot
            // may only carry the coarse kind. Keep the old fail-closed answer.
            return PlacementRules.TARGET_FLUID_SOURCE;
        }
        PlacementRules.CellFacts above =
                PlacementRules.CellFacts.of(snapshot, x, y + 1, z);
        String aboveReason = PlacementRules.headroomRejection(above);
        if (aboveReason != null) {
            return aboveReason;
        }
        if (player == null) {
            return "player_not_ready";
        }
        if (homeGuard != null && homeGuard.isProtected(x, y, z)) {
            return "protected";
        }
        if (!inventoryAllowsPlacement()) {
            return PlacementRules.INVENTORY_UNAVAILABLE;
        }
        String supportReason = null;
        boolean supported = false;
        for (int[] direction : PLACE_AGAINST_CHECKS) {
            String reason = PlacementRules.supportRejection(PlacementRules.CellFacts.of(
                    snapshot,
                    x + direction[0],
                    y + direction[1],
                    z + direction[2]));
            if (reason == null) {
                supported = true;
                break;
            }
            if (supportReason == null) {
                supportReason = reason;
            }
        }
        if (!supported) {
            return supportReason == null ? "no_place_against_face" : supportReason;
        }
        for (int[] direction : PLACE_AGAINST_CHECKS) {
            String reason = PlacementRules.fluidRejection(PlacementRules.CellFacts.of(
                    snapshot,
                    x + direction[0],
                    y + direction[1],
                    z + direction[2]));
            if (reason != null) {
                return reason;
            }
        }
        if (allowOwnFootCell && isOwnFootCell(x, y, z)) {
            // The placement cell and the destination foot above it are the
            // player's own column. Other entities must still be clear, but the
            // player's own AABB overlap is the whole point of the pillar move.
            return entityOverlap(x, y, z) ? "entity_collision" : null;
        }
        if (player.intersectsBlock(x, y, z)
                || (!allowPlayerAtDestination && player.intersectsBlock(x, y + 1, z))) {
            return "entity_collision";
        }
        return entityOverlap(x, y, z) ? "entity_collision" : null;
    }

    /** B4b hotbar/offhand rule: concrete throwaway, or legacy coarse fallback. */
    private boolean inventoryAllowsPlacement() {
        if (placeInventory.hasThrowawayBlock()) {
            return true;
        }
        return placeInventory.isEffectivelyEmpty() && hasPlaceableBlock;
    }

    private boolean entityOverlap(int x, int y, int z) {
        return entities.intersects(x, y, z, x + 1.0, y + 1.0, z + 1.0)
                || entities.intersects(x, y + 1, z, x + 1.0, y + 2.0, z + 1.0);
    }

    /**
     * B4b place-against truth table: Baritone 1.21.4
     * {@code MovementHelper.canPlaceAgainst} over the captured facts. Returns
     * {@code false} for stairs/slabs/fences/walls and the reference's excluded
     * shape-full blocks, and for a support cell outside the strict world-border
     * margin.
     */
    @Override
    public boolean canPlaceAgainst(int x, int y, int z) {
        return PlacementRules.supportRejection(
                        PlacementRules.CellFacts.of(snapshot, x, y, z))
                == null;
    }

    private boolean isOwnFootCell(int x, int y, int z) {
        return player != null
                && x == player.footX()
                && y == player.footY()
                && z == player.footZ();
    }

    /**
     * Pure per-cell placement surcharge. M4b1a has no extra placement rule, so
     * this is always {@code 0.0}; the fixed 20-tick penalty is
     * {@link NavSettings#placeCost()}.
     */
    @Override
    public double placeCost(int x, int y, int z) {
        return 0.0;
    }

    /**
     * Break/build protection fact.
     *
     * <p>A door cell itself is reported as not protected because opening is not
     * a break/build operation; the home guard still classifies a door as a
     * critical block for {@link #canBreak} (which checks the raw
     * {@link NavCellFlags#CRITICAL} bits directly) and protects the cell below a
     * door through its supported-block rule. The core's door preflight checks
     * this fact, so a door must not be rejected here or no live door could ever
     * open. An adapter that wants to protect a door from opening must answer
     * {@link #canOpenDoor} with {@code false} instead.
     */
    @Override
    public boolean isProtected(int x, int y, int z) {
        if (homeGuard == null) {
            return false;
        }
        if (isLoaded(x, y, z)
                && NavCellFlags.has(snapshot.flagsAt(x, y, z), NavCellFlags.DOOR)) {
            return false;
        }
        return homeGuard.isProtected(x, y, z);
    }

    /**
     * B2b/B4a closed-door fact. Only a loaded wooden door cell whose
     * {@link NavCellFlags#DOOR_OPEN} bit is clear answers {@code true}; iron and
     * every other door return {@code false}. The core queries both cells of the
     * two-block column, so a mismatched or half-loaded door fails closed.
     */
    @Override
    public boolean isClosedDoor(int x, int y, int z) {
        if (!isLoaded(x, y, z)) {
            return false;
        }
        int flags = snapshot.flagsAt(x, y, z);
        return NavCellFlags.has(flags, NavCellFlags.DOOR)
                && NavCellFlags.has(flags, NavCellFlags.DOOR_WOODEN)
                && !NavCellFlags.has(flags, NavCellFlags.DOOR_OPEN);
    }

    /**
     * B4a door-open eligibility fact.
     *
     * <p>Requires the explicit {@code allow_door} setting, both loaded cells of
     * the same closed wooden door block id, and a non-iron door. Reach, line of
     * sight, protection, the real interaction and the post-open state are
     * enforced by the live {@code MinecraftNavBlockOps.openDoor} adapter; this
     * hook only answers whether the planning snapshot may plan a
     * {@link dev.silian.client.nav.NavMove#DOOR} edge.
     */
    @Override
    public boolean canOpenDoor(int x, int y, int z) {
        if (!allowDoor || !isLoaded(x, y, z) || !isLoaded(x, y + 1, z)) {
            return false;
        }
        if (!isClosedDoor(x, y, z) || !isClosedDoor(x, y + 1, z)) {
            return false;
        }
        if (NavCellFlags.has(snapshot.flagsAt(x, y, z), NavCellFlags.DOOR_IRON)
                || NavCellFlags.has(snapshot.flagsAt(x, y + 1, z), NavCellFlags.DOOR_IRON)) {
            return false;
        }
        String lowerId = snapshot.idAt(x, y, z);
        String upperId = snapshot.idAt(x, y + 1, z);
        return lowerId != null && lowerId.equals(upperId);
    }

    /**
     * True when the cell is part of the player's support footprint: the exact
     * foot/head cell, the 3x3 support layer below the feet (covers edge support
     * from an adjacent block), or any cell the standing player AABB occupies.
     */
    private boolean isPlayerSupport(int x, int y, int z) {
        if (player == null) {
            return false;
        }
        if (x == player.footX() && z == player.footZ()
                && (y == player.footY() || y == player.footY() + 1)) {
            return true;
        }
        if (y == player.footY() - 1
                && Math.abs(x - player.footX()) <= 1
                && Math.abs(z - player.footZ()) <= 1) {
            return true;
        }
        return player.intersectsBlock(x, y, z);
    }

    /**
     * Baritone-style {@code avoidBreaking} fluid rule: a source above or on any
     * of the four sides rejects the break; a flowing cell also rejects when the
     * cell below that flowing fluid is not liquid (it would fall into the new
     * gap). Unloaded neighbours fail closed.
     */
    private boolean fluidWouldSpillInto(int x, int y, int z) {
        for (int[] direction : BREAK_FLUID_CHECKS) {
            int nx = x + direction[0];
            int ny = y + direction[1];
            int nz = z + direction[2];
            if (!isLoaded(nx, ny, nz)) {
                return true;
            }
            int flags = snapshot.flagsAt(nx, ny, nz);
            if (NavCellFlags.any(flags, NavCellFlags.FLUID_SOURCE)) {
                return true;
            }
            if (NavCellFlags.any(flags, NavCellFlags.FLUID_FLOWING)) {
                int belowY = ny - 1;
                if (!isLoaded(nx, belowY, nz) || !isLiquidCell(nx, belowY, nz)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isLiquidCell(int x, int y, int z) {
        if (!isLoaded(x, y, z)) {
            return false;
        }
        NavBlockKind kind = snapshot.kindAt(x, y, z);
        if (kind == NavBlockKind.WATER || kind == NavBlockKind.WATER_SOLID
                || kind == NavBlockKind.LAVA) {
            return true;
        }
        return NavCellFlags.any(snapshot.flagsAt(x, y, z), NavCellFlags.FLUID);
    }

    /** Conservative client-kind to core-kind mapping. */
    static dev.silian.client.nav.NavBlockKind map(NavBlockKind kind) {
        return switch (kind) {
            case AIR, PASSABLE -> dev.silian.client.nav.NavBlockKind.PASSABLE;
            case SOLID, OBSTACLE, LOG, LEAVES -> dev.silian.client.nav.NavBlockKind.SOLID;
            case WATER -> dev.silian.client.nav.NavBlockKind.WATER;
            case WATER_SOLID -> dev.silian.client.nav.NavBlockKind.SOLID;
            case LAVA -> dev.silian.client.nav.NavBlockKind.LAVA;
            case FIRE, CACTUS, POWDER_SNOW -> dev.silian.client.nav.NavBlockKind.DANGER;
            case UNLOADED -> dev.silian.client.nav.NavBlockKind.SOLID;
        };
    }
}
