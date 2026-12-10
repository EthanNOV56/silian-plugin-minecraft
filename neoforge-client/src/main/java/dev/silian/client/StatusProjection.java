package dev.silian.client;

/** Pure status projections shared by the client thread status builder and tests. */
final class StatusProjection {
    static final String TITLE = "title";
    static final String SINGLEPLAYER = "singleplayer";
    static final String MULTIPLAYER = "multiplayer";

    private StatusProjection() {}

    static String mode(boolean singleplayer, boolean multiplayer) {
        if (singleplayer) {
            return SINGLEPLAYER;
        }
        return multiplayer ? MULTIPLAYER : TITLE;
    }

    /** Singleplayer must never leak a stale lastServer from a previous LAN session. */
    static String serverFor(String mode, String currentServer, String lastServer) {
        if (SINGLEPLAYER.equals(mode)) {
            return null;
        }
        return currentServer != null ? currentServer : lastServer;
    }

    static String screenName(Object screen) {
        if (screen == null) {
            return null;
        }
        String simpleName = screen.getClass().getSimpleName();
        return simpleName.isEmpty() ? screen.getClass().getName() : simpleName;
    }
}
