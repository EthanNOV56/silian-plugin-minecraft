package dev.silian.client.nav;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Boolean composition of goals.
 *
 * <p>For {@link Mode#ANY} the heuristic is the minimum of the child heuristics
 * and validation succeeds when any child is valid. For {@link Mode#ALL} the
 * heuristic is the maximum and every child must validate. Both operations
 * preserve admissibility and consistency when the children are admissible and
 * consistent.
 */
public final class NavGoalComposite implements NavGoal {

    /** Composition operator. */
    public enum Mode {
        /** Satisfied by any child goal. */
        ANY,
        /** Satisfied only when every child goal holds. */
        ALL
    }

    private final Mode mode;
    private final List<NavGoal> goals;

    /** Creates a composite from at least one child goal. */
    public NavGoalComposite(Mode mode, List<NavGoal> goals) {
        this.mode = Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(goals, "goals");
        if (goals.isEmpty()) {
            throw new IllegalArgumentException("at least one goal is required");
        }
        List<NavGoal> copy = new ArrayList<>(goals.size());
        for (NavGoal goal : goals) {
            copy.add(Objects.requireNonNull(goal, "goal"));
        }
        this.goals = List.copyOf(copy);
    }

    /** Creates an ANY composite. */
    public static NavGoalComposite any(NavGoal... goals) {
        return new NavGoalComposite(Mode.ANY, List.of(goals));
    }

    /** Creates an ALL composite. */
    public static NavGoalComposite all(NavGoal... goals) {
        return new NavGoalComposite(Mode.ALL, List.of(goals));
    }

    public Mode mode() {
        return mode;
    }

    public List<NavGoal> goals() {
        return goals;
    }

    @Override
    public boolean isGoal(NavNode node) {
        if (mode == Mode.ANY) {
            for (NavGoal goal : goals) {
                if (goal.isGoal(node)) {
                    return true;
                }
            }
            return false;
        }
        for (NavGoal goal : goals) {
            if (!goal.isGoal(node)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public double heuristic(NavNode node) {
        if (mode == Mode.ANY) {
            double best = Double.POSITIVE_INFINITY;
            for (NavGoal goal : goals) {
                best = Math.min(best, goal.heuristic(node));
            }
            return best;
        }
        double worst = 0.0;
        for (NavGoal goal : goals) {
            worst = Math.max(worst, goal.heuristic(node));
        }
        return worst;
    }

    @Override
    public boolean isValidTarget(NavWorld world, NavSettings settings) {
        if (mode == Mode.ANY) {
            for (NavGoal goal : goals) {
                if (goal.isValidTarget(world, settings)) {
                    return true;
                }
            }
            return false;
        }
        for (NavGoal goal : goals) {
            if (!goal.isValidTarget(world, settings)) {
                return false;
            }
        }
        return true;
    }
}
