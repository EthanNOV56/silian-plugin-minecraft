package dev.silian.client;

/** Immutable world state sampled on the render thread for one capture. */
record FrameInfo(int width, int height, String dimension, long timeOfDay, float yaw, float pitch) {}
