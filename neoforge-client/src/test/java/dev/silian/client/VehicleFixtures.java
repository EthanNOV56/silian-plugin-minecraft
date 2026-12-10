package dev.silian.client;

/**
 * Pure vehicle-fact builders shared by the E6 tests. Defaults describe a
 * nearby, empty, in-reach boat; each test states only the fact it cares about.
 */
final class VehicleFixtures {
    private VehicleFixtures() {}

    static Builder boat(int entityId) {
        return new Builder(entityId, "minecraft:boat", "oak", VehicleCatalog.KIND_BOAT, 2, true)
                .inWater(true);
    }

    static Builder chestBoat(int entityId) {
        return new Builder(entityId, "minecraft:chest_boat", "oak", VehicleCatalog.KIND_BOAT, 1, true)
                .inWater(true);
    }

    static Builder minecart(int entityId) {
        return new Builder(entityId, "minecraft:minecart", null, VehicleCatalog.KIND_MINECART, 1, true)
                .onRail(true)
                .damage(0.0F);
    }

    static Builder chestMinecart(int entityId) {
        return new Builder(entityId, "minecraft:chest_minecart", null, VehicleCatalog.KIND_MINECART, 1, false)
                .onRail(true)
                .damage(0.0F);
    }

    static Builder furnaceMinecart(int entityId) {
        return new Builder(
                        entityId, "minecraft:furnace_minecart", null, VehicleCatalog.KIND_MINECART, 1, false)
                .onRail(true)
                .damage(0.0F)
                .hasFuel(true);
    }

    static Builder horse(int entityId) {
        return new Builder(entityId, "minecraft:horse", null, VehicleCatalog.KIND_HORSE, 1, true)
                .health(24.0F)
                .maxHealth(30.0F)
                .tamed(true)
                .saddled(true);
    }

    static Builder pig(int entityId) {
        return new Builder(entityId, "minecraft:pig", null, VehicleCatalog.KIND_PIG, 1, true)
                .health(10.0F)
                .maxHealth(10.0F)
                .saddled(true);
    }

    static Builder strider(int entityId) {
        return new Builder(entityId, "minecraft:strider", null, VehicleCatalog.KIND_STRIDER, 1, true)
                .health(20.0F)
                .maxHealth(20.0F)
                .saddled(true);
    }

    /** Copy of a nearby fact as the mounted player's seat-0 fact. */
    static VehicleFact seated(VehicleFact fact, int seat, boolean controllable, String controlReason) {
        return new Builder(fact.entityId(), fact.type(), fact.variant(), fact.kind(), fact.seats(), fact.rideable())
                .supported(fact.supported())
                .occupied(fact.occupied())
                .passengers(fact.passengers())
                .seat(seat)
                .health(fact.health())
                .maxHealth(fact.maxHealth())
                .damage(fact.damage())
                .speed(fact.speed())
                .position(fact.x(), fact.y(), fact.z())
                .distance(fact.distance())
                .inReach(fact.inReach())
                .onRail(fact.onRail())
                .inWater(fact.inWater())
                .hasFuel(fact.hasFuel())
                .tamed(fact.tamed())
                .saddled(fact.saddled())
                .controllable(controllable)
                .controlReason(controlReason)
                .build();
    }

    static final class Builder {
        private final int entityId;
        private String type;
        private String variant;
        private String kind;
        private boolean supported = true;
        private boolean rideable;
        private Integer seats;
        private boolean occupied;
        private int passengers;
        private Integer seat;
        private Float health;
        private Float maxHealth;
        private Float damage;
        private double speed;
        private double x = 10.0;
        private double y = 64.0;
        private double z = 10.0;
        private double distance = 2.0;
        private boolean inReach = true;
        private Boolean onRail;
        private boolean inWater;
        private Boolean hasFuel;
        private Boolean tamed;
        private Boolean saddled;
        private boolean controllable;
        private String controlReason;

        private Builder(int entityId, String type, String variant, String kind, int seats, boolean rideable) {
            this.entityId = entityId;
            this.type = type;
            this.variant = variant;
            this.kind = kind;
            this.seats = seats;
            this.rideable = rideable;
        }

        Builder type(String value) {
            type = value;
            return this;
        }

        Builder variant(String value) {
            variant = value;
            return this;
        }

        Builder kind(String value) {
            kind = value;
            return this;
        }

        Builder supported(boolean value) {
            supported = value;
            return this;
        }

        Builder rideable(boolean value) {
            rideable = value;
            return this;
        }

        Builder seats(Integer value) {
            seats = value;
            return this;
        }

        Builder occupied(boolean value) {
            occupied = value;
            return this;
        }

        Builder passengers(int value) {
            passengers = value;
            occupied = value > 0;
            return this;
        }

        Builder seat(Integer value) {
            seat = value;
            return this;
        }

        Builder health(Float value) {
            health = value;
            return this;
        }

        Builder maxHealth(Float value) {
            maxHealth = value;
            return this;
        }

        Builder damage(Float value) {
            damage = value;
            return this;
        }

        Builder speed(double value) {
            speed = value;
            return this;
        }

        Builder position(double xValue, double yValue, double zValue) {
            x = xValue;
            y = yValue;
            z = zValue;
            return this;
        }

        Builder distance(double value) {
            distance = value;
            return this;
        }

        Builder inReach(boolean value) {
            inReach = value;
            return this;
        }

        Builder onRail(Boolean value) {
            onRail = value;
            return this;
        }

        Builder inWater(boolean value) {
            inWater = value;
            return this;
        }

        Builder hasFuel(Boolean value) {
            hasFuel = value;
            return this;
        }

        Builder tamed(Boolean value) {
            tamed = value;
            return this;
        }

        Builder saddled(Boolean value) {
            saddled = value;
            return this;
        }

        Builder controllable(boolean value) {
            controllable = value;
            return this;
        }

        Builder controlReason(String value) {
            controlReason = value;
            return this;
        }

        VehicleFact build() {
            return new VehicleFact(
                    entityId,
                    type,
                    variant,
                    kind,
                    supported,
                    rideable,
                    seats,
                    occupied,
                    passengers,
                    seat,
                    health,
                    maxHealth,
                    damage,
                    speed,
                    x,
                    y,
                    z,
                    distance,
                    inReach,
                    onRail,
                    inWater,
                    hasFuel,
                    tamed,
                    saddled,
                    controllable,
                    controlReason);
        }
    }
}
