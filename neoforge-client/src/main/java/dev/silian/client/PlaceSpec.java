package dev.silian.client;

/**
 * One single-block place request. {@code block} is the block id that must exist
 * at the absolute target block position after the placement; {@code x/y/z} are
 * the target cell, never the supporting block. The client picks a safe support
 * face during preflight.
 *
 * <p>Coordinates are request-only data: they are never copied into the status,
 * the JSONL log or the RPC response.
 */
public record PlaceSpec(String block, int x, int y, int z) {}
