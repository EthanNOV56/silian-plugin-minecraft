package dev.silian.client;

record NavPathNode(int x, int y, int z, boolean jump) {
    @Override
    public String toString() {
        return "NavPathNode[" + x + "," + y + "," + z + (jump ? ",jump" : "") + "]";
    }
}
