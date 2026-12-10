package dev.silian.client;

import net.minecraft.core.Direction;

/** Narrow action sink used by the breaker; fake tests can record START/STOP/ABORT/SWING. */
interface GatherPacketSink {
    void send(GatherBreakAction action, GatherBlock block, Direction face);
}
