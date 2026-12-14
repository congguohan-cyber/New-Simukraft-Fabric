package common.cn.nsimu.simukraft.city;

import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

/** Server-thread mutations. Each operation rechecks authority against the live city. */
public final class DistrictService {
    private final CityLedger ledger;
    private final CityData city;
    private final UUID actor;

    public DistrictService(CityLedger ledger, CityData city, UUID actor) {
        this.ledger = ledger;
        this.city = city;
        this.actor = actor;
    }

    static String normalize(String input) {
        var name = input == null ? "" : input.strip();
        return name.endsWith("区") ? name : name + "区";
    }

    private boolean active() {
        return ledger.at(city.dimensionId(), city.cityCorePos()) == city
                && city.hasPermission(actor, CityPermissionLevel.CITIZEN);
    }

    private boolean mayor() { return active() && city.hasPermission(actor, CityPermissionLevel.MAYOR); }
    private boolean valid(DistrictData district) {
        return district != null && city.district(district.id()) == district && active();
    }

    private boolean available(String name, DistrictData except) {
        return CityLedger.validName(name) && city.districts().stream()
                .noneMatch(d -> d != except && d.name().equalsIgnoreCase(name));
    }

    public DistrictData create(String input, CityClaimService.Selection selection) {
        var name = normalize(input);
        if (!mayor() || !available(name, null) || !validLand(selection)) return null;
        if (selection.chunks().stream().anyMatch(c -> city.districtAt(c.pack()) != null)) return null;
        var district = new DistrictData(UUID.randomUUID(), name);
        district.appoint(actor, DistrictRole.MAYOR);
        for (var chunk : selection.chunks()) district.add(chunk.pack());
        city.addDistrict(district);
        ledger.markTerritoryChanged();
        return district;
    }

    private boolean validLand(CityClaimService.Selection selection) {
        return !selection.truncated() && !selection.chunks().isEmpty() && selection.chunks().stream()
                .allMatch(c -> ledger.canConstructInOwnedChunk(city, c.x(), c.z()));
    }

    /** Only detach from the selected district. Never silently take another district's land. */
    public boolean resize(DistrictData district, CityClaimService.Selection selection, boolean add) {
        if (!valid(district) || !mayor() || !validLand(selection)) return false;
        for (var chunk : selection.chunks()) {
            var owner = city.districtAt(chunk.pack());
            if (add ? owner != null : owner != district || district.hasCoreIn(chunk.pack())) return false;
        }
        for (var chunk : selection.chunks()) {
            if (add) district.add(chunk.pack());
            else district.remove(chunk.pack());
        }
        ledger.markTerritoryChanged();
        return true;
    }

    public boolean rename(DistrictData district, String input) {
        String name = normalize(input);
        if (!valid(district) || !mayor() || !available(name, district)) return false;
        district.rename(name);
        ledger.markTerritoryChanged();
        return true;
    }

    public boolean delete(DistrictData district, String confirmation) {
        if (!valid(district) || !mayor() || !district.name().equals(confirmation)) return false;
        city.removeDistrict(district);
        ledger.markTerritoryChanged();
        return true;
    }

    public boolean bind(DistrictData district, BlockPos pos) {
        if (!valid(district) || city.cityCorePos().equals(pos) || city.districtAt(pos) != district
                || !ledger.canConstructInOwnedChunk(city, pos.getX() >> 4, pos.getZ() >> 4)) return false;
        var role = district.role(actor);
        if (!mayor() && (role == null || !role.canBuild())) return false;
        if (!district.bind(pos)) return false;
        ledger.markTerritoryChanged();
        return true;
    }

    public boolean unbind(DistrictData district, BlockPos pos) {
        if (!valid(district) || (!mayor() && district.role(actor) != DistrictRole.MAYOR)
                || !district.unbind(pos)) return false;
        ledger.markTerritoryChanged();
        return true;
    }

    public boolean role(DistrictData district, UUID target, DistrictRole role) {
        if (!valid(district) || city.member(target).isEmpty() || district.role(target) == role
                || district.role(target) == DistrictRole.MAYOR) return false;
        if (!mayor() && (district.role(actor) != DistrictRole.MAYOR || role == DistrictRole.MAYOR)) return false;
        district.appoint(target, role);
        ledger.setDirty();
        return true;
    }

    public boolean join(UUID target, String playerName) {
        if (!mayor() || ledger.memberCity(target) != null) return false;
        city.addOrUpdateMember(target, playerName, CityPermissionLevel.CITIZEN);
        ledger.setDirty();
        return true;
    }

    public boolean member(UUID target, CityPermissionLevel role) {
        if (!active() || (!mayor() && (role != null || !actor.equals(target)))) return false;
        var member = city.member(target).orElse(null);
        if (member == null || member.permissionLevel() == CityPermissionLevel.MAYOR
                || member.permissionLevel() == role) return false;
        boolean changed;
        if (role == null) changed = city.removeMember(target);
        else if (role == CityPermissionLevel.MAYOR) changed = city.transferMayor(actor, target, member.playerName());
        else changed = city.setPermission(target, role);
        if (changed) ledger.setDirty();
        return changed;
    }

    public boolean canBuild(BlockPos pos, Predicate<BlockPos> liveCore) {
        if (!active() || !ledger.canConstructInOwnedChunk(city, pos.getX() >> 4, pos.getZ() >> 4)) return false;
        if (city.hasPermission(actor, CityPermissionLevel.OFFICIAL)) return true;
        var district = city.districtAt(pos);
        if (district == null || district.role(actor) == null || !district.role(actor).canBuild()) return false;
        return district.cores().stream().anyMatch(liveCore);
    }
}
