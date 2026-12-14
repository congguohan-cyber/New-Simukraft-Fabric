package common.cn.nsimu.simukraft.fabric;

import java.util.Arrays;
import net.minecraft.util.ARGB;

/**
 * Orthographic projection of a height field. Draw the columns back to front, saving
 * the visible tile at every pixel so hovering and dragging also work on the cliffs.
 */
final class CityTerritoryMesh {
    private static final int SIDE = CityTerritoryMap.SIDE;
    private static final int AXIS = CityTerritoryTerrain.AXIS;
    final int size;
    final int[] pixels;
    final int[] owner;

    CityTerritoryMesh(int size) {
        this.size = size;
        pixels = new int[size * size];
        owner = new int[pixels.length];
    }

    void render(CityTerritoryMap.Snapshot snapshot, CityTerritoryTerrain.Tile[] terrain,
                int visibleSide, int rotation, boolean relief) {
        Arrays.fill(owner, -1);
        Arrays.fill(pixels, 0xFF202C37);
        int columns = visibleSide * AXIS;
        int offset = (SIDE - visibleSide) / 2;
        int minimum = Integer.MAX_VALUE;
        int maximum = Integer.MIN_VALUE;
        if (relief) {
            for (int z = offset; z < SIDE - offset; z++) {
                for (int x = offset; x < SIDE - offset; x++) {
                    var tile = terrain[z * SIDE + x];
                    if (tile == null) continue;
                    for (int i = 0; i < tile.colors.length; i++) {
                        if (tile.colors[i] == 0) continue;
                        minimum = Math.min(minimum, tile.heights[i]);
                        maximum = Math.max(maximum, tile.heights[i]);
                    }
                }
            }
        }
        if (maximum < minimum) maximum = minimum = 0;
        double span = size * 0.96 / (2 * columns);
        double elevation = Math.min(span * 0.45, size * 0.30 / Math.max(1, maximum - minimum));
        double originY = size * 0.70 + elevation * (maximum - minimum) / 2;
        for (int row = 0; row < columns; row++) {
            for (int col = 0; col < columns; col++) {
                int x = col, z = row;
                for (int turn = 0; relief && turn < rotation; turn++) {
                    int oldX = x;
                    x = z;
                    z = columns - 1 - oldX;
                }
                int chunkX = offset + x / AXIS, chunkZ = offset + z / AXIS;
                int id = chunkZ * SIDE + chunkX;
                var tile = terrain[id];
                int i = (z % AXIS) * AXIS + x % AXIS;
                int surface = tile == null ? 0 : tile.colors[i];
                var cell = snapshot.cell(chunkX, chunkZ);
                int tint = color(cell);
                int base = surface == 0 ? tint : ARGB.srgbLerp(cell == CityTerritoryMap.Cell.UNCLAIMED ? 0.15F : 0.55F, surface, tint);
                if (relief) {
                    int height = surface == 0 ? minimum : tile.heights[i];
                    double centerX = size / 2.0 + (col - row) * span;
                    double floor = originY - (2 * columns - col - row - 1) * span * 0.5;
                    double top = floor - (height - minimum) * elevation;
                    int leftColor = ARGB.scaleRGB(base, 0.72f);
                    int rightColor = ARGB.scaleRGB(base, 0.48f);
                    for (int px = (int) Math.ceil(centerX - span); px < centerX + span; px++) {
                        double dy = (span - Math.abs(px - centerX)) * 0.5;
                        int start = (int) Math.floor(top - dy);
                        int end = (int) Math.ceil(top + dy);
                        stripe(px, start, end, base, id);
                        stripe(px, end, (int) Math.ceil(floor + dy + size * 0.035), px < centerX ? leftColor : rightColor, id);
                    }
                } else {
                    for (int px = col * size / columns; px < (col + 1) * size / columns; px++) {
                        stripe(px, row * size / columns, (row + 1) * size / columns, base, id);
                    }
                }
            }
        }
        for (int i = 0; i < owner.length; i++) {
            int id = owner[i];
            if (id < 0 || i % size != 0 && i >= size && owner[i - 1] == id && owner[i - size] == id) continue;
            var cell = snapshot.cell(id % SIDE, id / SIDE);
            pixels[i] = cell == CityTerritoryMap.Cell.UNCLAIMED ? 0xFF2E3945 : color(cell);
        }
    }

    private void stripe(int x, int start, int end, int color, int id) {
        for (int y = Math.max(0, start); y < Math.min(size, end); y++) {
            int index = y * size + x;
            pixels[index] = color;
            owner[index] = id;
        }
    }

    private static int color(CityTerritoryMap.Cell cell) {
        return switch (cell) {
            case UNCLAIMED -> 0xFF566779;
            case OWNED -> 0xFF4F9C79;
            case OTHER -> 0xFFA3616A;
            case CORE -> 0xFFF7B84A;
            case OUTSIDE -> 0xFF20262F;
        };
    }
}
