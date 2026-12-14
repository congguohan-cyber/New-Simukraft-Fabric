package common.cn.nsimu.simukraft.city;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

public final class CityClaimService {
    private static final int MAIN_PRICE_CENTS = 1_000;
    private static final int ENCLAVE_PRICE_CENTS = 5_000;
    private static final int MAX_BATCH_CHUNKS = 256;

    private CityClaimService() {}

    public static Quote quote(ServerPlayer player, CityData city, int x, int z) {
        var level = player.level();
        var chunk = new ChunkPos(x, z);
        if (city == null || !city.dimensionId().equals(level.dimension().identifier().toString())
                || !city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) return Quote.of(Status.NO_PERMISSION);
        if (!chunk.isValid() || !level.getWorldBorder().isWithinBounds(chunk)) return Quote.of(Status.OUTSIDE_WORLD);
        if (CityLedger.get(level).isClaimed(city.dimensionId(), x, z)) return Quote.of(Status.ALREADY_CLAIMED);
        var definition = CityLevelDefinitionLoader.INSTANCE.definition(city.cityLevel());
        int chunkLimit = definition == null ? CityLevelDefinition.UNLIMITED : definition.unlockedChunks();
        if (chunkLimit >= 0 && city.claimedChunkCount() >= chunkLimit) {
            return new Quote(Status.CHUNK_LIMIT, 0, chunkLimit);
        }
        int enclaveLimit = definition == null ? CityLevelDefinition.DEFAULT_UNLOCKED_ENCLAVES : definition.unlockedEnclaves();
        long target = chunk.pack();
        var remaining = CityTerritory.claimed(city);
        var mainland = CityTerritory.takeConnected(remaining, ChunkPos.pack(city.cityCorePos()));
        if (CityTerritory.isAdjacent(mainland, target)) return new Quote(Status.AVAILABLE, MAIN_PRICE_CENTS, 0);
        if (enclaveLimit >= 0 && !CityTerritory.isAdjacent(remaining, target)
                && CityTerritory.countComponents(remaining) >= enclaveLimit) {
            return new Quote(Status.ENCLAVE_LIMIT, 0, enclaveLimit);
        }
        return new Quote(Status.AVAILABLE, ENCLAVE_PRICE_CENTS, 0);
    }

    public static Quote buy(ServerPlayer player, CityData city, int x, int z, int quotedCents) {
        var quote = quote(player, city, x, z);
        if (quote.status() != Status.AVAILABLE) return quote;
        if (quote.priceCents() != quotedCents) return Quote.of(Status.PRICE_CHANGED);
        return purchase(player, city, ChunkPos.pack(x, z), quote);
    }

    private static Quote purchase(ServerPlayer player, CityData city, long chunk, Quote quote) {
        if (!city.purchaseChunk(chunk, quote.priceCents() / 100.0,
                player.getUUID(), player.getName().getString())) {
            return new Quote(Status.NOT_ENOUGH_FUNDS, quote.priceCents(), 0);
        }
        CityLedger.get(player.level()).markTerritoryChanged();
        return new Quote(Status.PURCHASED, quote.priceCents(), 0);
    }

    public static ReleaseStatus checkRelease(ServerPlayer player, CityData city, int x, int z) {
        if (city == null || !city.dimensionId().equals(player.level().dimension().identifier().toString())
                || !city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) return ReleaseStatus.NO_PERMISSION;
        long chunk = ChunkPos.pack(x, z);
        var district = city.districtAt(chunk);
        if (ChunkPos.pack(city.cityCorePos()) == chunk || (district != null && district.hasCoreIn(chunk)))
            return ReleaseStatus.CORE_PROTECTED;
        return CityTerritory.owns(city, x, z) ? ReleaseStatus.AVAILABLE : ReleaseStatus.NOT_OWNED;
    }

    public static ReleaseStatus release(ServerPlayer player, CityData city, int x, int z) {
        var status = checkRelease(player, city, x, z);
        if (status != ReleaseStatus.AVAILABLE) return status;
        if (!city.releaseChunk(ChunkPos.pack(x, z))) return ReleaseStatus.NOT_OWNED;
        CityLedger.get(player.level()).markTerritoryChanged();
        return ReleaseStatus.RELEASED;
    }

    public static Selection selection(int startX, int startZ, int endX, int endZ) {
        if (!ChunkPos.isValid(startX, startZ) || !ChunkPos.isValid(endX, endZ)) {
            return new Selection(List.of(), false);
        }
        int minX = Math.min(startX, endX);
        int minZ = Math.min(startZ, endZ);
        int maxX = Math.max(startX, endX);
        int maxZ = Math.max(startZ, endZ);
        long count = (maxX - (long) minX + 1) * (maxZ - (long) minZ + 1);
        var chunks = new ArrayList<ChunkPos>((int) Math.min(count, MAX_BATCH_CHUNKS));
        for (int x = minX; x <= maxX && chunks.size() < MAX_BATCH_CHUNKS; x++) {
            for (int z = minZ; z <= maxZ && chunks.size() < MAX_BATCH_CHUNKS; z++) {
                chunks.add(new ChunkPos(x, z));
            }
        }
        return new Selection(chunks, count > MAX_BATCH_CHUNKS);
    }

    public static BatchPurchase buyBatch(ServerPlayer player, CityData city, Selection selection) {
        int purchased = 0;
        int priceCents = 0;
        Quote firstFailure = null;
        for (var chunk : selection.chunks()) {
            // Earlier purchases are part of the territory when the next chunk is priced.
            var result = quote(player, city, chunk.x(), chunk.z());
            if (result.status() == Status.AVAILABLE) result = purchase(player, city, chunk.pack(), result);
            if (result.status() == Status.PURCHASED) {
                purchased++;
                priceCents += result.priceCents();
            } else if (firstFailure == null) {
                firstFailure = result;
            }
        }
        return new BatchPurchase(purchased, selection.chunks().size() - purchased, priceCents, firstFailure);
    }

    public static BatchRelease releaseBatch(ServerPlayer player, CityData city, Selection selection) {
        int released = 0;
        ReleaseStatus firstFailure = null;
        for (var chunk : selection.chunks()) {
            var status = release(player, city, chunk.x(), chunk.z());
            if (status == ReleaseStatus.RELEASED) {
                released++;
            } else if (firstFailure == null) {
                firstFailure = status;
            }
        }
        return new BatchRelease(released, selection.chunks().size() - released, firstFailure);
    }

    public record Selection(List<ChunkPos> chunks, boolean truncated) {
        public Selection {
            chunks = List.copyOf(chunks);
            if (chunks.size() > MAX_BATCH_CHUNKS) throw new IllegalArgumentException("Too many chunks in selection");
        }
    }

    public record BatchPurchase(int purchased, int failed, int priceCents, Quote firstFailure) {}

    public record BatchRelease(int released, int skipped, ReleaseStatus firstFailure) {}

    public enum ReleaseStatus {
        AVAILABLE, RELEASED, NO_PERMISSION, CORE_PROTECTED, NOT_OWNED
    }

    public enum Status {
        AVAILABLE, PURCHASED, NO_PERMISSION, OUTSIDE_WORLD, ALREADY_CLAIMED,
        CHUNK_LIMIT, ENCLAVE_LIMIT, PRICE_CHANGED, NOT_ENOUGH_FUNDS
    }

    public record Quote(Status status, int priceCents, int limit) {
        static Quote of(Status status) {
            return new Quote(status, 0, 0);
        }
    }
}
