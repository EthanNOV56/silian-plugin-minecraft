package dev.silian.client;

/**
 * Bounded landing-scan request. {@code radius} is the horizontal search radius
 * (2-12 blocks, default 6), {@code depth} how far below the player feet a
 * surface may be (4-48, default 32) and {@code maxCandidates} the number of
 * safe points returned (1-8, default 4). The scan never leaves this box.
 *
 * <p>The defaults are intentionally conservative: one status call reads at
 * most a 25x25 column footprint and 32 blocks of the first non-air surface per
 * column, far below an unbounded world scan.
 */
public record ElytraScanOptions(double radius, int depth, int maxCandidates) {
    public static final double DEFAULT_RADIUS = 6.0;
    public static final double MIN_RADIUS = 2.0;
    public static final double MAX_RADIUS = 12.0;
    public static final int DEFAULT_DEPTH = 32;
    public static final int MIN_DEPTH = 4;
    public static final int MAX_DEPTH = 48;
    public static final int DEFAULT_MAX_CANDIDATES = 4;
    public static final int MIN_CANDIDATES = 1;
    public static final int MAX_CANDIDATES = 8;

    public ElytraScanOptions {
        if (!Double.isFinite(radius) || radius < MIN_RADIUS || radius > MAX_RADIUS) {
            throw new IllegalArgumentException("radius must be between 2.0 and 12.0");
        }
        if (depth < MIN_DEPTH || depth > MAX_DEPTH) {
            throw new IllegalArgumentException("depth must be between 4 and 48");
        }
        if (maxCandidates < MIN_CANDIDATES || maxCandidates > MAX_CANDIDATES) {
            throw new IllegalArgumentException("maxCandidates must be between 1 and 8");
        }
    }

    public ElytraScanOptions() {
        this(DEFAULT_RADIUS, DEFAULT_DEPTH, DEFAULT_MAX_CANDIDATES);
    }

    public static ElytraScanOptions defaults() {
        return new ElytraScanOptions();
    }
}
