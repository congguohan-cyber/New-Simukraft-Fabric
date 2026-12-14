package common.cn.nsimu.simukraft.city;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.world.level.ChunkPos;

final class CityTerritory {
    static final int STARTER_COUNT = 9;

    private CityTerritory() {}

    static boolean isStarter(CityData city, int x, int z) {
        var center = ChunkPos.containing(city.cityCorePos());
        return Math.abs((long) x - center.x()) <= 1 && Math.abs((long) z - center.z()) <= 1;
    }

    static boolean owns(CityData city, int x, int z) {
        long key = ChunkPos.pack(x, z);
        return isStarter(city, x, z) ? !city.hasReleasedStarterChunk(key) : city.hasPurchasedChunk(key);
    }

    static Set<Long> claimed(CityData city) {
        var chunks = new HashSet<>(city.purchasedChunks());
        ChunkPos.rangeClosed(ChunkPos.containing(city.cityCorePos()), 1).map(ChunkPos::pack)
                .filter(chunk -> !city.hasReleasedStarterChunk(chunk)).forEach(chunks::add);
        return chunks;
    }

    static boolean isAdjacent(Set<Long> chunks, long target) {
        for (long neighbor : neighbors(target)) {
            if (chunks.contains(neighbor)) return true;
        }
        return false;
    }

    static Set<Long> takeConnected(Set<Long> remaining, long start) {
        var connected = new HashSet<Long>();
        if (!remaining.remove(start)) return connected;
        var queue = new ArrayDeque<Long>();
        queue.add(start);
        while (!queue.isEmpty()) {
            long chunk = queue.removeFirst();
            connected.add(chunk);
            for (long neighbor : neighbors(chunk)) {
                if (remaining.remove(neighbor)) queue.addLast(neighbor);
            }
        }
        return connected;
    }

    static int countComponents(Set<Long> remaining) {
        int count = 0;
        while (!remaining.isEmpty()) {
            takeConnected(remaining, remaining.iterator().next());
            count++;
        }
        return count;
    }

    private static long[] neighbors(long chunk) {
        int x = ChunkPos.getX(chunk);
        int z = ChunkPos.getZ(chunk);
        return new long[] {ChunkPos.pack(x + 1, z), ChunkPos.pack(x - 1, z),
                ChunkPos.pack(x, z + 1), ChunkPos.pack(x, z - 1)};
    }
}
