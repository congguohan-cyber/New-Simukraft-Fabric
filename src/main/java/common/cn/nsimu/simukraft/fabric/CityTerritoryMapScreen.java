package common.cn.nsimu.simukraft.fabric;

import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.ChunkPos;
import org.lwjgl.glfw.GLFW;

final class CityTerritoryMapScreen extends Screen {
    private static final String MAP = CityTerritoryMap.TITLE;
    private static final int SIDE = CityTerritoryMap.SIDE;
    private static final int[] ZOOMS = {SIDE, 11, 7, 5, 3};
    private static final int TEXT = 0xFFF5F5F5;
    private static final int SELECTION = 0xFFFFDC82;
    private final CityTerritoryTerrain.Tile[] terrain = new CityTerritoryTerrain.Tile[SIDE * SIDE];
    private final boolean[] remote = new boolean[SIDE * SIDE];
    private CityTerritoryMap.Snapshot snapshot;
    private int cellSize, left, top, bottom, visibleSide = SIDE;
    private int zoom, rotation, terrainTicks;
    private boolean threeD;
    private ChunkPos first, last;
    private int dragButton = -1;
    private Button purchase, release;
    private CityMapTexture texture;
    private CityTerritoryMesh mesh;
    private int hover = -1;
    private boolean dirty;
    private double panX, panZ;

    CityTerritoryMapScreen(CityTerritoryMap.Snapshot snapshot) {
        super(Component.translatable(MAP));
        this.snapshot = snapshot;
    }

    void refresh(CityTerritoryMap.Snapshot packet) {
        if (!packet.core().equals(snapshot.core())) {
            zoom = rotation = 0;
            threeD = false;
        }
        snapshot = packet;
        first = last = null;
        rebuildWidgets();
    }

    @Override
    protected void init() {
        visibleSide = ZOOMS[zoom];
        cellSize = Math.max(1, Math.min(width - 24, height - 121) / visibleSide);
        int extent = cellSize * visibleSide;
        left = (width - extent) / 2;
        top = (height - extent - 121) / 2 + 39;
        bottom = top + extent;
        int center = width / 2;
        int navigation = bottom + 29;
        button(center - 147, navigation, 20, Component.literal("−"), () -> zoom(-1)).active = zoom > 0;
        button(center - 125, navigation, 20, Component.literal("+"), () -> zoom(1)).active = zoom < ZOOMS.length - 1;
        panButton(center - 101, navigation, "←", "west", -1, 0);
        panButton(center - 77, navigation, "↑", "north", 0, -1);
        button(center - 53, navigation, 78, Component.translatable(MAP + ".center"),
                () -> send("simukraft territory " + CityTerritoryPanel.coordinates(snapshot.core()) + " batch map"));
        panButton(center + 27, navigation, "↓", "south", 0, 1);
        panButton(center + 51, navigation, "→", "east", 1, 0);
        button(center + 75, navigation, 42, Component.literal(threeD ? "2D" : "3D"), this::toggle);
        button(center + 119, navigation, 28, Component.literal("↻"), () -> rotate(1)).active = threeD;
        int actionWidth = Math.min(125, (width - 24) / 3);
        int actions = navigation + 24;
        purchase = button(center - actionWidth - actionWidth / 2 - 4, actions, actionWidth,
                Component.translatable("gui.simukraft.territory.batch_buy"), () -> submit("buy"));
        release = button(center - actionWidth / 2, actions, actionWidth,
                Component.translatable("gui.simukraft.territory.batch_release"), () -> submit("release"));
        button(center + (actionWidth + 1) / 2 + 4, actions, actionWidth,
                Component.translatable("gui.simukraft.territory.title"),
                () -> send("simukraft territory " + CityTerritoryPanel.coordinates(snapshot.core()) + " open"));
        dragButton = -1;
        if (texture != null) texture.close();
        texture = new CityMapTexture("territory_terrain", Math.min(768, extent * 3));
        mesh = new CityTerritoryMesh(texture.side);
        refreshTerrain(true);
        updateActions();
    }

    @Override
    public void removed() {
        if (texture != null) texture.close();
        texture = null;
    }

    @Override
    public void tick() {
        if (++terrainTicks >= 20) refreshTerrain(false);
    }

    private void refreshTerrain(boolean force) {
        terrainTicks = 0;
        if (minecraft.level == null) return;
        for (int i = 0; i < terrain.length; i++) {
            var chunk = snapshot.chunk(i % SIDE, i / SIDE);
            var tile = snapshot.cell(i % SIDE, i / SIDE) == CityTerritoryMap.Cell.OUTSIDE ? null
                    : CityTerritoryTerrain.capture(minecraft.level, chunk);
            remote[i] = tile != null && !minecraft.level.hasChunk(chunk.x(), chunk.z());
            if (tile != terrain[i]) force = true;
            terrain[i] = tile;
        }
        if (force) project();
    }

    private void project() {
        mesh.render(snapshot, terrain, visibleSide, rotation, threeD);
        dirty = true;
    }

    private Button button(int x, int y, int buttonWidth, Component label, Runnable action) {
        return addRenderableWidget(Button.builder(label, ignored -> action.run()).bounds(x, y, buttonWidth, 20).build());
    }

    private void panButton(int x, int y, String arrow, String direction, int dx, int dz) {
        var target = new ChunkPos(snapshot.centerX() + visibleSide / 2 * dx, snapshot.centerZ() + visibleSide / 2 * dz);
        var control = button(x, y, 22, Component.literal(arrow), () -> send(mapCommand(target)));
        control.setTooltip(Tooltip.create(Component.translatable(MAP + "." + direction)));
        control.active = target.isValid();
    }

    private String mapCommand(ChunkPos center) {
        return "simukraft territory " + CityTerritoryMap.command(snapshot.core(), center);
    }

    private void send(String command) {
        var connection = minecraft.getConnection();
        if (connection != null) connection.sendCommand(command);
    }

    private void submit(String action) {
        if (!purchase.active) return;
        send(mapCommand(new ChunkPos(snapshot.centerX(), snapshot.centerZ())) + " " + action
                + " %d %d %d %d".formatted(first.x(), first.z(), last.x(), last.z()));
    }

    private void updateActions() {
        boolean ready = dragButton < 0 && first != null && first.isValid() && last.isValid();
        purchase.active = ready;
        release.active = ready;
        dirty = true;
    }

    private void zoom(int direction) {
        int step = Math.clamp(zoom + direction, 0, ZOOMS.length - 1);
        if (dragButton >= 0 || zoom == step) return;
        zoom = step;
        first = last = null;
        rebuildWidgets();
    }

    private void toggle() {
        if (dragButton >= 0) return;
        threeD = !threeD;
        rebuildWidgets();
    }

    private void rotate(int direction) {
        if (!threeD || dragButton >= 0) return;
        rotation = Math.floorMod(rotation + direction, 4);
        project();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (vertical == 0) return false;
        zoom(vertical > 0 ? 1 : -1);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        switch (event.key()) {
            case GLFW.GLFW_KEY_V -> toggle();
            case GLFW.GLFW_KEY_Q -> rotate(-1);
            case GLFW.GLFW_KEY_E -> rotate(1);
            case GLFW.GLFW_KEY_EQUAL, GLFW.GLFW_KEY_KP_ADD -> zoom(1);
            case GLFW.GLFW_KEY_MINUS, GLFW.GLFW_KEY_KP_SUBTRACT -> zoom(-1);
            default -> { return super.keyPressed(event); }
        }
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        int id = tileAt(event.x(), event.y());
        if (id < 0 || dragButton >= 0 || event.button() > GLFW.GLFW_MOUSE_BUTTON_MIDDLE)
            return super.mouseClicked(event, doubleClick);
        setFocused(null);
        dragButton = event.button();
        if (dragButton == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            panX = event.x();
            panZ = event.y();
        } else first = last = snapshot.chunk(id % SIDE, id / SIDE);
        updateActions();
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (event.button() != dragButton) return super.mouseDragged(event, dx, dy);
        if (dragButton != GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            int id = tileAt(event.x(), event.y());
            if (id >= 0) last = snapshot.chunk(id % SIDE, id / SIDE);
        }
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() != dragButton) return super.mouseReleased(event);
        if (dragButton == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            double dx = (panX - event.x()) / cellSize;
            double dz = (panZ - event.y()) / cellSize;
            if (threeD) {
                double projected = dx;
                dx = projected + 2 * dz;
                dz = 2 * dz - projected;
                for (int turn = 0; turn < rotation; turn++) {
                    double old = dx;
                    dx = dz;
                    dz = -old;
                }
            }
            var target = new ChunkPos(snapshot.centerX() + (int) Math.round(dx), snapshot.centerZ() + (int) Math.round(dz));
            if (target.isValid() && (target.x() != snapshot.centerX() || target.z() != snapshot.centerZ())) send(mapCommand(target));
        } else mouseDragged(event, 0, 0);
        dragButton = -1;
        updateActions();
        return true;
    }

    private int tileAt(double x, double y) {
        int extent = bottom - top;
        if (x < left || x >= left + extent || y < top || y >= bottom) return -1;
        int column = (int) ((x - left) * mesh.size / extent);
        int row = (int) ((y - top) * mesh.size / extent);
        return mesh.owner[row * mesh.size + column];
    }

    private boolean selected(ChunkPos chunk) {
        return first != null && chunk.x() >= Math.min(first.x(), last.x()) && chunk.x() <= Math.max(first.x(), last.x())
                && chunk.z() >= Math.min(first.z(), last.z()) && chunk.z() <= Math.max(first.z(), last.z());
    }

    private void updateTexture() {
        var chosen = new boolean[terrain.length];
        for (int i = 0; i < chosen.length; i++) chosen[i] = selected(snapshot.chunk(i % SIDE, i / SIDE));
        int[] pixels = mesh.pixels.clone();
        for (int i = 0; i < pixels.length; i++) {
            int id = mesh.owner[i];
            if (id < 0) continue;
            if (chosen[id]) pixels[i] = ARGB.srgbLerp(0.6f, pixels[i], SELECTION);
            if (id == hover) pixels[i] = ARGB.srgbLerp(0.5f, pixels[i], TEXT);
        }
        texture.upload(pixels);
        dirty = false;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xE8172029);
        int center = width / 2;
        graphics.centeredText(font, title.copy().append("   " + visibleSide + " × " + visibleSide
                + (threeD ? "   3D " + rotation * 90 + "°" : "   2D")), center, top - 36, TEXT);
        graphics.centeredText(font, Component.translatable(MAP + ".controls"), center, top - 24, TEXT);
        var legend = Component.translatable(MAP + ".unclaimed").withColor(0xFFC3CED9)
                .append("   ").append(Component.translatable(MAP + ".owned").withColor(0xFF81CEA6))
                .append("   ").append(Component.translatable(MAP + ".other").withColor(0xFFE4A0A8))
                .append("   ").append(Component.translatable(MAP + ".core").withColor(0xFFFFCD83));
        graphics.centeredText(font, legend, center, top - 12, TEXT);
        int next = tileAt(mouseX, mouseY);
        if (hover != next) dirty = true;
        hover = next;
        if (dirty) updateTexture();
        texture.draw(graphics, left, top, bottom - top);
        if (hover >= 0) {
            var chunk = snapshot.chunk(hover % SIDE, hover / SIDE);
            var cell = snapshot.cell(hover % SIDE, hover / SIDE);
            var status = Component.translatable(MAP + "." + cell.name().toLowerCase(Locale.ROOT));
            if (cell != CityTerritoryMap.Cell.OUTSIDE && (terrain[hover] == null || !terrain[hover].hasColor()))
                status.append(Component.translatable(MAP + ".terrain_missing"));
            else if (remote[hover]) status.append(Component.translatable(MAP + ".cached"));
            graphics.centeredText(font, Component.translatable(MAP + ".cell", chunk.x(), chunk.z(), status), center, bottom + 4, TEXT);
        } else {
            graphics.centeredText(font, Component.translatable(MAP + ".viewport", snapshot.centerX(), snapshot.centerZ()),
                    center, bottom + 4, TEXT);
        }
        if (first != null) {
            int count = (Math.abs(first.x() - last.x()) + 1) * (Math.abs(first.z() - last.z()) + 1);
            graphics.centeredText(font, Component.translatable(MAP + ".selected", count), center, bottom + 16, SELECTION);
        } else graphics.centeredText(font, Component.translatable(MAP + ".drag"), center, bottom + 16, TEXT);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
