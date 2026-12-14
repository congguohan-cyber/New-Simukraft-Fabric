package common.cn.nsimu.simukraft.fabric;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

/** A local, unattached camera. The actual player remains in the world and the server validates every order. */
final class CityRtsScreen extends Screen {
    private static final String PREFIX = "gui.simukraft.rts.";
    private static final int TEXT = 0xFFF1F7FA, ACCENT = 0xFFFFD17C, CITY = 0xFF68DCC1;
    private static final int MENU_WIDTH = 108, ROW = 17;
    private final Set<Integer> keys = new LinkedHashSet<>();
    private final LinkedHashSet<UUID> selected = new LinkedHashSet<>();
    private final List<Action> menu = new ArrayList<>();
    private Entity previous;
    private CameraType previousType;
    private boolean previousHideGui;
    private Marker camera;
    private double focusX, focusY, focusZ;
    private double altitude = 32;
    private double angle;
    private int miniLeft, miniTop, miniSize;
    private boolean expanded;
    private CityMapTexture texture;
    private int mapX, mapZ, ticks, menuX, menuY;
    private String menuTitle = "";
    private String hint = "";
    private int hintTicks;
    private int dragButton = -1;
    private boolean draggingMap;
    private double startX, startY, dragX, dragZ;
    private BlockPos building, moving;

    CityRtsScreen() { super(Component.translatable(PREFIX + "title")); }

    @Override
    protected void init() {
        if (minecraft.player == null || minecraft.level == null) return;
        if (camera == null) {
            previous = minecraft.getCameraEntity();
            previousType = minecraft.options.getCameraType();
            previousHideGui = minecraft.options.hideGui;
            minecraft.options.hideGui = true;
            camera = new Marker(EntityType.MARKER, minecraft.level);
            home();
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
            minecraft.setCameraEntity(camera);
        }
        menu.clear();
        keys.clear();
        layout();
    }

    private void home() {
        focusX = minecraft.player.getX();
        focusZ = minecraft.player.getZ();
        focusY = minecraft.player.getY();
        angle = 0;
        altitude = 32;
        position(focusX, focusZ);
    }

    @Override
    public void removed() {
        if (texture != null) texture.close();
        texture = null;
        if (camera == null) return;
        if (minecraft.getCameraEntity() == camera) {
            var restore = previous != null && !previous.isRemoved() && previous.level() == minecraft.level
                    ? previous : minecraft.player;
            minecraft.setCameraEntity(restore);
        }
        minecraft.options.setCameraType(previousType);
        minecraft.options.hideGui = previousHideGui;
        camera = null;
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        // Keep the normal 3D world visible and unblurred.
    }

    private void position(double x, double z) {
        int radius = Math.clamp((minecraft.options.getEffectiveRenderDistance() - 2) * 16, 16, 160);
        x = Math.clamp(x, minecraft.player.getX() - radius, minecraft.player.getX() + radius);
        z = Math.clamp(z, minecraft.player.getZ() - radius, minecraft.player.getZ() + radius);
        int blockX = (int) Math.floor(x), blockZ = (int) Math.floor(z);
        if (minecraft.level.getChunkSource().getChunk(blockX >> 4, blockZ >> 4,
                net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) != null) {
            focusX = x;
            focusZ = z;
            int height = minecraft.level.getHeight(Heightmap.Types.WORLD_SURFACE, blockX, blockZ);
            if (height > minecraft.level.getMinY()) focusY = height;
        } else notice("unloaded");
        double offset = altitude / Math.tan(Math.toRadians(65));
        double cx = focusX - Math.sin(angle) * offset, cz = focusZ + Math.cos(angle) * offset;
        camera.snapTo(cx, focusY + altitude, cz, 180 + (float) Math.toDegrees(angle), 65);
        camera.setOldPosAndRot();
    }

    private void pan(double across, double forward) {
        position(focusX + across * Math.cos(angle) + forward * Math.sin(angle),
                focusZ + across * Math.sin(angle) - forward * Math.cos(angle));
    }

    private void notice(String suffix) {
        hint = Component.translatable(PREFIX + suffix).getString();
        hintTicks = 45;
    }

    @Override
    public void tick() {
        if (camera == null || minecraft.level != camera.level() || minecraft.player == null
                || !minecraft.player.isAlive() || minecraft.getCameraEntity() != camera) {
            onClose();
            return;
        }
        if (hintTicks > 0) hintTicks--;
        if (++ticks % 5 == 0) refreshMap();
        int dx = down(GLFW.GLFW_KEY_D, GLFW.GLFW_KEY_RIGHT) - down(GLFW.GLFW_KEY_A, GLFW.GLFW_KEY_LEFT);
        int dz = down(GLFW.GLFW_KEY_W, GLFW.GLFW_KEY_UP) - down(GLFW.GLFW_KEY_S, GLFW.GLFW_KEY_DOWN);
        int turn = down(GLFW.GLFW_KEY_E, GLFW.GLFW_KEY_E) - down(GLFW.GLFW_KEY_Q, GLFW.GLFW_KEY_Q);
        if (dx != 0 || dz != 0 || turn != 0) {
            angle += turn * 0.07;
            double speed = altitude / 25;
            pan(dx * speed, dz * speed);
        }
    }

    private int down(int key, int alternate) { return keys.contains(key) || keys.contains(alternate) ? 1 : 0; }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (SimukraftClient.rts.matches(event)) onClose();
        else if (SimukraftClient.miniMap.matches(event) || SimukraftClient.miniMap.isUnbound() && key == GLFW.GLFW_KEY_M) {
            if (keys.add(key)) expand();
        } else if (key == GLFW.GLFW_KEY_ESCAPE) {
            if (!menu.isEmpty()) menu.clear();
            else if (moving != null) moving = null;
            else if (expanded) expand();
            else onClose();
        } else if (SimukraftClient.demolish.matches(event)) demolish();
        else if (key == GLFW.GLFW_KEY_HOME) home();
        else keys.add(key);
        return true;
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        keys.remove(event.key());
        return true;
    }

    private void expand() {
        expanded = !expanded;
        dragButton = -1;
        menu.clear();
        layout();
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        altitude = Math.clamp(altitude * Math.pow(0.88, vertical), 10.0, 96.0);
        position(focusX, focusZ);
        return true;
    }

    private void layout() {
        miniSize = expanded ? Math.min(320, Math.min(width - 20, height - 54)) : Math.min(112, height / 3);
        miniLeft = expanded ? (width - miniSize) / 2 : width - miniSize - 9;
        miniTop = expanded ? (height - miniSize) / 2 : 10;
        int pixels = span() / 4;
        if (texture == null || texture.side != pixels) {
            if (texture != null) texture.close();
            texture = new CityMapTexture("rts_terrain", pixels);
        }
        refreshMap();
    }

    private int span() { return expanded ? 1024 : 256; }

    private void refreshMap() {
        if (texture == null) return;
        int chunks = span() / 16;
        mapX = ((int) Math.floor(focusX) >> 4) - chunks / 2;
        mapZ = ((int) Math.floor(focusZ) >> 4) - chunks / 2;
        int[] pixels = new int[texture.side * texture.side];
        int axis = CityTerritoryTerrain.AXIS;
        for (int z = 0; z < chunks; z++) {
            for (int x = 0; x < chunks; x++) {
                var pos = new ChunkPos(mapX + x, mapZ + z);
                var tile = Math.abs(x - chunks / 2) <= 2 && Math.abs(z - chunks / 2) <= 2
                        ? CityTerritoryTerrain.capture(minecraft.level, pos) : CityTerritoryTerrain.cached(pos);
                for (int i = 0; i < axis * axis; i++) {
                    int color = tile == null ? 0 : tile.colors[i];
                    int index = (z * axis + i / axis) * texture.side + x * axis + i % axis;
                    pixels[index] = color == 0 ? ((x + z) % 2 == 0 ? 0xFF26343D : 0xFF233039) : color;
                }
            }
        }
        texture.upload(pixels);
    }

    static double worldAt(double pixel, int start, int size, int chunk, int span) {
        return chunk * 16.0 + (pixel - start) * span / size;
    }

    static int pixelAt(double world, int start, int size, int chunk, int span) {
        return start + (int) Math.round((world - chunk * 16.0) * size / span);
    }

    private boolean overMap(double x, double y) {
        return x >= miniLeft && x < miniLeft + miniSize && y >= miniTop && y < miniTop + miniSize;
    }

    private int mx(double x) { return pixelAt(x, miniLeft, miniSize, mapX, span()); }
    private int mz(double z) { return pixelAt(z, miniTop, miniSize, mapZ, span()); }

    private Vec3 direction(double x, double y) {
        var inverse = minecraft.gameRenderer.getMainCamera().getViewRotationProjectionMatrix(new Matrix4f()).invert();
        var point = new Vector3f((float) (2 * x / width - 1), (float) (1 - 2 * y / height), 0.5f);
        return new Vec3(inverse.transformProject(point)).normalize();
    }

    private BlockHitResult hit(double x, double y) {
        var start = minecraft.gameRenderer.getMainCamera().position();
        var end = start.add(direction(x, y).scale(384));
        var result = minecraft.level.clip(new ClipContext(start, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, camera));
        return result.getType() == HitResult.Type.BLOCK ? result : null;
    }

    private Point project(Vec3 world) {
        var v = minecraft.gameRenderer.projectPointToScreen(world);
        if (!Double.isFinite(v.x) || !Double.isFinite(v.y) || Math.abs(v.x) > 1 || Math.abs(v.y) > 1 || v.z > 1) return null;
        return new Point((int) ((v.x + 1) * width / 2), (int) ((1 - v.y) * height / 2));
    }

    private List<Target> targets() {
        var markers = new ArrayList<Target>();
        for (var entity : minecraft.level.entitiesForRendering()) {
            if (!(entity instanceof CitizenEntity person) || !entity.isAlive()) continue;
            var point = project(person.position().add(0, 1.5, 0));
            if (point != null) markers.add(new Target(point, person, null));
        }
        var data = CityHudOverlay.state();
        if (data != null) {
            for (var pos : data.buildings()) {
                var point = project(Vec3.atCenterOf(pos));
                if (point != null) markers.add(new Target(point, null, pos));
            }
        }
        return markers;
    }

    private void select(double x, double y, boolean add, boolean rectangle) {
        if (!add) selected.clear();
        building = null;
        Target nearest = null;
        double best = 81;
        for (var target : targets()) {
            int px = target.point.x, py = target.point.y;
            if (rectangle) {
                if (target.person != null && selected.size() < 32 && px >= Math.min(x, startX) && px <= Math.max(x, startX)
                        && py >= Math.min(y, startY) && py <= Math.max(y, startY)) selected.add(target.person.getUUID());
            } else {
                double distance = (x - px) * (x - px) + (y - py) * (y - py);
                if (distance < best) {
                    best = distance;
                    nearest = target;
                }
            }
        }
        if (nearest == null) return;
        if (nearest.person != null) {
            if (selected.size() < 32) selected.add(nearest.person.getUUID());
        } else {
            selected.clear();
            building = nearest.building;
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
        if (SimukraftClient.rts.matchesMouse(event)) { onClose(); return true; }
        if (SimukraftClient.miniMap.matchesMouse(event)) { expand(); return true; }
        if (SimukraftClient.demolish.matchesMouse(event)) { demolish(); return true; }
        int button = event.button();
        double x = event.x(), y = event.y();
        if (!menu.isEmpty()) {
            int row = (int) Math.floor((y - menuY) / ROW) - 1;
            var action = row >= 0 && row < menu.size() ? menu.get(row) : null;
            menu.clear();
            if (button == 0 && action != null && x >= menuX && x < menuX + MENU_WIDTH) action.run.run();
            return true;
        }
        if (button == 1) {
            if (moving != null) moving = null;
            else if (!overMap(x, y) && !expanded) context(x, y);
            return true;
        }
        if (button != 0 && button != 2) return true;
        draggingMap = overMap(x, y);
        if (!draggingMap && expanded) return true;
        if (!draggingMap && moving != null && button == 0) {
            var hit = hit(x, y);
            if (hit == null) notice("unloaded");
            else {
                order("block " + coords(moving) + " move " + coords(hit.getBlockPos().relative(hit.getDirection())), false);
                moving = null;
            }
            return true;
        }
        startX = x;
        startY = y;
        dragX = focusX;
        dragZ = focusZ;
        dragButton = button;
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (event.button() != dragButton) return true;
        if (draggingMap) {
            double x = Math.clamp(event.x(), miniLeft, miniLeft + miniSize);
            double y = Math.clamp(event.y(), miniTop, miniTop + miniSize);
            position(dragX + (x - startX) * span() / miniSize, dragZ + (y - startY) * span() / miniSize);
        } else if (dragButton == 2) pan(-dx * altitude / height * 1.5, dy * altitude / height * 1.5);
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() != dragButton) return true;
        double x = event.x(), y = event.y();
        boolean dragged = Math.abs(x - startX) > 2 || Math.abs(y - startY) > 2;
        if (draggingMap) {
            if (dragged) mouseDragged(event, 0, 0);
            else position(worldAt(x, miniLeft, miniSize, mapX, span()), worldAt(y, miniTop, miniSize, mapZ, span()));
            refreshMap();
        } else if (dragButton == 0) select(x, y, event.hasShiftDown(), dragged);
        dragButton = -1;
        return true;
    }

    private void context(double x, double y) {
        if (selected.isEmpty() && building == null) select(x, y, false, false);
        var hit = hit(x, y);
        if (!selected.isEmpty()) {
            var id = selected.getFirst();
            menuTitle = Component.translatable(PREFIX + "selected", selected.size()).getString();
            if (selected.size() == 1) {
                add("info", () -> order("citizen " + id + " info", true));
                add("shop", () -> order("citizen " + id + " shop", true));
            }
            if (hit != null) {
                var dest = hit.getBlockPos().above();
                add("walk", () -> walk(dest));
            }
            add("clear", selected::clear);
        } else if (building != null) {
            menuTitle = building.toShortString();
            add("info", () -> order("building " + coords(building) + " info", true));
            add("demolish", this::demolish);
            add("clear", () -> building = null);
        } else if (hit != null) {
            var pos = hit.getBlockPos();
            menuTitle = minecraft.level.getBlockState(pos).getBlock().getName().getString();
            if (minecraft.player.getMainHandItem().getItem() instanceof BlockItem) {
                add("place", () -> order("place " + coords(pos) + " " + hit.getDirection().getName(), false));
            }
            add("move", () -> moving = pos);
        } else notice("unloaded");
        menuX = Math.clamp((int) x, 3, width - MENU_WIDTH - 3);
        menuY = Math.clamp((int) y, 3, height - ROW * (menu.size() + 1) - 3);
    }

    private void add(String suffix, Runnable run) { menu.add(new Action(Component.translatable(PREFIX + suffix), run)); }

    private void walk(BlockPos destination) {
        if (selected.size() == 1) order("citizen " + selected.getFirst() + " move " + coords(destination), false);
        else {
            var ids = new ArrayList<String>();
            for (var entity : minecraft.level.entitiesForRendering()) {
                if (entity instanceof CitizenEntity && selected.contains(entity.getUUID())) ids.add(Integer.toString(entity.getId()));
            }
            if (!ids.isEmpty()) order("group " + coords(destination) + " " + String.join(",", ids), false);
        }
    }

    private void demolish() {
        if (building != null) order("building " + coords(building) + " demolish", true);
        else notice("pick_building");
    }

    private static String coords(BlockPos pos) { return CityTerritoryPanel.coordinates(pos); }

    private void order(String action, boolean exit) {
        var connection = minecraft.getConnection();
        if (connection == null) return;
        if (exit) onClose();
        connection.sendCommand("simukraft rts " + action);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (camera == null || minecraft.level == null || minecraft.player == null) return;
        for (var target : targets()) {
            boolean isBuilding = target.building != null;
            boolean chosen = isBuilding ? target.building.equals(building) : selected.contains(target.person.getUUID());
            int x = target.point.x, y = target.point.y;
            int color = chosen ? ACCENT : isBuilding ? CITY : TEXT;
            graphics.fill(x - 3, y - 3, x + 3, y + 3, 0xCF102530);
            if (isBuilding) graphics.outline(x - 3, y - 3, 6, 6, color);
            else graphics.fill(x - 2, y - 2, x + 2, y + 2, color);
            if (chosen) graphics.outline(x - 6, y - 6, 12, 12, color);
            if (Math.abs(mouseX - x) < 8 && Math.abs(mouseY - y) < 8 && !expanded && !overMap(x,y))
                graphics.centeredText(font, isBuilding ? target.building.toShortString() : target.person.getName().getString(), x, y - 17, color);
        }
        if (!draggingMap && dragButton == 0) {
            graphics.outline((int) Math.min(startX, mouseX), (int) Math.min(startY, mouseY),
                    (int) Math.abs(mouseX - startX) + 1, (int) Math.abs(mouseY - startY) + 1, ACCENT);
        }
        String key = SimukraftClient.miniMap.isUnbound() ? "M" : SimukraftClient.miniMap.getTranslatedKeyMessage().getString();
        int panel = Math.min(305, width - (expanded ? 12 : miniSize + 25));
        graphics.fill(6, 6, panel + 6, expanded ? 24 : 46, 0xCF13232F);
        String title = "RTS  " + (int) Math.floor(focusX) + " / " + (int) Math.floor(focusZ)
                + "   " + Component.translatable(PREFIX + "map", key).getString();
        graphics.text(font, font.plainSubstrByWidth(title, panel - 8), 10, 11, ACCENT);
        if (!expanded) {
            graphics.text(font, font.plainSubstrByWidth(Component.translatable(PREFIX + "camera").getString(), panel - 8), 10, 23, TEXT);
            var message = moving != null ? Component.translatable(PREFIX + "destination").getString()
                    : hintTicks > 0 ? hint : !selected.isEmpty() ? Component.translatable(PREFIX + "selected", selected.size()).getString()
                    : Component.translatable(PREFIX + "controls").getString();
            graphics.text(font, font.plainSubstrByWidth(message, panel - 8), 10, 35, CITY);
        }
        renderMini(graphics);
        if (!menu.isEmpty()) {
            graphics.fill(menuX - 1, menuY - 1, menuX + MENU_WIDTH + 1, menuY + ROW * (menu.size() + 1) + 1, 0xF0111C25);
            graphics.text(font, font.plainSubstrByWidth(menuTitle, MENU_WIDTH - 8), menuX + 4, menuY + 4, ACCENT);
            for (int i = 0; i < menu.size(); i++) {
                int y = menuY + (i + 1) * ROW;
                if (mouseX >= menuX && mouseX < menuX + MENU_WIDTH && mouseY >= y && mouseY < y + ROW)
                    graphics.fill(menuX, y, menuX + MENU_WIDTH, y + ROW, 0xFF3C5960);
                graphics.text(font, menu.get(i).label, menuX + 4, y + 4, TEXT);
            }
        }
    }

    private void renderMini(GuiGraphicsExtractor graphics) {
        graphics.fill(miniLeft - 3, miniTop - 3, miniLeft + miniSize + 3, miniTop + miniSize + 3, 0xFF162530);
        texture.draw(graphics, miniLeft, miniTop, miniSize);
        graphics.enableScissor(miniLeft, miniTop, miniLeft + miniSize, miniTop + miniSize);
        var state = CityHudOverlay.state();
        if (state != null) {
            for (var pos : state.buildings()) dot(graphics, pos.getX(), pos.getZ(), CITY, 1);
            if (!state.status().isEmpty()) dot(graphics, state.core().getX(), state.core().getZ(), ACCENT, 2);
        }
        for (var entity : minecraft.level.entitiesForRendering()) {
            if (entity instanceof CitizenEntity) dot(graphics, entity.getX(), entity.getZ(), TEXT, 1);
        }
        dot(graphics, minecraft.player.getX(), minecraft.player.getZ(), 0xFFFF695F, 2);
        var start = minecraft.gameRenderer.getMainCamera().position();
        var points = new Point[4];
        for (int i = 0; i < 4; i++) {
            var dir = direction(i == 0 || i == 3 ? 0 : width, i < 2 ? 0 : height);
            var end = start.add(dir.scale(Math.clamp((focusY - start.y) / Math.min(-0.01, dir.y), 0.0, 400.0)));
            points[i] = new Point(mx(end.x), mz(end.z));
        }
        for (int i = 0; i < 4; i++) line(graphics, points[i], points[(i + 1) % 4]);
        graphics.disableScissor();
        graphics.outline(miniLeft - 1, miniTop - 1, miniSize + 2, miniSize + 2, CITY);
        if (expanded) graphics.centeredText(font, Component.translatable(PREFIX + "jump"), width / 2, miniTop + miniSize + 7, TEXT);
    }

    private void dot(GuiGraphicsExtractor graphics, double x, double z, int color, int radius) {
        int px = mx(x), py = mz(z);
        if (overMap(px, py)) graphics.fill(px - radius, py - radius, px + radius + 1, py + radius + 1, color);
    }

    private static void line(GuiGraphicsExtractor graphics, Point start, Point end) {
        int dx = end.x - start.x, dy = end.y - start.y;
        int steps = Math.max(1, Math.max(Math.abs(dx), Math.abs(dy)));
        for (int i = 0; i <= steps; i++) {
            int x = start.x + dx * i / steps, y = start.y + dy * i / steps;
            graphics.fill(x, y, x + 1, y + 1, ACCENT);
        }
    }

    private record Point(int x, int y) {}
    private record Action(Component label, Runnable run) {}
    private record Target(Point point, CitizenEntity person, BlockPos building) {}
}
