package common.cn.nsimu.simukraft.city;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.ChunkPos;

/** District membership references city members by UUID. Player names and land ownership stay in CityData. */
public final class DistrictData {
    private final UUID id;
    private String name;
    private final Set<Long> chunks = new LinkedHashSet<>();
    private final Set<BlockPos> cores = new LinkedHashSet<>();
    private final Map<UUID,DistrictRole> roles = new LinkedHashMap<>();

    DistrictData(UUID id, String name) {
        this.id = id;
        this.name = name;
    }

    public UUID id() { return id; }
    public String name() { return name; }
    public List<Long> chunks() { return List.copyOf(chunks); }
    public List<BlockPos> cores() { return List.copyOf(cores); }
    public BlockPos core() { return cores.isEmpty() ? null : cores.iterator().next(); }
    public boolean isCore(BlockPos pos) { return cores.contains(pos); }
    public DistrictRole role(UUID player) { return roles.get(player); }
    public UUID mayor() {
        return roles.entrySet().stream().filter(e -> e.getValue() == DistrictRole.MAYOR)
                .map(Map.Entry::getKey).findFirst().orElse(null);
    }

    boolean contains(long chunk) { return chunks.contains(chunk); }
    boolean hasCoreIn(long chunk) { return cores.stream().anyMatch(p -> ChunkPos.pack(p) == chunk); }
    void add(long chunk) { chunks.add(chunk); }
    void remove(long chunk) { chunks.remove(chunk); }
    void rename(String name) { this.name = name; }
    boolean bind(BlockPos pos) { return cores.add(pos.immutable()); }
    boolean unbind(BlockPos pos) { return cores.remove(pos); }

    void appoint(UUID target, DistrictRole role) {
        if (role == DistrictRole.MAYOR) {
            roles.replaceAll((id, old) -> old == DistrictRole.MAYOR ? DistrictRole.RESIDENT : old);
        }
        if (role == null) roles.remove(target);
        else roles.put(target, role);
    }

    void removeMember(CityData city, UUID target) {
        if (roles.remove(target) == DistrictRole.MAYOR) {
            city.members().stream().filter(m -> m.permissionLevel() == CityPermissionLevel.MAYOR).findFirst()
                    .ifPresent(m -> appoint(m.playerId(), DistrictRole.MAYOR));
        }
    }

    CompoundTag save() {
        var tag = new CompoundTag();
        tag.store("DistrictId", UUIDUtil.CODEC, id);
        tag.putString("Name", name);
        tag.putLongArray("Chunks", chunks.stream().mapToLong(Long::longValue).toArray());
        tag.putLongArray("Cores", cores.stream().mapToLong(BlockPos::asLong).toArray());
        var members = new ListTag();
        roles.forEach((player, role) -> {
            var row = new CompoundTag();
            row.store("PlayerId", UUIDUtil.CODEC, player);
            row.putString("Role", role.name());
            members.add(row);
        });
        tag.put("Members", members);
        return tag;
    }

    static DistrictData read(CityData city, CompoundTag tag) {
        var id = tag.read("DistrictId", UUIDUtil.CODEC).orElse(null);
        var name = DistrictService.normalize(tag.getStringOr("Name", ""));
        if (id == null || !CityLedger.validName(name)
                || city.districts().stream().anyMatch(d -> d.name.equalsIgnoreCase(name))) return null;
        var district = new DistrictData(id, name);
        for (long key : tag.getLongArray("Chunks").orElse(new long[0])) {
            if (CityTerritory.owns(city, ChunkPos.getX(key), ChunkPos.getZ(key)) && city.districtAt(key) == null)
                district.add(key);
        }
        for (long key : tag.getLongArray("Cores").orElse(new long[0])) {
            var pos = BlockPos.of(key);
            if (!pos.equals(city.cityCorePos()) && district.contains(ChunkPos.pack(pos))) district.bind(pos);
        }
        for (var entry : tag.getListOrEmpty("Members")) {
            if (!(entry instanceof CompoundTag row)) continue;
            var player = row.read("PlayerId", UUIDUtil.CODEC).orElse(null);
            if (player == null || city.member(player).isEmpty() || district.role(player) != null) continue;
            for (var role : DistrictRole.values()) {
                if (role.name().equals(row.getStringOr("Role", ""))
                        && (role != DistrictRole.MAYOR || district.mayor() == null)) district.appoint(player, role);
            }
        }
        if (district.mayor() == null) {
            city.members().stream().filter(m -> m.permissionLevel() == CityPermissionLevel.MAYOR).findFirst()
                    .ifPresent(m -> district.appoint(m.playerId(), DistrictRole.MAYOR));
        }
        return district;
    }
}
