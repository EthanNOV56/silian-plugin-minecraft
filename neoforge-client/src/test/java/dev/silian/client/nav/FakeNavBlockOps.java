package dev.silian.client.nav;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Scriptable {@link NavBlockOps} fake for the M4b1b1 executor tests.
 *
 * <p>The default is asynchronous success: {@code breakBlock}/{@code placeBlock}
 * return {@link OpState#ACCEPTED}, the next {@link #poll()} returns
 * {@link OpState#DONE}, and the mutation is applied to {@link #world} when the
 * terminal result is produced (mirroring a server block update observed by the
 * live world). Tests can override the start result, the poll result, busy state,
 * world mutation and failure hooks.
 */
final class FakeNavBlockOps implements NavBlockOps {

    /** One recorded break/place operation request. */
    record Call(boolean place, int x, int y, int z) {
        boolean isBreak() {
            return !place;
        }
    }

    /** One recorded door-open request. */
    record DoorCall(int x, int y, int z) {}

    final ExecutorTestWorld world;
    final List<Call> calls = new ArrayList<>();
    final List<DoorCall> doorCalls = new ArrayList<>();
    final Deque<OpResult> pollResults = new ArrayDeque<>();

    OpResult breakStart = OpResult.accepted("accepted");
    OpResult placeStart = OpResult.accepted("accepted");
    OpResult doorStart = OpResult.accepted("accepted");
    OpResult defaultPoll = OpResult.done("completed");
    boolean busy;
    boolean mutateWorld = true;
    RuntimeException throwOnStart;
    RuntimeException throwOnPoll;
    RuntimeException throwOnBusy;
    RuntimeException throwOnCancel;
    Runnable afterBreakDone;
    Runnable afterPlaceDone;
    Runnable afterDoorDone;
    int breakCalls;
    int placeCalls;
    int doorCallsCount;
    int pollCalls;
    int cancelCalls;
    boolean cancelled;
    Call pending;
    DoorCall pendingDoor;

    FakeNavBlockOps(ExecutorTestWorld world) {
        this.world = world;
    }

    /** Convenience fake that finishes the start call synchronously. */
    static FakeNavBlockOps immediate(ExecutorTestWorld world) {
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.breakStart = OpResult.done("done");
        ops.placeStart = OpResult.done("done");
        ops.doorStart = OpResult.done("done");
        return ops;
    }

    /** Convenience fake that reports the given rejection for every operation. */
    static FakeNavBlockOps rejecting(ExecutorTestWorld world, String reason) {
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.breakStart = OpResult.rejected(reason);
        ops.placeStart = OpResult.rejected(reason);
        ops.doorStart = OpResult.rejected(reason);
        return ops;
    }

    /** Convenience fake that reports the given failure for every operation. */
    static FakeNavBlockOps failing(ExecutorTestWorld world, String reason) {
        FakeNavBlockOps ops = new FakeNavBlockOps(world);
        ops.breakStart = OpResult.failed(reason);
        ops.placeStart = OpResult.failed(reason);
        ops.doorStart = OpResult.failed(reason);
        return ops;
    }

    ExecutorTestWorld world() {
        return world;
    }

    @Override
    public OpResult breakBlock(int x, int y, int z) {
        breakCalls++;
        Call call = new Call(false, x, y, z);
        calls.add(call);
        if (throwOnStart != null) {
            throw throwOnStart;
        }
        pending = call;
        return handle(breakStart);
    }

    @Override
    public OpResult placeBlock(int x, int y, int z) {
        placeCalls++;
        Call call = new Call(true, x, y, z);
        calls.add(call);
        if (throwOnStart != null) {
            throw throwOnStart;
        }
        pending = call;
        return handle(placeStart);
    }

    @Override
    public OpResult openDoor(int x, int y, int z) {
        doorCallsCount++;
        DoorCall call = new DoorCall(x, y, z);
        doorCalls.add(call);
        if (throwOnStart != null) {
            throw throwOnStart;
        }
        pendingDoor = call;
        return handleDoor(doorStart);
    }

    @Override
    public OpResult poll() {
        pollCalls++;
        if (throwOnPoll != null) {
            throw throwOnPoll;
        }
        OpResult result = pollResults.isEmpty() ? defaultPoll : pollResults.poll();
        if (pendingDoor != null) {
            return handleDoor(result);
        }
        return handle(result);
    }

    @Override
    public boolean isBusy() {
        if (throwOnBusy != null) {
            throw throwOnBusy;
        }
        return busy;
    }

    @Override
    public void cancel() {
        if (throwOnCancel != null) {
            throw throwOnCancel;
        }
        cancelCalls++;
        cancelled = true;
        pending = null;
        pendingDoor = null;
    }

    private OpResult handleDoor(OpResult result) {
        if (result == null) {
            return null;
        }
        if (result.state().isTerminal()) {
            DoorCall call = pendingDoor;
            pendingDoor = null;
            if (result.state() == OpState.DONE && call != null) {
                if (mutateWorld && world != null) {
                    world.openDoor(call.x(), call.y(), call.z());
                }
                if (afterDoorDone != null) {
                    afterDoorDone.run();
                }
            }
        }
        return result;
    }

    private OpResult handle(OpResult result) {
        if (result == null) {
            return null;
        }
        if (result.state().isTerminal()) {
            Call call = pending;
            pending = null;
            if (result.state() == OpState.DONE && call != null) {
                applyMutation(call);
                Runnable hook = call.place ? afterPlaceDone : afterBreakDone;
                if (hook != null) {
                    hook.run();
                }
            }
        }
        return result;
    }

    private void applyMutation(Call call) {
        if (!mutateWorld || world == null) {
            return;
        }
        world.set(
                call.x,
                call.y,
                call.z,
                call.place ? NavBlockKind.SOLID : NavBlockKind.PASSABLE);
    }
}
