package common.cn.nsimu.simukraft.fabric;

import com.mojang.logging.LogUtils;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.LevelResource;

/** Only samples chunks delivered to this client. No chunk tickets or access to region files. */
final class CityTerritoryTerrain {
    static final int AXIS = 4;
    static final int SAMPLES = AXIS * AXIS;
    static final int LIMIT = 8192;
    private static final int FORMAT = 0x534B0104;
    private static final int TRANSPARENT_SCAN_DEPTH = 8;
    private static final Map<Long, Tile> tiles = new LinkedHashMap<>(256, 0.75f, true);
    private static Path file;
    private static ClientLevel world;
    private static boolean dirty;
    private static CompletableFuture<Void> saves = CompletableFuture.completedFuture(null);
    private static final Map<Path,Map<Long,Tile>> pending = new java.util.concurrent.ConcurrentHashMap<>();

    private CityTerritoryTerrain() {}

    static void register() {
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            bind(level);
            sample(chunk);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            clear();
            saves.join();
        });
    }

    private static void bind(ClientLevel level) {
        if (world == level) return;
        clear();
        world = level;
        var client = Minecraft.getInstance();
        var local = client.getSingleplayerServer();
        var remote = client.getCurrentServer();
        String server = local != null ? "sp:" + local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                : remote != null ? "mp:" + remote.ip : "";
        if (server.isEmpty()) return;
        file = cachePath(client.gameDirectory.toPath(), server, level.dimension().identifier().toString());
        // Rejoining a world while its previous snapshot is still being written must not discard tiles.
        var latest = pending.get(file);
        if (latest != null) {
            tiles.putAll(latest);
            return;
        }
        if (Files.isRegularFile(file)) {
            try {
                tiles.putAll(read(file));
            } catch (IOException failure) {
                LogUtils.getLogger().warn("Simukraft could not load terrain cache", failure);
            }
        }
    }

    static Path cachePath(Path game, String server, String dimension) {
        var id = UUID.nameUUIDFromBytes((server + "\n" + dimension).getBytes(StandardCharsets.UTF_8));
        return game.resolve("simukraft").resolve("terrain").resolve(id + ".bin");
    }

    static void tick(ClientLevel level) {
        if (level == null) return;
        bind(level);
        if (dirty && level.getGameTime() % 1200 == 0 && saves.isDone()) flush();
    }

    private static void clear() {
        flush();
        tiles.clear();
        file = null;
        world = null;
    }

    private static void flush() {
        if (!dirty) return;
        dirty = false;
        if (file == null) return;
        var copy = new LinkedHashMap<>(tiles);
        Path target = file;
        pending.put(target, copy);
        saves = saves.thenRunAsync(() -> {
            try {
                write(target, copy);
            } catch (IOException failure) {
                LogUtils.getLogger().warn("Simukraft could not save terrain cache", failure);
            } finally {
                pending.computeIfPresent(target, (path, current) -> current == copy ? null : current);
            }
        });
    }

    static void write(Path target, Map<Long, Tile> data) throws IOException {
        Files.createDirectories(target.getParent());
        var temporary = target.resolveSibling(target.getFileName() + ".tmp");
        try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary)))) {
            out.writeInt(FORMAT);
            out.writeInt(data.size());
            for (var entry : data.entrySet()) {
                out.writeLong(entry.getKey());
                for (int i = 0; i < SAMPLES; i++) {
                    out.writeShort(entry.getValue().heights[i]);
                    out.writeInt(entry.getValue().colors[i]);
                }
            }
        }
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
    }

    static Map<Long, Tile> read(Path source) throws IOException {
        var result = new LinkedHashMap<Long, Tile>();
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(source)))) {
            if (in.readInt() != FORMAT) throw new IOException("Unknown terrain format");
            int size = in.readInt();
            if (size < 0 || size > LIMIT) throw new IOException("Invalid terrain count");
            for (int index = 0; index < size; index++) {
                long key = in.readLong();
                var tile = new Tile();
                for (int i = 0; i < SAMPLES; i++) {
                    tile.heights[i] = in.readShort();
                    tile.colors[i] = in.readInt();
                }
                result.put(key, tile);
            }
        }
        return result;
    }

    static Tile cached(ChunkPos pos) { return tiles.get(pos.pack()); }

    static Tile capture(ClientLevel level, ChunkPos pos) {
        bind(level);
        var chunk = level.getChunkSource().getChunk(pos.x(), pos.z(), ChunkStatus.FULL, false);
        return chunk == null ? cached(pos) : sample(chunk);
    }

    private static Tile sample(LevelChunk chunk) {
        var position = chunk.getPos();
        var probe = new BlockPos.MutableBlockPos();
        var tile = new Tile();
        for (int i = 0; i < SAMPLES; i++) {
            int x = position.getMinBlockX() + (i % AXIS) * 4 + 2;
            int z = position.getMinBlockZ() + (i / AXIS) * 4 + 2;
            int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
            tile.colors[i] = surfaceColor(chunk, probe.set(x, y, z));
            tile.heights[i] = (short) probe.getY();
        }
        var previous = cached(position);
        if (previous != null && Arrays.equals(previous.colors, tile.colors)
                && Arrays.equals(previous.heights, tile.heights)) return previous;
        tiles.put(position.pack(), tile);
        if (tiles.size() > LIMIT) tiles.remove(tiles.keySet().iterator().next());
        dirty = true;
        return tile;
    }

    static int surfaceColor(BlockGetter world, BlockPos.MutableBlockPos sample) {
        int lowestY = Math.max(world.getMinY(), sample.getY() - TRANSPARENT_SCAN_DEPTH + 1);
        for (int y = sample.getY(); y >= lowestY; y--) {
            sample.setY(y);
            var color = world.getBlockState(sample).getMapColor(world, sample);
            if (color != MapColor.NONE) return color.calculateARGBColor(MapColor.Brightness.NORMAL);
        }
        return 0;
    }

    static final class Tile {
        final short[] heights = new short[SAMPLES];
        final int[] colors = new int[SAMPLES];

        boolean hasColor() {
            for (int color : colors) if (color != 0) return true;
            return false;
        }
    }
}
