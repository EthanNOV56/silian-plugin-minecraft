package dev.silian.client.nav;

/** Mutable {@link NavWorldProvider} fake that counts live-world reads. */
final class FakeNavWorldProvider implements NavWorldProvider {

    private NavWorld world;
    int calls;
    int throwOnCall = -1;
    int nullOnCall = -1;

    FakeNavWorldProvider(NavWorld world) {
        this.world = world;
    }

    @Override
    public NavWorld world() {
        calls++;
        if (calls == throwOnCall) {
            throw new IllegalStateException("provider boom");
        }
        if (calls == nullOnCall) {
            return null;
        }
        return world;
    }

    void world(NavWorld replacement) {
        this.world = replacement;
    }
}
