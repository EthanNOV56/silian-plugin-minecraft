package dev.silian.client;

record GatherBlock(int x, int y, int z) {
    double distanceTo(NavPlayerState player) {
        double dx = x + 0.5 - player.x();
        double dy = y + 0.5 - player.eyeY();
        double dz = z + 0.5 - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    @Override
    public String toString() {
        return x + "," + y + "," + z;
    }
}
