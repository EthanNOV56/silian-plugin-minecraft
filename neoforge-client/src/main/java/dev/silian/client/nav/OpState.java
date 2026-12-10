package dev.silian.client.nav;

/**
 * Lifecycle state of one asynchronous block operation.
 *
 * <p>{@link #ACCEPTED} is the only non-terminal state: the executor requested
 * the operation (or is waiting for the operation adapter to become free) and
 * must keep ticking until the adapter reports one of the terminal states.
 * {@link #DONE} is the only success state. {@link #FAILED}, {@link #REJECTED}
 * and {@link #TIMEOUT} all mean the route can no longer be followed as planned
 * and the caller must request a new path.
 *
 * <p>This type is deliberately independent of Minecraft: the pure
 * {@link NavBlockExecutor} only interprets these values. A live adapter maps
 * its controller/session status onto them in M4b1b2.
 */
public enum OpState {
    /** The operation is in flight; keep polling. */
    ACCEPTED,
    /** The operation completed and the world update was observed. */
    DONE,
    /** The operation started but failed (tool, session, server mismatch, ...). */
    FAILED,
    /** The operation was refused before it started (policy, inventory, ...). */
    REJECTED,
    /** The operation did not finish inside the executor's tick budget. */
    TIMEOUT;

    /** True for every state except {@link #ACCEPTED}. */
    public boolean isTerminal() {
        return this != ACCEPTED;
    }

    /** True only for {@link #DONE}. */
    public boolean isSuccess() {
        return this == DONE;
    }

    /** True for the three terminal failure states. */
    public boolean isFailure() {
        return isTerminal() && this != DONE;
    }
}
