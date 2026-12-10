/**
 * Clean-room M2a/M2b1/M2b2/M3a/M4a/M4b1a/M4b1b1/B1/B2a/M5 L2 navigation core:
 * pure Java, no Minecraft or NeoForge imports.
 *
 * <h2>Scope</h2>
 * <p>This package is a self-contained foot-node A* library, the pure path
 * follower, and the M3a combat movement navigator. M2b2 wires the navigation
 * core into {@code dev.silian.client.NavigationController}
 * for {@code kind=point} and {@code kind=tree} requests by default: the
 * {@code safe} preset, a missing/invalid config (both resolve to
 * {@code safe}), the {@code acceptance} preset and a {@code custom} config
 * without an {@code engine} key all select {@code engine=v2}. Tree goals reuse
 * the historical v1 landmark parse through
 * {@code dev.silian.client.TreeGoalResolver} and plan to the resolved stand.
 * v1 is an explicit fallback only ({@code preset=custom} plus
 * {@code engine=v1}, or a legacy start overload that does not read
 * {@code navigation.json}); it keeps the historical v1 pipeline for both goal
 * kinds.
 * The live adapter captures one {@code dev.silian.client.NavSnapshot} on the
 * client thread, wraps it in {@code dev.silian.client.ClientNavWorld}, runs
 * {@link dev.silian.client.nav.AStarPathfinder} on the existing single planner
 * worker, and executes the dense route through
 * {@link dev.silian.client.nav.NavPathFollower}.
 *
 * <p>The M2b2 engine consumes
 * {@code dev.silian.client.NavigationConfig#toNavSettings()} (max nodes, max
 * path 512, fall budget, sprint, water/parkour, timeout) and maps terminal
 * search statuses onto the existing top-level navigation states. This package
 * still has no Minecraft/NeoForge dependency and makes no real-machine claim:
 * water breathing, fall damage, real collision shapes and sprint visuals are not
 * verified here.
 *
 * <p>M4a adds library-only MINE/PLACE planning behind two default-off settings.
 * M4b1a adds the real-world facts layer: the live
 * {@code dev.silian.client.ClientNavWorld} now implements the
 * {@link dev.silian.client.nav.NavWorld} block-operation hooks from a bounded snapshot (block
 * flags, normalized {@code strVsBlock}, home anchor and non-spectator entity
 * AABBs), and
 * {@code dev.silian.client.NavigationConfig#toNavSettings()} maps the
 * break/place cost knobs and, since M4b1b2, the {@code
 * BLOCK_OPS_EXECUTOR_AVAILABLE=true} capability. The v2 engine uses the
 * settings/HomeGuard-aware world factory and the fact capture
 * ({@code captureSnapshot(maxDistance, true)}), and a live
 * {@code MinecraftNavBlockOps} executes the block-operation edges. The capability is still
 * ANDed with the owner's opt-in: {@code safe} keeps both false.
 *
 * <p>M4b1b1 adds the pure executor layer, still without wiring Minecraft:
 * {@link dev.silian.client.nav.NavBlockOps} is the break/place seam (synchronous
 * or asynchronous through {@code poll()}, with {@link
 * dev.silian.client.nav.OpResult}/{@link dev.silian.client.nav.OpState}),
 * {@link dev.silian.client.nav.NavWorldProvider} supplies the latest live-world
 * view, {@link dev.silian.client.nav.NavBlockExecutor} is the per-tick pause /
 * operate / wait / revalidate state machine, and
 * {@link dev.silian.client.nav.NavPathRevalidator} re-checks the remaining
 * edges and goal against that live world. The executor never mutates a world,
 * never plans a new route and never moves the player: it returns
 * {@code PAUSED}/{@code DONE}/{@code NEEDS_REPLAN}/{@code CANCELLED} for the
 * live adapter. After every completed operation it calls the revalidator and
 * reports {@code revalidate_failed} (or a typed preflight reason) instead of
 * treating the A* snapshot as applied state. Its preflight rechecks the current
 * anchor (including after a long busy wait) as well as the MINE/PLACE target;
 * cold-start skipping of an earlier unexecuted operation is reported stale, and
 * every ops/world/revalidator seam is exception-guarded
 * ({@code adapter_exception}/{@code world_unavailable}). {@code NEEDS_REPLAN}
 * and {@code CANCELLED} are terminal, so replanning creates a new executor.
 * M4b1b2 wires the live break/place operations, the settings/HomeGuard-aware
 * world factory, the capability-aware capture and the follower's MINE/PLACE
 * movement. The live adapter reuses the existing break/place primitives, waits
 * for the client-observed block change (80 tick adapter budget, 120 tick
 * executor budget), restores the hotbar selection on failure/cancel, and
 * exposes additive {@code block_op}/{@code blocked_reason} status. The v2
 * engine replans on {@code NEEDS_REPLAN} and terminates on {@code CANCELLED};
 * {@code unsupported_move} is no longer the normal MINE/PLACE path.
 *
 * <p>B4a wires the live B2b movement facts and operations. The snapshot now
 * carries the door open/wooden/iron state and the climbable bit; the live
 * {@code ClientNavWorld} maps a dry-passable ladder/vine cell to
 * {@link dev.silian.client.nav.NavBlockKind#CLIMBABLE}, implements
 * {@link dev.silian.client.nav.NavWorld#isClosedDoor}/
 * {@link dev.silian.client.nav.NavWorld#canOpenDoor} and adds the
 * {@link dev.silian.client.nav.NavWorld#canPlaceBackplace} relaxation for the
 * player's own AABB at the backplace destination foot cell. A door cell itself
 * is not reported as protected (opening is not a break/build operation), while
 * the CRITICAL door bit still rejects mining and the cell below a door stays
 * protected. The live {@code MinecraftNavBlockOps.openDoor} reuses the existing
 * aim/use-item-on primitives, never breaks the door, and only reports DONE
 * after the live door state is observed open. The v2 engine turns the executor
 * back-off phase into a world-space back input with the sneak intent and holds
 * sneak through the placement. The three owner flags are default false; the
 * {@code acceptance} preset opts in but still keeps placement off, so a
 * backplace needs an explicit {@code custom} {@code allow_place=true}. These
 * live paths are not real-machine verified.
 *
 * <h2>Movement graph</h2>
 * <p>The default graph is the M1 land graph: eight horizontal directions, level
 * walk/sprint, a one-block jump, and drops of 1..{@code maxFallBlocks}. M2a adds
 * two opt-in families, both disabled by default:
 *
 * <ul>
 *   <li><b>swimming</b> ({@link dev.silian.client.nav.NavSettings#allowWater()}):
 *       {@link dev.silian.client.nav.NavMove#SWIM},
 *       {@link dev.silian.client.nav.NavMove#SWIM_UP} and
 *       {@link dev.silian.client.nav.NavMove#SWIM_DOWN}. Cardinal-only for the
 *       horizontal edges; {@code SWIM_DOWN} is vertical-only. A water
 *       node needs a loaded water foot and a water-or-dry-passable head; a
 *       sideways shore exit is only allowed from a surface node. There is no
 *       drowning, current, fluid-level, or underwater-breath model.</li>
 *   <li><b>parkour</b> ({@link dev.silian.client.nav.NavSettings#allowParkour()}):
 *       {@link dev.silian.client.nav.NavMove#PARKOUR_1} crosses one empty cell
 *       (the landing is two blocks from the launch),
 *       {@link dev.silian.client.nav.NavMove#PARKOUR_2} crosses two, and
 *       {@link dev.silian.client.nav.NavMove#PARKOUR_3} crosses three when
 *       sprint is enabled (the landing is four blocks away). The sprint-only
 *       {@link dev.silian.client.nav.NavMove#PARKOUR_UP_1}/
 *       {@link dev.silian.client.nav.NavMove#PARKOUR_UP_2} land one block
 *       higher at distances two and three. Cardinal-only; downward parkour is
 *       never generated. A soul-sand/magma launch limits the distance to two.
 *       The gap must be a real hole, the landing must be standable or (with
 *       placement) placeable with headroom up to the launch apex, and no
 *       parkour edge is generated from water.</li>
 * </ul>
 *
 * <p>M4a/B2a add two more opt-in families, both default-off and <em>planning
 * only</em>:
 *
 * <ul>
 *   <li><b>mining</b>
 *       ({@link dev.silian.client.nav.NavSettings#allowBreak()}):
 *       {@link dev.silian.client.nav.NavMove#MINE} to one adjacent cardinal
 *       cell when exactly one of its foot/head cells is a solid obstacle, and
 *       (B2a) {@link dev.silian.client.nav.NavMove#MINE_TWO} when both the
 *       destination foot and head are solid. The destination must be standable
 *       once the one or two blocks are removed. The support below is never
 *       mined, walls of three or more cells are not a single edge, and
 *       water/lava/danger/protected/unbreakable targets are rejected. The
 *       adapter provides the Baritone-style break policy and mining duration
 *       through {@link dev.silian.client.nav.NavWorld#canBreak} and
 *       {@link dev.silian.client.nav.NavWorld#breakCost}; the scale comes from
 *       {@link dev.silian.client.nav.NavSettings#breakCostScale()}.</li>
 *   <li><b>placement</b>
 *       ({@link dev.silian.client.nav.NavSettings#allowPlace()}):
 *       {@link dev.silian.client.nav.NavMove#PLACE} for a level one-cell bridge
 *       or a one-block step-up whose support is placed below the adjacent
 *       destination, and (B2a) the vertical
 *       {@link dev.silian.client.nav.NavMove#PILLAR} self-scaffold. The PLACE
 *       placement cell must be loaded replaceable air with a solid face to place
 *       against; water/lava/danger/protected cells are rejected, and PLACE never
 *       targets the player's own column. PILLAR is the only own-column
 *       placement: one block at the source foot cell, one optional destination
 *       head break, then a one-block jump. It uses the separate
 *       {@link dev.silian.client.nav.NavWorld#canPlacePillar} hook, while
 *       ordinary PLACE keeps using {@link dev.silian.client.nav.NavWorld#canPlace}.
 *       {@link dev.silian.client.nav.NavWorld#placeCost} is the per-cell
 *       surcharge, and {@link dev.silian.client.nav.NavSettings#placeCost()} is
 *       the fixed placement penalty. B2b adds the sneak
 *       {@link dev.silian.client.nav.NavMove#BACKPLACE} (only the support
 *       behind the player is a face; the edge costs {@code SNEAK + place}) and
 *       the parkour place landing {@link dev.silian.client.nav.NavMove#PARKOUR_PLACE}.
 *       </li>
 *   <li><b>ladders</b>
 *       ({@link dev.silian.client.nav.NavSettings#allowLadder()}):
 *       {@link dev.silian.client.nav.NavMove#LADDER_UP}/
 *       {@link dev.silian.client.nav.NavMove#LADDER_DOWN} between loaded
 *       {@link dev.silian.client.nav.NavBlockKind#CLIMBABLE} cells, including
 *       hanging columns; same-level mount/dismount is an ordinary WALK.</li>
 *   <li><b>doors</b>
 *       ({@link dev.silian.client.nav.NavSettings#allowDoor()}):
 *       {@link dev.silian.client.nav.NavMove#DOOR} opens a closed wooden door
 *       column through {@link dev.silian.client.nav.NavWorld#isClosedDoor}/
 *       {@link dev.silian.client.nav.NavWorld#canOpenDoor} and
 *       {@link dev.silian.client.nav.NavBlockOps#openDoor}. No door is ever
 *       broken.</li>
 * </ul>
 *
 * <p>Lava is always dangerous and impassable. Ordinary walk/jump/drop rules keep
 * treating water as obstructed, so a land route never wanders into water even
 * with swimming enabled. {@link dev.silian.client.nav.NavBlockKind#CLIMBABLE}
 * may be occupied but cannot support a standing body and generates no climb
 * move. The client adapter maps waterlogged blocks with a collision shape to
 * {@code SOLID}, so those cells are never water nodes.
 *
 * <h2>M4a snapshot limitation and executor gate</h2>
 * <p>A* reads one immutable {@link dev.silian.client.nav.NavWorld} for the whole
 * search. It does <strong>not</strong> model the cumulative world changes of
 * earlier block-operation edges. A later edge or the final goal can therefore be legal
 * only in the planning snapshot: mining a support can make a later walk float,
 * and mining a wall can remove the face a later PLACE needs. A path containing
 * either operation is only a plan.
 *
 * <p>{@link dev.silian.client.nav.NavPath#requiresExecutorRevalidation()} flags
 * such a route. The M4b1b1 executor applies each operation through
 * {@link dev.silian.client.nav.NavBlockOps}, waits for the result, then asks
 * {@link dev.silian.client.nav.NavPathRevalidator} to re-check the next edge
 * and the remaining goal against the live world; a failure reports
 * {@code NEEDS_REPLAN} instead of treating the A* snapshot as an applied delta.
 * The live M4b1b2 wiring makes the follower move through MINE/PLACE after
 * {@code completeBlockOperation(index)} and exposes execution failures through
 * additive {@code block_op}/{@code blocked_reason} status. A terminal entered
 * by {@link dev.silian.client.nav.NavMove#MINE} or
 * {@link dev.silian.client.nav.NavMove#MINE_TWO} is never accepted by the
 * pathfinder, including broad region/inverted goals; a PLACE or PILLAR terminal
 * is standable after the planned placement, but the executor still has to
 * execute and revalidate it.
 * If no executor completed the operation, the follower still fails safe with
 * {@code unsupported_move}.
 *
 * <h2>B1 costs, best-so-far and executor guards</h2>
 * <p>B1 ports the Baritone 1.21.4 core parity surface:
 * {@link dev.silian.client.nav.NavCosts} now uses the public
 * {@code ActionCosts} values (walk 4.633, sprint 3.564, jump 3.163,
 * walk-off 3.706, centre-after-fall 0.927, fall 5.615/7.788/9.469/10.912,
 * walk-in-water 9.091, ladder 8.511/6.667, sneak 15.385) and the public policy
 * defaults (placement 20, break-additional 2, jump penalty 2,
 * water-walk penalty 3, cost heuristic 3.563, max-fall-without-water 3,
 * max-fall-bucket 20). Every jump/ascend edge (JUMP_UP, SWIM_UP, PLACE
 * step-up, parkour) adds {@code jumpPenalty}; drops cost
 * {@code WALK_OFF + max(FALL_N, CENTER_AFTER_FALL)}; parkour costs
 * {@code costFromJumpDistance + jumpPenalty}; MINE adds the mining duration to
 * the walk step; PLACE adds the fixed 20-tick penalty and the travel cost.
 * Ladder/sneak are constants only; no ladder/sneak movement is generated yet.
 * The local diagonal variants and the vertical swim-up/down estimates remain
 * clean-room extensions because Baritone's ascend/descend are cardinal-only.
 *
 * <p>{@link dev.silian.client.nav.AStarPathfinder} keeps seven best-so-far
 * candidates ({@code 1.5, 2, 2.5, 3, 4, 5, 10}), improves them only above
 * {@code MIN_IMPROVEMENT = 0.01}, and returns a
 * {@link dev.silian.client.nav.NavStatus#SEGMENT} when the primary/failure
 * budget or open-set exhaustion leaves a legal candidate more than five blocks
 * from the start. A candidate closer than five blocks is not returned. Primary
 * and failure budgets are 500 ms and 2000 ms, checked every 64 expansions;
 * {@code maxNodes} remains a local safety cap and returns {@code MAX_NODES}.
 * There is still no permanent closed set, so reopened nodes are supported.
 *
 * <p>{@link dev.silian.client.nav.NavPathGuard} adds the
 * {@code PathExecutor} guards used by the v2 engine: distance from the route
 * (2/3 blocks, 200 away-ticks), one-action timeout of the original cost plus
 * 100 ticks, five-edge cost lookahead with a 10-tick maximum increase,
 * immediate cancellation on a current/future {@code COST_INF}, and a per-tick
 * {@code pathPosition +/- 10} toBreak/toPlace rescan. Routes containing
 * block-operation routes use a fresh live world; ordinary v2 routes currently run the
 * distance/timeout guards only because there is no cheap live block-state seam
 * for non-block routes. {@code NavPath.splice}/{@code trySplice}, the 300/50
 * path-history trim, and {@code ticksRemainingInSegment()} plus the 150-tick
 * pre-plan lookahead value are provided; automatic background pre-planning is
 * not wired yet.
 *
 * <p>M4a/B2a block-operation costs follow the public shape of Baritone 1.21.x
 * {@code MovementTraverse} / {@code MovementAscend} / {@code MovementPillar}:
 * walk (or jump-up) plus the mining duration, or plus the placement penalty;
 * MINE_TWO is {@code WALK + mine(foot) + mine(head)} with the Baritone
 * {@code blockBreakAdditionalPenalty} already inside each mining duration, and
 * PILLAR is {@code JUMP + jumpPenalty + place 20 + mine(head)}. The default
 * placement penalty {@link dev.silian.client.nav.NavCosts#PLACE} is 20 ticks,
 * matching Baritone's public {@code blockPlacementPenalty} default;
 * {@code NavWorld.placeCost} can add a per-cell adapter surcharge. This is a
 * clean-room reimplementation of the algorithm and constants, not a copy of
 * Baritone code or a dependency on it.
 *
 * <p><b>B2a movement-set parity block.</b> B2a ports the first B2 movement-set
 * slice only:
 *
 * <ul>
 *   <li>foot+head two-block mining ({@code MovementTraverse} two
 *       {@code positionsToBreak}) as {@code MINE_TWO}. The generator emits it
 *       only when both cells are solid, breakable, unprotected and non-liquid,
 *       the support below is untouched, and the destination is standable after
 *       both removals. The revalidator resolves the destination head then foot
 *       (Baritone order); {@code NavBlockExecutor} sends two break operations
 *       for the same waypoint and revalidates the live world between them
 *       (completed cell observably air, remaining cell still breakable) and
 *       once more after the second. A failed step replans;</li>
 *   <li>1x1 pillar self-scaffold as {@code PILLAR}
 *       ({@code MovementPillar}'s non-ladder branch). The destination
 *       {@code src.above()} must be standable after placement, the destination
 *       head must be clear or one breakable solid, the source foot cell must be
 *       replaceable and pass the pillar-only {@code canPlacePillar} hook, and
 *       protection/home/critical checks remain in force. The executor breaks
 *       the head when present, then places the support in the source foot cell;
 *       the follower jumps only after the executor reports {@code DONE} and the
 *       remaining route revalidated. Ordinary bridges/step-ups remain PLACE and
 *       still reject the player's own column.</li>
 * </ul>
 *
 * <p>B2a's live pillar/mine sequence remains pure planning plus the existing
 * executor seam; B2b adds the rest of the cleaned movement set (sneak
 * backplace, ladder up/down, wooden doors, parkour 2/3/4, one-block-higher
 * parkour and the shallow/deep water boundary), and B4a wires the live
 * ladder/door/backplace facts and operations described above. No real client
 * was started, and the actual place-under-self/jump ordering, server rejection,
 * tool/inventory timing, door RTT/state updates, ladder physics and collision
 * behavior are unverified. A failed placement is replanned, not rolled back:
 * once a placement is observed it cannot be undone by the pure layer. The v2
 * guard's live world refresh is wired only for block-operation routes, and the
 * per-tick live snapshot is a documented performance risk rather than a
 * verified real-machine collision query. No complete Baritone parity is
 * claimed.
 *
 * <p>{@link dev.silian.client.nav.NavNode} and {@link
 * dev.silian.client.nav.NavCosts#heuristic} keep the same public shape as
 * Baritone's {@code PathNode}/{@code AStarPathFinder} style: mutable
 * {@code g}/{@code f}/predecessor on a coordinate-keyed node, a decrease-key open
 * set, and an admissible/consistent heuristic. The implementation is this
 * package's own M1 code; only the public algorithm and constants are referenced.
 *
 * <p>The heuristic is octile horizontal distance at 3.563 per block plus 1.0 per
 * vertical block. It remains admissible and consistent for the M2a/M4a graph.
 * The tightest land margin is the straight sprint (3.563 vs 3.564); the tightest
 * M2a margin is a two-cell parkour jump with a four-block drop (11.126 vs 12.0);
 * every block-operation edge costs at least the heuristic step, above the 4.563
 * vertical drop of a step-up. See the tests in this package for a per-move
 * consistency sweep.
 *
 * <h2>Search contract</h2>
 * <p>{@link dev.silian.client.nav.AStarPathfinder} validates that the start is a
 * dry standing cell or, with swimming enabled, a valid water node; exact goals
 * follow the same navigable-cell rule, region goals keep their existing anchor
 * checks. The seven-argument overload additionally accepts a
 * {@link dev.silian.client.nav.NavStart#isSupportedStartCell} start (a
 * slab/stairs/carpet support column or a 3x3 edge-support cell), matching the
 * v1 start-only tolerance; that exception applies only to the initial node and
 * never to a goal or an intermediate waypoint. With placement enabled, an exact
 * goal may also be a legal PLACE destination (the top of a planned 1x1 column or
 * the far side of a one-cell bridge) or a legal B2a PILLAR top; a goal inside a
 * wall that would need mining is still rejected. Region and inverted goals never
 * accept a MINE/MINE_TWO node as a terminal; a PLACE or PILLAR node may remain
 * terminal because it is standable after the planned placement, so the executor
 * must execute/revalidate it. It enforces node,
 * path, and primary/failure wall-clock budgets plus a thread-interrupt check
 * every 64 expansions. It keeps a coordinate-keyed map and no permanent closed
 * set, so an improved node is reopened. Terminal statuses are
 * {@link dev.silian.client.nav.NavStatus}: {@code FOUND}, {@code SEGMENT},
 * {@code NO_PATH}, {@code INVALID_START}, {@code INVALID_GOAL},
 * {@code MAX_NODES}, {@code PATH_TOO_LONG}, and {@code TIMEOUT}.
 *
 * <h2>M2b1 path follower</h2>
 * <p>{@link dev.silian.client.nav.NavPathFollower} turns one immutable
 * {@link dev.silian.client.nav.NavPath} into per-tick {@link
 * dev.silian.client.nav.NavInput} intents. It reads only a
 * {@link dev.silian.client.nav.NavPlayer} snapshot: no world access, no block or
 * collision query, no pathfinding, no player mutation, and no Minecraft or
 * NeoForge import. The adapter projects {@code dx/dz} through the player's yaw
 * and applies jump/sprint. The follower only reports {@code stuck},
 * {@code off_path}, {@code jump_budget}, or (for M4a) {@code unsupported_move}
 * through {@link dev.silian.client.nav.NavPathFollower#needsReplan()};
 * dead/open-screen and explicit cancellation report {@code cancelled}. It never
 * replans on its own.
 *
 * <p>The follower executes WALK, SPRINT, JUMP_UP, all FALL kinds, SWIM,
 * SWIM_UP, SWIM_DOWN, PARKOUR_1/2/3, PARKOUR_UP_1/2, PARKOUR_PLACE,
 * LADDER_UP/DOWN, and the level walking part of BACKPLACE/DOOR. Block-operation
 * edges are executed by {@link dev.silian.client.nav.NavBlockExecutor}; the live
 * engine calls
 * {@link dev.silian.client.nav.NavPathFollower#completeBlockOperation(int)}
 * after a revalidated {@code DONE}, after which a completed MINE/MINE_TWO is
 * walked into, a level PLACE/BACKPLACE is walked on, a +1 PLACE or PILLAR is
 * jumped onto, and an opened DOOR is walked through. The BACKPLACE executor
 * additionally waits for the player to back away from the gap edge; the B4a
 * v2 engine presses back and sneaks through {@link dev.silian.client.nav.NavInput}
 * and holds sneak until the placement is confirmed, before the executor sends
 * the placement.
 * A path containing an unexecuted block operation still reports
 * {@code unsupported_move} and stops rather than walking into a wall or onto an
 * unplaced gap. Jump keys are
 * cooldown- and
 * budget-limited, parkour always requests sprint (a Minecraft parkour jump
 * needs it) and waits until the player has left the launch centre, and vertical
 * transitions are consumed only after the player is actually at the destination
 * level and grounded/in water. The default horizontal tolerance is 0.25 blocks,
 * deliberately below the 1.0/1.414 minimum A* node spacing, so a one-cell L
 * corridor does not turn at the previous cell's boundary and cut the inside
 * corner. The follower assumes the dense node-by-node route from
 * {@link dev.silian.client.nav.AStarPathfinder}; a sparse or string-pulled route
 * can trigger false {@code off_path} reports. A one-node path must carry no
 * move.
 *
 * <p>Jump budget is a per-path safety cap, not a route planner. A long staircase
 * can legitimately exceed the default and makes the follower report
 * {@code jump_budget}. The M2b2 engine raises the budget up to the planned
 * jump-edge count plus a small margin (hard-capped) and otherwise uses the
 * bounded replan path. These are input decisions only: the core still models
 * full blocks, so the M2b2 adapter must revalidate live collision shapes and
 * standability before trusting an edge or stopping. This package makes no
 * real-machine behaviour claim.
 *
 * <h2>M3a combat movement / M3b combat wiring</h2>
 * <p>{@link dev.silian.client.nav.CombatNavigator} is a pure, per-tick combat
 * movement library. It accepts an explicit {@link dev.silian.client.nav.CombatNavMode}
 * ({@code CHASE}, {@code HOLD}, {@code KITE}, {@code RETREAT}), a read-only
 * {@link dev.silian.client.nav.CombatNavTarget}, the existing {@link
 * dev.silian.client.nav.NavPlayer} and {@link dev.silian.client.nav.NavWorld}
 * views, and returns the {@link dev.silian.client.nav.NavInput} produced by the
 * same {@link dev.silian.client.nav.NavPathFollower} used by M2b2. It never
 * attacks, aims, raises a shield, uses an item, opens a screen, turns the camera,
 * or reads a live client object.
 *
 * <p>{@link dev.silian.client.nav.CombatNavSettings} is immutable and maps its
 * A* subset ({@code maxFallBlocks}, {@code allowWater}, {@code allowParkour},
 * {@code maxNodes}, {@code timeoutMs}) onto {@link
 * dev.silian.client.nav.NavSettings}; follower tolerances/jump budgets are
 * reused through {@link dev.silian.client.nav.NavFollowerSettings}.
 * {@code arrivalTolerance} (default 1.0) breaks the arrival latch on player
 * displacement and defines the tolerated RETREAT distance.
 * {@code planRetryCooldownTicks} (default 10) is the planner-failure backoff.
 * {@code allowSupportedStart} (default false) passes the start-only
 * slab/stairs/carpet/3x3 tolerance to the seven-argument A* overload; the live
 * adapter must set it only after raw partial-block validation, never for an
 * embedded full solid block. The default {@code kiteRange} is 10 blocks inside
 * the documented 8-12 ranged/creeper band.
 *
 * <p>{@link dev.silian.client.nav.AStarCombatPlanner} is the default planner:
 *
 * <ul>
 *   <li>CHASE uses a radius-2 {@link dev.silian.client.nav.NavGoalNear} around
 *       the target cell.</li>
 *   <li>KITE places a one-block goal on the target-to-player bearing at
 *       {@code kiteRange} from the target, so a periodic re-plan does not creep
 *       outward when the target is stationary and a player who is too far away
 *       closes the distance.</li>
 *   <li>RETREAT places a one-block goal on the same bearing two goal radii
 *       beyond {@code retreatDistance} so the radius-1 goal region cannot
 *       contain a cell closer than the configured minimum; a player already at
 *       least that far away gets a goal on its own cell, and the navigator does
 *       not plan while the player is at least
 *       {@code retreatDistance - arrivalTolerance} away. The route therefore
 *       does not walk back toward the target.</li>
 *   <li>HOLD does not plan.</li>
 * </ul>
 *
 * <p>The navigator re-plans when the target moves more than
 * {@code targetMoveThreshold}, every {@code retargetTicks} ticks, after a
 * follower {@code stuck}/{@code off_path}/{@code jump_budget} report, or on a
 * mode change. A planner failure is a fallback: the navigator clears the route,
 * sets {@code needsPlan() == true}, records {@code no_path}/{@code plan_failed},
 * and returns {@link dev.silian.client.nav.NavInput#NONE} or {@code STOP}; it
 * never lets a planner exception escape a tick. The next full attempt waits
 * {@code planRetryCooldownTicks}, and a target move beyond the threshold retries
 * immediately. {@code pending()} and {@code retryCooldownTicks()} expose the
 * no-route/backoff state so M3b can schedule a worker without probing A* on
 * every tick. Arrival is latched until the target moves beyond the threshold,
 * the player is displaced more than {@code arrivalTolerance}, the mode changes,
 * or {@code cancel()} is called, which prevents an empty re-plan every interval
 * while still reacting to knockback. A CHASE arrival outside
 * {@code holdRange} gets at most one tightening re-plan, then latches as
 * {@code chase_stalled}; this avoids a one-node A* loop at the edge of the
 * radius-2 goal region. {@code cancel()} clears the route; a later tick is a new
 * intent and plans again.
 *
 * <p><b>M3b wiring.</b> The M3a library itself stays pure. The live adapter is
 * {@code dev.silian.client.CombatNavService}: it reads
 * {@code combat_navigator} from {@code navigation.json} once per combat start,
 * captures a bounded immutable snapshot through the existing nav body only when
 * a route is requested, drives {@link dev.silian.client.nav.CombatNavigator} on
 * the client thread, and projects {@link dev.silian.client.nav.NavInput} through
 * the player yaw. A {@code dev.silian.client.AsyncCombatNavPlanner} runs A* on a
 * separate daemon single-thread executor (never on the client tick), with
 * generation/Future cancellation, a watchdog, and a bounded route-start drift
 * that trims already-traversed leading nodes. In-flight/ready target continuity
 * uses the type plus the M3a {@code targetMoveThreshold} rather than exact
 * record equality: a scan that refreshes health/velocity or moves the target a
 * few blocks must not cancel and re-capture the world every two ticks.
 * {@code CombatNavTarget} carries no entity id, so a same-type switch within
 * that threshold is treated as continuous. Only PvE combat uses the navigator
 * (duels call {@code begin(false)}); M3b's CHASE/RETREAT wiring is extended by
 * M3c: ranged style and a creeper hit-and-run {@code RETREAT} use KITE, a melee
 * target outside the hold band uses CHASE, and a melee target inside it uses
 * HOLD. HOLD returns a non-null zero move from
 * {@code CombatNavService.Move.HOLD} so the caller can suppress horizontal
 * local input while preserving the local crit jump. A hazard keeps the local
 * step-out input, and a swelling creeper inside its blast envelope falls back
 * to the local blast-aware movement instead of HOLD/KITE. Creeper APPROACH/
 * ATTACK/EVADE, blast escape, an exceeded leash, a target beyond the bounded
 * capture range and flag-off ticks keep the existing local combat movement.
 * M3c also lowers the async goal refresh to a 2.0-block target move or four
 * ticks; the same single-flight worker de-duplicates an in-flight plan for the
 * same intent, so this is not a per-tick A* search. A pending async retarget
 * keeps the previous follower and its input until the new plan is ready
 * ({@code plan_pending}) instead of dropping back to local movement.
 * The adapter never attacks, aims, raises a shield, uses an item,
 * turns the camera, or changes hotbar selection. Supported (partial-block)
 * starts, parkour and duel wiring are deliberately off; lava always falls back,
 * water only follows {@code allow_water}. This makes no real-machine claim and
 * does not model attack reach, line of sight, creeper fuse, shield, drowning,
 * fall damage, real collision or partial-collision revalidation.
 *
 * <h2>M5 L2 terrain-aware combat goals</h2>
 * <p>{@link dev.silian.client.nav.CombatNavThreat} is a read-only secondary
 * hostile snapshot (world feet plus body/attack avoidance radius).
 * {@link dev.silian.client.nav.CombatTerrain} derives bounded local facts from
 * the same immutable {@link dev.silian.client.nav.NavWorld}: one-wide chokes,
 * local dead ends, shallow/deep water and dry shore, lava/danger, cliff
 * edges/three-block cliff faces and a dry-shore flag. These facts are used only
 * by {@link dev.silian.client.nav.AStarCombatPlanner} for combat goal and route
 * candidate selection; the ordinary v2 graph, its movement generator and its
 * global cost table are unchanged. The client adapter
 * {@code CombatNavThreatCapture} keeps only live, non-primary, non-player,
 * non-pet/passive, non-allowlisted/protected hostile bodies from the existing
 * combat scan.
 *
 * <p><b>Reference/port.</b> The secondary body-cell rasterisation and
 * per-cell body cost are clean-room ports of mineflayer-pathfinder's public
 * {@code Movements.updateCollisionIndex}/{@code getNumEntitiesAt}
 * ({@code entityCost}: 1 normally, 100 for {@code entitiesToAvoid}). The
 * hazard/water rules follow Baritone's public
 * {@code MovementHelper.avoidWalkingInto}, {@code MovementDescend} water
 * landing (walkable support below the water, flowing water rejected) and
 * {@code MovementParkour} (no jump out of water); the local cliff/drop budget
 * follows the 4-block {@code maxDropDown}/{@code maxFallHeight} reference. The
 * target-filter shape follows Meteor {@code KillAura.entityCheck} /
 * {@code maxTargets} and LiquidBounce {@code KillAura}'s
 * scan-range-vs-interaction-range split; LiquidBounce
 * {@code TargetStrafe}'s void check is the closest fall-safety reference. The
 * bounded choke/dead-end flood, dry-shore preference and attack-envelope
 * scoring are local because those references publish no combat choke/dead-end
 * classifier. Deliberately not ported: Baritone global movement-cost
 * injection (ordinary v2 graph/cost unchanged), mineflayer's cost-based A*,
 * and Meteor/LiquidBounce speed/velocity/strafe bypass modules.
 *
 * <p>CHASE keeps its radius-2 target goal but rejects goal cells inside a
 * secondary body. A combat-only read-only world view reports those secondary
 * body cells as solid while the combat plan runs, so A* routes around a mob
 * without changing the ordinary v2 engine; if the direct route crosses a
 * secondary attack envelope, at most two flank goals are tried and the
 * lower-exposure route is returned. KITE and RETREAT score their standoff/
 * retreat ring and nearby dry-shore cells, hard-reject dead ends, deep water,
 * lava/danger, cliff edges/bases and secondary envelopes, and prefer open exits
 * for KITE. A player already swimming gets dry-shore candidates first, then
 * shallow water; deep water is never a goal. This does not add a swim-combat,
 * drowning, fall-damage or new movement mode, and HOLD still never plans (a
 * melee HOLD inside a choke is preserved). No route still falls back to local
 * combat movement through the existing {@code no_path} path. Threat snapshots
 * are sampled at plan time and refreshed by the ordinary target-move/retarget
 * cadence; threat changes do not add a per-tick avoidance loop or a
 * {@code CombatStatus} field. This is not full Baritone parity and makes no
 * real-machine claim.
 *
 * <h2>Conservative boundaries</h2>
 * <ul>
 *   <li>Diagonal jumps check both orthogonal side columns at the launch, raised,
 *       and landing layers. Diagonal drops check them at every swept level,
 *       including the landing layer. These checks are conservative and may
 *       reject a geometrically possible tight-corner move.</li>
 *   <li>Swimming and parkour are cardinal-only; diagonal variants are not
 *       generated. Parkour never jumps upward and never crosses a third empty
 *       cell. Water nodes adjacent to unloaded data are rejected.</li>
 *   <li>MINE/MINE_TWO/PLACE/PILLAR are planning-only. MINE breaks one adjacent
 *       block; B2a's MINE_TWO breaks the adjacent destination foot+head pair
 *       (Baritone {@code MovementTraverse}'s two {@code positionsToBreak}) and
 *       never the support below. PLACE needs a loaded replaceable cell with a
 *       solid face and never uses the player's own column. B2a's PILLAR is the
 *       only own-column placement (Baritone {@code MovementPillar}'s non-ladder
 *       branch): it needs a clear/replaceable source foot cell, a standable
 *       destination after placement, an optional breakable head, and the
 *       pillar-only adapter hook. Water/lava/danger, protected/critical cells
 *       and unloaded data are rejected for every block operation. The adapter
 *       still owns the real block/tool/inventory/entity/server checks; the core
 *       only plans. See the cost/adapter contract above for the
 *       single-application rules.</li>
 *   <li><b>M4b executor checklist.</b> M4b1b1 implements the pure executor and
 *       revalidator: after every block operation it revalidates the next edge
 *       and the final goal against the live world and reports
 *       {@code NEEDS_REPLAN}; it never applies a stale A* snapshot wholesale and
 *       never mutates a world. M4b1b2 must still wire the live operations,
 *       movement through MINE/PLACE and a distinct {@code unsupported_move} /
 *       revalidation-failure status/telemetry. Keep the live
 *       {@code canBreak} refusal for
 *       waterlogged/fluid/unsafe-partial/block-entity cells and the live
 *       {@code canPlace} refusal for non-replaceable {@code PASSABLE} cells
 *       (torch/flower/grass/snow layer). Apply entity/player collision, tool,
 *       inventory, reach, line of sight, camera/aim, placement face and
 *       registry block id checks there; the core does not model them. A live
 *       BlockOps {@code DONE} must mean the block change is observable through
 *       the live {@code NavWorldProvider}, not just that a click/packet was
 *       accepted. Use the same {@code NavSettings} that planned the path, keep
 *       the {@code NavPath} instance stable across ticks, configure a shorter
 *       adapter-side timeout, and flip the capability only in the live-wiring
 *       commit. On replan create a new executor.</li>
 *   <li>Region goals use a conservative slack in their heuristic; this can make
 *       the search explore more nodes but cannot make it return a suboptimal
 *       route.</li>
 *   <li>{@code PATH_TOO_LONG} is evaluated only after the optimal route is
 *       found; the timeout check runs every 64 expansions, so a budget below 64
 *       nodes may finish without a timeout check.</li>
 *   <li>This package has no live-world loading. M2b2 provides the controller
 *       wiring and the real-input adapter, but no real-machine behaviour is
 *       claimed: water breathing, fall damage, partial-collision revalidation,
 *       sprint FOV/particles and camera rotation remain unverified or
 *       unimplemented.</li>
 *   <li>The core models full-block occupancy only. The adapter maps non-full
 *       collision blocks ({@code OBSTACLE}: carpets, snow layers, slabs, stairs)
 *       and waterlogged solid blocks to {@code SOLID}; the cell above such a
 *       partial block can therefore look standable to the planner. M2b's
 *       executor must revalidate actual standability against the live collision
 *       shape before following an edge or stopping.</li>
 * </ul>
 */
package dev.silian.client.nav;
