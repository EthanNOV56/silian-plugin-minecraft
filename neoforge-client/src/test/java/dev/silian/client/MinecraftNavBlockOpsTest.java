package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavBlockOps;
import dev.silian.client.nav.OpResult;
import dev.silian.client.nav.OpState;
import java.lang.reflect.Proxy;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

/**
 * M4b1b2 live adapter tests with fake {@link BreakBody}/{@link PlaceBody}
 * proxies. No Minecraft client, level or registry is started; the proxies model
 * only the client-thread reads/writes the existing break/place controllers use.
 */
final class MinecraftNavBlockOpsTest {

    private static final GatherBlock BREAK_TARGET = new GatherBlock(1, 64, 0);
    private static final GatherBlock PLACE_TARGET = new GatherBlock(1, 63, 0);

    @Test
    void breakSuccessUsesTheLivePrimitiveAndReportsDone() {
        BreakState state = new BreakState();
        FakeItemSource items = new FakeItemSource(3, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(state, new PlaceState(), items);

        OpResult started = ops.breakBlock(1, 64, 0);
        assertEquals(OpState.ACCEPTED, started.state(), started.reason());
        assertTrue(ops.isBusy());
        assertEquals(5, state.selectedSlot);

        assertEquals(OpState.ACCEPTED, ops.poll().state());
        assertEquals(OpState.DONE, ops.poll().state());
        assertFalse(ops.isBusy());
        assertTrue(state.air);
    }

    @Test
    void breakTimeoutCancelsTheSessionAndRestoresTheHotbarSlot() {
        BreakState state = new BreakState();
        state.breakTicks = 10_000;
        state.air = false;
        FakeItemSource items = new FakeItemSource(3, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(state, new PlaceState(), items);

        assertEquals(OpState.ACCEPTED, ops.breakBlock(1, 64, 0).state());
        OpResult result = OpResult.accepted();
        for (int tick = 0; tick < MinecraftNavBlockOps.CONFIRM_TIMEOUT_TICKS; tick++) {
            result = ops.poll();
        }
        assertEquals(OpState.TIMEOUT, result.state());
        assertEquals("break_timeout", result.reason());
        assertEquals(3, items.selectedSlot);
        assertFalse(ops.isBusy());
        assertTrue(state.aborted);
    }

    @Test
    void breakRejectsMissingOrUnloadedTargetsBeforeStarting() {
        BreakState state = new BreakState();
        state.blockId = null;
        MinecraftNavBlockOps ops = ops(state, new PlaceState(), new FakeItemSource(0, List.of()));

        OpResult result = ops.breakBlock(1, 64, 0);

        assertEquals(OpState.REJECTED, result.state());
        assertEquals("invalid_target", result.reason());
        assertFalse(state.started);
    }

    @Test
    void breakCancelAbortsTheSessionAndRestoresTheHotbarSlot() {
        BreakState state = new BreakState();
        state.breakTicks = 10_000;
        FakeItemSource items = new FakeItemSource(2, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(state, new PlaceState(), items);

        assertEquals(OpState.ACCEPTED, ops.breakBlock(1, 64, 0).state());
        ops.poll();
        ops.cancel();

        assertEquals(2, items.selectedSlot);
        assertFalse(ops.isBusy());
        assertTrue(state.aborted);
    }

    @Test
    void placeSuccessRequiresTheStabilityWindowNotJustThePrediction() {
        PlaceState state = new PlaceState();
        FakeItemSource items = new FakeItemSource(3, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(new BreakState(), state, items);

        assertEquals(OpState.ACCEPTED, ops.placeBlock(1, 63, 0).state());
        OpResult result = OpResult.accepted();
        int polls = 0;
        while (result.state() == OpState.ACCEPTED && polls < 100) {
            result = ops.poll();
            polls++;
        }

        assertEquals(OpState.DONE, result.state());
        assertEquals("place_confirmed_local", result.reason());
        assertTrue(polls >= MinecraftNavBlockOps.PLACE_STABILITY_TICKS);
        assertEquals("minecraft:dirt", state.blockIdAt);
    }

    @Test
    void placeRollbackAfterThePredictionIsAFailure() {
        PlaceState state = new PlaceState();
        FakeItemSource items = new FakeItemSource(4, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(new BreakState(), state, items);

        assertEquals(OpState.ACCEPTED, ops.placeBlock(1, 63, 0).state());
        OpResult result = OpResult.accepted();
        int polls = 0;
        while (result.state() == OpState.ACCEPTED && polls < 8) {
            result = ops.poll();
            polls++;
        }
        // Let the controller click, then model a server rollback.
        while (state.placeCalls == 0 && polls < 10) {
            result = ops.poll();
            polls++;
        }
        // One more tick lets PlaceController observe the predicted block and
        // enter its own DONE state; the adapter then starts the stability window.
        result = ops.poll();
        polls++;
        state.blockIdAt = "minecraft:air";

        while (result.state() == OpState.ACCEPTED && polls < 100) {
            result = ops.poll();
            polls++;
        }
        assertEquals(OpState.FAILED, result.state());
        assertEquals("place_rolled_back", result.reason());
        assertEquals(4, items.selectedSlot);
    }

    @Test
    void placeRejectsABaritoneNonFaceSupportEvenWhenTheLiveShapeSupportsIt() {
        PlaceState state = new PlaceState();
        state.canPlaceAgainst = false;
        FakeItemSource items = new FakeItemSource(0, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(new BreakState(), state, items);

        OpResult result = ops.placeBlock(1, 63, 0);

        assertEquals(OpState.REJECTED, result.state());
        assertEquals("no_place_against_face", result.reason());
        assertEquals(0, state.placeCalls);
    }

    @Test
    void placeRejectsTheLivePlacementBlockerWithItsOwnReason() {
        PlaceState state = new PlaceState();
        state.blocker = "target_fluid_source";
        FakeItemSource items = new FakeItemSource(0, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(new BreakState(), state, items);

        OpResult result = ops.placeBlock(1, 63, 0);

        assertEquals(OpState.REJECTED, result.state());
        assertEquals("target_fluid_source", result.reason());
        assertEquals(0, state.placeCalls);
    }

    @Test
    void placeReplacedByAnotherBlockIsAnExplicitFailure() {
        PlaceState state = new PlaceState();
        FakeItemSource items = new FakeItemSource(0, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(new BreakState(), state, items);

        assertEquals(OpState.ACCEPTED, ops.placeBlock(1, 63, 0).state());
        OpResult result = OpResult.accepted();
        int polls = 0;
        while (state.placeCalls == 0 && polls < 20) {
            result = ops.poll();
            polls++;
        }
        // Let the primitive observe its prediction once and enter DONE.
        result = ops.poll();
        polls++;
        state.blockIdAt = "minecraft:stone";
        while (result.state() == OpState.ACCEPTED && polls < 100) {
            result = ops.poll();
            polls++;
        }

        assertEquals(OpState.FAILED, result.state());
        assertEquals("place_replaced", result.reason());
        assertFalse(ops.isBusy());
    }

    @Test
    void placeRejectsNoFiveFaceSupportBeforeThePlacePrimitive() {
        PlaceState state = new PlaceState();
        state.supports = List.of(PlaceSupport.of(1, 64, 0, Direction.DOWN));
        FakeItemSource items = new FakeItemSource(0, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(new BreakState(), state, items);

        OpResult result = ops.placeBlock(1, 63, 0);

        assertEquals(OpState.REJECTED, result.state());
        assertEquals("no_support", result.reason());
        assertEquals(0, state.placeCalls);
    }

    @Test
    void placeRejectsBedsAndDoorsAsThrowawayBlocks() {
        FakeItemSource items = new FakeItemSource(
                0, List.of("minecraft:red_bed", "minecraft:oak_door"));
        MinecraftNavBlockOps ops = ops(new BreakState(), new PlaceState(), items);

        OpResult result = ops.placeBlock(1, 63, 0);

        assertEquals(OpState.REJECTED, result.state());
        assertEquals("item_unavailable", result.reason());
    }

    @Test
    void placeAimTimeoutCancelsAndRestoresTheHotbarSlot() {
        PlaceState state = new PlaceState();
        state.aimReady = false;
        FakeItemSource items = new FakeItemSource(6, List.of("minecraft:dirt"));
        MinecraftNavBlockOps ops = ops(new BreakState(), state, items);

        assertEquals(OpState.ACCEPTED, ops.placeBlock(1, 63, 0).state());
        OpResult result = OpResult.accepted();
        for (int tick = 0; tick < MinecraftNavBlockOps.CONFIRM_TIMEOUT_TICKS; tick++) {
            result = ops.poll();
        }
        assertEquals(OpState.TIMEOUT, result.state());
        assertEquals(6, items.selectedSlot);
        assertEquals(0, state.placeCalls);
    }

    @Test
    void openDoorAimsClicksAndWaitsForTheLiveOpenState() {
        DoorState door = new DoorState();
        MinecraftNavBlockOps ops = opsWithDoor(door);

        OpResult started = ops.openDoor(1, 64, 0);
        assertEquals(OpState.ACCEPTED, started.state(), started.reason());
        assertTrue(ops.isBusy());
        assertEquals(0, door.aimCalls);
        assertEquals(0, door.openCalls);

        OpResult result = ops.poll();
        assertEquals(OpState.ACCEPTED, result.state());
        assertEquals(1, door.aimCalls);
        assertEquals(1, door.openCalls);

        result = ops.poll();
        assertEquals(OpState.DONE, result.state());
        assertEquals("door_confirmed", result.reason());
        assertFalse(ops.isBusy());
        assertTrue(door.open, "the fake door must now be open");
    }

    @Test
    void openDoorAimTimeoutNeverClicksAndClearsTheOperation() {
        DoorState door = new DoorState();
        door.aimReady = false;
        MinecraftNavBlockOps ops = opsWithDoor(door);

        assertEquals(OpState.ACCEPTED, ops.openDoor(1, 64, 0).state());
        OpResult result = OpResult.accepted();
        for (int tick = 0; tick < MinecraftNavBlockOps.CONFIRM_TIMEOUT_TICKS; tick++) {
            result = ops.poll();
        }
        assertEquals(OpState.TIMEOUT, result.state());
        assertEquals("door_timeout", result.reason());
        assertEquals(0, door.openCalls);
        assertFalse(ops.isBusy());
    }

    @Test
    void alreadyOpenDoorIsADoneNoOp() {
        DoorState door = new DoorState();
        door.open = true;
        MinecraftNavBlockOps ops = opsWithDoor(door);

        OpResult result = ops.openDoor(1, 64, 0);

        assertEquals(OpState.DONE, result.state());
        assertEquals("door_already_open", result.reason());
        assertEquals(0, door.openCalls);
        assertFalse(ops.isBusy());
    }

    @Test
    void ironDoorIsRejectedWithoutAnyInteraction() {
        DoorState door = new DoorState();
        door.wooden = false;
        door.iron = true;
        MinecraftNavBlockOps ops = opsWithDoor(door);

        OpResult result = ops.openDoor(1, 64, 0);

        assertEquals(OpState.REJECTED, result.state());
        assertEquals("door_iron", result.reason());
        assertEquals(0, door.aimCalls);
        assertEquals(0, door.openCalls);
    }

    @Test
    void unloadedAndNonDoorTargetsAreRejected() {
        DoorState door = new DoorState();
        door.loaded = false;
        assertEquals("door_unloaded", opsWithDoor(door).openDoor(1, 64, 0).reason());

        door = new DoorState();
        door.door = false;
        assertEquals("door_unsupported", opsWithDoor(door).openDoor(1, 64, 0).reason());
    }

    @Test
    void outOfReachDoorIsRejectedBeforeAiming() {
        DoorState door = new DoorState();
        door.distance = 9.0;
        MinecraftNavBlockOps ops = opsWithDoor(door);

        OpResult result = ops.openDoor(1, 64, 0);

        assertEquals(OpState.REJECTED, result.state());
        assertEquals("door_out_of_reach", result.reason());
        assertEquals(0, door.aimCalls);
    }

    @Test
    void doorClickFailureIsReportedAndClearsTheOperation() {
        DoorState door = new DoorState();
        door.failOpen = true;
        MinecraftNavBlockOps ops = opsWithDoor(door);

        assertEquals(OpState.ACCEPTED, ops.openDoor(1, 64, 0).state());
        OpResult result = ops.poll();

        assertEquals(OpState.FAILED, result.state());
        assertEquals("door_open_failed", result.reason());
        assertFalse(ops.isBusy());
    }

    @Test
    void doorDisappearingBeforeTheClickIsAChangedTargetFailure() {
        DoorState door = new DoorState();
        door.door = false;
        MinecraftNavBlockOps ops = opsWithDoor(door);
        // Start with a real door, then make the live cell stop being a door.
        door.door = true;
        assertEquals(OpState.ACCEPTED, ops.openDoor(1, 64, 0).state());
        door.door = false;

        OpResult result = ops.poll();

        assertEquals(OpState.FAILED, result.state());
        assertEquals("door_changed", result.reason());
        assertFalse(ops.isBusy());
    }

    private static MinecraftNavBlockOps ops(
            BreakState breakState, PlaceState placeState, FakeItemSource items) {
        return new MinecraftNavBlockOps(
                proxy(BreakBody.class, breakState), proxy(PlaceBody.class, placeState), items);
    }

    private static MinecraftNavBlockOps opsWithDoor(DoorState door) {
        return new MinecraftNavBlockOps(
                proxy(BreakBody.class, new BreakState()),
                proxy(PlaceBody.class, new PlaceState()),
                new FakeItemSource(0, List.of()),
                door);
    }

    private static <T> T proxy(Class<T> type, Object state) {
        return type.cast(Proxy.newProxyInstance(
                type.getClassLoader(),
                new Class<?>[] {type},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("toString".equals(name)) {
                        return type.getSimpleName() + "Fake";
                    }
                    if ("hashCode".equals(name)) {
                        return System.identityHashCode(proxy);
                    }
                    if ("equals".equals(name)) {
                        return proxy == args[0];
                    }
                    if (state instanceof BreakState breakState) {
                        return breakCall(breakState, name, args, method.getReturnType());
                    }
                    return placeCall((PlaceState) state, name, args, method.getReturnType());
                }));
    }

    private static Object breakCall(
            BreakState state, String name, Object[] args, Class<?> returnType) {
        return switch (name) {
            case "blockIdAt" -> state.blockId;
            case "destroySpeed" -> 1.0F;
            case "distanceFromEye" -> 2.0;
            case "exposedFaces" -> List.of(Direction.UP);
            case "hasLineOfSight" -> true;
            case "hazardAdjacent" -> false;
            case "cancellationReason", "hazardReason" -> null;
            case "blockInteractionRange" -> 4.5;
            case "playerState" -> state.player;
            case "selectTool" -> {
                state.selectedSlot = 5;
                yield state.tool;
            }
            case "aimAt" -> null;
            case "aimReady" -> true;
            case "aimErrorDegrees" -> 0.0;
            case "startBreak" -> {
                state.started = true;
                yield null;
            }
            case "stopBreak" -> {
                state.stopped = true;
                yield null;
            }
            case "abortBreak" -> {
                state.aborted = true;
                yield null;
            }
            case "swing", "showBreakProgress", "clearBreakProgress" -> null;
            case "isAir" -> state.started && state.air;
            case "breakTicks" -> state.breakTicks;
            case "executeOnClientThread" -> {
                ((Runnable) args[0]).run();
                yield null;
            }
            default -> defaultValue(returnType);
        };
    }

    private static Object placeCall(
            PlaceState state, String name, Object[] args, Class<?> returnType) {
        return switch (name) {
            case "playerState" -> state.player;
            case "cancellationReason", "hazardReason" -> null;
            case "isLoaded" -> true;
            case "blockIdAt" -> state.blockIdAt;
            case "isReplaceable" -> true;
            case "isPlaceableBlock", "itemAvailable" -> true;
            case "supports" -> state.supports;
            case "entityCollision", "hazardNear" -> false;
            case "distanceFromEye" -> 2.0;
            case "hasLineOfSight" -> true;
            case "blockInteractionRange" -> 4.5;
            case "canPlaceAgainst" -> state.canPlaceAgainst;
            case "withinWorldBorder" -> true;
            case "placementBlocker" -> state.blocker;
            case "aim" -> state.aimReady;
            case "place" -> {
                state.placeCalls++;
                state.blockIdAt = (String) args[0];
                yield null;
            }
            default -> defaultValue(returnType);
        };
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == float.class) {
            return 0.0F;
        }
        if (type == double.class) {
            return 0.0;
        }
        if (type == long.class) {
            return 0L;
        }
        return 0;
    }

    private static final class BreakState {
        private final NavPlayerState player =
                new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
        private final GatherTool tool =
                new GatherTool(5, "minecraft:iron_pickaxe", 4.0F, 100, false);
        private String blockId = "minecraft:stone";
        private int breakTicks = 1;
        private boolean started;
        private boolean air = true;
        private boolean stopped;
        private boolean aborted;
        private int selectedSlot;
    }

    private static final class PlaceState {
        private final NavPlayerState player =
                new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
        private List<PlaceSupport> supports =
                List.of(PlaceSupport.of(1, 62, 0, Direction.UP));
        private String blockIdAt = "minecraft:air";
        private boolean aimReady = true;
        private boolean canPlaceAgainst = true;
        private String blocker;
        private int placeCalls;
    }

    private static final class DoorState implements MinecraftNavBlockOps.DoorBody {
        private boolean loaded = true;
        private boolean door = true;
        private boolean wooden = true;
        private boolean iron;
        private boolean open;
        private boolean aimReady = true;
        private boolean failOpen;
        private double distance = 2.0;
        private int aimCalls;
        private int openCalls;

        @Override
        public String cancellationReason() {
            return null;
        }

        @Override
        public MinecraftNavBlockOps.DoorFacts factsAt(int x, int y, int z) {
            if (!loaded) {
                return MinecraftNavBlockOps.DoorFacts.unloaded();
            }
            if (!door) {
                return MinecraftNavBlockOps.DoorFacts.notDoor();
            }
            return new MinecraftNavBlockOps.DoorFacts(true, true, wooden, iron, open);
        }

        @Override
        public boolean aimAt(int x, int y, int z) {
            aimCalls++;
            return aimReady;
        }

        @Override
        public void open(int x, int y, int z) throws ClientException {
            openCalls++;
            if (failOpen) {
                throw new ClientException(409, "door_open_failed", "rejected");
            }
            open = true;
        }

        @Override
        public double distanceFromEye(int x, int y, int z) {
            return distance;
        }

        @Override
        public double blockInteractionRange() {
            return 4.5;
        }
    }

    private static final class FakeItemSource implements MinecraftNavBlockOps.PlaceItemSource {
        private final List<String> candidates;
        private int selectedSlot;

        private FakeItemSource(int selectedSlot, List<String> candidates) {
            this.selectedSlot = selectedSlot;
            this.candidates = candidates;
        }

        @Override
        public List<String> candidates() {
            return candidates;
        }

        @Override
        public int selectedSlot() {
            return selectedSlot;
        }

        @Override
        public void selectSlot(int slot) {
            selectedSlot = slot;
        }
    }
}
