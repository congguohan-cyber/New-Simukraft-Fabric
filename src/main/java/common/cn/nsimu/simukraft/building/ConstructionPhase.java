package common.cn.nsimu.simukraft.building;

import net.minecraft.util.StringRepresentable;

public enum ConstructionPhase implements StringRepresentable {
    QUEUED("queued"),
    WORKING("working"),
    RESTING("resting"),
    MATERIALS("materials"),
    FUNDS("funds"),
    BLOCKED("blocked"),
    ROUTE("route"),
    ROUTE_BLOCKED("route_blocked"),
    BLUEPRINT("blueprint"),
    SPECIAL_DATA("special_data"),
    FINISHING("finishing"),
    DECORATIONS_BLOCKED("decorations_blocked"),
    COMPLETE("complete");

    private final String name;

    ConstructionPhase(String name) {
        this.name = name;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    public static final com.mojang.serialization.Codec<ConstructionPhase> CODEC =
            StringRepresentable.fromEnum(ConstructionPhase::values);
}
