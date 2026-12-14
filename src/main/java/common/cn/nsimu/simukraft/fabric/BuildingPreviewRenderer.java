package common.cn.nsimu.simukraft.fabric;

import com.mojang.blaze3d.vertex.QuadInstance;
import common.cn.nsimu.simukraft.building.BuildingStructureService;
import common.cn.nsimu.simukraft.building.BuildingTransform;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.FabricRenderState;
import net.fabricmc.fabric.api.client.rendering.v1.RenderStateDataKey;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.blockentity.state.BedRenderState;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.state.PaintingRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.painting.PaintingVariant;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BedBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class BuildingPreviewRenderer {
    private static final RenderStateDataKey<Frame> FRAME = RenderStateDataKey.create(() -> "simukraft_building_preview");
    private static final VoxelShape ORIGIN_MARKER = Shapes.box(-0.03, 0.005, -0.03, 1.03, 0.10, 1.03);

    private BuildingPreviewRenderer() {}

    static void register() {
        LevelRenderEvents.END_EXTRACTION.register(context -> {
            var minecraft = Minecraft.getInstance();
            var state = (FabricRenderState) context.levelState();
            Frame frame = null;
            if (minecraft.screen instanceof BuildingPreviewScreen preview && preview.level() == context.level()
                    && Vec3.atCenterOf(preview.origin()).distanceToSqr(context.levelState().cameraRenderState.pos) < 256.0 * 256.0) {
                var mesh = preview.modelCache().resolve(minecraft, preview);
                frame = new Frame(preview.origin(), mesh);
                for (BedCell bed : mesh.beds()) {
                    BlockPos pos = frame.origin.offset(bed.pos());
                    if (context.level().getBlockState(pos) != bed.state()) {
                        context.levelState().blockEntityRenderStates.add(bed.renderAt(pos));
                    }
                }
                for (PaintingCell painting : mesh.paintings()) {
                    context.levelState().entityRenderStates.add(
                            painting.renderAt(frame.origin, context.levelState().cameraRenderState.pos));
                }
            }
            state.setData(FRAME, frame);
        });
        LevelRenderEvents.END_MAIN.register(context -> {
            Frame frame = ((FabricRenderState) context.levelState()).getData(FRAME);
            if (frame == null) {
                return;
            }
            var camera = context.levelState().cameraRenderState.pos;
            var pose = context.poseStack();
            var buffers = context.bufferSource();
            pose.pushPose();
            try {
                pose.translate(frame.origin.getX() - camera.x, frame.origin.getY() - camera.y, frame.origin.getZ() - camera.z);
                QuadInstance quad = new QuadInstance();
                quad.setLightCoords(LightCoordsUtil.pack(15, 15));
                quad.setOverlayCoords(OverlayTexture.NO_OVERLAY);
                quad.setColor(0xB5FFFFFF);
                var usedTypes = new LinkedHashSet<RenderType>();
                for (Cell cell : frame.mesh.cells()) {
                    pose.pushPose();
                    pose.translate(cell.pos.getX(), cell.pos.getY(), cell.pos.getZ());
                    for (BakedQuad baked : cell.quads) {
                        var type = RenderTypes.entityTranslucent(baked.materialInfo().sprite().atlasLocation(), false);
                        usedTypes.add(type);
                        buffers.getBuffer(type).putBakedQuad(pose.last(), baked, quad);
                    }
                    pose.popPose();
                }
                usedTypes.forEach(buffers::endBatch);
                var lines = RenderTypes.linesTranslucent();
                var edges = buffers.getBuffer(lines);
                ShapeRenderer.renderShape(pose, edges, frame.mesh.bounds, 0, 0, 0, 0xC787CDD5, 1.5F);
                ShapeRenderer.renderShape(pose, edges, ORIGIN_MARKER, 0, 0, 0, 0xFFFFBF66, 2.0F);
                buffers.endBatch(lines);
            } finally {
                pose.popPose();
            }
        });
    }

    static final class ModelCache {
        private int rotation = -1;
        private Object modelSet;
        private Mesh mesh;

        private Mesh resolve(Minecraft minecraft, BuildingPreviewScreen preview) {
            var models = minecraft.getModelManager().getBlockStateModelSet();
            if (rotation == preview.rotation() && modelSet == models && mesh != null) {
                return mesh;
            }
            var states = new LinkedHashMap<BlockPos, BlockState>();
            for (var placed : BuildingStructureService.resolvePlacedBlocks(preview.structure(), BlockPos.ZERO, preview.rotation())) {
                if (!placed.state().isAir() && !placed.state().is(Blocks.STRUCTURE_VOID)) {
                    states.put(placed.relativePos(), placed.state());
                }
            }
            var cells = new ArrayList<Cell>();
            var beds = new ArrayList<BedCell>();
            int minX = 0, minY = 0, minZ = 0;
            int maxX = 1, maxY = 1, maxZ = 1;
            for (var entry : states.entrySet()) {
                BlockPos pos = entry.getKey();
                BlockState state = entry.getValue();
                if (state.getBlock() instanceof BedBlock bed) {
                    beds.add(new BedCell(pos, state, bed));
                } else {
                    var parts = new ArrayList<BlockStateModelPart>();
                    models.get(state).collectParts(RandomSource.create(state.getSeed(pos)), parts);
                    var quads = new ArrayList<BakedQuad>();
                    for (var part : parts) {
                        quads.addAll(part.getQuads(null));
                        for (Direction direction : Direction.values()) {
                            BlockState neighbor = states.get(pos.relative(direction));
                            if (neighbor == null || Block.shouldRenderFace(state, neighbor, direction)) {
                                quads.addAll(part.getQuads(direction));
                            }
                        }
                    }
                    if (!quads.isEmpty()) {
                        cells.add(new Cell(pos, List.copyOf(quads)));
                    }
                }
                minX = Math.min(minX, pos.getX());
                minY = Math.min(minY, pos.getY());
                minZ = Math.min(minZ, pos.getZ());
                maxX = Math.max(maxX, pos.getX() + 1);
                maxY = Math.max(maxY, pos.getY() + 1);
                maxZ = Math.max(maxZ, pos.getZ() + 1);
            }
            mesh = new Mesh(List.copyOf(cells), List.copyOf(beds), resolvePaintings(preview),
                    Shapes.box(minX, minY, minZ, maxX, maxY, maxZ));
            rotation = preview.rotation();
            modelSet = models;
            return mesh;
        }

        void clear() {
            rotation = -1;
            modelSet = null;
            mesh = null;
        }
    }

    private static List<PaintingCell> resolvePaintings(BuildingPreviewScreen preview) {
        var result = new ArrayList<PaintingCell>();
        var variants = preview.level().registryAccess().lookupOrThrow(Registries.PAINTING_VARIANT);
        var rotation = BuildingTransform.rotation(preview.rotation());
        for (var entry : BuildingStructureService.resolvePlacedEntities(preview.structure(), BlockPos.ZERO, preview.rotation())) {
            var data = entry.entityData();
            if (!"minecraft:painting".equals(data.getStringOr("id", ""))) {
                continue;
            }
            Vec3 pos = entry.pos();
            var id = Identifier.tryParse(data.getStringOr("variant", ""));
            if (id == null || !Double.isFinite(pos.x) || !Double.isFinite(pos.y) || !Double.isFinite(pos.z)) {
                continue;
            }
            var variant = variants.get(id);
            if (variant.isEmpty()) {
                continue;
            }
            var direction = rotation.rotate(Direction.from2DDataValue(data.getIntOr("facing", 0)));
            var art = variant.get().value();
            int[] light = new int[art.width() * art.height()];
            Arrays.fill(light, LightCoordsUtil.pack(15, 15));
            result.add(new PaintingCell(pos, direction, art, light));
        }
        return List.copyOf(result);
    }

    private record Frame(BlockPos origin, Mesh mesh) {}
    private record Mesh(List<Cell> cells, List<BedCell> beds, List<PaintingCell> paintings, VoxelShape bounds) {}
    private record Cell(BlockPos pos, List<BakedQuad> quads) {}

    private record BedCell(BlockPos pos, BlockState state, BedBlock block) {
        private BedRenderState renderAt(BlockPos worldPos) {
            var preview = new BedRenderState();
            BlockEntityRenderState.extractBase(new BedBlockEntity(worldPos, state, block.getColor()), preview, null);
            preview.color = block.getColor();
            preview.facing = state.getValue(BedBlock.FACING);
            preview.part = state.getValue(BedBlock.PART);
            return preview;
        }
    }

    private record PaintingCell(Vec3 localPos, Direction facing, PaintingVariant variant, int[] lights) {
        private PaintingRenderState renderAt(BlockPos origin, Vec3 camera) {
            var pos = localPos.add(origin.getX(), origin.getY(), origin.getZ());
            var state = new PaintingRenderState();
            state.entityType = EntityType.PAINTING;
            state.x = pos.x;
            state.y = pos.y;
            state.z = pos.z;
            state.boundingBoxWidth = variant.width();
            state.boundingBoxHeight = variant.height();
            state.distanceToCameraSq = pos.distanceToSqr(camera);
            state.variant = variant;
            state.direction = facing;
            state.lightCoords = lights[0];
            state.lightCoordsPerBlock = lights;
            return state;
        }
    }
}
