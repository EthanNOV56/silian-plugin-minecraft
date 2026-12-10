package dev.silian.client;

import dev.silian.client.nav.NavPlayer;

/**
 * Immutable client-thread snapshot handed to {@link dev.silian.client.nav.NavPathFollower}.
 *
 * <p>Only facts the follower needs are copied; no Minecraft object is retained.
 * The v2 engine samples a fresh instance every client tick, so the follower
 * never reads live world or player state.
 */
record ClientNavPlayer(
        double x,
        double y,
        double z,
        boolean onGround,
        boolean inWater,
        boolean inLava,
        boolean sprinting,
        boolean dead,
        boolean screenOpen) implements NavPlayer {}
