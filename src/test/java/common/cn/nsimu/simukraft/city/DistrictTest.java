package common.cn.nsimu.simukraft.city;

import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.SavedDataStorage;

/** Invoked by CityLedgerTest with Minecraft bootstrapped and assertions enabled. */
final class DistrictTest {
    private static CityClaimService.Selection one(BlockPos pos) {
        var chunk = ChunkPos.containing(pos);
        return CityClaimService.selection(chunk.x(), chunk.z(), chunk.x(), chunk.z());
    }

    static void verify(Path scratch, HolderLookup.Provider registries) throws Exception {
        String dimension = "minecraft:overworld";
        UUID mayor = UUID.randomUUID(), citizen = UUID.randomUUID(), guest = UUID.randomUUID();
        UUID neighbor = UUID.randomUUID(), outsider = UUID.randomUUID();
        var core = new BlockPos(-31, 74, 33);
        var east = core.east(16);
        var west = core.west(16);
        var north = core.north(16);
        UUID id;

        try (var disk = new SavedDataStorage(scratch, DataFixers.getDataFixer(), registries)) {
            var ledger = disk.computeIfAbsent(CityLedger.TYPE);
            var city = ledger.interact(mayor, "Mayor", dimension, core).city();
            var other = ledger.interact(neighbor, "Neighbor", dimension, core.east(96)).city();
            var service = new DistrictService(ledger, city, mayor);
            var resident = new DistrictService(ledger, city, citizen);
            var officer = new DistrictService(ledger, city, guest);
            var foreign = new DistrictService(ledger, other, neighbor);
            assert CityData.fromTag(city.toTag()).districts().isEmpty();
            assert service.join(citizen, "Head");
            assert service.join(guest, "Officer");
            assert !service.join(neighbor, "Neighbor") && !foreign.join(citizen, "Head");
            assert ledger.interact(citizen, "Head", dimension, core.west(144)).status() == CityLedger.Status.ALREADY_FOUNDED;
            assert resident.create("East", one(east)) == null;
            assert service.create("", one(east)) == null;
            assert service.create("A!", one(east)) == null;
            assert service.create("Over", one(other.cityCorePos())) == null;
            assert service.create("Big", CityClaimService.selection(-20,-20,20,20)) == null;
            var district = service.create(" East ", one(east));
            var second = service.create("西区", one(west));
            assert district != null && second != null && district.name().equals("East区");
            id = district.id();
            assert service.create("EAST区", one(core)) == null;
            assert service.create("Overlap", one(east)) == null;
            assert !service.rename(district, "西") && service.rename(district, "河 岸");
            assert service.resize(district, one(core), true);
            assert !service.bind(district, core);
            assert service.resize(district, one(core), false);
            assert city.districtAt(core) == null && city.districtAt(west) == second;
            var middleToEast = CityClaimService.selection(core.getX() >> 4, core.getZ() >> 4,
                    east.getX() >> 4, east.getZ() >> 4);
            assert !service.resize(second, middleToEast, true) && city.districtAt(core) == null;
            assert !foreign.delete(district, district.name()) && !foreign.bind(district, east);
            assert !service.role(district, outsider, DistrictRole.OFFICIAL);
            assert !service.role(district, mayor, DistrictRole.RESIDENT);
            assert service.role(district, citizen, DistrictRole.MAYOR);
            assert district.role(mayor) == DistrictRole.RESIDENT && citizen.equals(district.mayor());
            assert !resident.role(district, guest, DistrictRole.MAYOR);
            assert !resident.role(district, citizen, null);
            assert resident.role(district, guest, DistrictRole.RESIDENT);
            assert !officer.bind(district, east);
            assert resident.role(district, guest, DistrictRole.OFFICIAL);
            assert !officer.role(district, mayor, DistrictRole.OFFICIAL);
            assert !officer.canBuild(east, pos -> true);
            assert !officer.bind(district, west) && officer.bind(district, east);
            assert !officer.unbind(district, east);
            assert ledger.isBound(dimension, east) && !ledger.isBound("minecraft:the_end", east);
            assert !service.resize(district, one(east), false) && !city.releaseChunk(ChunkPos.pack(east));
            assert !officer.canBuild(east, pos -> false) && officer.canBuild(east, east::equals);
            assert !officer.canBuild(west, pos -> true) && !officer.canBuild(core, pos -> true);
            assert !officer.canBuild(other.cityCorePos(), pos -> true);
            assert service.member(guest, CityPermissionLevel.OFFICIAL);
            assert officer.canBuild(west, pos -> false) && !officer.canBuild(other.cityCorePos(), pos -> true);
            assert !officer.resize(district, one(core), true);
            assert service.member(guest, CityPermissionLevel.CITIZEN);
            assert !officer.canBuild(west, pos -> true);
            assert resident.role(district, guest, DistrictRole.RESIDENT);
            assert !officer.canBuild(east, pos -> true);
            assert resident.role(district, guest, DistrictRole.OFFICIAL);
            assert service.resize(district, one(north), true) && city.releaseChunk(ChunkPos.pack(north));
            assert city.districtAt(north) == null;
            assert city.purchaseChunk(ChunkPos.pack(north), 1, mayor, "Mayor") && city.districtAt(north) == null;
            assert service.bind(district, east.above());
            disk.saveAndJoin();
        }

        try (var disk = new SavedDataStorage(scratch, DataFixers.getDataFixer(), registries)) {
            var ledger = disk.computeIfAbsent(CityLedger.TYPE);
            var city = ledger.memberCity(guest);
            var district = city.district(id);
            var service = new DistrictService(ledger, city, mayor);
            var officer = new DistrictService(ledger, city, guest);
            assert city.districtAt(east) == district && district.name().equals("河 岸区");
            assert district.cores().size() == 2 && district.role(guest) == DistrictRole.OFFICIAL;
            assert citizen.equals(district.mayor()) && officer.canBuild(east, east::equals);
            assert service.unbind(district, east) && !officer.canBuild(east, east::equals);
            assert officer.canBuild(east, pos -> pos.equals(east.above()));
            assert service.member(citizen, null);
            assert mayor.equals(district.mayor()) && district.role(citizen) == null;
            assert officer.member(guest, null) && !officer.canBuild(east, pos -> true);
            assert service.join(guest, "Officer") && district.role(guest) == null;
            assert !service.delete(district, "wrong");
            assert service.delete(district, district.name());
            assert !ledger.isBound(dimension,east.above()) && ledger.isBound(dimension, core);
            assert !service.bind(district, east) && city.districtAt(west) != null;
            assert !service.member(mayor, null);
            assert service.member(guest, CityPermissionLevel.MAYOR);
            assert ledger.ownedBy(guest) == city && ledger.ownedBy(mayor) == null;
            assert !service.member(guest, null) && !service.join(outsider, "Unauthorized");
        }
        System.out.println("District tests passed: land, roles, core activation, revocation and disk reload");
    }
}
