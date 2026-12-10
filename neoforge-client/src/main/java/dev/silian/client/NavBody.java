package dev.silian.client;

/** Client-thread Minecraft operations used by NavigationController. */
interface NavBody {
    void executeOnClientThread(Runnable task);

    /** Snapshot blocks/player state on the client thread; never called by the A* worker. */
    NavSnapshot captureSnapshot(int maxDistance) throws ClientException;

    /**
     * M4b1a capability-aware capture.
     *
     * <p>{@code captureBlockOperationFacts=true} additionally samples the
     * bounded MINE/PLACE facts (per-cell flags, normalized mining speed, home
     * anchor, collidable entity AABBs and the coarse inventory flag). It is
     * opt-in so ordinary v1/scene/combat captures keep their old cost. The
     * default delegates to {@link #captureSnapshot(int)}, so fake/legacy bodies
     * keep compiling and keep the fail-closed snapshot defaults. M4b1b wires
     * the v2 engine to pass {@code true} together with the executor
     * capability.
     */
    default NavSnapshot captureSnapshot(int maxDistance, boolean captureBlockOperationFacts)
            throws ClientException {
        return captureSnapshot(maxDistance);
    }

    /**
     * M4b1b2 live-world refresh used by {@link LiveNavWorldProvider} before and
     * after every block operation.
     *
     * <p>It must capture the current client world with the block-operation
     * facts, but unlike {@link #captureSnapshot(int, boolean)} it is not a
     * navigation start: it must not re-run the owner-screen readiness gate or
     * append another {@code navigation_start} diagnostic on every operation.
     * The default delegates to the fact-aware capture so fake/legacy bodies keep
     * compiling; the live body overrides it with the diagnostic-free scan.
     */
    default NavSnapshot captureLiveSnapshot(int maxDistance) throws ClientException {
        return captureSnapshot(maxDistance, true);
    }

    /**
     * Bounded live-world refresh over an explicit world box.
     *
     * <p>The v2 engine computes the box from the remaining route so a long
     * route/return leg is still visible after the player has moved away from the
     * original planning centre. Coordinates are inclusive block cells and are
     * clamped by the live body to the level build limits. The default ignores
     * the box and delegates to {@link #captureLiveSnapshot(int)} so fake/legacy
     * bodies keep working; the live body captures exactly this box with the
     * block-operation facts and no navigation-start side effects.
     */
    default NavSnapshot captureLiveSnapshot(
            int minX, int minY, int minZ, int maxX, int maxY, int maxZ)
            throws ClientException {
        return captureLiveSnapshot(16);
    }

    /**
     * Client-thread bounded snapshot for the M3b combat navigator. The default
     * delegates to {@link #captureSnapshot(int)}; the live body overrides it to
     * reuse the read-only scene scan (no {@code navigation_start} diagnostic and
     * no owner-screen readiness gate) so a combat plan does not masquerade as an
     * owner navigation request.
     */
    default NavSnapshot captureCombatSnapshot(int maxDistance) throws ClientException {
        return captureSnapshot(maxDistance);
    }

    NavPlayerState playerState() throws ClientException;

    /** Null when navigation may continue, otherwise a stable cancellation/error code. */
    String cancellationReason();

    /**
     * Context-aware cancellation check used only by the M2b2 v2 engine.
     *
     * <p>{@code allowWater} is true only for {@code engine=v2} with
     * {@code allow_water=true}. The default delegates to
     * {@link #cancellationReason()}, so every legacy/v1 caller keeps the
     * historical water cancellation. Lava stays terminal in every mode.
     */
    default String cancellationReason(boolean allowWater) {
        return cancellationReason();
    }

    void applyInput(float forward, float left, boolean jumping);

    /**
     * v2 input application with sprint intent. The default delegates to the
     * three-argument method (sprint false), so v1 bodies keep their exact
     * behaviour; the live body overrides it to hold the sprint key.
     */
    default void applyInput(float forward, float left, boolean jumping, boolean sprint) {
        applyInput(forward, left, jumping);
    }

    /**
     * B4a input application with sneak intent. The default delegates to the
     * four-argument method, so fake/legacy bodies keep their exact behavior;
     * the live body overrides it to hold the shift key and the
     * {@code Input.shiftKeyDown} flag used by vanilla edge protection.
     */
    default void applyInput(
            float forward, float left, boolean jumping, boolean sprint, boolean sneak) {
        applyInput(forward, left, jumping, sprint);
    }

    /**
     * Client-thread player snapshot for the v2 {@code NavPathFollower}. The
     * default fails closed; the live body overrides it.
     */
    default dev.silian.client.nav.NavPlayer navPlayer() throws ClientException {
        throw new ClientException(
                409, "player_not_ready", "This navigation body does not expose a v2 player snapshot");
    }

    /**
     * Client-thread only: whether the body is currently pressed against a
     * horizontal collision. Used for the bounded step-up jump assist; fake/legacy
     * bodies may return false and keep the planner-only jump gates.
     */
    default boolean horizontalCollision() {
        return false;
    }

    /**
     * Client-thread only: smoothly turn the player toward a world point using the
     * normal rotation packet. Cosmetic and best-effort; never throws.
     */
    void lookToward(double x, double y, double z);

    /** Clears only navigation-owned Input fields; never releases owner key mappings. */
    void clearInput();

    boolean targetPresent(TreeTarget target);
}
