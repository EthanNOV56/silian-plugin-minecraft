package dev.silian.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;

public record ClientConfig(boolean enabled, String bindHost, int port, String token) {
    public static final String DEFAULT_BIND_HOST = "127.0.0.1";
    public static final int DEFAULT_PORT = 18080;
    private static final Set<String> ALLOWED_KEYS = Set.of("enabled", "bind_host", "port", "token");
    private static final Set<String> REQUIRED_KEYS = Set.of("enabled", "port", "token");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /** Backwards-compatible constructor defaulting {@code bindHost} to {@code 127.0.0.1}. */
    public ClientConfig(boolean enabled, int port, String token) {
        this(enabled, DEFAULT_BIND_HOST, port, token);
    }

    /**
     * Strictly validates that {@code host} resolves to a loopback or RFC1918
     * private (site-local) address. Wildcard ({@code 0.0.0.0}, {@code ::}),
     * multicast, link-local, and public addresses are rejected.
     */
    public static InetAddress validateBindHost(String host) {
        if (host == null || host.isBlank() || !host.equals(host.trim())) {
            throw new IllegalArgumentException(
                    "bind_host must be a non-blank loopback or RFC1918 private address");
        }
        final InetAddress address;
        try {
            address = InetAddress.getByName(host);
        } catch (UnknownHostException exception) {
            throw new IllegalArgumentException("bind_host cannot be resolved: " + host, exception);
        }
        if (address.isAnyLocalAddress()) {
            throw new IllegalArgumentException(
                    "bind_host must not be a wildcard address (0.0.0.0 or ::): " + host);
        }
        if (address.isMulticastAddress() || address.isLinkLocalAddress()) {
            throw new IllegalArgumentException(
                    "bind_host must not be a multicast or link-local address: " + host);
        }
        if (!address.isLoopbackAddress() && !address.isSiteLocalAddress()) {
            throw new IllegalArgumentException(
                    "bind_host must be a loopback or RFC1918 private address (rejected: "
                            + host
                            + ")");
        }
        return address;
    }

    public static ClientConfig load(Path file) throws IOException {
        SecureFiles.createPrivateDirectory(file.getParent());
        if (!Files.exists(file)) {
            ClientConfig initial =
                    new ClientConfig(true, DEFAULT_BIND_HOST, DEFAULT_PORT, generateToken());
            SecureFiles.writeAtomically(file, JsonSupport.toPrettyJson(initial.toJson()));
            return initial;
        }

        SecureFiles.requirePrivateFile(file);
        try {
            JsonObject json = JsonSupport.parseObject(SecureFiles.readStringLimited(file, 16384));
            if (!json.keySet().containsAll(REQUIRED_KEYS)
                    || !ALLOWED_KEYS.containsAll(json.keySet())) {
                throw new IOException(
                        "Configuration must contain enabled, port, token and optional bind_host");
            }
            boolean enabled = json.get("enabled").getAsBoolean();
            String bindHost = DEFAULT_BIND_HOST;
            if (json.has("bind_host") && !json.get("bind_host").isJsonNull()) {
                JsonElement bindElement = json.get("bind_host");
                if (!bindElement.isJsonPrimitive() || !bindElement.getAsJsonPrimitive().isString()) {
                    throw new IOException("bind_host must be a string");
                }
                bindHost = bindElement.getAsString();
            }
            try {
                validateBindHost(bindHost);
            } catch (IllegalArgumentException exception) {
                throw new IOException(exception.getMessage(), exception);
            }
            int port = json.get("port").getAsBigDecimal().intValueExact();
            if (port < 1 || port > 65535) {
                throw new IOException("port must be between 1 and 65535");
            }
            String token = json.get("token").isJsonNull() ? null : json.get("token").getAsString();
            if (token != null
                    && (token.length() < 22
                            || token.length() > 256
                            || !token.codePoints().allMatch(value -> value >= 33 && value <= 126))) {
                throw new IOException("token has an invalid format");
            }
            ClientConfig config = new ClientConfig(enabled, bindHost, port, token);
            if (token == null) {
                config = new ClientConfig(enabled, bindHost, port, generateToken());
                SecureFiles.writeAtomically(file, JsonSupport.toPrettyJson(config.toJson()));
            }
            return config;
        } catch (IOException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new IOException("Invalid Silian client configuration JSON or field types", exception);
        }
    }

    private static String generateToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("enabled", enabled);
        json.addProperty("bind_host", bindHost);
        json.addProperty("port", port);
        if (token == null) {
            json.add("token", JsonNull.INSTANCE);
        } else {
            json.addProperty("token", token);
        }
        return json;
    }
}
