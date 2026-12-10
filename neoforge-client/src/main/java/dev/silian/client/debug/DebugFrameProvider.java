package dev.silian.client.debug;

/** Client-tick source of {@link DebugFrame} observations. */
public interface DebugFrameProvider {
    DebugFrame sample();
}
