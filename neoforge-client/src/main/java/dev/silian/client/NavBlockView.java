package dev.silian.client;

/**
 * Read-only block-grid view used by standability, reach and return-path rules.
 * {@link NavWorldSnapshot} is the normal implementation; reach can wrap it in a
 * virtual view that hides the target block without copying or mutating the
 * captured snapshot.
 */
abstract class NavBlockView {
    abstract boolean isWithin(int x, int y, int z);

    abstract NavBlockKind kindAt(int x, int y, int z);

    abstract String idAt(int x, int y, int z);
}
