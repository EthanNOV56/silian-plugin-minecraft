package dev.silian.client;

/** Client-side snapshot used by the opener without touching Minecraft from the RPC thread. */
record WorldGameState(
        boolean playerPresent,
        boolean levelPresent,
        boolean connectionPresent,
        boolean singleplayerLoaded,
        boolean paused,
        boolean published,
        boolean screenNull,
        String screenClass,
        String mode,
        boolean connectingScreen) {
    static WorldGameState empty() {
        return new WorldGameState(false, false, false, false, false, false, true, null, "title", false);
    }
}
