package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;

/**
 * Test-scope reader for the local raw-perception fixture produced by
 * {@code tools/mc_perception_snapshot.py}. The fixture is gzip-compressed JSON
 * whose {@code cells} array holds {@code [kindOrdinal, paletteIndex]} pairs in
 * {@code y,z,x} order; palette index 0 means a null block id.
 *
 * <p>This is deliberately strict: every structural inconsistency throws
 * {@link FixtureFormatException} instead of silently inventing blocks. It never
 * writes files, never contacts the client and never accepts player identity
 * fields. The fixture itself contains coordinates and stays local/untracked.
 */
final class PerceptionFixture {
    static final int MIN_SIZE = SceneProbe.MIN_PERCEPTION_SIZE;
    static final int MAX_SIZE = SceneProbe.MAX_PERCEPTION_SIZE;
    static final String FORMAT = "mcps-v1-zlib-base64";
    static final String CELL_ORDER = "y,z,x";
    static final int VERSION = 1;
    /** Bounded JSON read: the real 57^3 fixture decompresses to ~1.1 MiB. */
    static final int MAX_JSON_BYTES = 16 * 1024 * 1024;
    /** Bounded cell count: one axis may not exceed the largest perception cube. */
    static final int MAX_CELLS = MAX_SIZE * MAX_SIZE * MAX_SIZE;

    private static final List<String> KINDS = Arrays.stream(NavBlockKind.values())
            .map(kind -> kind.name().toLowerCase(Locale.ROOT))
            .toList();

    private final NavSnapshot snapshot;
    private final Metadata metadata;

    private PerceptionFixture(NavSnapshot snapshot, Metadata metadata) {
        this.snapshot = snapshot;
        this.metadata = metadata;
    }

    NavSnapshot snapshot() {
        return snapshot;
    }

    Metadata metadata() {
        return metadata;
    }

    static PerceptionFixture load(Path path) throws IOException, FixtureFormatException {
        if (path == null) {
            throw new FixtureFormatException("fixture path is required");
        }
        byte[] json;
        try (InputStream raw = Files.newInputStream(path);
                GZIPInputStream gzip = new GZIPInputStream(new BufferedInputStream(raw))) {
            json = readBounded(gzip);
        } catch (ZipException exception) {
            throw new FixtureFormatException("fixture is not valid gzip: " + exception.getMessage(), exception);
        }
        return parse(new String(json, StandardCharsets.UTF_8), path.toString());
    }

    /** Parse uncompressed fixture JSON. Package-visible so tests need no filesystem. */
    static PerceptionFixture parse(String json, String source) throws FixtureFormatException {
        if (json == null || json.isBlank()) {
            throw new FixtureFormatException("fixture " + source + " is empty");
        }
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (JsonParseException exception) {
            throw new FixtureFormatException("fixture " + source + " is not valid JSON: " + exception.getMessage(), exception);
        }
        if (root == null || !root.isJsonObject()) {
            throw new FixtureFormatException("fixture " + source + " must be a JSON object");
        }
        return parse(root.getAsJsonObject());
    }

    private static PerceptionFixture parse(JsonObject object) throws FixtureFormatException {
        int version = requireInt(object, "version");
        if (version != VERSION) {
            throw new FixtureFormatException("unsupported fixture version " + version);
        }
        String format = requireString(object, "format");
        if (!FORMAT.equals(format)) {
            throw new FixtureFormatException("fixture format must be " + FORMAT);
        }
        int size = requireInt(object, "size");
        if (size < MIN_SIZE || size > MAX_SIZE) {
            throw new FixtureFormatException(
                    "fixture size must be between " + MIN_SIZE + " and " + MAX_SIZE + ", got " + size);
        }

        JsonObject minimum = requireObject(object, "min");
        int minX = requireInt(minimum, "x");
        int minY = requireInt(minimum, "y");
        int minZ = requireInt(minimum, "z");
        JsonObject dims = requireObject(object, "dims");
        int sizeX = requirePositiveDim(dims, "x");
        int sizeY = requirePositiveDim(dims, "y");
        int sizeZ = requirePositiveDim(dims, "z");
        int cellCount = requireInt(object, "cell_count");
        long expectedCells = (long) sizeX * sizeY * sizeZ;
        if (expectedCells > MAX_CELLS) {
            throw new FixtureFormatException(
                    "fixture dims " + sizeX + "x" + sizeY + "x" + sizeZ + " exceed " + MAX_CELLS + " cells");
        }
        if (cellCount != expectedCells) {
            throw new FixtureFormatException(
                    "fixture cell_count " + cellCount + " does not match dims product " + expectedCells);
        }
        String cellOrder = requireString(object, "cell_order");
        if (!CELL_ORDER.equals(cellOrder)) {
            throw new FixtureFormatException("fixture cell_order must be " + CELL_ORDER);
        }

        String dimension = requireString(object, "dimension");
        String biome = requireString(object, "biome");
        String weather = requireString(object, "weather");
        long timeOfDay = requireLong(object, "time_of_day");
        double health = requireFiniteDouble(object, "health");
        int food = requireInt(object, "food");

        List<String> palette = parsePalette(object);
        List<String> kinds = parseKinds(object);

        JsonObject playerJson = requireObject(object, "player");
        if (playerJson.has("name") || playerJson.has("uuid")) {
            throw new FixtureFormatException("fixture player must not contain identity fields");
        }
        double playerX = requireFiniteDouble(playerJson, "x");
        double playerY = requireFiniteDouble(playerJson, "y");
        double playerZ = requireFiniteDouble(playerJson, "z");
        double yaw = requireFiniteDouble(playerJson, "yaw");
        double pitch = requireFiniteDouble(playerJson, "pitch");
        boolean onGround = requireBoolean(playerJson, "on_ground");
        JsonObject footJson = requireObject(playerJson, "foot");
        int footX = requireInt(footJson, "x");
        int footY = requireInt(footJson, "y");
        int footZ = requireInt(footJson, "z");
        if (footX != floor(playerX) || footY != floor(playerY) || footZ != floor(playerZ)) {
            throw new FixtureFormatException("fixture player.foot does not match floor(player position)");
        }

        JsonArray cellsJson = requireArray(object, "cells");
        if (cellsJson.size() != cellCount) {
            throw new FixtureFormatException(
                    "fixture cells length " + cellsJson.size() + " does not match cell_count " + cellCount);
        }

        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(minX, minY, minZ, sizeX, sizeY, sizeZ);
        int index = 0;
        for (int y = 0; y < sizeY; y++) {
            for (int z = 0; z < sizeZ; z++) {
                for (int x = 0; x < sizeX; x++) {
                    JsonElement cellElement = cellsJson.get(index++);
                    if (cellElement == null || !cellElement.isJsonArray()) {
                        throw new FixtureFormatException("fixture cell " + (index - 1) + " must be an array");
                    }
                    JsonArray cell = cellElement.getAsJsonArray();
                    if (cell.size() != 2) {
                        throw new FixtureFormatException(
                                "fixture cell " + (index - 1) + " must be [kind_ordinal, palette_index]");
                    }
                    int kindOrdinal = requireInt(cell.get(0), "cell[" + (index - 1) + "].kind");
                    int paletteIndex = requireInt(cell.get(1), "cell[" + (index - 1) + "].palette");
                    if (kindOrdinal < 0 || kindOrdinal >= KINDS.size()) {
                        throw new FixtureFormatException(
                                "fixture cell " + (index - 1) + " kind ordinal " + kindOrdinal + " is out of range");
                    }
                    if (paletteIndex < 0 || paletteIndex > palette.size()) {
                        throw new FixtureFormatException(
                                "fixture cell " + (index - 1) + " palette index " + paletteIndex
                                        + " exceeds palette size " + palette.size());
                    }
                    String id = paletteIndex == 0 ? null : palette.get(paletteIndex - 1);
                    builder.set(
                            minX + x,
                            minY + y,
                            minZ + z,
                            NavBlockKind.values()[kindOrdinal],
                            id);
                }
            }
        }
        NavWorldSnapshot world = builder.build();
        if (!world.isWithin(footX, footY, footZ) || !world.isWithin(footX, footY + 1, footZ)) {
            throw new FixtureFormatException("fixture player.foot is outside the captured cube");
        }

        NavPlayerState player = new NavPlayerState(
                playerX,
                playerY,
                playerZ,
                (float) yaw,
                (float) pitch,
                onGround,
                footX,
                footY,
                footZ);
        Metadata metadata = new Metadata(
                version,
                format,
                size,
                minX,
                minY,
                minZ,
                sizeX,
                sizeY,
                sizeZ,
                playerX,
                playerY,
                playerZ,
                yaw,
                pitch,
                onGround,
                footX,
                footY,
                footZ,
                dimension,
                biome,
                timeOfDay,
                weather,
                health,
                food,
                palette,
                kinds,
                cellCount);
        return new PerceptionFixture(new NavSnapshot(world, player), metadata);
    }

    private static List<String> parsePalette(JsonObject object) throws FixtureFormatException {
        JsonArray array = requireArray(object, "palette");
        List<String> palette = new ArrayList<>(array.size());
        Set<String> seen = new HashSet<>();
        for (int index = 0; index < array.size(); index++) {
            String id = requireString(array.get(index), "palette[" + index + "]");
            if (id.isBlank()) {
                throw new FixtureFormatException("fixture palette entry " + index + " must not be blank");
            }
            if (!seen.add(id)) {
                throw new FixtureFormatException("fixture palette contains duplicate entry " + id);
            }
            palette.add(id);
        }
        if (palette.size() > 0xFFFF) {
            throw new FixtureFormatException("fixture palette is too large for a 1-based u16 index");
        }
        return List.copyOf(palette);
    }

    private static List<String> parseKinds(JsonObject object) throws FixtureFormatException {
        JsonArray array = requireArray(object, "kinds");
        if (array.size() != KINDS.size()) {
            throw new FixtureFormatException(
                    "fixture kinds length " + array.size() + " does not match " + KINDS.size());
        }
        List<String> kinds = new ArrayList<>(array.size());
        for (int index = 0; index < array.size(); index++) {
            String kind = requireString(array.get(index), "kinds[" + index + "]");
            if (!KINDS.get(index).equals(kind)) {
                throw new FixtureFormatException(
                        "fixture kinds[" + index + "] must be " + KINDS.get(index) + ", got " + kind);
            }
            kinds.add(kind);
        }
        return List.copyOf(kinds);
    }

    private static int requirePositiveDim(JsonObject object, String name) throws FixtureFormatException {
        int value = requireInt(object, name);
        if (value <= 0 || value > MAX_SIZE) {
            throw new FixtureFormatException(
                    "fixture dims." + name + " must be between 1 and " + MAX_SIZE + ", got " + value);
        }
        return value;
    }

    private static byte[] readBounded(InputStream input) throws IOException, FixtureFormatException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(1_200_000);
        byte[] buffer = new byte[64 * 1024];
        int total = 0;
        int read;
        while ((read = input.read(buffer)) >= 0) {
            total += read;
            if (total > MAX_JSON_BYTES) {
                throw new FixtureFormatException("fixture JSON exceeds " + MAX_JSON_BYTES + " bytes");
            }
            bytes.write(buffer, 0, read);
        }
        return bytes.toByteArray();
    }

    private static JsonArray requireArray(JsonObject object, String name) throws FixtureFormatException {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonArray()) {
            throw new FixtureFormatException("fixture " + name + " must be an array");
        }
        return element.getAsJsonArray();
    }

    private static JsonObject requireObject(JsonObject object, String name) throws FixtureFormatException {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonObject()) {
            throw new FixtureFormatException("fixture " + name + " must be an object");
        }
        return element.getAsJsonObject();
    }

    private static int requireInt(JsonObject object, String name) throws FixtureFormatException {
        return requireInt(object.get(name), name);
    }

    private static int requireInt(JsonElement element, String name) throws FixtureFormatException {
        long value = requireIntegral(element, name);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new FixtureFormatException("fixture " + name + " is outside the int range");
        }
        return (int) value;
    }

    private static long requireLong(JsonObject object, String name) throws FixtureFormatException {
        return requireIntegral(object.get(name), name);
    }

    private static long requireIntegral(JsonElement element, String name) throws FixtureFormatException {
        if (!isNumber(element)) {
            throw new FixtureFormatException("fixture " + name + " must be an integer");
        }
        try {
            return ((JsonPrimitive) element).getAsBigDecimal().longValueExact();
        } catch (ArithmeticException | NumberFormatException exception) {
            throw new FixtureFormatException("fixture " + name + " must be an integer", exception);
        }
    }

    private static double requireFiniteDouble(JsonObject object, String name) throws FixtureFormatException {
        JsonElement element = object.get(name);
        if (!isNumber(element)) {
            throw new FixtureFormatException("fixture " + name + " must be a number");
        }
        double value = element.getAsDouble();
        if (!Double.isFinite(value)) {
            throw new FixtureFormatException("fixture " + name + " must be finite");
        }
        return value;
    }

    private static boolean requireBoolean(JsonObject object, String name) throws FixtureFormatException {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw new FixtureFormatException("fixture " + name + " must be a boolean");
        }
        return element.getAsBoolean();
    }

    private static String requireString(JsonObject object, String name) throws FixtureFormatException {
        return requireString(object.get(name), name);
    }

    private static String requireString(JsonElement element, String name) throws FixtureFormatException {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new FixtureFormatException("fixture " + name + " must be a string");
        }
        return element.getAsString();
    }

    private static boolean isNumber(JsonElement element) {
        return element != null
                && element.isJsonPrimitive()
                && element.getAsJsonPrimitive().isNumber();
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }

    record Metadata(
            int version,
            String format,
            int size,
            int minX,
            int minY,
            int minZ,
            int sizeX,
            int sizeY,
            int sizeZ,
            double playerX,
            double playerY,
            double playerZ,
            double yaw,
            double pitch,
            boolean onGround,
            int footX,
            int footY,
            int footZ,
            String dimension,
            String biome,
            long timeOfDay,
            String weather,
            double health,
            int food,
            List<String> palette,
            List<String> kinds,
            int cellCount) {
        Metadata {
            palette = List.copyOf(palette);
            kinds = List.copyOf(kinds);
        }
    }

    /** The fixture is not structurally valid; the replay must fail closed. */
    static final class FixtureFormatException extends Exception {
        FixtureFormatException(String message) {
            super(message);
        }

        FixtureFormatException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
