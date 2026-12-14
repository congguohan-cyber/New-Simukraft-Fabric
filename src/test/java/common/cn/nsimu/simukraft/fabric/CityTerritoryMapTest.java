package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.CommandDispatcher;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Util;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.MapColor;

public final class CityTerritoryMapTest {
    public static void main(String[] args) throws IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            verifyMapEntry();
            verifySnapshot();
            verifySurfaceColors();
            var scratch = args.length > 0 ? Path.of(args[0]) : Files.createTempDirectory("simukraft-map");
            verifyCache(scratch);
            verifyProjection();
            verifyMiniMap();
            verifyHud(scratch);
        } finally {
            Util.shutdownExecutors();
        }
    }

    private static void verifyCache(Path scratch) throws IOException {
        var path = CityTerritoryTerrain.cachePath(scratch, "local/A", "minecraft:overworld");
        assert !path.equals(CityTerritoryTerrain.cachePath(scratch, "local/B", "minecraft:overworld"));
        assert !path.equals(CityTerritoryTerrain.cachePath(scratch, "local/A", "minecraft:the_nether"));
        assert path.startsWith(scratch);
        var tile = new CityTerritoryTerrain.Tile();
        tile.colors[2] = 0xFF403020;
        tile.heights[2] = -44;
        long key = ChunkPos.pack(-9012, 80);
        CityTerritoryTerrain.write(path, Map.of(key, tile));
        var restored = CityTerritoryTerrain.read(path).get(key);
        assert Arrays.equals(restored.colors, tile.colors) && Arrays.equals(restored.heights, tile.heights);
        var contents = Files.readAllBytes(path);
        Files.write(path, Arrays.copyOf(contents, contents.length - 1));
        try {
            CityTerritoryTerrain.read(path);
            throw new AssertionError("Truncated terrain file accepted");
        } catch (IOException expected) {
            // Ignore the entire file. Never mix a partial terrain file into another world.
        }
    }

    private static void verifyProjection() {
        int side = CityTerritoryMap.SIDE;
        var snapshot = new CityTerritoryMap.Snapshot(BlockPos.ZERO, 0, 0, new byte[side * side]);
        var terrain = new CityTerritoryTerrain.Tile[side * side];
        int center = terrain.length / 2;
        terrain[center] = new CityTerritoryTerrain.Tile();
        Arrays.fill(terrain[center].colors, 0xFF22CC88);
        var mesh = new CityTerritoryMesh(360);
        mesh.render(snapshot, terrain, side, 0, false);
        assert mesh.owner[0] == 0 && mesh.owner[mesh.owner.length - 1] == side * side - 1;
        assert mesh.owner[180 * 360 + 180] == center;
        mesh.render(snapshot, terrain, 11, 0, false);
        assert mesh.owner[0] == side * 2 + 2 : "Zoom must crop the correct chunk coordinates";
        mesh.render(snapshot, terrain, 11, 0, true);
        assert mesh.owner[0] == -1 : "A blank corner cannot be selected";
        int[] flat = mesh.owner.clone();
        terrain[center].heights[0] = 25;
        mesh.render(snapshot, terrain, 11, 0, true);
        assert !Arrays.equals(flat, mesh.owner) : "Elevation must change the geometry and hit targets";
        int[] elevated = mesh.owner.clone();
        mesh.render(snapshot, terrain, 11, 1, true);
        assert !Arrays.equals(elevated, mesh.owner) : "Rotating must change which chunk a pixel picks";
        assert Arrays.stream(mesh.owner).anyMatch(id -> id == center);
    }

    private static void verifyMiniMap() {
        for (int span : new int[]{256, 1024}) {
            for (int pixel = 13; pixel <= 125; pixel++) {
                double world = CityRtsScreen.worldAt(pixel, 13, 112, -101, span);
                assert CityRtsScreen.pixelAt(world, 13, 112, -101, span) == pixel;
            }
            assert CityRtsScreen.worldAt(69, 13, 112, -101, span) == -101 * 16 + span / 2;
        }
    }

    private static void verifyHud(Path scratch) {
        assert CityHudOverlay.weekday(1) == 0 && CityHudOverlay.weekday(7) == 6 && CityHudOverlay.weekday(8) == 0;
        var layout = CityHudOverlay.Layout.DEFAULT.at(-7, 125).toggle(2).toggle(3);
        assert layout.x() == 0 && layout.y() == 100 && !layout.economy() && !layout.people();
        assert CityHudOverlay.Layout.pixel(layout.y(), 240, 43) + 43 <= 240;
        var path = scratch.resolve("hud-layout.properties");
        assert CityHudOverlay.save(path, layout);
        assert CityHudOverlay.load(path).equals(layout);
        var state = new CityHudNetwork.State(3, 100, "Harbor", "West", "Mayor", "5,000", 8,
                1, BlockPos.ZERO, "Work", List.of(new BlockPos(-2, 65, 3)));
        var visible = CityHudOverlay.fields(state, layout);
        assert visible.size() == 2 && visible.get(1).contains("Harbor") && visible.get(1).contains("West");
        assert CityHudOverlay.fields(state, CityHudOverlay.Layout.DEFAULT).size() == 5;
        var outside = new CityHudNetwork.State(9, 100, "", "", "", "", 0, 0, BlockPos.ZERO, "", List.of());
        assert CityHudOverlay.fields(outside, CityHudOverlay.Layout.DEFAULT).size() == 2;
        CityHudOverlay.accept(state);
        assert CityHudOverlay.state() == state;
        CityHudOverlay.accept(null);
        assert CityHudOverlay.state() == null;
    }

    private static void verifyMapEntry() {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.register(CityTerritoryPanel.command());
        var batch = dispatcher.findNode(List.of("territory", "core", "batch"));
        assert batch != null && batch.getChild("buy") != null && batch.getChild("release") != null;
        assert batch.getChild("map") != null && batch.getChild("map").getCommand() != null
                : "The territory panel has no map entry point";
        var viewport = dispatcher.findNode(List.of("territory", "core", "batch", "map", "map_x", "map_z"));
        assert viewport != null && viewport.getCommand() != null;
        assert viewport.getChild("buy") != null && viewport.getChild("release") != null;
    }

    private static void verifySnapshot() {
        int side = CityTerritoryMap.SIDE;
        int radius = CityTerritoryMap.RADIUS;
        var cells = new byte[side * side];
        cells[0] = (byte) CityTerritoryMap.Cell.OTHER.ordinal();
        cells[radius * side + radius] = (byte) CityTerritoryMap.Cell.CORE.ordinal();
        cells[cells.length - 1] = 127;
        var snapshot = new CityTerritoryMap.Snapshot(new BlockPos(-128, 64, 32), -8, 2, cells);
        assert snapshot.chunk(0, 0).equals(new ChunkPos(-15, -5));
        assert snapshot.chunk(radius, radius).equals(ChunkPos.containing(snapshot.core()));
        assert snapshot.chunk(side - 1, side - 1).equals(new ChunkPos(-1, 9));
        cells[0] = 0;
        assert snapshot.cell(0, 0) == CityTerritoryMap.Cell.OTHER;
        assert snapshot.cell(radius, radius) == CityTerritoryMap.Cell.CORE;
        assert snapshot.cell(side - 1, side - 1) == CityTerritoryMap.Cell.OUTSIDE;
        assert CityTerritoryMap.command(snapshot.core(), new ChunkPos(-7, 2)).equals("-128 64 32 batch map -7 2");
    }

    private static void verifySurfaceColors() {
        var surface = new BlockGetter() {
            @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
            @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
            @Override public int getHeight() { return 16; }
            @Override public int getMinY() { return -8; }

            @Override
            public BlockState getBlockState(BlockPos pos) {
                if (pos.getY() == -4) return Blocks.SAND.defaultBlockState();
                if (pos.getY() != -3) return Blocks.AIR.defaultBlockState();
                return pos.getX() == -12 ? Blocks.GLASS.defaultBlockState() : Blocks.WATER.defaultBlockState();
            }
        };
        var sample = new BlockPos.MutableBlockPos(-12, -3, 12);
        assert CityTerritoryTerrain.surfaceColor(surface, sample) == MapColor.SAND.calculateARGBColor(MapColor.Brightness.NORMAL)
                : "A transparent surface should show the layer beneath it";
        sample.set(-4, -3, 12);
        assert CityTerritoryTerrain.surfaceColor(surface, sample) == MapColor.WATER.calculateARGBColor(MapColor.Brightness.NORMAL);
        sample.set(-4, -8, 12);
        assert CityTerritoryTerrain.surfaceColor(surface, sample) == 0 : "An empty column cannot provide a terrain color";
    }
}
