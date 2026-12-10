package dev.silian.client.nav;

import java.util.Objects;

/**
 * Immutable result of one {@link NavBlockOps} call or poll.
 *
 * <p>{@code reason} is a short adapter-defined diagnostic token (for example
 * {@code invalid_target}, {@code protected_block}, {@code place_busy} or
 * {@code server_timeout}). It is never parsed by the navigation core; the
 * executor only reports it as part of its own diagnostic detail. A {@code null}
 * reason is normalised to the empty string so callers never need a null check.
 *
 * @param state lifecycle state; must not be {@code null}
 * @param reason short diagnostic reason, normalised to empty
 */
public record OpResult(OpState state, String reason) {

    public OpResult {
        Objects.requireNonNull(state, "state");
        reason = reason == null ? "" : reason;
    }

    /** An in-flight result with no reason. */
    public static OpResult accepted() {
        return new OpResult(OpState.ACCEPTED, "");
    }

    /** An in-flight result with a diagnostic reason. */
    public static OpResult accepted(String reason) {
        return new OpResult(OpState.ACCEPTED, reason);
    }

    /** A successful terminal result. */
    public static OpResult done() {
        return new OpResult(OpState.DONE, "");
    }

    /** A successful terminal result with a diagnostic reason. */
    public static OpResult done(String reason) {
        return new OpResult(OpState.DONE, reason);
    }

    /** A started operation that failed. */
    public static OpResult failed() {
        return new OpResult(OpState.FAILED, "");
    }

    /** A started operation that failed. */
    public static OpResult failed(String reason) {
        return new OpResult(OpState.FAILED, reason);
    }

    /** An operation refused before it started. */
    public static OpResult rejected() {
        return new OpResult(OpState.REJECTED, "");
    }

    /** An operation refused before it started. */
    public static OpResult rejected(String reason) {
        return new OpResult(OpState.REJECTED, reason);
    }

    /** An operation that exceeded its adapter-side timeout. */
    public static OpResult timeout() {
        return new OpResult(OpState.TIMEOUT, "");
    }

    /** An operation that exceeded its adapter-side timeout. */
    public static OpResult timeout(String reason) {
        return new OpResult(OpState.TIMEOUT, reason);
    }

    /** True when this result ends the operation. */
    public boolean isTerminal() {
        return state.isTerminal();
    }

    /** True only for {@link OpState#DONE}. */
    public boolean isSuccess() {
        return state.isSuccess();
    }

    /** True when the state is terminal and not successful. */
    public boolean isFailure() {
        return state.isFailure();
    }
}
