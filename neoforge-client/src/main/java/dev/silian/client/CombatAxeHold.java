package dev.silian.client;

/**
 * Pure duel axe entry/hold/exit timing.
 *
 * <p>The live P0 report showed the axe style lasting exactly one tick: the old
 * controller gate read the <em>sword's</em> attack strength before the switch,
 * so the axe's slower attack-speed denominator immediately dropped the
 * normalized charge below {@link CombatCrit#MIN_CHARGE} and the next tick
 * bailed out again. This class instead projects the axe's own charge from the
 * shared vanilla attack-strength ticker, and keeps the axe selected while that
 * charge builds up.
 *
 * <p>Shape informed by LiquidBounce's {@code ModuleAutoWeapon} (clean-room, no
 * code or dependency copied): it switches to an axe only when the target is
 * about to block the hit ({@code wouldBlockHit}) and then restores the
 * preferred weapon after a bounded window. The local policy adds the explicit
 * high-armor reason, the live failed-axe ROI fallback and the 20 tps hold
 * window used by this client. The reference deliberately does not consult the
 * sword's charge for the axe decision; the local projection below is the
 * equivalent of its per-item attack-speed handling.
 *
 * <p>Rules:
 *
 * <ul>
 *   <li><b>Entry</b>: only a duel, a real axe slot, a reachable player target
 *       that blocks or visibly holds a shield, and an axe that can reach
 *       {@code >= 0.9} within {@value #HOLD_WINDOW_TICKS} ticks. High armor
 *       alone is not a shield-break reason. A charged sword that can land
 *       right now is a hard veto: finish the sword hit and only consider the
 *       axe on a later tick (never a one-tick deferral latch).</li>
 *   <li><b>Hold</b>: the selected axe stays until a true exit condition; a
 *       low axe charge or a flickering {@code isBlocking} flag never exits.</li>
 *   <li><b>Exit</b>: target lost/out of reach, shield broken, no shield/armor
 *       reason for {@value #REASON_LOST_TICKS} ticks, no landed axe hit within
 *       {@value #NO_HIT_FALLBACK_TICKS} ticks of the first swingable tick, two
 *       landed hits with no benefit for {@value #NO_BENEFIT_WINDOW_TICKS}
 *       ticks, or the {@value #MAX_HOLD_TICKS}-tick hold cap without benefit.
 *       Every exit is an explicit state transition; per-tick eligibility noise
 *       is ignored.</li>
 * </ul>
 *
 * <p>The class is pure: it never reads the world, switches slots or attacks.
 * The controller owns the counters and converts a decision into one weapon
 * switch per tick.
 */
final class CombatAxeHold {
    /** Same charged-swing gate as {@link CombatCrit}; never bypassed here. */
    static final double MIN_CHARGE = CombatCrit.MIN_CHARGE;
    /** Minecraft client ticks per second, matching {@link AttackScheduler}. */
    static final int TICKS_PER_SECOND = 20;
    /**
     * Longest acceptable wait between selecting the axe and its first charged
     * swing. Vanilla resets the attack-strength ticker on a hotbar switch, so a
     * wooden/stone axe can need ~25 ticks even when the sword was charged.
     * The previous 20-tick window let a live wooden-axe shield-break enter,
     * wait 20 ticks, and fall back before its first legal swing.
     */
    static final int HOLD_WINDOW_TICKS = 30;
    /** Minimum ticks in AXE before any exit trigger may fire. */
    static final int MIN_HOLD_TICKS = 3;
    /** Consecutive ticks without a shield reason before exiting. */
    static final int REASON_LOST_TICKS = 2;
    /** A hold that lands no axe hit inside this window is a net loss. */
    static final int NO_HIT_FALLBACK_TICKS = 32;
    /** Two landed axe hits inside this window must produce a break or damage. */
    static final int NO_BENEFIT_WINDOW_TICKS = 20;
    /** Hold cap; matches the controller's 40-tick style lock. */
    static final int MAX_HOLD_TICKS = 40;
    /** Vanilla shield-disable cooldown after an axe hit (5 s at 20 tps). */
    static final int SHIELD_DISABLE_TICKS = 100;
    /**
     * The client cannot see the opponent's shield cooldown. When the target
     * still holds the shield, require this many consecutive non-blocking ticks
     * before calling it a break; a one/two-tick isBlocking pulse is not one.
     */
    static final int SHIELD_BREAK_GRACE_TICKS = 3;

    private CombatAxeHold() {}

    /** Projected axe charge at the same attack-strength ticker position. */
    record Charge(float projectedStrength, int ticksUntilReady, boolean readyNow) {}

    /**
     * One entry evaluation. {@code heldSwordCharged} is only true when the
     * item actually in the main hand is a sword at {@code >= 0.9} charge.
     */
    record EntryObservation(
            boolean duel,
            boolean hasAxe,
            boolean targetAlive,
            boolean inReach,
            double distance,
            boolean blocking,
            boolean shieldHeld,
            /**
             * Legacy C2 fact kept for shape compatibility. P0 ignores it:
             * high armor alone is not an entry/hold reason.
             */
            boolean highArmor,
            boolean giveUpLatched,
            boolean drawLatched,
            boolean heldAxe,
            boolean heldSwordCharged,
            /**
             * The held sword is charged and the target is currently hittable
             * (alive, LOS, inside the shared reach, not blocking). This is a
             * hard "sword first" veto, not a one-tick deferral.
             */
            boolean swordReadyToHit,
            float attackStrength,
            String heldItemId,
            String axeItemId) {
        String readyNowReason(Charge charge) {
            if (charge.readyNow()) {
                return "axe_ready";
            }
            if (blocking()) {
                return "blocking";
            }
            if (shieldHeld()) {
                return "shield_held";
            }
            return "high_armor";
        }
    }

    record Entry(boolean eligible, String reason, Charge charge) {}

    /** One hold evaluation; all counters belong to the current AXE episode. */
    record HoldObservation(
            int tick,
            int enteredTick,
            /** Hold tick at which the selected axe should first be swingable. */
            int firstSwingHoldTicks,
            boolean targetAlive,
            boolean inReach,
            double distance,
            int ticksWithoutReason,
            boolean shieldBroken,
            int hitsThisHold,
            int ticksSinceLastHit,
            boolean benefit) {}

    record Hold(boolean exitWanted, String reason, int holdTicks) {}

    /**
     * P0: a shield-break entry needs a visible shield fact. High armor alone
     * is no longer an axe reason, matching the PvP policy and avoiding an
     * axe hold that cannot break anything.
     */
    static boolean targetRelevant(boolean blocking, boolean shieldHeld) {
        return blocking || shieldHeld;
    }

    /**
     * Project the axe's normalized charge from the currently held item's
     * charge. Vanilla keeps one ticker across hotbar switches and only changes
     * the denominator from the new item's attack speed, which is exactly the
     * fact the old sword-charge gate missed.
     */
    static Charge charge(float attackStrength, String heldItemId, String axeItemId) {
        double axeDelay = attackDelay(axeItemId);
        double heldDelay = attackDelay(heldItemId);
        double strength = Float.isFinite(attackStrength)
                ? Math.max(0.0, Math.min(1.0, attackStrength))
                : 0.0;
        // A capped 1.0 only proves ticker >= delay - 0.5; use the lower bound so
        // an under-estimated ticker holds the axe a tick longer, never a hit
        // earlier than the live client can support.
        double ticker = strength >= 1.0 - 1.0E-6
                ? heldDelay - 0.5
                : Math.max(0.0, strength * heldDelay - 0.5);
        ticker = Math.min(ticker, Math.max(0.0, heldDelay - 0.5));
        double projected = Math.max(0.0, Math.min(1.0, (ticker + 0.5) / axeDelay));
        int ticksUntilReady = (int) Math.ceil(
                MIN_CHARGE * axeDelay - 0.5 - ticker - 1.0E-9);
        ticksUntilReady = Math.max(0, ticksUntilReady);
        return new Charge((float) projected, ticksUntilReady, ticksUntilReady <= 0);
    }

    /** Pure entry gate; the controller supplies the shared reach/hit facts. */
    static Entry entry(EntryObservation observation) {
        if (observation == null) {
            return entryNo("no_observation");
        }
        if (!observation.duel()) {
            return entryNo("no_duel");
        }
        if (!observation.hasAxe()
                || observation.axeItemId() == null
                || observation.axeItemId().isBlank()) {
            return entryNo("no_axe");
        }
        if (!observation.targetAlive()) {
            return entryNo("no_target");
        }
        if (!observation.inReach()) {
            return entryNo("out_of_reach");
        }
        if (observation.giveUpLatched()) {
            return entryNo("axe_give_up");
        }
        if (observation.drawLatched()) {
            return entryNo("draw_blocked");
        }
        if (!targetRelevant(observation.blocking(), observation.shieldHeld())) {
            return entryNo("no_shield_or_armor");
        }
        Charge charge = charge(
                observation.attackStrength(),
                observation.heldItemId(),
                observation.axeItemId());
        if (charge.ticksUntilReady() > HOLD_WINDOW_TICKS) {
            return new Entry(false, "axe_window_too_far", charge);
        }
        // P0 hard condition: a charged sword that can actually land this tick
        // is worth more than the slot switch. This is not a one-tick deferral
        // latch; entry stays vetoed for as long as the sword hit is available.
        if (!observation.heldAxe() && observation.swordReadyToHit()) {
            return new Entry(false, "sword_hit_first", charge);
        }
        String reason = observation.readyNowReason(charge);
        return new Entry(true, reason, charge);
    }

    /** Pure hold gate. No target/reach/charge noise can exit before a trigger. */
    static Hold hold(HoldObservation observation) {
        if (observation == null) {
            return holdNo(0);
        }
        int holdTicks = observation.enteredTick() < 0
                ? 0
                : Math.max(0, observation.tick() - observation.enteredTick());
        if (!observation.targetAlive()) {
            return exit("axe_target_lost", holdTicks);
        }
        if (!observation.inReach()) {
            // P0: real distance left the shared attack reach. Hand the sword
            // back on the same tick; there is no 40-tick out-of-reach latch.
            // The controller attacks immediately if the sword can still hit,
            // otherwise CHASE/step-up owns movement.
            return exit("axe_out_of_reach", holdTicks);
        }
        if (holdTicks < MIN_HOLD_TICKS) {
            return holdNo(holdTicks);
        }
        if (observation.shieldBroken()) {
            return exit("axe_shield_break", holdTicks);
        }
        if (observation.ticksWithoutReason() >= REASON_LOST_TICKS) {
            return exit("axe_no_shield", holdTicks);
        }
        // The no-hit ROI window starts when the axe could first swing, not
        // when the slot was selected: a slow axe may need the whole hold
        // window before its first honest opportunity.
        int noHitLimit = Math.max(
                NO_HIT_FALLBACK_TICKS,
                Math.max(0, observation.firstSwingHoldTicks()) + 2);
        if (observation.hitsThisHold() <= 0 && holdTicks >= noHitLimit) {
            return exit("axe_no_hit", holdTicks);
        }
        if (observation.hitsThisHold() >= 2
                && !observation.benefit()
                && observation.ticksSinceLastHit() >= NO_BENEFIT_WINDOW_TICKS) {
            return exit("axe_no_benefit", holdTicks);
        }
        if (holdTicks >= MAX_HOLD_TICKS && !observation.benefit()) {
            return exit("axe_timeout", holdTicks);
        }
        return holdNo(holdTicks);
    }

    /** Vanilla attack delay in ticks for a real item id. */
    static double attackDelay(String itemId) {
        return TICKS_PER_SECOND / AttackScheduler.attackSpeed(itemId);
    }

    private static Entry entryNo(String reason) {
        return new Entry(false, reason, new Charge(0.0F, HOLD_WINDOW_TICKS + 1, false));
    }

    private static Hold holdNo(int holdTicks) {
        return new Hold(false, null, holdTicks);
    }

    private static Hold exit(String reason, int holdTicks) {
        return new Hold(true, reason, holdTicks);
    }
}
