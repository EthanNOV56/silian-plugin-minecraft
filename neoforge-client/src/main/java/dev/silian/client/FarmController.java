package dev.silian.client;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * L2 farm primitive policy. It owns no block geometry: seed placement, crop
 * probing, reach/visibility and the actual clicks come from {@link FarmBody};
 * harvesting reuses the existing {@link BreakController} (a private instance,
 * so an owner break cannot be stolen and vice versa).
 *
 * <p>The controller only performs single-target primitives. It does not decide
 * what to plant, where to build a farm, which animal to breed or when to breed;
 * those choices stay in L1. Every rejection is a typed {@link ClientException}
 * whose code is one of the documented reasons, and one-shot operations settle
 * synchronously. Harvest is the only asynchronous operation and reports
 * {@code breaking}/{@code done}/{@code failed}/{@code cancelled} through
 * {@link FarmStatus}.
 */
final class FarmController {
    static final String BONE_MEAL = "minecraft:bone_meal";
    static final Pattern ITEM_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    static final int MAX_ITEM_ID_LENGTH = 128;

    private final FarmBody body;
    private final BreakController harvester;
    private final Object lock = new Object();

    private volatile FarmStatus status = FarmStatus.idle();
    private boolean harvestActive;
    private String harvestBlock;
    private int harvestX;
    private int harvestY;
    private int harvestZ;
    private int harvestAge;
    private int harvestMaxAge;
    private boolean harvestReady;

    FarmController(FarmBody body, BreakBody breakBody) {
        this.body = body;
        this.harvester = new BreakController(breakBody);
    }

    /** Read-only bounded facts projection. */
    FarmView view(StatusQuery.Farm query) throws ClientException {
        double radius = query == null ? FarmPlanner.DEFAULT_RADIUS : query.radius();
        return FarmPlanner.view(body.scan(radius));
    }

    FarmStatus status() {
        synchronized (lock) {
            if (harvestActive) {
                return harvestStatus(harvester.status());
            }
            return status;
        }
    }

    boolean isActive() {
        synchronized (lock) {
            return harvestActive || harvester.isActive();
        }
    }

    FarmStatus plant(String seed, int x, int y, int z) throws ClientException {
        requireItemId(seed, "no_seed");
        synchronized (lock) {
            throwIfBusy();
            requireNotCancelled(FarmStatus.ACTION_PLANT, seed, null, null, x, y, z, null, null, null);
            GatherBlock soil = new GatherBlock(x, y, z);
            PlantCheck check = body.plantCheck(seed, soil);
            if (!check.seed()) {
                reject(FarmStatus.ACTION_PLANT, "no_seed", seed, null, null, x, y, z, null, null, null);
            }
            if (!check.loaded()) {
                reject(FarmStatus.ACTION_PLANT, "invalid_target", seed, check.cropBlock(), null, x, y, z,
                        null, null, null);
            }
            if (!body.hasUsableItem(seed)) {
                reject(FarmStatus.ACTION_PLANT, "no_seed", seed, null, null, x, y, z, null, null, null);
            }
            requireInReach(FarmStatus.ACTION_PLANT, seed, check.cropBlock(), null, x, y, z, check.inReach());
            requireVisible(FarmStatus.ACTION_PLANT, seed, check.cropBlock(), null, x, y, z, check.visible());
            if (!check.support() || !check.space() || !check.survives() || !check.entityFree()) {
                reject(FarmStatus.ACTION_PLANT, "not_farmland", seed, check.cropBlock(), null, x, y, z, null, null, null);
            }
            String result = body.useItemOnBlock(seed, soil);
            if (!success(result)) {
                reject(FarmStatus.ACTION_PLANT, "plant_failed", seed, check.cropBlock(), null, x, y, z, null, null, null);
            }
            status = new FarmStatus(
                    FarmStatus.ACTION_PLANT,
                    FarmStatus.DONE,
                    null,
                    seed,
                    check.cropBlock(),
                    null,
                    x,
                    y,
                    z,
                    null,
                    null,
                    null);
            return status;
        }
    }

    FarmStatus bonemeal(int x, int y, int z) throws ClientException {
        synchronized (lock) {
            throwIfBusy();
            requireNotCancelled(FarmStatus.ACTION_BONEMEAL, BONE_MEAL, null, null, x, y, z, null, null, null);
            BlockProbe probe = body.probe(new GatherBlock(x, y, z));
            if (!probe.loaded()) {
                reject(FarmStatus.ACTION_BONEMEAL, "invalid_target", BONE_MEAL, null, null, x, y, z, null, null, null);
            }
            if (!probe.crop() || !probe.bonemealable()) {
                reject(
                        FarmStatus.ACTION_BONEMEAL,
                        "no_bonemeal",
                        BONE_MEAL,
                        probe.block(),
                        null,
                        x,
                        y,
                        z,
                        probe.age(),
                        probe.maxAge(),
                        probe.ready());
            }
            if (!body.hasUsableItem(BONE_MEAL)) {
                reject(
                        FarmStatus.ACTION_BONEMEAL,
                        "no_bonemeal",
                        BONE_MEAL,
                        probe.block(),
                        null,
                        x,
                        y,
                        z,
                        probe.age(),
                        probe.maxAge(),
                        probe.ready());
            }
            requireInReach(
                    FarmStatus.ACTION_BONEMEAL,
                    BONE_MEAL,
                    probe.block(),
                    null,
                    x,
                    y,
                    z,
                    probe.inReach());
            requireVisible(
                    FarmStatus.ACTION_BONEMEAL,
                    BONE_MEAL,
                    probe.block(),
                    null,
                    x,
                    y,
                    z,
                    probe.visible());
            String result = body.useItemOnBlock(BONE_MEAL, new GatherBlock(x, y, z));
            if (!success(result)) {
                reject(
                        FarmStatus.ACTION_BONEMEAL,
                        "no_bonemeal",
                        BONE_MEAL,
                        probe.block(),
                        null,
                        x,
                        y,
                        z,
                        probe.age(),
                        probe.maxAge(),
                        probe.ready());
            }
            status = new FarmStatus(
                    FarmStatus.ACTION_BONEMEAL,
                    FarmStatus.DONE,
                    null,
                    BONE_MEAL,
                    probe.block(),
                    null,
                    x,
                    y,
                    z,
                    probe.age(),
                    probe.maxAge(),
                    false);
            return status;
        }
    }

    FarmStatus till(String hoe, int x, int y, int z) throws ClientException {
        requireItemId(hoe, "no_hoe");
        synchronized (lock) {
            throwIfBusy();
            requireNotCancelled(FarmStatus.ACTION_TILL, hoe, null, null, x, y, z, null, null, null);
            GatherBlock target = new GatherBlock(x, y, z);
            TillCheck check = body.tillCheck(hoe, target);
            if (!check.hoe()) {
                reject(FarmStatus.ACTION_TILL, "no_hoe", hoe, null, null, x, y, z, null, null, null);
            }
            if (!check.loaded()) {
                reject(FarmStatus.ACTION_TILL, "invalid_target", hoe, null, null, x, y, z, null, null, null);
            }
            if (!body.hasUsableItem(hoe)) {
                reject(FarmStatus.ACTION_TILL, "no_hoe", hoe, null, null, x, y, z, null, null, null);
            }
            requireInReach(FarmStatus.ACTION_TILL, hoe, check.resultBlock(), null, x, y, z, check.inReach());
            requireVisible(FarmStatus.ACTION_TILL, hoe, check.resultBlock(), null, x, y, z, check.visible());
            if (!check.tillable() || !check.aboveAir()) {
                reject(FarmStatus.ACTION_TILL, "not_tillable", hoe, check.resultBlock(), null, x, y, z,
                        null, null, null);
            }
            String result = body.useItemOnBlock(hoe, target);
            if (!success(result)) {
                reject(FarmStatus.ACTION_TILL, "till_failed", hoe, check.resultBlock(), null, x, y, z,
                        null, null, null);
            }
            status = new FarmStatus(
                    FarmStatus.ACTION_TILL,
                    FarmStatus.DONE,
                    null,
                    hoe,
                    check.resultBlock(),
                    null,
                    x,
                    y,
                    z,
                    null,
                    null,
                    null);
            return status;
        }
    }

    FarmStatus harvest(int x, int y, int z) throws ClientException {
        synchronized (lock) {
            throwIfBusy();
            requireNotCancelled(FarmStatus.ACTION_HARVEST, null, null, null, x, y, z, null, null, null);
            BlockProbe probe = body.probe(new GatherBlock(x, y, z));
            if (!probe.loaded() || !probe.crop()) {
                reject(FarmStatus.ACTION_HARVEST, "invalid_target", null, probe.block(), null, x, y, z,
                        probe.age(), probe.maxAge(), probe.ready());
            }
            if (!probe.ready()) {
                reject(FarmStatus.ACTION_HARVEST, "not_ready", null, probe.block(), null, x, y, z,
                        probe.age(), probe.maxAge(), false);
            }
            requireInReach(
                    FarmStatus.ACTION_HARVEST, null, probe.block(), null, x, y, z, probe.inReach());
            requireVisible(
                    FarmStatus.ACTION_HARVEST, null, probe.block(), null, x, y, z, probe.visible());
            if (body.inventoryFull()) {
                reject(FarmStatus.ACTION_HARVEST, "inventory_full", null, probe.block(), null, x, y, z,
                        probe.age(), probe.maxAge(), true);
            }
            harvestBlock = probe.block();
            harvestX = x;
            harvestY = y;
            harvestZ = z;
            harvestAge = probe.age();
            harvestMaxAge = probe.maxAge();
            harvestReady = true;
            if (FarmPlanner.HARVEST_USE.equals(probe.harvestMode())) {
                String result = body.useEmptyHandOnBlock(new GatherBlock(x, y, z));
                if (!success(result)) {
                    reject(FarmStatus.ACTION_HARVEST, "harvest_failed", null, probe.block(), null, x, y, z,
                            probe.age(), probe.maxAge(), true);
                }
                status = harvestDone(probe);
                return status;
            }
            harvestActive = true;
            try {
                BreakStatus started = harvester.start(new BreakSpec(probe.block(), x, y, z));
                if (BreakStatus.FAILED.equals(started.state())) {
                    harvestActive = false;
                    String reason = started.error() != null
                            ? started.error()
                            : started.stopReason() != null ? started.stopReason() : "harvest_failed";
                    reject(FarmStatus.ACTION_HARVEST, reason, null, probe.block(), null, x, y, z,
                            probe.age(), probe.maxAge(), true);
                }
            } catch (ClientException exception) {
                harvestActive = false;
                String reason = "out_of_range".equals(exception.code())
                        ? "out_of_reach"
                        : exception.code();
                reject(FarmStatus.ACTION_HARVEST, reason, null, probe.block(), null, x, y, z,
                        probe.age(), probe.maxAge(), true);
            } catch (RuntimeException exception) {
                harvestActive = false;
                reject(FarmStatus.ACTION_HARVEST, "harvest_unavailable", null, probe.block(), null, x, y, z,
                        probe.age(), probe.maxAge(), true);
            }
            status = harvestStatus(harvester.status());
            return status;
        }
    }

    FarmStatus feed(int entityId, String item) throws ClientException {
        requireItemId(item, "no_food");
        synchronized (lock) {
            throwIfBusy();
            requireNotCancelled(FarmStatus.ACTION_FEED, item, null, entityId, null, null, null, null, null, null);
            AnimalProbe probe = body.probeAnimal(entityId, item);
            if (!probe.found() || !probe.animal() || !probe.alive()) {
                reject(FarmStatus.ACTION_FEED, "not_breedable", item, null, entityId, null, null, null,
                        null, null, null);
            }
            if (probe.baby() || probe.cooldown() || probe.inLove() || !probe.breedable()) {
                reject(FarmStatus.ACTION_FEED, "not_breedable", item, null, entityId, null, null, null,
                        null, null, null);
            }
            if (!probe.food() || !body.hasUsableItem(item)) {
                reject(FarmStatus.ACTION_FEED, "no_food", item, null, entityId, null, null, null,
                        null, null, null);
            }
            requireInReach(
                    FarmStatus.ACTION_FEED, item, null, entityId, null, null, null, probe.inReach());
            requireVisible(
                    FarmStatus.ACTION_FEED, item, null, entityId, null, null, null, probe.visible());
            String result = body.interactEntity(item, entityId);
            if (!success(result)) {
                reject(FarmStatus.ACTION_FEED, "feed_failed", item, null, entityId, null, null, null,
                        null, null, null);
            }
            status = new FarmStatus(
                    FarmStatus.ACTION_FEED,
                    FarmStatus.DONE,
                    null,
                    item,
                    null,
                    entityId,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
            return status;
        }
    }

    void onClientTick() {
        synchronized (lock) {
            if (!harvestActive) {
                return;
            }
            harvester.onClientTick();
            BreakStatus current = harvester.status();
            if (BreakStatus.DONE.equals(current.state())
                    || BreakStatus.FAILED.equals(current.state())
                    || BreakStatus.CANCELLED.equals(current.state())
                    || BreakStatus.IDLE.equals(current.state())) {
                harvestActive = false;
                status = harvestStatus(current);
            }
        }
    }

    /** Stops the private harvest primitive; one-shot operations are already terminal. */
    void stop(String reason) {
        synchronized (lock) {
            harvester.cancel(reason);
            if (harvestActive) {
                harvestActive = false;
                status = harvestStatus(harvester.status());
            }
        }
    }

    private FarmStatus harvestDone(BlockProbe probe) {
        return new FarmStatus(
                FarmStatus.ACTION_HARVEST,
                FarmStatus.DONE,
                null,
                null,
                probe.block(),
                null,
                harvestX,
                harvestY,
                harvestZ,
                probe.age(),
                probe.maxAge(),
                true);
    }

    private FarmStatus harvestStatus(BreakStatus current) {
        if (current == null) {
            return FarmStatus.idle();
        }
        String state = switch (current.state()) {
            case BreakStatus.BREAKING -> FarmStatus.BREAKING;
            case BreakStatus.DONE -> FarmStatus.DONE;
            case BreakStatus.FAILED -> FarmStatus.FAILED;
            case BreakStatus.CANCELLED -> FarmStatus.CANCELLED;
            default -> FarmStatus.IDLE;
        };
        String reason = null;
        if (FarmStatus.FAILED.equals(state)) {
            reason = current.error() != null ? current.error() : current.stopReason();
        } else if (FarmStatus.CANCELLED.equals(state)) {
            reason = current.stopReason();
        }
        return new FarmStatus(
                FarmStatus.ACTION_HARVEST,
                state,
                reason,
                null,
                current.block() != null ? current.block() : harvestBlock,
                null,
                harvestX,
                harvestY,
                harvestZ,
                harvestAge,
                harvestMaxAge,
                harvestReady);
    }

    private void throwIfBusy() throws ClientException {
        if (harvestActive || harvester.isActive()) {
            throw new ClientException(409, "farm_busy", "A farm harvest is already active");
        }
    }

    private void requireNotCancelled(
            String action,
            String item,
            String block,
            Integer entityId,
            Integer x,
            Integer y,
            Integer z,
            Integer age,
            Integer maxAge,
            Boolean ready)
            throws ClientException {
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            reject(action, cancellation, item, block, entityId, x, y, z, age, maxAge, ready);
        }
    }

    private void requireInReach(
            String action,
            String item,
            String block,
            Integer entityId,
            Integer x,
            Integer y,
            Integer z,
            boolean inReach)
            throws ClientException {
        if (!inReach) {
            reject(action, "out_of_reach", item, block, entityId, x, y, z, null, null, null);
        }
    }

    private void requireVisible(
            String action,
            String item,
            String block,
            Integer entityId,
            Integer x,
            Integer y,
            Integer z,
            boolean visible)
            throws ClientException {
        if (!visible) {
            reject(action, "not_visible", item, block, entityId, x, y, z, null, null, null);
        }
    }

    private void reject(
            String action,
            String reason,
            String item,
            String block,
            Integer entityId,
            Integer x,
            Integer y,
            Integer z,
            Integer age,
            Integer maxAge,
            Boolean ready)
            throws ClientException {
        status = new FarmStatus(action, FarmStatus.FAILED, reason, item, block, entityId, x, y, z, age, maxAge, ready);
        int httpStatus = switch (reason) {
            case "screen_open", "inventory_full", "farm_busy", "player_not_ready" -> 409;
            default -> 400;
        };
        throw new ClientException(httpStatus, reason, messageFor(reason));
    }

    private static void requireItemId(String item, String reason) throws ClientException {
        if (item == null
                || item.isBlank()
                || item.length() > MAX_ITEM_ID_LENGTH
                || !ITEM_ID.matcher(item).matches()) {
            throw new ClientException(400, reason, "item must be a namespace:path item id");
        }
    }

    private static boolean success(String result) {
        return "success".equals(result == null ? null : result.toLowerCase(Locale.ROOT));
    }

    private static String messageFor(String reason) {
        return switch (reason) {
            case "not_farmland" -> "The target is not valid farmland/soil for this seed";
            case "no_seed" -> "The seed is not a usable seed item in the hotbar or offhand";
            case "not_ready" -> "The crop is not mature yet";
            case "no_bonemeal" -> "The target cannot be bonemealed or no bone meal is carried";
            case "not_breedable" -> "The animal cannot be fed for breeding right now";
            case "no_food" -> "The requested item is not food for this animal or is not carried";
            case "no_hoe" -> "The hoe is not a usable hoe in the hotbar or offhand";
            case "not_tillable" -> "The target cannot be tilled or has no air above";
            case "out_of_reach" -> "Move closer to the target";
            case "not_visible" -> "The target is not visible";
            case "screen_open" -> "Close the current screen before interacting";
            case "inventory_full" -> "The inventory has no free slot for harvest drops";
            default -> "The farm operation could not be completed: " + reason;
        };
    }
}
