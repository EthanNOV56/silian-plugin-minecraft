package dev.silian.client;

/** Pure snapshot -> landmark -> bounded path pipeline (runs on the single worker). */
final class DefaultNavigationPlanner implements NavigationPlanner {
    private final NavigationDiagnostics diagnostics;

    DefaultNavigationPlanner() {
        this(NavigationDiagnostics.NONE);
    }

    DefaultNavigationPlanner(NavigationDiagnostics diagnostics) {
        this.diagnostics = diagnostics == null ? NavigationDiagnostics.NONE : diagnostics;
    }

    @Override
    public PlanResult plan(NavSnapshot snapshot, String kind, int maxDistance, NavPoint point) {
        if ("tree".equals(kind)) {
            TreeGoalResolver.Resolution found =
                    TreeGoalResolver.resolve(snapshot, maxDistance, diagnostics);
            if (!found.found()) {
                return PlanResult.failure("landmark_not_found", found.error());
            }
            TreeTarget target = found.target();
            NavPathResult path = NavigationPathfinder.findPath(
                    snapshot, target.standX(), target.standY(), target.standZ());
            if (!path.success()) {
                return PlanResult.failure(path.state(), path.error());
            }
            return PlanResult.success(target, path.path());
        }
        if ("point".equals(kind) && point != null) {
            double distance = Math.sqrt(
                    Math.pow(point.x() + 0.5 - snapshot.player().x(), 2.0)
                            + Math.pow(point.y() - snapshot.player().y(), 2.0)
                            + Math.pow(point.z() + 0.5 - snapshot.player().z(), 2.0));
            TreeTarget target = TreeTarget.point(point.x(), point.y(), point.z(), distance);
            NavPathResult path = NavigationPathfinder.findPath(snapshot, point.x(), point.y(), point.z());
            if (!path.success()) {
                return PlanResult.failure(path.state(), path.error());
            }
            return PlanResult.success(target, path.path());
        }
        return PlanResult.failure("unsupported_state", "unsupported_navigation_kind");
    }
}
