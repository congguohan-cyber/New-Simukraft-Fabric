package common.cn.nsimu.simukraft.city;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;

import java.util.Objects;
import java.util.UUID;


public final class CityMemberData {
    private final UUID playerId;
    private String playerName;
    private CityPermissionLevel permissionLevel;

    public CityMemberData(UUID playerId, String playerName, CityPermissionLevel permissionLevel) {
        this.playerId = Objects.requireNonNull(playerId, "playerId");
        this.playerName = playerName != null ? playerName : "";
        this.permissionLevel = permissionLevel != null ? permissionLevel : CityPermissionLevel.CITIZEN;
    }

    public static CityMemberData fromTag(CompoundTag tag) {
        return new CityMemberData(
                tag.read("PlayerId", UUIDUtil.CODEC)
                        .orElseThrow(() -> new IllegalArgumentException("Missing or invalid PlayerId")),
                tag.getStringOr("PlayerName", ""),
                CityPermissionLevel.fromName(tag.getStringOr("PermissionLevel", ""))
        );
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.store("PlayerId", UUIDUtil.CODEC, playerId);
        tag.putString("PlayerName", playerName);
        tag.putString("PermissionLevel", permissionLevel.name());
        return tag;
    }

    public UUID playerId() {
        return playerId;
    }

    public String playerName() {
        return playerName;
    }

    public void setPlayerName(String playerName) {
        this.playerName = playerName != null ? playerName : "";
    }

    public CityPermissionLevel permissionLevel() {
        return permissionLevel;
    }

    public void setPermissionLevel(CityPermissionLevel permissionLevel) {
        this.permissionLevel = permissionLevel != null ? permissionLevel : CityPermissionLevel.CITIZEN;
    }
}
