package dev.silian.client.nav;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;

/**
 * Scripted {@link CombatNavPlanner} test double.
 *
 * <p>Queued outcomes are consumed one per call; when the queue is empty the
 * fallback path (possibly {@code null}) is returned. A queued runtime exception
 * is thrown from {@link #plan}. An optional delegate can wrap the real
 * {@link AStarCombatPlanner} while still recording every call.
 */
final class RecordingCombatPlanner implements CombatNavPlanner {

    private static final Object NULL_OUTCOME = new Object();
    private static final Object EMPTY_OUTCOME = new Object();

    private final CombatNavPlanner delegate;
    private final Deque<Object> outcomes = new ArrayDeque<>();
    private final List<Call> calls = new ArrayList<>();
    private final List<NavPath> results = new ArrayList<>();
    private NavPath fallback;
    private NavPath lastResult;

    RecordingCombatPlanner() {
        this.delegate = null;
    }

    RecordingCombatPlanner(CombatNavPlanner delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    static RecordingCombatPlanner fixed(NavPath path) {
        return new RecordingCombatPlanner().fallback(path);
    }

    RecordingCombatPlanner fallback(NavPath path) {
        this.fallback = path;
        return this;
    }

    RecordingCombatPlanner then(NavPath path) {
        outcomes.add(path == null ? NULL_OUTCOME : path);
        return this;
    }

    RecordingCombatPlanner thenNull() {
        outcomes.add(NULL_OUTCOME);
        return this;
    }

    RecordingCombatPlanner thenEmpty() {
        outcomes.add(EMPTY_OUTCOME);
        return this;
    }

    RecordingCombatPlanner thenThrow(RuntimeException exception) {
        outcomes.add(Objects.requireNonNull(exception, "exception"));
        return this;
    }

    int planCount() {
        return calls.size();
    }

    List<Call> calls() {
        return List.copyOf(calls);
    }

    Call lastCall() {
        return calls.isEmpty() ? null : calls.get(calls.size() - 1);
    }

    NavPath lastResult() {
        return lastResult;
    }

    List<NavPath> results() {
        return List.copyOf(results);
    }

    @Override
    public NavPath plan(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavMode mode,
            CombatNavSettings settings) {
        return plan(world, sx, sy, sz, target, mode, settings, List.of());
    }

    @Override
    public NavPath plan(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavMode mode,
            CombatNavSettings settings,
            List<CombatNavThreat> threats) {
        calls.add(new Call(world, sx, sy, sz, target, mode, settings, threats));
        NavPath result;
        if (delegate != null) {
            result = delegate.plan(world, sx, sy, sz, target, mode, settings, threats);
        } else {
            Object outcome = outcomes.isEmpty() ? null : outcomes.poll();
            if (outcome instanceof RuntimeException exception) {
                lastResult = null;
                throw exception;
            }
            if (outcome == NULL_OUTCOME) {
                result = null;
            } else if (outcome == EMPTY_OUTCOME) {
                result = NavPath.empty();
            } else if (outcome != null) {
                result = (NavPath) outcome;
            } else {
                result = fallback;
            }
        }
        lastResult = result;
        if (result != null) {
            results.add(result);
        }
        return result;
    }

    /** One recorded planner invocation. */
    record Call(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavMode mode,
            CombatNavSettings settings,
            List<CombatNavThreat> threats) {}
}
