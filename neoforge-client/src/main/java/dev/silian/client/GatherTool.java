package dev.silian.client;

record GatherTool(int slot, String id, float speed, int remaining, boolean empty) {
    static GatherTool empty(int slot) {
        return new GatherTool(slot, "empty", 1.0F, 0, true);
    }

    String display() {
        return empty ? "empty" : id;
    }
}
