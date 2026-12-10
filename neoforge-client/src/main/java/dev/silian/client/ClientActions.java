package dev.silian.client;

import dev.silian.client.debug.DebugStartResult;
import dev.silian.client.debug.DebugStatus;
import dev.silian.client.debug.DebugStopResult;

public interface ClientActions {
    ClientStatus status() throws Exception;

    /** Read-only snapshot set requested through {@code POST /v1/status}. */
    StatusViews statusViews(StatusQuery query) throws Exception;

    /**
     * E2 read-only 1x2 tunnel geometry plan. The default fails closed so
     * legacy/test action implementations remain source compatible and cannot
     * silently claim a planning primitive the live controller does not support.
     */
    default MineTunnelPlan mineTunnelPlan(TunnelSpec spec) throws Exception {
        throw new ClientException(501, "mine_tunnel_unavailable", "The tunnel planner is not available");
    }

    ScreenshotResult screenshot() throws Exception;

    /** Optional v2 screenshot overload allowing a bounded {@code max_width <= 1280}. */
    default ScreenshotResult screenshot(Integer maxWidth) throws Exception {
        return screenshot();
    }

    PerceptionSnapshot perceptionSnapshot() throws Exception;

    WorldStatus openWorld(String requested) throws Exception;

    NavigationStatus navigationStatus() throws Exception;

    NavigationStatus navigate(
            String kind, int maxDistance, NavPoint point, String correlationId, boolean exact)
            throws Exception;

    /**
     * M4b2 task-level home override. The default keeps every legacy action
     * implementation source-compatible and ignored (false); the live
     * controller overrides it and forwards the explicit task flag to the v2
     * engine. The override only bypasses the home-radius layer in
     * {@link HomeGuard}, never the unconditional critical-block layer.
     */
    default NavigationStatus navigate(
            String kind,
            int maxDistance,
            NavPoint point,
            String correlationId,
            boolean exact,
            boolean allowHomeOverride)
            throws Exception {
        return navigate(kind, maxDistance, point, correlationId, exact);
    }

    BreakStatus breakStatus() throws Exception;

    BreakStatus breakBlock(BreakSpec spec, String correlationId) throws Exception;

    BreakStatus breakStop(String correlationId) throws Exception;

    PlaceStatus placeStatus() throws Exception;

    PlaceStatus placeBlock(PlaceSpec spec) throws Exception;

    PlaceStatus placeStop() throws Exception;

    PickupStatus pickupStatus() throws Exception;

    PickupStatus pickup(PickupSpec spec, String correlationId) throws Exception;

    PickupStatus pickupStop(String correlationId) throws Exception;

    /**
     * E4 farm primitive. The defaults fail closed so legacy/test action
     * implementations stay source compatible; the live controller overrides
     * them with the real bounded reader/actor.
     */
    default FarmStatus farmStatus() {
        return FarmStatus.idle();
    }

    default FarmStatus farmPlant(String seed, int x, int y, int z) throws Exception {
        throw new ClientException(501, "farm_unavailable", "The farm primitive is not available");
    }

    default FarmStatus farmHarvest(int x, int y, int z) throws Exception {
        throw new ClientException(501, "farm_unavailable", "The farm primitive is not available");
    }

    default FarmStatus farmBonemeal(int x, int y, int z) throws Exception {
        throw new ClientException(501, "farm_unavailable", "The farm primitive is not available");
    }

    default FarmStatus farmFeed(int entityId, String item) throws Exception {
        throw new ClientException(501, "farm_unavailable", "The farm primitive is not available");
    }

    default FarmStatus farmTill(String hoe, int x, int y, int z) throws Exception {
        throw new ClientException(501, "farm_unavailable", "The farm primitive is not available");
    }

    default FarmStatus farmStop(String correlationId) throws Exception {
        throw new ClientException(501, "farm_unavailable", "The farm primitive is not available");
    }

    InventoryActionStatus inventoryActionStatus() throws Exception;

    /**
     * E1 generic container window. The default is fail-closed so legacy/test
     * action implementations stay source compatible and cannot silently claim
     * a window operation the live controller does not support.
     */
    default ContainerStatus containerStatus() {
        return ContainerStatus.idle();
    }

    default ContainerStatus containerOpen(
            String block, Integer x, Integer y, Integer z, String correlationId) throws Exception {
        throw new ClientException(501, "container_unavailable", "The container primitive is not available");
    }

    default ContainerStatus containerClose(String correlationId) throws Exception {
        throw new ClientException(501, "container_unavailable", "The container primitive is not available");
    }

    default ContainerStatus containerStop(String correlationId) throws Exception {
        throw new ClientException(501, "container_unavailable", "The container primitive is not available");
    }

    default ContainerStatus containerClick(int slot, int button, String correlationId)
            throws Exception {
        throw new ClientException(501, "container_unavailable", "The container primitive is not available");
    }

    default ContainerStatus containerShiftClick(int slot, String correlationId) throws Exception {
        throw new ClientException(501, "container_unavailable", "The container primitive is not available");
    }

    default ContainerStatus containerTransfer(
            String item, Integer count, String src, String dst, String correlationId)
            throws Exception {
        throw new ClientException(501, "container_unavailable", "The container primitive is not available");
    }

    /** E5 merchant/trade primitive; fail-closed defaults for legacy implementations. */
    default TradeStatus tradeStatus() {
        return TradeStatus.idle();
    }

    default TradeStatus tradeOpen(Integer entityId, double radius, String correlationId)
            throws Exception {
        throw new ClientException(501, "trade_unavailable", "The merchant primitive is not available");
    }

    default TradeStatus tradeSelect(int offer, String correlationId) throws Exception {
        throw new ClientException(501, "trade_unavailable", "The merchant primitive is not available");
    }

    default TradeStatus trade(Integer offer, String correlationId) throws Exception {
        throw new ClientException(501, "trade_unavailable", "The merchant primitive is not available");
    }

    default TradeStatus tradeClose(String correlationId) throws Exception {
        throw new ClientException(501, "trade_unavailable", "The merchant primitive is not available");
    }

    /**
     * E6 vehicle primitive. Mounting is a vanilla use-entity interaction and
     * dismounting is the vanilla sneak input; both complete on later client
     * ticks, so the start calls return the in-flight status and callers poll
     * {@link #vehicleStatus()}. The defaults fail closed so legacy/test action
     * implementations stay source-compatible and cannot claim vehicle support
     * they do not have.
     */
    default VehicleStatus vehicleStatus() {
        return VehicleStatus.idle();
    }

    default VehicleStatus vehicleMount(
            int entityId, String type, double radius, String correlationId) throws Exception {
        throw new ClientException(501, "vehicle_unavailable", "The vehicle primitive is not available");
    }

    default VehicleStatus vehicleDismount(String correlationId) throws Exception {
        throw new ClientException(501, "vehicle_unavailable", "The vehicle primitive is not available");
    }

    default VehicleStatus vehicleControl(VehicleControlSpec spec, String correlationId)
            throws Exception {
        throw new ClientException(501, "vehicle_unavailable", "The vehicle primitive is not available");
    }

    default VehicleStatus vehicleStop(String correlationId) throws Exception {
        throw new ClientException(501, "vehicle_unavailable", "The vehicle primitive is not available");
    }

    /**
     * E7 elytra primitive. Equip reuses the E1 inventory click path and is
     * confirmed on later client ticks; the RPC layer polls
     * {@link #elytraStatus()}. Flight primitives are additive defaults here so
     * legacy/test action implementations stay source compatible and fail
     * closed instead of silently claiming elytra support.
     */
    default ElytraStatus elytraStatus() {
        return ElytraStatus.idle();
    }

    default ElytraStatus elytraEquip(String correlationId) throws Exception {
        throw new ClientException(501, "elytra_unavailable", "The elytra primitive is not available");
    }

    default ElytraStatus elytraTakeoff(boolean boost, String correlationId) throws Exception {
        throw new ClientException(501, "elytra_unavailable", "The elytra primitive is not available");
    }

    default ElytraStatus elytraGlide(ElytraGlideSpec spec, String correlationId) throws Exception {
        throw new ClientException(501, "elytra_unavailable", "The elytra primitive is not available");
    }

    default ElytraStatus elytraBoost(String correlationId) throws Exception {
        throw new ClientException(501, "elytra_unavailable", "The elytra primitive is not available");
    }

    default ElytraStatus elytraLand(ElytraLandSpec spec, String correlationId) throws Exception {
        throw new ClientException(501, "elytra_unavailable", "The elytra primitive is not available");
    }

    default ElytraStatus elytraStop(String correlationId) throws Exception {
        throw new ClientException(501, "elytra_unavailable", "The elytra primitive is not available");
    }

    InventoryActionStatus moveInventory(int fromSlot, int toSlot, Integer count) throws Exception;

    InventoryActionStatus dropInventory(int slot, Integer count) throws Exception;

    EquipStatus equip(String item) throws Exception;

    EquipStatus equipStatus() throws Exception;

    ItemUseStatus itemUse(Integer slot, String item, String correlationId) throws Exception;

    ItemUseStatus itemUseStatus() throws Exception;

    CraftStatus craftStatus() throws Exception;

    CraftStatus craft(String item, int count, String station, String correlationId) throws Exception;

    SmeltStatus smeltStatus() throws Exception;

    SmeltStatus smelt(String item, int count, String fuel, String correlationId) throws Exception;

    CombatStatus attackStatus() throws Exception;

    CombatStatus attack(CombatSpec spec, String correlationId) throws Exception;

    CombatStatus attackStop(String correlationId) throws Exception;

    EventJournal.Page events(long cursor, int limit) throws Exception;

    /**
     * D1 debug recorder status. The default keeps every pre-D1 action
     * implementation source-compatible and reports a permanently idle
     * recorder; the live controller overrides it with the real session.
     */
    default DebugStatus debugStatus() {
        return new DebugStatus(
                false, null, null, null, 0L, 0L, 0L, 0L, 0L, 0L, 200.0, 1800L, 0L, null, null,
                0L, 0L, 0L, 0L, 0L);
    }

    /**
     * Starts (or returns the already-active) debug session. The live controller
     * overrides this; a non-live implementation fails closed.
     */
    default DebugStartResult debugStart(String label, String traceId) throws Exception {
        throw new ClientException(501, "debug_unavailable", "The debug recorder is not available");
    }

    default DebugStopResult debugStop() {
        return DebugStopResult.notRecording();
    }

    /**
     * Records one RPC summary into the active debug session. The default is a
     * no-op so test/legacy action implementations keep working. Implementations
     * must never receive request/response bodies here.
     */
    default void debugRecordRpc(String method, boolean ok, String error, long durationMs) {}

    ClientStatus follow(String playerName, double distance, int durationMs, String correlationId) throws Exception;

    ClientStatus connect(String host, int port, String correlationId) throws Exception;

    ClientStatus chat(String message) throws Exception;

    /**
     * Owner-authorized, test-only command channel. Disabled by default and
     * limited to a singleplayer integrated server with cheats; the accepted
     * status only means the command was sent, not that the server executed it.
     */
    ClientStatus testCommand(String command) throws Exception;

    NotifyResult notify(String message, String target) throws Exception;

    ClientStatus look(double yawDelta, double pitchDelta) throws Exception;

    MovementStatus move(String direction, int durationMs) throws Exception;

    ClientStatus stop() throws Exception;

    /**
     * Cancels L1-managed actions. When {@code preserveLocalAutonomy} is true,
     * local self-defense autonomy (auto-eat, auto-retaliate, auto-PvE,
     * auto-respawn, idle shield) is preserved; when false, everything is stopped.
     */
    default ClientStatus cancelManagedActions(boolean preserveLocalAutonomy) throws Exception {
        return stop();
    }

    /**
     * Cancels either a specific {@code actionId} or all actions according to
     * {@code preserveLocalAutonomy}.
     */
    default ClientStatus cancelActions(
            String actionId, boolean all, boolean preserveLocalAutonomy) throws Exception {
        return cancelManagedActions(preserveLocalAutonomy);
    }

    /** Attaches the v2 {@link EventPushBus} for real-time game and action events. */
    default void setEventPushBus(EventPushBus eventPushBus) {}

    /** Associates an allocated v2 {@code action_id} with a running action category. */
    default void registerActionId(String action, String actionId) {}

    /** Clears a previously registered {@code action_id} when an action completed synchronously. */
    default void clearActionId(String action, String actionId) {}

    ClientStatus disconnect() throws Exception;
}
