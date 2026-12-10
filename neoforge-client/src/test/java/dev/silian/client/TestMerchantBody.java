package dev.silian.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.world.inventory.ClickType;

/**
 * Fake merchant window for unit tests. It mirrors the vanilla
 * {@code MerchantMenu} layout (payment 0/1, result 2, then 27 inventory + 9
 * hotbar slots) and applies the same local predictions the real body sends:
 * selecting an offer moves matching payment items and recomputes the result
 * slot, and a normal click on the result slot consumes the price and puts the
 * output on the cursor.
 */
final class TestMerchantBody implements MerchantBody {
    static final int PAYMENT_A = 0;
    static final int PAYMENT_B = 1;
    static final int RESULT = 2;
    static final int PLAYER_START = 3;
    static final int SIZE = 39;

    static final class SlotState {
        final int menuSlot;
        final String kind;
        final int containerIndex;
        String id;
        int count;
        int maxStack = 64;

        SlotState(int menuSlot, String kind, int containerIndex) {
            this.menuSlot = menuSlot;
            this.kind = kind;
            this.containerIndex = containerIndex;
        }

        boolean empty() {
            return id == null || count <= 0;
        }
    }

    static final class OfferState {
        String inputId;
        int inputCount;
        String input2Id;
        int input2Count;
        String outputId;
        int outputCount;
        int uses;
        int maxUses;
        int demand;
        int specialPrice;
        float priceMultiplier;
        int xp;

        OfferState(String inputId, int inputCount, String outputId, int outputCount, int maxUses) {
            this.inputId = inputId;
            this.inputCount = inputCount;
            this.outputId = outputId;
            this.outputCount = outputCount;
            this.maxUses = maxUses;
            this.xp = 1;
        }

        OfferState second(String id, int count) {
            input2Id = id;
            input2Count = count;
            return this;
        }

        int price() {
            int demandDiff =
                    Math.max(0, (int) Math.floor((float) (inputCount * demand) * priceMultiplier));
            return Math.min(Math.max(inputCount + demandDiff + specialPrice, 1), 64);
        }

        boolean outOfStock() {
            return uses >= maxUses;
        }
    }

    final List<SlotState> states = new ArrayList<>();
    final List<OfferState> offers = new ArrayList<>();
    final List<ContainerPlanner.Click> clicks = new ArrayList<>();
    final List<Integer> selectedOffers = new ArrayList<>();
    final MerchantTarget target =
            new MerchantTarget(42, "minecraft:villager", "minecraft:farmer", 1.5, 64.0, 0.5, 2.0);

    NavPlayerState player = new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0);
    boolean playerReady = true;
    boolean menuOpen;
    String cancellation;
    boolean aimResult = true;
    int aimCalls;
    int interactCalls;
    int openSucceedsAt = 1;
    int closeCalls;
    int selectCalls;
    int level = 3;
    int xp = 120;
    boolean canRestock = true;
    boolean targetPresent = true;
    boolean targetInRange = true;
    boolean targetHasLos = true;
    boolean applyClicks = true;
    int failAtClick = -1;
    ClientException clickFailure;
    ClientException selectFailure;
    boolean cursorEmpty = true;
    String cursorId;
    int cursorCount;
    Integer selectedIndex;

    TestMerchantBody() {
        states.add(new SlotState(PAYMENT_A, "container", 0));
        states.add(new SlotState(PAYMENT_B, "container", 1));
        states.add(new SlotState(RESULT, "container", 2));
        for (int index = 0; index < 27; index++) {
            states.add(new SlotState(PLAYER_START + index, "inventory", 9 + index));
        }
        for (int index = 0; index < 9; index++) {
            states.add(new SlotState(PLAYER_START + 27 + index, "hotbar", index));
        }
    }

    TestMerchantBody addOffer(
            String inputId, int inputCount, String outputId, int outputCount, int maxUses) {
        offers.add(new OfferState(inputId, inputCount, outputId, outputCount, maxUses));
        return this;
    }

    TestMerchantBody setPlayer(int inventoryIndex, String id, int count) {
        SlotState state = playerSlot(inventoryIndex);
        state.id = id;
        state.count = count;
        return this;
    }

    TestMerchantBody setCursor(String id, int count) {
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

    SlotState slot(int menuSlot) {
        return states.get(menuSlot);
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
    public boolean merchantMenuOpen() {
        return menuOpen;
    }

    @Override
    public boolean containerMenuOpen() {
        return menuOpen;
    }

    @Override
    public ContainerSnapshot snapshot() throws ClientException {
        if (!menuOpen) {
            throw new ClientException(409, "trade_not_open", "No merchant menu is open");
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
                    false));
        }
        ContainerSlot cursor = cursorEmpty
                ? ContainerSlot.empty(-1, "cursor", -1)
                : new ContainerSlot(
                        -1, "cursor", -1, cursorId, cursorCount, 64, 0, 0, false, 0, 0.0F, false, false);
        return new ContainerSnapshot(9, "minecraft:merchant", "Farmer", slots, cursor, player);
    }

    @Override
    public MerchantSnapshot merchant() throws ClientException {
        if (!menuOpen) {
            throw new ClientException(409, "trade_not_open", "No merchant menu is open");
        }
        List<MerchantOfferFacts> facts = new ArrayList<>(offers.size());
        for (int index = 0; index < offers.size(); index++) {
            OfferState offer = offers.get(index);
            ItemDetail input2 = offer.input2Id == null
                    ? null
                    : detail(offer.input2Id, offer.input2Count);
            facts.add(new MerchantOfferFacts(
                    index,
                    detail(offer.inputId, offer.inputCount),
                    input2,
                    detail(offer.outputId, offer.outputCount),
                    offer.price(),
                    offer.uses,
                    offer.maxUses,
                    Math.max(0, offer.maxUses - offer.uses),
                    offer.outOfStock(),
                    offer.demand,
                    offer.specialPrice,
                    offer.priceMultiplier,
                    offer.xp,
                    satisfies(offer)));
        }
        return new MerchantSnapshot(
                9, "minecraft:merchant", "Farmer", level, xp, canRestock, facts, snapshot());
    }

    @Override
    public void closeContainer() {
        closeCalls++;
        menuOpen = false;
    }

    @Override
    public MerchantTarget findMerchant(Integer entityId, double radius) throws ClientException {
        if (!targetPresent || (entityId != null && entityId != target.entityId())) {
            throw new ClientException(409, "no_villager", "No tradeable villager was found");
        }
        if (!targetInRange || target.distance() > radius) {
            throw new ClientException(409, "out_of_reach", "The merchant is out of reach");
        }
        if (!targetHasLos) {
            throw new ClientException(409, "out_of_reach", "The merchant has no line of sight");
        }
        return target;
    }

    @Override
    public boolean aimMerchant(MerchantTarget target) {
        aimCalls++;
        return aimResult;
    }

    @Override
    public void interactMerchant(MerchantTarget target) throws ClientException {
        interactCalls++;
        if (interactCalls >= openSucceedsAt) {
            menuOpen = true;
        }
    }

    @Override
    public void selectTrade(int index) throws ClientException {
        selectCalls++;
        if (selectFailure != null) {
            throw selectFailure;
        }
        if (index < 0 || index >= offers.size()) {
            throw new ClientException(400, "invalid_offer", "offer out of range");
        }
        selectedIndex = index;
        selectedOffers.add(index);
        OfferState offer = offers.get(index);
        returnPayment(PAYMENT_A);
        returnPayment(PAYMENT_B);
        fillPayment(PAYMENT_A, offer.inputId, offer.price());
        if (offer.input2Id != null) {
            fillPayment(PAYMENT_B, offer.input2Id, offer.input2Count);
        }
        recomputeResult();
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
        if (menuSlot == RESULT && button == 0) {
            clickResult();
            return;
        }
        SlotState slot = states.get(menuSlot);
        if (button == 0) {
            leftClick(slot);
        } else {
            rightClick(slot);
        }
    }

    @Override
    public boolean cursorEmpty() {
        return cursorEmpty;
    }

    private void clickResult() {
        SlotState result = states.get(RESULT);
        if (!cursorEmpty || result.empty() || selectedIndex == null) {
            return;
        }
        OfferState offer = offers.get(selectedIndex);
        if (offer.outOfStock() || !satisfies(offer)) {
            return;
        }
        cursorId = result.id;
        cursorCount = result.count;
        cursorEmpty = false;
        consume(PAYMENT_A, offer.price());
        if (offer.input2Id != null) {
            consume(PAYMENT_B, offer.input2Count);
        }
        offer.uses++;
        recomputeResult();
    }

    private void recomputeResult() {
        SlotState result = states.get(RESULT);
        if (selectedIndex == null || selectedIndex >= offers.size()) {
            result.id = null;
            result.count = 0;
            return;
        }
        OfferState offer = offers.get(selectedIndex);
        if (offer.outOfStock() || !satisfies(offer)) {
            result.id = null;
            result.count = 0;
            return;
        }
        result.id = offer.outputId;
        result.count = offer.outputCount;
    }

    private boolean satisfies(OfferState offer) {
        SlotState paymentA = states.get(PAYMENT_A);
        SlotState paymentB = states.get(PAYMENT_B);
        if (paymentA.empty() || !offer.inputId.equals(paymentA.id) || paymentA.count < offer.price()) {
            return false;
        }
        if (offer.input2Id == null) {
            return true;
        }
        return !paymentB.empty()
                && offer.input2Id.equals(paymentB.id)
                && paymentB.count >= offer.input2Count;
    }

    private void returnPayment(int paymentSlot) {
        SlotState payment = states.get(paymentSlot);
        if (payment.empty()) {
            return;
        }
        for (int index = 0; index < 36 && !payment.empty(); index++) {
            SlotState destination = playerSlot(index);
            if (!destination.empty() && !destination.id.equals(payment.id)) {
                continue;
            }
            int capacity = destination.maxStack - destination.count;
            int move = Math.min(capacity, payment.count);
            if (move <= 0) {
                continue;
            }
            destination.id = payment.id;
            destination.count += move;
            payment.count -= move;
            if (payment.count <= 0) {
                payment.id = null;
                payment.count = 0;
            }
        }
    }

    private void fillPayment(int paymentSlot, String itemId, int requiredEffective) {
        SlotState payment = states.get(paymentSlot);
        if (!payment.empty() && !itemId.equals(payment.id)) {
            return;
        }
        if (!payment.empty() && payment.count >= requiredEffective) {
            return;
        }
        for (int index = 0; index < 36; index++) {
            SlotState source = playerSlot(index);
            if (source.empty() || !itemId.equals(source.id)) {
                continue;
            }
            int capacity = payment.maxStack - payment.count;
            int move = Math.min(capacity, source.count);
            if (move <= 0) {
                break;
            }
            payment.id = itemId;
            payment.count += move;
            source.count -= move;
            if (source.count <= 0) {
                source.id = null;
                source.count = 0;
            }
            if (payment.count >= payment.maxStack) {
                break;
            }
        }
    }

    private void consume(int paymentSlot, int count) {
        SlotState payment = states.get(paymentSlot);
        payment.count -= count;
        if (payment.count <= 0) {
            payment.id = null;
            payment.count = 0;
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

    private static ItemDetail detail(String id, int count) {
        return id == null || count <= 0
                ? ItemDetail.empty()
                : new ItemDetail(id, count, 64, null, null);
    }
}
