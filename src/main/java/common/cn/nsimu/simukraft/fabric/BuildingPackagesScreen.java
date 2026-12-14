package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingPackageCatalog;
import java.io.IOException;
import java.nio.file.Files;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

final class BuildingPackagesScreen extends Screen {
    private static final String TEXT = BuildingPackageControls.TEXT;
    private static final int WHITE = 0xFFF5F5F5;
    private static final int WARNING = 0xFFFFCB71;

    private final Screen parent;
    private boolean loading;
    private BuildingPackageCatalog.CatalogSnapshot result;
    private Component error;
    private int top;
    private int panelWidth;

    BuildingPackagesScreen(Screen parent) {
        super(Component.translatable(TEXT));
        this.parent = parent;
    }

    @Override
    protected void init() {
        top = Math.max(5, (height - 160) / 2);
        panelWidth = Math.min(450, width - 16);
        int buttonWidth = (panelWidth - 24) / 3;
        int left = (width - (buttonWidth * 3 + 12)) / 2;
        int bottom = top + 133;
        button(left, bottom, buttonWidth, TEXT + ".folder", this::openFolder);
        button(left + buttonWidth + 6, bottom, buttonWidth, TEXT + ".reload", this::reload).active = !loading;
        button(left + 2 * (buttonWidth + 6), bottom, buttonWidth, "gui.button.back", this::onClose);
    }

    private Button button(int x, int y, int width, String key, Runnable action) {
        return addRenderableWidget(Button.builder(Component.translatable(key), ignored -> action.run())
                .bounds(x, y, width, 20).build());
    }

    private void openFolder() {
        try {
            var folder = Files.createDirectories(BuildingPackageCatalog.rootDirectory());
            Util.getPlatform().openPath(folder);
        } catch (IOException | SecurityException failure) {
            SimukraftFabric.LOGGER.warn("Could not open the building package folder", failure);
            error = Component.translatable(TEXT + ".root_unreadable");
        }
    }

    private void reload() {
        if (loading) return;
        loading = true;
        error = null;
        rebuildWidgets();
        var client = minecraft;
        var server = client.getSingleplayerServer();
        CompletableFuture.supplyAsync(() -> BuildingPackageCatalog.reload(BuildingPackageCatalog.rootDirectory()),
                server == null ? Util.ioPool() : server).whenComplete((snapshot, failure) -> client.execute(() -> {
                    loading = false;
                    if (failure == null) {
                        result = snapshot;
                    } else {
                        SimukraftFabric.LOGGER.warn("Could not reload building packages", failure);
                        error = Component.translatable(TEXT + ".reload_failed");
                    }
                    if (client.screen == this) rebuildWidgets();
                }));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xE8172029);
        line(graphics, title, top + 5, WHITE);
        line(graphics, Component.translatable(TEXT + ".instructions", BuildingPackageCatalog.ROOT_DIR), top + 23, WHITE);
        if (minecraft.getSingleplayerServer() == null) {
            line(graphics, Component.translatable(TEXT + ".server"), top + 36, WHITE);
        }
        if (loading) {
            line(graphics, Component.translatable(TEXT + ".loading"), top + 57, WHITE);
        } else if (error != null) {
            line(graphics, error, top + 57, WARNING);
        } else if (result != null) {
            line(graphics, BuildingPackageControls.summary(result), top + 57, WHITE);
            int issues = Math.min(result.issues().size(), BuildingPackageControls.ISSUE_LIMIT);
            for (int i = 0; i < issues; i++) {
                line(graphics, BuildingPackageControls.issueText(result.issues().get(i)), top + 73 + 12 * i, WARNING);
            }
            if (result.issues().size() > issues) {
                line(graphics, Component.translatable(TEXT + ".more", result.issues().size() - issues), top + 111, WARNING);
            }
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    private void line(GuiGraphicsExtractor graphics, Component text, int y, int color) {
        graphics.centeredText(font, font.plainSubstrByWidth(text.getString(), panelWidth), width / 2, y, color);
    }

    @Override
    public void onClose() { minecraft.setScreen(parent); }

    @Override
    public boolean isPauseScreen() { return false; }
}
