package dev.silian.client;

import com.google.gson.JsonObject;
import java.util.List;

/**
 * Payloads for the views requested by {@code POST /v1/status}. A null field
 * means the view was not requested; only requested keys are serialized, so the
 * response never contains unasked snapshots.
 */
public record StatusViews(
        SceneSummary scene,
        InventoryStatus inventory,
        Observation observation,
        BlockReachResult reach,
        ReachCandidatesResult reachCandidates,
        DropsView drops,
        WorldStatus world,
        StandView stand,
        StationsView stations,
        PlaceView place,
        ContainerView container,
        PickupCandidatesView pickupCandidates,
        FarmView farm,
        TradeView trade,
        OresView ores,
        VehicleView vehicle,
        ElytraView elytra,
        LandmarkView landmark) {

    /** Legacy constructor without the farm/trade/ore/vehicle views. */
    public StatusViews(
            SceneSummary scene,
            InventoryStatus inventory,
            Observation observation,
            BlockReachResult reach,
            ReachCandidatesResult reachCandidates,
            DropsView drops,
            WorldStatus world,
            StandView stand,
            StationsView stations,
            PlaceView place,
            ContainerView container,
            PickupCandidatesView pickupCandidates) {
        this(scene, inventory, observation, reach, reachCandidates, drops, world, stand,
                stations, place, container, pickupCandidates, null, null, null, null, null, null);
    }

    /** Legacy constructor without the container/pickup-candidate views. */
    public StatusViews(
            SceneSummary scene,
            InventoryStatus inventory,
            Observation observation,
            BlockReachResult reach,
            ReachCandidatesResult reachCandidates,
            DropsView drops,
            WorldStatus world,
            StandView stand,
            StationsView stations,
            PlaceView place) {
        this(scene, inventory, observation, reach, reachCandidates, drops, world, stand,
                stations, place, null, null, null, null, null, null, null, null);
    }

    /** Legacy constructor without the stations/place views. */
    public StatusViews(
            SceneSummary scene,
            InventoryStatus inventory,
            Observation observation,
            BlockReachResult reach,
            ReachCandidatesResult reachCandidates,
            DropsView drops,
            WorldStatus world,
            StandView stand) {
        this(scene, inventory, observation, reach, reachCandidates, drops, world, stand, null, null, null, null, null, null, null, null, null, null);
    }

    /** Legacy constructor without the seventh (stand) view. */
    public StatusViews(
            SceneSummary scene,
            InventoryStatus inventory,
            Observation observation,
            BlockReachResult reach,
            ReachCandidatesResult reachCandidates,
            DropsView drops,
            WorldStatus world) {
        this(scene, inventory, observation, reach, reachCandidates, drops, world, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** Legacy single-target reach payload (keeps old tests/callers source-compatible). */
    public StatusViews(
            SceneSummary scene,
            InventoryStatus inventory,
            Observation observation,
            BlockReachResult reach,
            DropsView drops,
            WorldStatus world) {
        this(scene, inventory, observation, reach, null, drops, world, null, null, null, null, null, null, null, null, null, null, null);
    }

    JsonObject toJson(List<String> requestedViews) {
        JsonObject json = new JsonObject();
        for (String view : requestedViews) {
            switch (view) {
                case "scene" -> addIfPresent(json, "scene", scene == null ? null : scene.toJson());
                case "inventory" ->
                        addIfPresent(json, "inventory", inventory == null ? null : inventory.toJson());
                case "observation" ->
                        addIfPresent(json, "observation", observation == null ? null : observation.toJson());
                case "reach" -> {
                    if (reachCandidates != null) {
                        addIfPresent(json, "reach", reachCandidates.toJson());
                    } else {
                        addIfPresent(json, "reach", reach == null ? null : reach.toJson());
                    }
                }
                case "drops" -> addIfPresent(json, "drops", drops == null ? null : drops.toJson());
                case "world" -> addIfPresent(json, "world", world == null ? null : world.toJson());
                case "stand" -> addIfPresent(json, "stand", stand == null ? null : stand.toJson());
                case "stations" ->
                        addIfPresent(json, "stations", stations == null ? null : stations.toJson());
                case "place" -> addIfPresent(json, "place", place == null ? null : place.toJson());
                case "container" ->
                        addIfPresent(json, "container", container == null ? null : container.toJson());
                case "pickup_candidates" ->
                        addIfPresent(
                                json,
                                "pickup_candidates",
                                pickupCandidates == null ? null : pickupCandidates.toJson());
                case "farm" -> addIfPresent(json, "farm", farm == null ? null : farm.toJson());
                case "trade" -> addIfPresent(json, "trade", trade == null ? null : trade.toJson());
                case "ores" -> addIfPresent(json, "ores", ores == null ? null : ores.toJson());
                case "vehicle" ->
                        addIfPresent(json, "vehicle", vehicle == null ? null : vehicle.toJson());
                case "elytra" ->
                        addIfPresent(json, "elytra", elytra == null ? null : elytra.toJson());
                case "landmark" ->
                        addIfPresent(json, "landmark", landmark == null ? null : landmark.toJson());
                default -> throw new IllegalArgumentException("Unknown status view: " + view);
            }
        }
        return json;
    }

    private static void addIfPresent(JsonObject target, String name, JsonObject value) {
        if (value != null) {
            target.add(name, value);
        }
    }
}
