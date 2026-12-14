package common.cn.nsimu.simukraft.advancement;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

public enum CityStory {
    FIRST_DREAM("first_dream", "first_join"),
    TALKING_LIGHT("talking_light", "use_light"),
    HIRED("someone_arrived", "hired"),
    MOVED_IN("moved_in", "moved_in"),
    CHILD("child", "born"),
    SHOP("open_shop", "commercial"),
    FACTORY("factory", "industrial"),
    DELIVERY("delivery", "delivered"),
    BUILT("building_done", "completed"),
    UPGRADED("city_grew", "upgraded");

    private final Identifier id;
    private final String criterion;

    CityStory(String path, String criterion) {
        this.id = Identifier.fromNamespaceAndPath("simukraft", "story/" + path);
        this.criterion = criterion;
    }

    public void grant(ServerPlayer player) {
        var advancement = player.level().getServer().getAdvancements().get(id);
        if (advancement != null) player.getAdvancements().award(advancement, criterion);
    }

    public void grantToMembers(ServerLevel level, CityData city) {
        for (var player : level.getServer().getPlayerList().getPlayers()) {
            if (city.hasPermission(player.getUUID(), CityPermissionLevel.CITIZEN)) grant(player);
        }
    }
}
