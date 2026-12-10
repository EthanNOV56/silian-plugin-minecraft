package dev.silian.client.nav;

/** Mutable test double for the read-only {@link NavPlayer} snapshot. */
final class FakeNavPlayer implements NavPlayer {

    double x;
    double y;
    double z;
    boolean onGround = true;
    boolean inWater;
    boolean inLava;
    boolean onClimbable;
    boolean sprinting;
    boolean dead;
    boolean screenOpen;

    FakeNavPlayer(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    static FakeNavPlayer atNode(NavPathNode node) {
        return new FakeNavPlayer(node.x() + 0.5, node.y(), node.z() + 0.5);
    }

    FakeNavPlayer position(double newX, double newY, double newZ) {
        this.x = newX;
        this.y = newY;
        this.z = newZ;
        return this;
    }

    FakeNavPlayer onGround(boolean value) {
        this.onGround = value;
        return this;
    }

    FakeNavPlayer inWater(boolean value) {
        this.inWater = value;
        return this;
    }

    FakeNavPlayer inLava(boolean value) {
        this.inLava = value;
        return this;
    }

    FakeNavPlayer onClimbable(boolean value) {
        this.onClimbable = value;
        return this;
    }

    FakeNavPlayer sprinting(boolean value) {
        this.sprinting = value;
        return this;
    }

    FakeNavPlayer dead(boolean value) {
        this.dead = value;
        return this;
    }

    FakeNavPlayer screenOpen(boolean value) {
        this.screenOpen = value;
        return this;
    }

    @Override
    public double x() {
        return x;
    }

    @Override
    public double y() {
        return y;
    }

    @Override
    public double z() {
        return z;
    }

    @Override
    public boolean onGround() {
        return onGround;
    }

    @Override
    public boolean inWater() {
        return inWater;
    }

    @Override
    public boolean inLava() {
        return inLava;
    }

    @Override
    public boolean onClimbable() {
        return onClimbable;
    }

    @Override
    public boolean sprinting() {
        return sprinting;
    }

    @Override
    public boolean dead() {
        return dead;
    }

    @Override
    public boolean screenOpen() {
        return screenOpen;
    }
}
