package dev.silian.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.world.inventory.ClickType;

/**
 * Shared fake container window for unit tests. It models the vanilla player
 * inventory layout (container slots first, then 27 main + 9 hotbar slots) and
 * applies ordinary PICKUP clicks like the vanilla menu, so a controller plan
 * can be verified end to end without a Minecraft client.
 */
final class TestContainerBody implements ContainerBody {
    static final int CONTAINER_SIZE = 27;
    static final int PLAYER_START = CONTAINER_SIZE;

    static final class SlotState {
        final int menuSlot;
        final String kind;
        final int containerIndex;
        final boolean craftingResult;
        String id;
        int count;
        int maxStack = 64;

        SlotState(int menuSlot, String kind, int containerIndex, boolean craftingResult) {
            this.menuSlot = menuSlot;
            this.kind = kind;
            this.containerIndex = containerIndex;
            this.craftingResult = craftingResult;
        }

        boolean empty() {
            return id == null || count <= 0;
        }
    }

    final List<SlotState> states = new ArrayList<>();
    final List<ContainerPlanner.Click> clicks = new ArrayList<>();
    final ContainerTarget target = new ContainerTarget("minecraft:chest", 4, 64, 2);
    NavPlayerState player = new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);

    boolean playerReady = true;
    boolean menuOpen;
    String cancellation;
    boolean aimResult = true;
    int openCalls;
    int openSucceedsAt = 1;
    boolean cursorEmpty = true;
    String cursorId;
    int cursorCount;
    ClientException clickFailure;
    int failAtClick = -1;
    boolean applyClicks = true;
    int closeCalls;

    TestContainerBody() {
        for (int index = 0; index < CONTAINER_SIZE; index++) {
            states.add(new SlotState(index, "container", index, false));
        }
        for (int index = 0; index < 27; index++) {
            states.add(new SlotState(PLAYER_START + index, "inventory", 9 + index, false));
        }
        for (int index = 0; index < 9; index++) {
            states.add(new SlotState(PLAYER_START + 27 + index, "hotbar", index, false));
        }
    }

    TestContainerBody withCraftingResultSlot(int menuSlot) {
        states.add(new SlotState(menuSlot, "result", 0, true));
        return this;
    }

    TestContainerBody setContainer(int containerIndex, String id, int count) {
        SlotState state = states.get(containerIndex);
        state.id = id;
        state.count = count;
        return this;
    }

    TestContainerBody setPlayer(int inventoryIndex, String id, int count) {
        for (SlotState state : states) {
            if (("inventory".equals(state.kind) || "hotbar".equals(state.kind))
                    && state.containerIndex == inventoryIndex) {
                state.id = id;
                state.count = count;
                return this;
            }
        }
        throw new IllegalArgumentException("unknown player slot " + inventoryIndex);
    }

    TestContainerBody setCursor(String id, int count) {
        cursorId = id;
        cursorCount = count;
        cursorEmpty = count <= 0;
        return this;
    }

    SlotState playerSlot(int inventoryIndex) {
        for (SlotState state : states) {
            if (("inventory".equals(state.kind) || "hotbar".equals(state.kind))
                    && state.containerIndex == inventoryIndex) {
                return state;
            }
        }
        throw new IllegalArgumentException("unknown player slot " + inventoryIndex);
    }

    @Override
    public String cancellationReason(boolean expectScreen) {
        if (cancellation != null) {
            return cancellation;
        }
        if (expectScreen && !menuOpen) {
            return "screen_closed";
        }
        return null;
    }

    @Override
    public NavPlayerState playerState() {
        return player;
    }

    @Override
    public boolean playerReady() {
        return playerReady;
    }

    @Override
    public boolean containerMenuOpen() {
        return menuOpen;
    }

    @Override
    public ContainerSnapshot snapshot() throws ClientException {
        if (!menuOpen) {
            throw new ClientException(409, "container_not_open", "No container menu is open");
        }
        List<ContainerSlot> slots = new ArrayList<>(states.size());
        for (SlotState state : states) {
            slots.add(new ContainerSlot(
                    state.menuSlot,
                    state.kind,
                    state.containerIndex,
                    state.id,
                    state.count,
                    state.maxStack,
                    0,
                    0,
                    false,
                    0,
                    0.0F,
                    true,
                    state.craftingResult));
        }
        ContainerSlot cursor = cursorEmpty
                ? ContainerSlot.empty(-1, "cursor", -1)
                : new ContainerSlot(
                        -1, "cursor", -1, cursorId, cursorCount, 64, 0, 0, false, 0, 0.0F, false, false);
        return new ContainerSnapshot(7, "minecraft:generic_9x3", "Chest", slots, cursor, player);
    }

    @Override
    public void closeContainer() {
        closeCalls++;
        menuOpen = false;
    }

    @Override
    public ContainerTarget findContainer(String blockId) {
        return blockId == null || blockId.equals(target.blockId()) ? target : null;
    }

    @Override
    public ContainerTarget containerAt(int x, int y, int z, String blockId) {
        if (target.x() != x || target.y() != y || target.z() != z) {
            return null;
        }
        return blockId == null || blockId.equals(target.blockId()) ? target : null;
    }

    @Override
    public boolean aimContainer(ContainerTarget target) {
        return aimResult;
    }

    @Override
    public void openContainer(ContainerTarget target) {
        openCalls++;
        if (openCalls >= openSucceedsAt) {
            menuOpen = true;
        }
    }

    @Override
    public void clickSlot(int menuSlot, int button, ClickType type) throws ClientException {
        clicks.add(new ContainerPlanner.Click(menuSlot, button, type));
        if (clicks.size() == failAtClick) {
            throw clickFailure;
        }
        if (!applyClicks || type != ClickType.PICKUP) {
            return;
        }
        SlotState slot = states.get(menuSlot);
        if (button == 0) {
            leftClick(slot);
        } else {
            rightClick(slot);
        }
    }

    private void leftClick(SlotState slot) {
        if (cursorCount <= 0) {
            if (!slot.empty()) {
                cursorId = slot.id;
                cursorCount = slot.count;
                slot.id = null;
                slot.count = 0;
            }
            syncCursor();
            return;
        }
        if (slot.empty()) {
            int move = Math.min(cursorCount, slot.maxStack);
            slot.id = cursorId;
            slot.count = move;
            cursorCount -= move;
            if (cursorCount <= 0) {
                cursorId = null;
            }
        } else if (slot.id.equals(cursorId)) {
            int move = Math.min(cursorCount, slot.maxStack - slot.count);
            slot.count += move;
            cursorCount -= move;
            if (cursorCount <= 0) {
                cursorId = null;
            }
        } else {
            String id = slot.id;
            int count = slot.count;
            slot.id = cursorId;
            slot.count = cursorCount;
            cursorId = id;
            cursorCount = count;
        }
        syncCursor();
    }

    private void rightClick(SlotState slot) {
        if (cursorCount <= 0) {
            if (!slot.empty()) {
                int take = (slot.count + 1) / 2;
                cursorId = slot.id;
                cursorCount = take;
                slot.count -= take;
                if (slot.count <= 0) {
                    slot.id = null;
                    slot.count = 0;
                }
            }
            syncCursor();
            return;
        }
        if (slot.empty()) {
            slot.id = cursorId;
            slot.count = 1;
            cursorCount--;
        } else if (slot.id.equals(cursorId) && slot.count < slot.maxStack) {
            slot.count++;
            cursorCount--;
        } else {
            String id = slot.id;
            int count = slot.count;
            slot.id = cursorId;
            slot.count = cursorCount;
            cursorId = id;
            cursorCount = count;
        }
        if (cursorCount <= 0) {
            cursorId = null;
        }
        syncCursor();
    }

    private void syncCursor() {
        cursorEmpty = cursorCount <= 0;
        if (cursorEmpty) {
            cursorId = null;
            cursorCount = 0;
        }
    }

    @Override
    public boolean cursorEmpty() {
        return cursorEmpty;
    }

    @Override
    public Set<Integer> placeableSlots(String itemId) {
        Set<Integer> slots = new HashSet<>();
        for (SlotState state : states) {
            if (!"container".equals(state.kind) && !"result".equals(state.kind)) {
                continue;
            }
            if (state.craftingResult) {
                continue;
            }
            if (state.empty() || itemId.equals(state.id)) {
                if (state.empty() || state.count < state.maxStack) {
                    slots.add(state.menuSlot);
                }
            }
        }
        return slots;
    }
}
