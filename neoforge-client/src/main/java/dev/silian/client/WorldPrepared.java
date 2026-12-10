package dev.silian.client;

/**
 * An already locked and validated existing world, ready for the blocking load
 * task. close() is idempotent and becomes a no-op after ownership is transferred
 * to Minecraft.
 */
interface WorldPrepared extends AutoCloseable {
    String id();

    String name();

    @Override
    void close();
}
