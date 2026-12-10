package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class BreakControllerTest {
    private static final String STONE = "minecraft:stone";
    private static final GatherBlock TARGET = new GatherBlock(2, 64, 0);

    @Test
    void startTickAndCompleteSingleBlock() throws Exception {
        FakeBody body = new FakeBody();
        body.airOnStart = true;
        BreakController controller = new BreakController(body);

        BreakStatus started = controller.start(spec(TARGET));
        assertEquals(BreakStatus.BREAKING, started.state());
        assertEquals(STONE, started.block());
        assertEquals(0, started.progress());
        assertEquals("minecraft:stone_pickaxe", started.tool());
        assertEquals("up", started.face());
        assertNull(started.error());
        assertNull(started.stopReason());
        assertTrue(controller.isActive());

        controller.onClientTick();
        assertEquals(BreakStatus.BREAKING, controller.status().state());
        assertEquals(1, body.actionCount(GatherBreakAction.START));
        assertEquals(1, body.actionCount(GatherBreakAction.SWING));

        controller.onClientTick();
        BreakStatus done = controller.status();
        assertEquals(BreakStatus.DONE, done.state());
        assertEquals(100, done.progress());
        assertEquals(STONE, done.block());
        assertNull(done.error());
        assertNull(done.stopReason());
        assertFalse(controller.isActive());
        assertTrue(body.progressClears > 0);
    }

    @Test
    void diagnosticsCarryRequestCorrelation() throws Exception {
        FakeBody body = new FakeBody();
        body.airOnStart = true;
        List<String> correlations = new ArrayList<>();
        BreakController controller = new BreakController(
                body, (correlationId, status) -> correlations.add(correlationId));
        controller.start(spec(TARGET), "corr-break-start");
        controller.onClientTick();
        controller.onClientTick();
        controller.cancel("stop_requested", "corr-break-stop");
        assertEquals(
                List.of("corr-break-start", "corr-break-start", "corr-break-stop"), correlations);
    }

    @Test
    void cancelAbortsTheSession() throws Exception {        FakeBody body = new FakeBody();
        BreakController controller = new BreakController(body);
        controller.start(spec(TARGET));
        controller.onClientTick();

        controller.cancel("stop_requested");

        BreakStatus cancelled = controller.status();
        assertEquals(BreakStatus.CANCELLED, cancelled.state());
        assertNull(cancelled.error());
        assertEquals("stop_requested", cancelled.stopReason());
        assertFalse(controller.isActive());
        assertEquals(1, body.actionCount(GatherBreakAction.ABORT));
        assertTrue(body.progressClears > 0);
    }

    @Test
    void rejectedStartAfterDoneDoesNotAbortTheFinishedBlock() throws Exception {
        FakeBody body = new FakeBody();
        body.airOnStart = true;
        BreakController controller = new BreakController(body);
        controller.start(spec(TARGET));
        controller.onClientTick();
        controller.onClientTick();
        assertEquals(BreakStatus.DONE, controller.status().state());
        int abortsAfterDone = body.actionCount(GatherBreakAction.ABORT);

        body.air = false;
        body.destroySpeed = -1.0F;
        assertThrows(ClientException.class, () -> controller.start(spec(TARGET)));

        assertEquals(abortsAfterDone, body.actionCount(GatherBreakAction.ABORT));
        assertEquals("unbreakable", controller.status().error());
    }

    @Test
    void tickCancellationAndHazardAreTerminal() throws Exception {
        FakeBody ownerInput = new FakeBody();
        BreakController cancelController = new BreakController(ownerInput);
        cancelController.start(spec(TARGET));
        cancelController.onClientTick();
        ownerInput.cancellation = "owner_input";
        cancelController.onClientTick();
        assertEquals(BreakStatus.CANCELLED, cancelController.status().state());
        assertEquals("owner_input", cancelController.status().stopReason());
        assertFalse(cancelController.isActive());
        assertEquals(1, ownerInput.actionCount(GatherBreakAction.ABORT));

        FakeBody damaged = new FakeBody();
        BreakController hazardController = new BreakController(damaged);
        hazardController.start(spec(TARGET));
        damaged.hazard = "damaged";
        hazardController.onClientTick();
        assertEquals(BreakStatus.FAILED, hazardController.status().state());
        assertEquals("damaged", hazardController.status().error());
        assertEquals("damaged", hazardController.status().stopReason());
        assertFalse(hazardController.isActive());
    }

    @Test
    void unbreakableBlockIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.destroySpeed = -1.0F;
        assertRejected(body, spec(TARGET), "unbreakable");
    }

    @Test
    void outOfRangeTargetIsRejected() throws Exception {
        FakeBody body = new FakeBody();
        body.player = new NavPlayerState(20.5, 64.0, 0.5, 0.0F, 0.0F, true, 20, 64, 0);
        assertRejected(body, spec(TARGET), "out_of_range");
    }

    @Test
    void sealedTargetIsNotExposed() throws Exception {
        FakeBody body = new FakeBody();
        body.exposedFaces = List.of();
        assertRejected(body, spec(TARGET), "not_exposed");
    }

    @Test
    void nullOnlyExposedFacesAreNotExposed() throws Exception {
        FakeBody body = new FakeBody();
        body.exposedFaces = java.util.Arrays.asList(null, null);
        assertRejected(body, spec(TARGET), "not_exposed");
    }

    @Test
    void topOnlyExposedOreStartsBreakAndAimsAtThatFace() throws Exception {
        FakeBody body = new FakeBody();
        body.exposedFaces = List.of(Direction.UP);
        BreakController controller = new BreakController(body);

        BreakStatus started = controller.start(spec(TARGET));
        controller.onClientTick();

        assertEquals(BreakStatus.BREAKING, started.state());
        assertEquals("up", started.face());
        assertEquals(Direction.UP, body.lastAimFace);
        assertEquals(Direction.UP, body.lastStartFace);
        assertEquals(1, body.actionCount(GatherBreakAction.START));
    }

    @Test
    void firstExposedFaceKeepsTheBodyDistanceOrder() throws Exception {
        FakeBody body = new FakeBody();
        body.exposedFaces = List.of(Direction.EAST, Direction.UP);
        BreakController controller = new BreakController(body);

        BreakStatus started = controller.start(spec(TARGET));
        controller.onClientTick();

        assertEquals(BreakStatus.BREAKING, started.state());
        assertEquals("east", started.face());
        assertEquals(Direction.EAST, body.lastAimFace);
        assertEquals(Direction.EAST, body.lastStartFace);
        assertEquals(1, body.actionCount(GatherBreakAction.START));
    }

    @Test
    void allInvisibleFacesAreRejectedAsNotVisible() throws Exception {
        FakeBody body = new FakeBody();
        body.exposedFaces = List.of(Direction.EAST, Direction.UP);
        body.lineOfSight = face -> false;

        assertRejected(body, spec(TARGET), "not_visible");
        // Every exposed candidate was tested before giving up; the client never
        // sends a break for a target hidden behind a wall.
        assertEquals(List.of(Direction.EAST, Direction.UP), body.lineOfSightChecks);
    }

    @Test
    void firstInvisibleFaceFallsThroughToTheNextVisibleFace() throws Exception {
        FakeBody body = new FakeBody();
        body.exposedFaces = List.of(Direction.EAST, Direction.UP);
        body.lineOfSight = face -> face == Direction.UP;
        BreakController controller = new BreakController(body);

        BreakStatus started = controller.start(spec(TARGET));
        controller.onClientTick();

        assertEquals(BreakStatus.BREAKING, started.state());
        assertEquals("up", started.face());
        assertEquals(Direction.UP, body.lastAimFace);
        assertEquals(Direction.UP, body.lastStartFace);
        assertEquals(1, body.actionCount(GatherBreakAction.START));
        assertEquals(List.of(Direction.EAST, Direction.UP), body.lineOfSightChecks);
    }

    @Test
    void legacyGatesKeepPrecedenceOverVisibility() throws Exception {
        FakeBody outOfRange = new FakeBody();
        outOfRange.player = new NavPlayerState(20.5, 64.0, 0.5, 0.0F, 0.0F, true, 20, 64, 0);
        outOfRange.lineOfSight = face -> false;
        assertRejected(outOfRange, spec(TARGET), "out_of_range");
        assertTrue(outOfRange.lineOfSightChecks.isEmpty());

        FakeBody support = new FakeBody();
        support.lineOfSight = face -> false;
        assertRejected(support, spec(new GatherBlock(0, 63, 0)), "unsafe_support");
        assertTrue(support.lineOfSightChecks.isEmpty());

        FakeBody hazard = new FakeBody();
        hazard.hazardAdjacent = true;
        hazard.lineOfSight = face -> false;
        assertRejected(hazard, spec(TARGET), "unsafe_hazard");
        assertTrue(hazard.lineOfSightChecks.isEmpty());
    }

    @Test
    void existingSafetyGateOrderIsKept() throws Exception {
        FakeBody outOfRange = new FakeBody();
        outOfRange.player = new NavPlayerState(20.5, 64.0, 0.5, 0.0F, 0.0F, true, 20, 64, 0);
        outOfRange.exposedFaces = List.of();
        assertRejected(outOfRange, spec(TARGET), "out_of_range");

        FakeBody support = new FakeBody();
        support.hazardAdjacent = true;
        assertRejected(support, spec(new GatherBlock(0, 63, 0)), "unsafe_support");

        FakeBody hazard = new FakeBody();
        hazard.hazardAdjacent = true;
        assertRejected(hazard, spec(TARGET), "unsafe_hazard");
    }

    @Test
    void breakingTheSupportBlockIsRefused() throws Exception {
        FakeBody body = new FakeBody();
        assertRejected(body, spec(new GatherBlock(0, 63, 0)), "unsafe_support");
    }

    @Test
    void lavaOrFireNeighbourIsRefused() throws Exception {
        FakeBody body = new FakeBody();
        body.hazardAdjacent = true;
        assertRejected(body, spec(TARGET), "unsafe_hazard");
    }

    @Test
    void targetMismatchUsesTheExpectedBlockId() throws Exception {
        FakeBody body = new FakeBody();
        body.actualBlockId = "minecraft:dirt";
        assertRejected(body, spec(TARGET), "target_mismatch");
    }

    @Test
    void missingOrAirTargetIsInvalid() throws Exception {
        FakeBody unloaded = new FakeBody();
        unloaded.loaded = false;
        assertRejected(unloaded, spec(TARGET), "invalid_target");

        FakeBody air = new FakeBody();
        air.air = true;
        assertRejected(air, spec(TARGET), "invalid_target");
    }

    @Test
    void sessionImmediateFailureLandsInStatus() throws Exception {
        FakeBody body = new FakeBody();
        body.tool = new GatherTool(0, "minecraft:stone_pickaxe", 4.0F, 2, false);
        BreakController controller = new BreakController(body);

        BreakStatus failed = controller.start(spec(TARGET));

        assertEquals(BreakStatus.FAILED, failed.state());
        assertEquals("tool_exhausted", failed.error());
        assertEquals("tool_exhausted", failed.stopReason());
        assertFalse(controller.isActive());
        assertEquals(0, body.actionCount(GatherBreakAction.START));
    }

    @Test
    void singleFlightAndInvalidBlockId() throws Exception {
        FakeBody body = new FakeBody();
        BreakController controller = new BreakController(body);
        controller.start(spec(TARGET));

        ClientException busy = assertThrows(ClientException.class, () -> controller.start(spec(TARGET)));
        assertEquals(409, busy.httpStatus());
        assertEquals("break_busy", busy.code());
        assertEquals(BreakStatus.BREAKING, controller.status().state());

        FakeBody idleBody = new FakeBody();
        BreakController idle = new BreakController(idleBody);
        ClientException badBlock = assertThrows(
                ClientException.class, () -> idle.start(new BreakSpec("stone", 0, 64, 0)));
        assertEquals(400, badBlock.httpStatus());
        assertEquals("invalid_block", badBlock.code());
        ClientException blank = assertThrows(
                ClientException.class, () -> idle.start(new BreakSpec(" ", 0, 64, 0)));
        assertEquals("invalid_block", blank.code());
        assertFalse(idle.isActive());

        assertEquals(4.25, BreakController.reachFor(4.5), 1.0E-9);
        assertEquals(0.5, BreakController.reachFor(0.1), 1.0E-9);
    }

    @Test
    void idleStatusStartsWithNoTarget() {
        BreakController controller = new BreakController(new FakeBody());
        BreakStatus idle = controller.status();
        assertEquals(BreakStatus.IDLE, idle.state());
        assertNull(idle.block());
        assertNull(idle.tool());
        assertEquals(0, idle.progress());
        assertFalse(controller.isActive());
    }

    private static void assertRejected(FakeBody body, BreakSpec spec, String code) {
        BreakController controller = new BreakController(body);
        ClientException exception = assertThrows(ClientException.class, () -> controller.start(spec));
        assertEquals(400, exception.httpStatus());
        assertEquals(code, exception.code());
        BreakStatus status = controller.status();
        assertEquals(BreakStatus.FAILED, status.state());
        assertEquals(code, status.error());
        assertEquals(code, status.stopReason());
        assertNull(status.face());
        assertEquals(spec.block(), status.block());
        assertFalse(controller.isActive());
        assertEquals(0, body.actionCount(GatherBreakAction.START));
    }

    private static BreakSpec spec(GatherBlock block) {
        return new BreakSpec(STONE, block.x(), block.y(), block.z());
    }

    private static final class FakeBody implements BreakBody {
        private NavPlayerState player = new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
        private String actualBlockId = STONE;
        private boolean loaded = true;
        private boolean air;
        private float destroySpeed = 1.0F;
        private Direction bestFace = Direction.UP;
        private List<Direction> exposedFaces = List.of(Direction.UP);
        private Direction lastAimFace;
        private Direction lastStartFace;
        private boolean hazardAdjacent;
        private boolean aimReady = true;
        private java.util.function.Predicate<Direction> lineOfSight = face -> true;
        private final List<Direction> lineOfSightChecks = new ArrayList<>();
        private boolean airOnStart;
        private String cancellation;
        private String hazard;
        private GatherTool tool = new GatherTool(0, "minecraft:stone_pickaxe", 4.0F, 131, false);
        private int breakTicks = 1;
        private final List<GatherBreakAction> actions = new ArrayList<>();
        private final List<Integer> progressStages = new ArrayList<>();
        private int progressClears;

        private int actionCount(GatherBreakAction action) {
            return (int) actions.stream().filter(action::equals).count();
        }

        @Override
        public void executeOnClientThread(Runnable task) {
            task.run();
        }

        @Override
        public NavSnapshot captureSnapshot(int maxDistance) {
            throw new UnsupportedOperationException("break never captures navigation snapshots");
        }

        @Override
        public NavPlayerState playerState() {
            return player;
        }

        @Override
        public String cancellationReason() {
            return cancellation;
        }

        @Override
        public String hazardReason() {
            return hazard;
        }

        @Override
        public double blockInteractionRange() {
            return 4.5;
        }

        @Override
        public GatherTool selectTool(GatherBlock block) {
            return tool;
        }

        @Override
        public Direction bestFace(GatherBlock block, boolean requireExposed) {
            return bestFace;
        }

        @Override
        public List<Direction> exposedFaces(GatherBlock block) {
            return exposedFaces;
        }

        @Override
        public boolean hasLineOfSight(GatherBlock block, Direction face) {
            lineOfSightChecks.add(face);
            return lineOfSight.test(face);
        }

        @Override
        public void aimAt(GatherBlock block, Direction face) {
            lastAimFace = face;
        }

        @Override
        public boolean aimReady(GatherBlock block, Direction face) {
            return aimReady;
        }

        @Override
        public double aimErrorDegrees(GatherBlock block, Direction face) {
            return aimReady ? 0.0 : 45.0;
        }

        @Override
        public void startBreak(GatherBlock block, Direction face) {
            actions.add(GatherBreakAction.START);
            lastStartFace = face;
            if (airOnStart) {
                air = true;
            }
        }

        @Override
        public void stopBreak(GatherBlock block, Direction face) {
            actions.add(GatherBreakAction.STOP);
        }

        @Override
        public void abortBreak(GatherBlock block, Direction face) {
            actions.add(GatherBreakAction.ABORT);
        }

        @Override
        public void swing(GatherBlock block) {
            actions.add(GatherBreakAction.SWING);
        }

        @Override
        public void showBreakProgress(GatherBlock block, int stage) {
            progressStages.add(stage);
        }

        @Override
        public void clearBreakProgress(GatherBlock block) {
            progressClears++;
        }

        @Override
        public boolean isAir(GatherBlock block) {
            return air;
        }

        @Override
        public int breakTicks(GatherBlock block, GatherTool selected) {
            return breakTicks;
        }

        @Override
        public List<UUID> scanDrops(List<GatherBlock> blocks, Set<String> dropItemIds) {
            return List.of();
        }

        @Override
        public List<UUID> scanDropsNear(Set<String> dropItemIds, double radius) {
            return List.of();
        }

        @Override
        public boolean dropExists(UUID uuid) {
            return false;
        }

        @Override
        public double dropDistance(UUID uuid) {
            return Double.POSITIVE_INFINITY;
        }

        @Override
        public NavPoint safeStandNearDrop(UUID uuid, double pickupRadius) {
            return null;
        }

        @Override
        public int inventoryCount() {
            return 0;
        }

        @Override
        public int countItems(Set<String> itemIds) {
            return 0;
        }

        @Override
        public boolean inventoryFull() {
            return false;
        }

        @Override
        public NavigationStatus navigatePoint(NavPoint point) {
            throw new UnsupportedOperationException("break never navigates");
        }

        @Override
        public NavigationStatus navigationStatus() {
            return NavigationStatus.idle();
        }

        @Override
        public void stopNavigation() {
            // no-op
        }

        @Override
        public void clearInput() {
            // no-op
        }

        @Override
        public String blockIdAt(GatherBlock block) {
            return loaded ? actualBlockId : null;
        }

        @Override
        public float destroySpeed(GatherBlock block) {
            return destroySpeed;
        }

        @Override
        public double distanceFromEye(GatherBlock block) {
            return block.distanceTo(player);
        }

        @Override
        public boolean hazardAdjacent(GatherBlock block) {
            return hazardAdjacent;
        }
    }
}
