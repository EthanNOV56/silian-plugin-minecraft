package dev.silian.client;

import java.util.List;

record NavPathResult(List<NavPathNode> path, String state, String error) {
    static NavPathResult success(List<NavPathNode> path) {
        return new NavPathResult(List.copyOf(path), null, null);
    }

    static NavPathResult failure(String state, String error) {
        return new NavPathResult(List.of(), state, error);
    }

    boolean success() {
        return state == null;
    }
}
