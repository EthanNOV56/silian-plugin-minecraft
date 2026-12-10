package dev.silian.client;

/** Immutable identity of an already placed container block. */
record ContainerTarget(String blockId, int x, int y, int z) {}
