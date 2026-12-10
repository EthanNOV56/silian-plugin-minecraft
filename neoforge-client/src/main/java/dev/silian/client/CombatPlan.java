package dev.silian.client;

/**
 * Immutable output of one combat decision tick. It is the only object the
 * controller applies: the PvE branch no longer consults the legacy style,
 * shield, ranged or movement decisions afterwards.
 *
 * <p>The engagement band is the shared {@link CombatReach} interval the style
 * was chosen against ({@code exists == false} means there is no safe distance
 * for that style). {@code movement} is already in the player's local input
 * frame (forward/left/sprint/jump), so the controller can apply it directly.
 * {@code shield} is an explicit edge plan: {@code raise}/{@code hold}/
 * {@code release}. {@code startDraw}, {@code releaseDraw}, {@code cancelDraw}
 * and {@code aim} are the ranged edges; {@code aim} is deliberately only set
 * for the last one or two draw ticks before a release.
 *
 * <p>{@code commitUntilTick} is the deadline for the committed style (a bow
 * draw or a creeper kite); a policy or controller may use it to stop a stuck
 * commit. {@code reason} is a stable diagnostic token, never a rendered status
 * string.
 */
record CombatPlan(
        int targetEntityId,
        CombatPvpPolicy.Style style,
        Action action,
        double bandInner,
        double bandOuter,
        boolean bandExists,
        Movement movement,
        boolean attack,
        ShieldPlan shield,
        boolean startDraw,
        boolean releaseDraw,
        boolean cancelDraw,
        boolean aim,
        String reason,
        int commitUntilTick) {

    enum Action {
        MELEE,
        RANGED,
        EVADE,
        RETREAT
    }

    record Movement(float forward, float left, boolean sprint, boolean jump) {
        static final Movement IDLE = new Movement(0.0F, 0.0F, false, false);

        static Movement forward(float forward) {
            return new Movement(forward, 0.0F, false, false);
        }

        Movement withJump(boolean jump) {
            return jump == this.jump
                    ? this
                    : new Movement(forward, left, sprint, jump);
        }
    }

    record ShieldPlan(boolean raise, boolean hold, boolean release) {
        static final ShieldPlan NONE = new ShieldPlan(false, false, false);
        static final ShieldPlan RAISE = new ShieldPlan(true, false, false);
        static final ShieldPlan HOLD = new ShieldPlan(false, true, false);
        static final ShieldPlan RELEASE = new ShieldPlan(false, false, true);

        boolean active() {
            return raise || hold || release;
        }
    }

    CombatPlan {
        style = style == null ? CombatPvpPolicy.Style.MELEE : style;
        action = action == null ? Action.MELEE : action;
        movement = movement == null ? Movement.IDLE : movement;
        shield = shield == null ? ShieldPlan.NONE : shield;
        reason = reason == null ? "" : reason;
    }

    static CombatPlan idle(String reason) {
        return new CombatPlan(
                -1,
                CombatPvpPolicy.Style.MELEE,
                Action.MELEE,
                0.0,
                0.0,
                false,
                Movement.IDLE,
                false,
                ShieldPlan.NONE,
                false,
                false,
                false,
                false,
                reason,
                0);
    }

    boolean ranged() {
        return style == CombatPvpPolicy.Style.RANGED
                && (action == Action.RANGED || startDraw || releaseDraw);
    }
}
