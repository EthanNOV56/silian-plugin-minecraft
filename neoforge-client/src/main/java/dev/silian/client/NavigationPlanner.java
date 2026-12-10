package dev.silian.client;

import java.util.List;

interface NavigationPlanner {
    PlanResult plan(NavSnapshot snapshot, String kind, int maxDistance, NavPoint point);

    record PlanResult(String state, String error, TreeTarget target, List<NavPathNode> path) {
        static PlanResult success(TreeTarget target, List<NavPathNode> path) {
            return new PlanResult(null, null, target, List.copyOf(path));
        }

        static PlanResult failure(String state, String error) {
            return new PlanResult(state, error, null, List.of());
        }

        boolean success() {
            return state == null && target != null && path != null && !path.isEmpty();
        }
    }
}
