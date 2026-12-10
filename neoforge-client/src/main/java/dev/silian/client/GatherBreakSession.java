package dev.silian.client;

import net.minecraft.core.Direction;

/**
 * Shared client-side break loop: aim at the chosen exposed face, send vanilla
 * shaped START/SWING/STOP/ABORT packets, show local crack progress and wait for
 * the server to confirm the block became air. Pure controller code owns
 * timeouts/hazards; this class only owns one block.
 */
final class GatherBreakSession {
    enum State {
        IDLE,
        AIMING,
        BREAKING,
        DONE,
        FAILED
    }

    static final int SWING_INTERVAL_TICKS = 4;
    static final int BREAK_AIR_WAIT_TICKS = 10;

    private final GatherBody body;
    private GatherBlock block;
    private Direction face;
    private GatherTool tool;
    private State state = State.IDLE;
    private String error;
    private int breakTicks;
    private int breakDuration;
    private int progressStage = -1;
    private int airWaitTicks;
    private boolean started;
    private boolean stopSent;

    GatherBreakSession(GatherBody body) {
        this.body = body;
    }

    GatherBlock block() {
        return block;
    }

    GatherTool tool() {
        return tool;
    }

    Direction face() {
        return face;
    }

    String error() {
        return error;
    }

    State state() {
        return state;
    }

    boolean isActive() {
        return state == State.AIMING || state == State.BREAKING;
    }

    /** Local crack progress in percent: 0 while aiming, 100 once air is confirmed. */
    int progressPercent() {
        if (state == State.DONE) {
            return 100;
        }
        if (state == State.IDLE || breakDuration <= 0) {
            return 0;
        }
        return Math.max(0, Math.min(99, (int) Math.floor(breakTicks * 100.0 / (breakDuration + 2))));
    }

    void start(GatherBlock target, boolean requireExposed) throws ClientException {
        reset();
        begin(target, body.bestFace(target, requireExposed));
    }

    /**
     * Starts against an already chosen face. The break preflight owns face
     * selection now, so the session must not recompute a potentially different
     * "nearest" face; a null face is still a defensive not_exposed failure.
     */
    void start(GatherBlock target, Direction face) throws ClientException {
        reset();
        begin(target, face);
    }

    private void begin(GatherBlock target, Direction face) throws ClientException {
        this.block = target;
        this.face = face;
        if (face == null) {
            this.state = State.FAILED;
            this.error = "not_exposed";
            return;
        }
        this.tool = body.selectTool(target);
        if (tool != null && !tool.empty() && tool.remaining() <= 5) {
            this.state = State.FAILED;
            this.error = "tool_exhausted";
            return;
        }
        this.breakDuration = Math.max(1, body.breakTicks(target, tool));
        this.breakTicks = 0;
        this.progressStage = -1;
        this.airWaitTicks = 0;
        this.started = false;
        this.stopSent = false;
        this.error = null;
        this.state = State.AIMING;
    }

    State tick() throws ClientException {
        if (!isActive() || block == null) {
            return state;
        }
        body.aimAt(block, face);
        if (!started) {
            if (!body.aimReady(block, face)) {
                return State.AIMING;
            }
            body.startBreak(block, face);
            body.swing(block);
            body.showBreakProgress(block, 0);
            progressStage = 0;
            started = true;
            state = State.BREAKING;
            return State.BREAKING;
        }
        if (body.isAir(block)) {
            body.clearBreakProgress(block);
            state = State.DONE;
            return State.DONE;
        }
        breakTicks++;
        if (breakTicks % SWING_INTERVAL_TICKS == 0) {
            body.swing(block);
        }
        int stage = Math.min(9, (breakTicks * 10) / Math.max(1, breakDuration + 2));
        if (stage != progressStage) {
            body.showBreakProgress(block, stage);
            progressStage = stage;
        }
        if (!stopSent && breakTicks >= breakDuration + 2) {
            body.stopBreak(block, face);
            stopSent = true;
            airWaitTicks = 0;
        }
        if (stopSent) {
            airWaitTicks++;
            if (airWaitTicks > BREAK_AIR_WAIT_TICKS) {
                state = State.FAILED;
                error = "break_rejected";
            }
        }
        return state;
    }

    void abort() {
        if (block != null && started) {
            try {
                body.clearBreakProgress(block);
            } catch (Throwable ignored) {
                // terminal cleanup must continue
            }
            try {
                body.abortBreak(block, face);
            } catch (Throwable ignored) {
                // terminal cleanup must continue
            }
        }
        reset();
    }

    void clear() {
        reset();
    }

    private void reset() {
        block = null;
        face = null;
        tool = null;
        state = State.IDLE;
        error = null;
        breakTicks = 0;
        breakDuration = 0;
        progressStage = -1;
        airWaitTicks = 0;
        started = false;
        stopSent = false;
    }
}
