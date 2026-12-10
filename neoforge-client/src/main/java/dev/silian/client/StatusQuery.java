package dev.silian.client;

import java.util.List;

/**
 * Validated read-only query for L2 v2 {@code query} requests. The documented view
 * set is the only way to read scene/inventory/observation/reach/drops/world/
 * stand/stations/place snapshots; every legacy single-purpose read endpoint has been removed.
 *
 * <p>Fields are parsed and bounded by {@link WsV2Server} before this record is
 * created, so {@link #views()} is already deduplicated and in request order.
 */
public record StatusQuery(
        List<String> views,
        int sceneRadius,
        Reach reach,
        Drops drops,
        Stand stand,
        Stations stations,
        Place place,
        PickupCandidates pickupCandidates,
        Farm farm,
        Ores ores,
        Vehicle vehicle,
        ElytraScanOptions elytra,
        Landmark landmark) {
    static final int DEFAULT_SCENE_RADIUS = SceneProbe.DEFAULT_RADIUS;
    static final int MAX_VIEWS = 20;
    static final int MAX_DROPS = 16;

    public StatusQuery {
        views = List.copyOf(views);
    }

    /** Legacy constructor for callers/tests that predate the farm, ore and vehicle views. */
    public StatusQuery(
            List<String> views,
            int sceneRadius,
            Reach reach,
            Drops drops,
            Stand stand,
            Stations stations,
            Place place,
            PickupCandidates pickupCandidates) {
        this(views, sceneRadius, reach, drops, stand, stations, place, pickupCandidates, null, null, null, null, null);
    }

    /** Legacy constructor for callers/tests that predate the pickup-candidate, farm, ore and vehicle views. */
    public StatusQuery(
            List<String> views,
            int sceneRadius,
            Reach reach,
            Drops drops,
            Stand stand,
            Stations stations,
            Place place) {
        this(views, sceneRadius, reach, drops, stand, stations, place, null, null, null, null, null, null);
    }

    /** Legacy constructor for callers/tests that predate the station/place views. */
    public StatusQuery(List<String> views, int sceneRadius, Reach reach, Drops drops, Stand stand) {
        this(views, sceneRadius, reach, drops, stand, null, null, null, null, null, null, null, null);
    }

    /** Legacy constructor for callers/tests that predate the stand view. */
    public StatusQuery(List<String> views, int sceneRadius, Reach reach, Drops drops) {
        this(views, sceneRadius, reach, drops, null, null, null, null, null, null, null, null, null);
    }

    boolean requests(String view) {
        return views.contains(view);
    }

    /**
     * Read-only reach request in one of two forms. Legacy single mode carries
     * {@code block/x/y/z}; multi-target mode carries {@code targets} (1-8 block
     * ids) and {@code maxCandidates} (1-8) and leaves the single fields at zero.
     * {@code checkReturn} is optional in both modes. Multi-target mode also
     * accepts an optional {@code direction} ({@code front/back/left/right})
     * that filters candidates by their bearing relative to the captured player
     * yaw; {@code null} means no direction filter. Multi-target mode also
     * accepts an optional bounded {@code maxWalk} (1-64, default 24): the
     * maximum actual player-to-stand distance a candidate may have. Single-block
     * mode ignores it and always reports the default.
     */
    public record Reach(
            String block,
            int x,
            int y,
            int z,
            boolean checkReturn,
            List<String> targets,
            int maxCandidates,
            String direction,
            double maxWalk) {
        static final int MAX_TARGETS = 8;
        static final int MAX_CANDIDATES = 8;
        static final int DEFAULT_MAX_CANDIDATES = 4;
        static final double DEFAULT_MAX_WALK = ReachCandidatesPlanner.DEFAULT_MAX_WALK;
        static final double MIN_MAX_WALK = ReachCandidatesPlanner.MIN_MAX_WALK;
        static final double MAX_MAX_WALK = ReachCandidatesPlanner.MAX_MAX_WALK;
        static final List<String> DIRECTIONS = List.of("front", "back", "left", "right");

        public Reach {
            targets = targets == null ? null : List.copyOf(targets);
        }

        /** Legacy single-target constructor kept for source compatibility. */
        public Reach(String block, int x, int y, int z) {
            this(block, x, y, z, false, null, 0, null, DEFAULT_MAX_WALK);
        }

        public Reach(String block, int x, int y, int z, boolean checkReturn) {
            this(block, x, y, z, checkReturn, null, 0, null, DEFAULT_MAX_WALK);
        }

        /** Legacy eight-field constructor; {@code maxWalk} defaults to 24. */
        public Reach(
                String block,
                int x,
                int y,
                int z,
                boolean checkReturn,
                List<String> targets,
                int maxCandidates,
                String direction) {
            this(block, x, y, z, checkReturn, targets, maxCandidates, direction, DEFAULT_MAX_WALK);
        }

        boolean multi() {
            return targets != null;
        }

        static Reach single(String block, int x, int y, int z, boolean checkReturn) {
            return new Reach(block, x, y, z, checkReturn, null, 0, null, DEFAULT_MAX_WALK);
        }

        static Reach targets(List<String> targets, int maxCandidates, boolean checkReturn) {
            return new Reach(
                    null, 0, 0, 0, checkReturn, targets, maxCandidates, null, DEFAULT_MAX_WALK);
        }

        static Reach targets(
                List<String> targets, int maxCandidates, boolean checkReturn, String direction) {
            return new Reach(
                    null, 0, 0, 0, checkReturn, targets, maxCandidates, direction, DEFAULT_MAX_WALK);
        }

        static Reach targets(
                List<String> targets,
                int maxCandidates,
                boolean checkReturn,
                String direction,
                double maxWalk) {
            return new Reach(null, 0, 0, 0, checkReturn, targets, maxCandidates, direction, maxWalk);
        }
    }

    /**
     * Optional drops scan options; null filter matches every dropped item.
     * {@code checkReturn} is additive: when true every item reports the bounded
     * return-path fact for its stand; the default false keeps the old response
     * (apart from the additive distance field).
     */
    public record Drops(double radius, List<String> filter, boolean checkReturn) {
        static final double DEFAULT_RADIUS = PickupSpec.DEFAULT_RADIUS;

        public Drops {
            filter = filter == null ? null : List.copyOf(filter);
        }

        /** Legacy constructor; {@code check_return} defaults to false. */
        public Drops(double radius, List<String> filter) {
            this(radius, filter, false);
        }
    }

    /**
     * Read-only stand lookup options. {@code x/y/z} are the requested world
     * point, {@code maxDistance} is the bounded 3D search radius (1-16, default
     * 6) and {@code checkReturn} runs the read-only nav-v2 return plan from the
     * chosen stand back to the current player foot (default false, which keeps
     * {@code returnable} omitted).
     */
    public record Stand(int x, int y, int z, int maxDistance, boolean checkReturn) {
        public Stand {
            if (maxDistance < StandFinder.MIN_DISTANCE || maxDistance > StandFinder.MAX_DISTANCE) {
                throw new IllegalArgumentException("maxDistance must be between 1 and 16");
            }
        }

        /** Legacy/default constructor: max_distance 6 and no return check. */
        public Stand(int x, int y, int z) {
            this(x, y, z, StandFinder.DEFAULT_DISTANCE, false);
        }
    }

    /**
     * Read-only nearby-station request. {@code radius} is a bounded sphere
     * (1-16, default 8); {@code types} is an optional 1-8 entry filter over
     * {@link StationCatalog#SUPPORTED}; {@code checkReturn} adds the bounded
     * return-path fact for each reported station's stand (default false).
     */
    public record Stations(double radius, List<String> types, boolean checkReturn) {
        static final double DEFAULT_RADIUS = 8.0;
        static final double MIN_RADIUS = 1.0;
        static final double MAX_RADIUS = 16.0;
        static final int MAX_TYPES = 8;

        public Stations {
            types = types == null ? null : List.copyOf(types);
        }

        /** Legacy/default constructor: default radius and every supported type. */
        public Stations() {
            this(DEFAULT_RADIUS, null, false);
        }

        public Stations(double radius, boolean checkReturn) {
            this(radius, null, checkReturn);
        }
    }

    /**
     * Read-only placement candidate request. {@code block} is the block id that
     * would be placed, {@code direction} is the yaw-relative sector
     * ({@code front/back/left/right}) and {@code maxCandidates} is bounded
     * 1-8 (default 4). The client generates candidates around the captured
     * player foot/yaw; it never places, navigates or edits the inventory.
     */
    public record Place(String block, String direction, int maxCandidates) {
        static final int MIN_CANDIDATES = 1;
        static final int MAX_CANDIDATES = 8;
        static final int DEFAULT_MAX_CANDIDATES = 4;
        static final List<String> DIRECTIONS = List.of("front", "back", "left", "right");

        public Place(String block, String direction) {
            this(block, direction, DEFAULT_MAX_CANDIDATES);
        }
    }

    /**
     * Read-only pickup-candidate request. {@code radius} is the bounded drop
     * scan radius (1.0-6.0, default {@link PickupSpec#DEFAULT_RADIUS}) and
     * {@code filter} is an optional list of namespace:path item ids ({@code
     * null} matches every dropped item). The view never starts a pickup.
     */
    public record PickupCandidates(double radius, List<String> filter) {
        static final double DEFAULT_RADIUS = PickupSpec.DEFAULT_RADIUS;

        public PickupCandidates {
            filter = filter == null ? null : List.copyOf(filter);
        }

        public PickupCandidates(double radius) {
            this(radius, null);
        }
    }

    /**
     * Read-only bounded farm view request. {@code radius} is a 3D block-scan
     * radius around the player (2.0-8.0, default {@link FarmPlanner#DEFAULT_RADIUS});
     * the response lists only crops/soil/water/animals inside it and caps each
     * list, so this never exposes an unbounded world scan.
     */
    public record Farm(double radius) {
        static final double DEFAULT_RADIUS = FarmPlanner.DEFAULT_RADIUS;
        static final double MIN_RADIUS = FarmPlanner.MIN_RADIUS;
        static final double MAX_RADIUS = FarmPlanner.MAX_RADIUS;

        public Farm {
            if (!Double.isFinite(radius)
                    || radius < MIN_RADIUS
                    || radius > MAX_RADIUS) {
                throw new IllegalArgumentException("radius must be between 2.0 and 8.0");
            }
        }

        public Farm() {
            this(DEFAULT_RADIUS);
        }
    }

    /**
     * Read-only nearby-ore request. {@code radius} is a bounded horizontal
     * scan radius (1.0-16.0, default 8.0) and {@code height} is the bounded
     * vertical half-range around the player foot (1-16, default 8).
     * {@code ores} is an optional 1-16 entry list of exact block ids or
     * {@code #namespace:path} tags; {@code null}/empty means the default vanilla
     * ore catalog. {@code limit} bounds the returned items (1-32, default 16)
     * and {@code check_return} adds the same bounded return-path fact as reach.
     * The view never navigates, breaks or picks up.
     */
    public record Ores(
            double radius,
            int height,
            List<String> ores,
            int limit,
            boolean checkReturn) {
        static final double DEFAULT_RADIUS = 8.0;
        static final double MIN_RADIUS = 1.0;
        static final double MAX_RADIUS = 16.0;
        static final int DEFAULT_HEIGHT = 8;
        static final int MIN_HEIGHT = 1;
        static final int MAX_HEIGHT = 16;
        static final int DEFAULT_LIMIT = 16;
        static final int MIN_LIMIT = 1;
        static final int MAX_LIMIT = 32;
        static final int MAX_ORES = 16;

        public Ores {
            if (!Double.isFinite(radius) || radius < MIN_RADIUS || radius > MAX_RADIUS) {
                throw new IllegalArgumentException("radius must be between 1.0 and 16.0");
            }
            if (height < MIN_HEIGHT || height > MAX_HEIGHT) {
                throw new IllegalArgumentException("height must be between 1 and 16");
            }
            if (limit < MIN_LIMIT || limit > MAX_LIMIT) {
                throw new IllegalArgumentException("limit must be between 1 and 32");
            }
            ores = ores == null ? null : List.copyOf(ores);
        }

        public Ores(double radius, int height, List<String> ores) {
            this(radius, height, ores, DEFAULT_LIMIT, false);
        }

        public Ores() {
            this(DEFAULT_RADIUS, DEFAULT_HEIGHT, null, DEFAULT_LIMIT, false);
        }
    }

    /**
     * Read-only landmark request for {@code views.landmark}. {@code radius} is
     * the bounded 3D scan half-range (8.0-64.0, default 32.0); {@code kinds} is
     * an optional 1-11 entry subset of {@link LandmarkKind#IDS} and defaults to
     * every supported kind; {@code max} bounds the returned landmarks (1-32,
     * default 8). Exploration-map landmarks may have an anchor far outside the
     * radius; the view reports the target and evidence only, never a path.
     */
    public record Landmark(double radius, List<String> kinds, int max) {
        static final double DEFAULT_RADIUS = 32.0;
        static final double MIN_RADIUS = 8.0;
        static final double MAX_RADIUS = 64.0;
        static final int DEFAULT_MAX = 8;
        static final int MIN_MAX = 1;
        static final int MAX_MAX = 32;
        static final int MAX_KINDS = LandmarkKind.IDS.size();

        public Landmark {
            if (!Double.isFinite(radius) || radius < MIN_RADIUS || radius > MAX_RADIUS) {
                throw new IllegalArgumentException("radius must be between 8.0 and 64.0");
            }
            if (max < MIN_MAX || max > MAX_MAX) {
                throw new IllegalArgumentException("max must be between 1 and 32");
            }
            List<String> normalized = kinds == null ? LandmarkKind.DEFAULT_KINDS : kinds;
            if (normalized.isEmpty()) {
                throw new IllegalArgumentException("kinds must contain at least one kind");
            }
            List<String> copy = new java.util.ArrayList<>(normalized.size());
            for (String kind : normalized) {
                if (!LandmarkKind.isValid(kind)) {
                    throw new IllegalArgumentException("unknown landmark kind: " + kind);
                }
                if (!copy.contains(kind)) {
                    copy.add(kind);
                }
            }
            kinds = List.copyOf(copy);
        }

        public Landmark() {
            this(DEFAULT_RADIUS, null, DEFAULT_MAX);
        }
    }

    /**
     * Read-only nearby-vehicle request for {@code views.vehicle}. {@code radius}
     * is a bounded sphere (1.0-16.0, default 8.0) and {@code maxCandidates} is
     * bounded 1-8 (default 8). The view never mounts, steers, writes input or
     * scans beyond those bounds; the current vehicle is always reported when
     * the player is riding one, even if it is outside the scan radius.
     */
    public record Vehicle(double radius, int maxCandidates) {
        static final double DEFAULT_RADIUS = 8.0;
        static final double MIN_RADIUS = 1.0;
        static final double MAX_RADIUS = 16.0;
        static final int DEFAULT_MAX_CANDIDATES = VehicleCatalog.MAX_NEARBY;
        static final int MIN_CANDIDATES = 1;
        static final int MAX_CANDIDATES = VehicleCatalog.MAX_NEARBY;

        /** Default bounded scan: radius 8, at most 8 vehicles. */
        public Vehicle() {
            this(DEFAULT_RADIUS, DEFAULT_MAX_CANDIDATES);
        }
    }
}
