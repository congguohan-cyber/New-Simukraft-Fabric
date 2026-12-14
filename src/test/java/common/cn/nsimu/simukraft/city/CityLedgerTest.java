package common.cn.nsimu.simukraft.city;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Util;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.SavedDataStorage;

public final class CityLedgerTest {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            verify(Files.createTempDirectory(Path.of(args[0]), "city-ledger-"));
        } finally {
            Util.shutdownExecutors();
        }
    }

    private static void verify(Path scratch) throws Exception {
        HolderLookup.Provider lookups = HolderLookup.Provider.create(Stream.empty());
        UUID mayor = UUID.fromString("6be8912e-01b4-4180-a4c6-76a257440528");
        UUID visitor = UUID.fromString("adacbb22-eb74-4c09-a798-848ff2f26e22");
        BlockPos core = new BlockPos(-120, 64, 234);
        String dimension = "minecraft:overworld";
        var center = ChunkPos.containing(core);
        var adjacent = new ChunkPos(center.x() + 2, center.z());
        UUID originalId;
        var reversed = CityClaimService.selection(2, 1, 1, 0);
        assert reversed.chunks().equals(List.of(new ChunkPos(1, 0), new ChunkPos(1, 1),
                new ChunkPos(2, 0), new ChunkPos(2, 1))) : "Batch selection order differs from the original map";
        var truncated = CityClaimService.selection(0, 300, 0, 0);
        assert truncated.truncated() && truncated.chunks().size() == 256
                && truncated.chunks().getLast().equals(new ChunkPos(0, 255)) : "Original batch limit changed";

        try (SavedDataStorage disk = new SavedDataStorage(scratch, DataFixers.getDataFixer(), lookups)) {
            CityLedger ledger = disk.computeIfAbsent(CityLedger.TYPE);
            var founded = ledger.interact(mayor, "Mayor", dimension, core);
            assert founded.status() == CityLedger.Status.FOUNDED;
            originalId = founded.city().cityId();
            assert ledger.isBound(dimension, core);
            assert !ledger.isBound("minecraft:the_nether", core);
            assert ledger.interact(mayor, "Mayor", dimension, core).status() == CityLedger.Status.OWNER;
            assert ledger.interact(visitor, "Visitor", dimension, core).status() == CityLedger.Status.VISITOR;
            assert ledger.interact(visitor, "Visitor", dimension, core.east()).status() != CityLedger.Status.FOUNDED
                    : "A second city's starter area must not overlap the first city";
            assert ledger.renameCity(founded.city(), visitor, "山谷城") == CityLedger.RenameStatus.NO_PERMISSION;
            assert ledger.renameCity(founded.city(), mayor, "A") == CityLedger.RenameStatus.INVALID_NAME;
            assert ledger.renameCity(founded.city(), mayor, " 山谷城 ") == CityLedger.RenameStatus.RENAMED;
            assert ledger.renameCity(founded.city(), mayor, "山谷城") == CityLedger.RenameStatus.UNCHANGED;
            var secondCity = ledger.interact(visitor, "Visitor", dimension, core.east(96)).city();
            assert secondCity != null;
            assert ledger.renameCity(secondCity, visitor, "山谷城") == CityLedger.RenameStatus.DUPLICATE_NAME;
            assert ledger.renameCity(secondCity, visitor, "Forest Town") == CityLedger.RenameStatus.RENAMED;
            assert ledger.renameCity(founded.city(), mayor, "FOREST TOWN") == CityLedger.RenameStatus.DUPLICATE_NAME;
            assert ledger.interact(mayor, "Mayor", dimension, core.east()).status() == CityLedger.Status.ALREADY_FOUNDED;
            assert founded.city().claimedChunkCount() == 9;
            var savedRelease = founded.city().toTag();
            var edge = new ChunkPos(center.x() + 1, center.z());
            savedRelease.putLongArray("ReleasedStarterChunks", new long[] {edge.pack(), center.pack()});
            var released = CityData.fromTag(savedRelease);
            assert !CityTerritory.owns(released, edge.x(), edge.z()) : "Released starting edge was restored on load";
            assert CityTerritory.owns(released, center.x(), center.z()) : "The core chunk cannot be released";
            assert released.claimedChunkCount() == 8;
            assert !ledger.canConstructInOwnedChunk(founded.city(), adjacent.x(), adjacent.z());
            var main = CityTerritory.claimed(founded.city());
            assert CityTerritory.isAdjacent(main, adjacent.pack());
            assert !CityTerritory.isAdjacent(main, ChunkPos.pack(center.x() + 2, center.z() + 2));
            assert founded.city().purchaseChunk(adjacent.pack(), 10, mayor, "Mayor");
            assert !founded.city().purchaseChunk(adjacent.pack(), 10, mayor, "Mayor");
            assert ledger.canConstructInOwnedChunk(founded.city(), adjacent.x(), adjacent.z());
            assert !ledger.isClaimed("minecraft:the_nether", adjacent.x(), adjacent.z());
            ledger.setDirty();
            disk.saveAndJoin();
        }
        assert Files.isRegularFile(scratch.resolve("simukraft/cities.dat")) : "Minecraft did not write the city data file";

        try (SavedDataStorage disk = new SavedDataStorage(scratch, DataFixers.getDataFixer(), lookups)) {
            CityLedger restored = disk.computeIfAbsent(CityLedger.TYPE);
            var current = restored.interact(mayor, "Mayor", dimension, core);
            assert current.status() == CityLedger.Status.OWNER;
            assert current.city().cityId().equals(originalId);
            assert current.city().cityCorePos().equals(core);
            assert current.city().cityName().equals("山谷城");
            assert current.city().funds() == 10.0D;
            assert current.city().claimedChunkCount() == 10;
            assert restored.canConstructInOwnedChunk(current.city(), adjacent.x(), adjacent.z());
            assert current.city().financeTransactions().stream().filter(entry -> entry.reason().equals("claim_chunk")).count() == 1;
            assert current.city().hasPermission(mayor, CityPermissionLevel.MAYOR);
        }

        DistrictTest.verify(Files.createTempDirectory(scratch, "districts-"), lookups);
        System.out.println("City ledger passed on Minecraft's SavedDataStorage, including a second open from disk");
    }
}
