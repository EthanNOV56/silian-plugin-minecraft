package dev.silian.client;

/** Client-thread scene sampler; read-only and never mutates controllers or input. */
interface SceneBody {
    SceneSummary capture(int radius) throws ClientException;
}
