package dev.silian.client;

/**
 * One single-block break request. {@code block} is the expected block id at the
 * absolute block coordinates; a different block at that position is rejected
 * with {@code target_mismatch} instead of being broken.
 *
 * <p>Coordinates are request-only data: they are never copied into the status,
 * the JSONL log or the RPC response.
 */
public record BreakSpec(String block, int x, int y, int z) {}
