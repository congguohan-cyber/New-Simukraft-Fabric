package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingCatalog;
import common.cn.nsimu.simukraft.building.BuildingMetadataReader;
import common.cn.nsimu.simukraft.building.BuildingStructure;
import common.cn.nsimu.simukraft.building.BuildingStructureService;
import common.cn.nsimu.simukraft.building.ConstructionSite;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.CameraType;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

final class BuildingPreviewScreen extends Screen {
    private static final double SNAP_RANGE = 256.0;
    private static final double CAMERA_STEP = 0.45;
    private final BuildBoxScreen parent;
    private final ClientLevel level;
    private final BlockPos buildBox;
    private final String buildingName;
    private final String buildingFile;
    private final BuildingStructure structure;
    private final int beds;
    private final int households;
    private final boolean showsLegacyCarpet;
    private final boolean hasServiceBox;
    private final Set<Integer> cameraKeys = new HashSet<>();
    private final BuildingPreviewRenderer.ModelCache modelCache = new BuildingPreviewRenderer.ModelCache();
    private BlockPos origin;
    private int rotation;
    private Entity previousCamera;
    private CameraType previousCameraType;
    private Entity previewCamera;
    private boolean rotatingCamera;
    private boolean panelVisible = true;
    private boolean noTarget;
    private boolean replaceWithAir;
    private UUID pendingConstruction;
    private ConstructionNetwork.Reply shortfall;
    private Component constructionMessage;

    BuildingPreviewScreen(BuildBoxScreen parent, ClientLevel level, BlockPos buildBox,
                          BuildingCatalog.BuildingDefinition building, BuildingStructureService.PreviewStructure preview) {
        super(Component.translatable("gui.building_preview.title"));
        this.parent = parent;
        this.level = level;
        this.buildBox = buildBox.immutable();
        this.buildingName = building.localizedDisplayName();
        this.buildingFile = building.metaFileName();
        this.structure = preview.structure();
        showsLegacyCarpet = preview.showsLegacyCarpet();
        hasServiceBox = structure.blocks().stream().anyMatch(block -> block.state().getBlock() instanceof ServiceBoxBlock
                && OfficeService.kind(building, block.state()) == null
                && !ServiceBoxBlock.isServer(block.state()) && !ServiceBoxBlock.isClient(block.state())
                && !(ServiceBoxBlock.isIndustry(block.state()) && IndustryCatalog.find(IndustryCatalog.key(structure.structureFileName(), structure.sha256())) != null)
                && !(building.acceptsBankBox() && ServiceBoxBlock.isBank(block.state())));
        beds = (int) structure.blocks().stream().filter(block -> block.state().getBlock() instanceof BedBlock
                && block.state().getValue(BedBlock.PART) == BedPart.HEAD).count();
        households = beds == 0 ? 0 : BuildingMetadataReader.householdCount(building);
        origin = buildBox.offset(1, 0, 1);
    }

    @Override
    protected void init() {
        prepareCamera();
        if (shortfall != null) {
            int centerX = width / 2;
            int buttonWidth = Math.min(116, (width - 40) / 2);
            int y = height / 2 + 31;
            addRenderableWidget(Button.builder(Component.translatable("gui.simukraft.build_box.funds_confirm.still_build"),
                    button -> submitConstruction(true)).bounds(centerX - buttonWidth - 5, y, buttonWidth, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("gui.simukraft.build_box.funds_confirm.cancel"),
                    button -> dismissShortfall()).bounds(centerX + 5, y, buttonWidth, 20).build());
        }
    }

    private void prepareCamera() {
        if (previewCamera != null || minecraft.player == null || minecraft.level != level) {
            return;
        }
        previousCamera = minecraft.getCameraEntity();
        Entity current = previousCamera == null ? minecraft.player : previousCamera;
        previewCamera = EntityType.MARKER.create(level, EntitySpawnReason.LOAD);
        if (previewCamera != null) {
            Vec3 pos = current.getEyePosition().subtract(0, previewCamera.getEyeHeight(), 0);
            previewCamera.snapTo(pos, current.getYRot(), current.getXRot());
            previousCameraType = minecraft.options.getCameraType();
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
            minecraft.setCameraEntity(previewCamera);
        }
    }

    @Override
    public void removed() {
        cameraKeys.clear();
        rotatingCamera = false;
        if (previewCamera != null && minecraft.getCameraEntity() == previewCamera) {
            Entity restore = minecraft.level == level && previousCamera != null ? previousCamera : minecraft.player;
            minecraft.setCameraEntity(restore);
            if (minecraft.options.getCameraType() == CameraType.FIRST_PERSON) {
                minecraft.options.setCameraType(previousCameraType);
            }
        }
        previewCamera = null;
        previousCamera = null;
        previousCameraType = null;
        modelCache.clear();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(minecraft.level == level ? parent : null);
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public boolean isInGameUi() { return true; }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {}

    @Override
    public void tick() {
        if (minecraft.level != level || minecraft.player == null || !level.hasChunkAt(buildBox)
                || !(level.getBlockState(buildBox).getBlock() instanceof BuildBoxBlock)) {
            onClose();
            return;
        }
        if (shortfall != null || pendingConstruction != null || previewCamera == null || minecraft.getCameraEntity() != previewCamera) {
            return;
        }
        int right = key(GLFW.GLFW_KEY_D) - key(GLFW.GLFW_KEY_A);
        int forward = key(GLFW.GLFW_KEY_W) - key(GLFW.GLFW_KEY_S);
        int up = key(GLFW.GLFW_KEY_SPACE) - key(GLFW.GLFW_KEY_LEFT_SHIFT);
        if (right != 0 || forward != 0 || up != 0) {
            double yaw = Math.toRadians(previewCamera.getYRot());
            Vec3 direction = new Vec3(-Math.sin(yaw) * forward - Math.cos(yaw) * right,
                    up, Math.cos(yaw) * forward - Math.sin(yaw) * right);
            previewCamera.snapTo(previewCamera.position().add(direction.normalize().scale(CAMERA_STEP)),
                    previewCamera.getYRot(), previewCamera.getXRot());
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.input();
        if (shortfall != null) {
            if (key == GLFW.GLFW_KEY_ESCAPE) {
                dismissShortfall();
                return true;
            }
            return super.keyPressed(event);
        }
        if (pendingConstruction != null) {
            return key == GLFW.GLFW_KEY_ESCAPE ? super.keyPressed(event) : true;
        }
        if (isCameraKey(key)) {
            cameraKeys.add(key);
            return true;
        }
        switch (key) {
            case GLFW.GLFW_KEY_UP -> moveRelativeToCamera(0, 1);
            case GLFW.GLFW_KEY_DOWN -> moveRelativeToCamera(0, -1);
            case GLFW.GLFW_KEY_LEFT -> moveRelativeToCamera(-1, 0);
            case GLFW.GLFW_KEY_RIGHT -> moveRelativeToCamera(1, 0);
            case GLFW.GLFW_KEY_EQUAL -> origin = origin.above();
            case GLFW.GLFW_KEY_MINUS -> origin = origin.below();
            case GLFW.GLFW_KEY_R -> rotation = (rotation + 90) % 360;
            case GLFW.GLFW_KEY_TAB -> panelVisible = !panelVisible;
            case GLFW.GLFW_KEY_E -> replaceWithAir = !replaceWithAir;
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> submitConstruction(false);
            default -> { return super.keyPressed(event); }
        }
        noTarget = false;
        return true;
    }

    private void submitConstruction(boolean acceptShortfall) {
        if (pendingConstruction != null || !ClientPlayNetworking.canSend(ConstructionNetwork.Request.TYPE)) {
            return;
        }
        cameraKeys.clear();
        rotatingCamera = false;
        constructionMessage = null;
        dismissShortfall();
        pendingConstruction = UUID.randomUUID();
        ClientPlayNetworking.send(new ConstructionNetwork.Request(pendingConstruction, buildBox, structure.category(),
                buildingFile, origin, rotation, replaceWithAir, acceptShortfall, structure.sha256(),
                ConstructionSite.priceCents(structure.amount())));
    }

    void constructionReply(ConstructionNetwork.Reply reply) {
        if (!reply.id().equals(pendingConstruction)) {
            return;
        }
        pendingConstruction = null;
        switch (reply.result()) {
            case REJECTED -> constructionMessage = reply.message();
            case SHORTFALL -> {
                shortfall = reply;
                rebuildWidgets();
            }
            case QUEUED -> minecraft.setScreen(null);
        }
    }

    private void dismissShortfall() {
        if (shortfall != null) {
            shortfall = null;
            rebuildWidgets();
        }
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        return cameraKeys.remove(event.input()) || super.keyReleased(event);
    }

    private int key(int key) {
        return cameraKeys.contains(key) ? 1 : 0;
    }

    private static boolean isCameraKey(int key) {
        return key == GLFW.GLFW_KEY_W || key == GLFW.GLFW_KEY_S || key == GLFW.GLFW_KEY_A || key == GLFW.GLFW_KEY_D
                || key == GLFW.GLFW_KEY_SPACE || key == GLFW.GLFW_KEY_LEFT_SHIFT;
    }

    private void moveRelativeToCamera(int right, int forward) {
        var camera = minecraft.getCameraEntity();
        if (camera != null) {
            double yaw = Math.toRadians(camera.getYRot());
            int dx = (int) Math.round(-Math.sin(yaw) * forward - Math.cos(yaw) * right);
            int dz = (int) Math.round(Math.cos(yaw) * forward - Math.sin(yaw) * right);
            origin = origin.offset(dx, 0, dz);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (shortfall != null || pendingConstruction != null) {
            return super.mouseClicked(event, doubleClick);
        }
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && minecraft.player != null) {
            Entity camera = minecraft.getCameraEntity();
            if (camera != null) {
                Vec3 from = camera.getEyePosition();
                Vec3 to = from.add(camera.getViewVector(1.0F).scale(SNAP_RANGE));
                var hit = level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, minecraft.player));
                noTarget = hit.getType() != HitResult.Type.BLOCK;
                if (!noTarget) {
                    origin = hit.getBlockPos().above().immutable();
                }
            }
            return true;
        }
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            rotatingCamera = true;
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (rotatingCamera && previewCamera != null && minecraft.getCameraEntity() == previewCamera) {
            float yaw = previewCamera.getYRot() + (float) dx * 0.3F;
            float pitch = Math.clamp(previewCamera.getXRot() + (float) dy * 0.3F, -89.9F, 89.9F);
            previewCamera.snapTo(previewCamera.position(), yaw, pitch);
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            rotatingCamera = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (shortfall != null) {
            renderShortfall(graphics);
            super.extractRenderState(graphics, mouseX, mouseY, delta);
            return;
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int cx = width / 2;
        int cy = height / 2;
        graphics.fill(cx - 5, cy, cx + 6, cy + 1, 0xFFE7E7E7);
        graphics.fill(cx, cy - 5, cx + 1, cy + 6, 0xFFE7E7E7);
        if (constructionMessage != null) {
            graphics.centeredText(font, constructionMessage, cx, cy + 17, 0xFFFFCB71);
        }
        if (!panelVisible) {
            return;
        }
        int panelWidth = Math.min(width - 16, 340);
        int housingLine = beds == 0 ? 0 : 12;
        graphics.fill(8, 8, 8 + panelWidth, 116 + housingLine + (showsLegacyCarpet ? 12 : 0) + (hasServiceBox ? 12 : 0), 0xD71C2227);
        graphics.fill(8, 8, 8 + panelWidth, 10, 0xFFD89347);
        line(graphics, Component.translatable("gui.building_preview.title_with_name", buildingName), panelWidth, 17, 0xFFFFF1D2);
        line(graphics, Component.translatable("gui.building_preview.origin_info", origin.getX(), origin.getY(), origin.getZ(), rotation),
                panelWidth, 32, 0xFFF4F0E8);
        line(graphics, Component.translatable("gui.building_preview.block_count", structure.blockCount()), panelWidth, 44, 0xFFF4F0E8);
        if (beds > 0) {
            line(graphics, Component.translatable("gui.simukraft.building_preview.housing", beds, households), panelWidth, 56, 0xFFF4F0E8);
        }
        line(graphics, Component.translatable("gui.building_preview.hint.preview_move", "↑", "↓", "←", "→", "=", "-", "R"),
                panelWidth, 59 + housingLine, 0xFFC8DBE8);
        line(graphics, Component.translatable("gui.simukraft.building_preview.camera"), panelWidth, 71 + housingLine, 0xFFC8DBE8);
        line(graphics, Component.translatable("gui.simukraft.building_preview.controls"), panelWidth, 83 + housingLine, 0xFFC8DBE8);
        Component mode = Component.translatable(replaceWithAir ? "gui.building_preview.mode.replace_air" : "gui.building_preview.mode.keep_obstacles");
        line(graphics, Component.translatable("gui.simukraft.building_preview.confirm_controls", mode), panelWidth,
                95 + housingLine, 0xFFFFE2AD);
        if (showsLegacyCarpet) {
            line(graphics, Component.translatable("gui.simukraft.building_preview.legacy_carpet"), panelWidth,
                    107 + housingLine, 0xFFFFCB71);
        }
        if (hasServiceBox) {
            line(graphics, Component.translatable("gui.simukraft.building_preview.box_structure_only"), panelWidth,
                    107 + housingLine + (showsLegacyCarpet ? 12 : 0), 0xFFFFCB71);
        }
        if (noTarget && constructionMessage == null) {
            graphics.centeredText(font, Component.translatable("gui.building_preview.no_target"), cx, cy + 17, 0xFFFFCB71);
        }
    }

    private void renderShortfall(GuiGraphicsExtractor graphics) {
        int panelWidth = Math.min(width - 16, 310);
        int x = (width - panelWidth) / 2;
        int y = height / 2 - 57;
        graphics.fill(0, 0, width, height, 0x95000000);
        graphics.fill(x, y, x + panelWidth, y + 117, 0xFF22282E);
        graphics.fill(x, y, x + panelWidth, y + 2, 0xFFD89347);
        graphics.centeredText(font, Component.translatable("gui.simukraft.build_box.funds_confirm.title"),
                width / 2, y + 13, 0xFFFFE2AD);
        Component message = Component.translatable("gui.simukraft.fabric.construction.shortfall",
                yuan(shortfall.priceCents()), yuan(shortfall.balanceCents()));
        int lineY = y + 32;
        for (var line : font.split(message, panelWidth - 28)) {
            graphics.text(font, line, x + 14, lineY, 0xFFF4F0E8);
            lineY += 12;
        }
    }

    private static String yuan(long cents) {
        return "¥" + BigDecimal.valueOf(cents, 2).toPlainString();
    }

    private void line(GuiGraphicsExtractor graphics, Component message, int panelWidth, int y, int color) {
        graphics.text(font, font.plainSubstrByWidth(message.getString(), panelWidth - 16), 16, y, color);
    }

    ClientLevel level() { return level; }
    BlockPos origin() { return origin; }
    int rotation() { return rotation; }
    BuildingStructure structure() { return structure; }
    BuildingPreviewRenderer.ModelCache modelCache() { return modelCache; }
}
