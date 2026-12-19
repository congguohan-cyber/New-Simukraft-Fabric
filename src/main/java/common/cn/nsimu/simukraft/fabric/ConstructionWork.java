package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.building.BuildingBlockData;
import common.cn.nsimu.simukraft.building.BuildingStructureService;
import common.cn.nsimu.simukraft.building.ConstructionMaterials;
import common.cn.nsimu.simukraft.building.ConstructionPhase;
import common.cn.nsimu.simukraft.building.ConstructionSite;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ConstructionJob;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class ConstructionWork {
    static final Comparator<BuildingBlockData> BUILD_ORDER = Comparator
            .comparingInt((BuildingBlockData block) -> block.relativePos().getY())
            .thenComparing(block -> block.state().getBlock() instanceof LiquidBlock)
            .thenComparingInt(block -> block.relativePos().getX())
            .thenComparingInt(block -> block.relativePos().getZ());
    private UUID loadedSite;
    private long loadedTerritoryRevision;
    private long loadedBlueprintRevision;
    private ConstructionPhase invalidPlan;
    private List<BuildingBlockData> blocks = List.of();
    private List<ConstructionDecorations.Placement> decorations = List.of();
    private Map<BlockPos, CompoundTag> blockDetails = Map.of();
    private boolean working;
    private BlockPos routeTarget;
    private Vec3 lastRoutePosition;
    private long lastMovement;


    // Use the worker's already sorted plan. Opening the box must not reprocess a whole blueprint.
    BuildingBlockData currentBlock(ConstructionJob job) {
        if (job.site() == null || !job.site().id().equals(loadedSite) || invalidPlan != null
                || loadedBlueprintRevision != BuildingStructureService.revision()
                || job.entries() < 0 || job.entries() >= blocks.size()) return null;
        return blocks.get(job.entries());
    }

    boolean isWorking() {
        return working;
    }

    void tick(ServerLevel level, CitizenEntity builder) {
        if (level.getGameTime() % 10 != 0) return;
        CityLedger ledger = CityLedger.get(level);
        CityData city = ledger.cityForConstructionWorker(level.dimension().identifier().toString(), builder.getUUID());
        ConstructionJob job = city == null ? null : city.jobForWorker(builder.getUUID());
        if (job != null && job.planningActive()) {
            working = true;
            PlannerWork.tick(level, city, job, builder);
            return;
        }
        if (level.getGameTime() % 20 != 0) return;
        ConstructionSite site = job == null ? null : job.site();
        if (city != null && level.getGameTime() % 100 == 0) {
            ResidentialHousing.assignAvailableHome(level, ledger, city);
        }
        if (site == null || job.phase() == ConstructionPhase.COMPLETE) {
            if (working) {
                builder.getNavigation().stop();
            }
            working = false;
            if (site != null && !job.residenceChecked()) {
                if (!site.id().equals(loadedSite)) {
                    loadPlan(level, ledger, city, site);
                }
                if (invalidPlan == null) {
                    ResidentialHousing.registerCompleted(level, ledger, city, job, blocks);
                } else {
                    ledger.finishResidenceCheck(city, job, null);
                }
            } else {
                loadedSite = null;
                blocks = List.of();
                decorations = List.of();
                blockDetails = Map.of();
            }
            return;
        }
        if (!site.id().equals(loadedSite) || loadedTerritoryRevision != ledger.territoryRevision()
                || loadedBlueprintRevision != BuildingStructureService.revision()) {
            loadPlan(level, ledger, city, site);
        }
        boolean finishing = job.entries() == site.totalBlocks();
        if (invalidPlan != null) {
            ledger.updateConstructionPhase(job, finishing ? ConstructionPhase.DECORATIONS_BLOCKED : invalidPlan);
            return;
        }

        working = true;
        if (CitizenRest.isRestTime(level) || builder.isSleeping()) {
            if (!finishing) ledger.updateConstructionPhase(job, ConstructionPhase.RESTING);
            return;
        }
        if (!level.hasChunkAt(site.buildBoxPos())
                || !(level.getBlockState(site.buildBoxPos()).getBlock() instanceof BuildBoxBlock)) {
            ledger.updateConstructionPhase(job, finishing ? ConstructionPhase.DECORATIONS_BLOCKED : ConstructionPhase.BLOCKED);
            return;
        }
        if (finishing) {
            if (!ConstructionDecorations.place(level, decorations)) {
                ledger.updateConstructionPhase(job, ConstructionPhase.DECORATIONS_BLOCKED);
                return;
            }
            ledger.updateConstructionPhase(job, ConstructionPhase.COMPLETE);
            ResidentialHousing.registerCompleted(level, ledger, city, job, blocks);
            CityStory.BUILT.grantToMembers(level, city);
            if ("industry".equals(job.site().category())) CityStory.FACTORY.grantToMembers(level, city);
            return;
        }

        int entry = job.entries();
        BuildingBlockData planned = blocks.get(entry);
        BlockPos pos = planned.relativePos();
        if (!level.hasChunkAt(pos) || level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !ledger.canConstructInOwnedChunk(city, pos.getX() >> 4, pos.getZ() >> 4)) {
            ledger.updateConstructionPhase(job, ConstructionPhase.BLOCKED);
            return;
        }
        if (builder.distanceToSqr(Vec3.atCenterOf(pos)) > 100.0D) {
            ledger.updateConstructionPhase(job, approach(level, builder, pos));
            return;
        }
        routeTarget = null;
        long charge = site.chargeForEntry(entry);
        if (charge > Math.round(city.funds() * 100.0D)) {
            builder.getNavigation().stop();
            ledger.updateConstructionPhase(job, ConstructionPhase.FUNDS);
            return;
        }
        var target = planned.state();
        var existing = level.getBlockState(pos);
        var details = blockDetails.get(pos);
        if (existing == target || target.isAir() && !site.replaceWithAir()) {
            builder.getNavigation().stop();
            if (!ConstructionBlockDetails.matches(level, pos, details)) {
                ledger.updateConstructionPhase(job, ConstructionPhase.BLOCKED);
                return;
            }
            advance(level, ledger, city, job, charge);
            return;
        }
        if (!existing.isAir() && (!existing.canBeReplaced() || existing.hasBlockEntity()
                || !existing.getFluidState().isEmpty() || ConstructionMaterials.isProtected(existing))) {
            builder.getNavigation().stop();
            ledger.updateConstructionPhase(job, ConstructionPhase.BLOCKED);
            return;
        }
        if (builderNeedsToStepAside(level, builder, pos, target, entry)) {
            ledger.updateConstructionPhase(job, builder.getNavigation().isDone()
                    ? ConstructionPhase.ROUTE_BLOCKED : ConstructionPhase.ROUTE);
            return;
        }
        builder.getNavigation().stop();
        var accepted = ConstructionMaterials.acceptedItems(target);
        var supply = accepted.isEmpty() ? null : ConstructionMaterials.findSupply(level, site.buildBoxPos(), accepted,
                container -> DistrictPanel.sameStockArea(level,city,site.buildBoxPos(),container));
        ItemStack taken = supply == null ? ItemStack.EMPTY : supply.take();
        if (!accepted.isEmpty() && taken.isEmpty()) {
            ledger.updateConstructionPhase(job, ConstructionPhase.MATERIALS);
            return;
        }
        // Use the blueprint's states while it is incomplete, including the two halves of doors and beds.
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
        // Rails otherwise re-route against the unfinished track during onPlace, before we verify the state.
        if (target.getBlock() instanceof BaseRailBlock) flags |= Block.UPDATE_SKIP_ON_PLACE;
        level.setBlock(pos, target, flags);
        boolean placed = level.getBlockState(pos) == target;
        if (!placed || !ConstructionBlockDetails.apply(level, pos, details)) {
            if (placed) {
                // A rejected load may already have filled the temporary block entity.
                level.setBlock(pos, existing, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE
                        | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
            }
            if (supply != null) {
                supply.restore(taken);
            }
            ledger.updateConstructionPhase(job, ConstructionPhase.BLOCKED);
            return;
        }
        advance(level, ledger, city, job, charge);
        if (job.phase() == ConstructionPhase.COMPLETE) builder.swing(InteractionHand.MAIN_HAND);
        else builder.swingAtWork(20);
    }

    private ConstructionPhase approach(ServerLevel level, CitizenEntity builder, BlockPos target) {
        var navigation = builder.getNavigation();
        long now = level.getGameTime();
        if (!target.equals(routeTarget)) {
            routeTarget = target;
            lastRoutePosition = builder.position();
            lastMovement = now;
            navigation.stop();
        } else if (builder.position().distanceToSqr(lastRoutePosition) >= 0.25D) {
            lastRoutePosition = builder.position();
            lastMovement = now;
        }
        boolean stalled = now - lastMovement >= 80;
        if (navigation.isDone() || stalled) {
            navigation.stop();
            // The work radius permits stopping short of an occupied or solid target.
            var path = navigation.createPath(target, 8);
            if (path == null || path.getEndNode() == null) return ConstructionPhase.ROUTE_BLOCKED;
            // A distant job can need several partial paths before it is within building reach.
            var end = Vec3.atBottomCenterOf(path.getEndNode().asBlockPos());
            if (!path.canReach() && end.distanceToSqr(Vec3.atCenterOf(target)) > 100.0D
                    && end.distanceToSqr(Vec3.atCenterOf(target)) >= builder.distanceToSqr(Vec3.atCenterOf(target)) - 1)
                return ConstructionPhase.ROUTE_BLOCKED;
            if (!navigation.moveTo(path, 1.0D)) return ConstructionPhase.ROUTE_BLOCKED;
        }
        return stalled ? ConstructionPhase.ROUTE_BLOCKED : ConstructionPhase.ROUTE;
    }

    private boolean builderNeedsToStepAside(ServerLevel level, CitizenEntity builder, BlockPos pos,
                                            BlockState target, int entry) {
        VoxelShape collision = target.getCollisionShape(level, pos, CollisionContext.of(builder))
                .move(pos.getX(), pos.getY(), pos.getZ());
        var bounds = builder.getBoundingBox();
        if (!Shapes.joinIsNotEmpty(collision, Shapes.create(bounds), BooleanOp.AND)) return false;

        // Discard an approach path whose destination is now inside the blueprint.
        var navigation = builder.getNavigation();
        navigation.stop();
        var feet = builder.blockPosition();
        var candidates = new LinkedHashSet<BlockPos>();
        Vec3 best = null;
        double score = Double.POSITIVE_INFINITY;
        for (var point : BlockPos.betweenClosed(feet.offset(-2, -1, -2), feet.offset(2, 1, 2))) {
            if (!CitizenRest.canStand(level, builder, point)
                    || WalkNodeEvaluator.getPathTypeStatic(builder, point) != PathType.WALKABLE) continue;
            var offset = Vec3.atBottomCenterOf(point).subtract(builder.position());
            var destination = bounds.move(offset);
            if (Shapes.joinIsNotEmpty(collision, Shapes.create(destination), BooleanOp.AND)) continue;
            candidates.add(point.immutable());

            // Only take a single level step directly. Let navigation handle stairs and detours.
            if (point.distManhattan(feet) > 1 || Math.abs(offset.y) > 1.0E-5) continue;
            var swept = bounds.expandTowards(offset);
            if (!level.noCollision(builder, swept) || !level.getEntitiesOfClass(LivingEntity.class, swept,
                    other -> other != builder && !other.isSpectator()).isEmpty()) continue;
            double cost = offset.lengthSqr();
            for (int i = entry + 1; i < Math.min(blocks.size(), entry + 9); i++) {
                var next = blocks.get(i);
                if (!next.state().isAir() && destination.intersects(new AABB(next.relativePos()))) {
                    cost += 10 - (i - entry);
                }
            }
            if (cost < score) {
                score = cost;
                best = offset;
            }
        }
        if (best != null) {
            builder.move(MoverType.SELF, best);
            // Movement may have been clipped. Never charge or build inside the worker.
            if (!Shapes.joinIsNotEmpty(collision, Shapes.create(builder.getBoundingBox()), BooleanOp.AND)) return false;
        }
        if (!candidates.isEmpty()) {
            var path = navigation.createPath(candidates, 0);
            if (path != null && path.canReach()) navigation.moveTo(path, 1.0D);
        }
        return true;
    }

    private void advance(ServerLevel level, CityLedger ledger, CityData city, ConstructionJob job, long charge) {
        ledger.advanceConstruction(city, job, charge, !decorations.isEmpty());
        if (job.phase() == ConstructionPhase.COMPLETE) {
            ResidentialHousing.registerCompleted(level, ledger, city, job, blocks);
            CityStory.BUILT.grantToMembers(level, city);
            if ("industry".equals(job.site().category())) CityStory.FACTORY.grantToMembers(level, city);
        }
    }

    private void loadPlan(ServerLevel level, CityLedger ledger, CityData city, ConstructionSite site) {
        routeTarget = null;
        loadedSite = site.id();
        loadedTerritoryRevision = ledger.territoryRevision();
        loadedBlueprintRevision = BuildingStructureService.revision();
        working = false;
        blocks = List.of();
        decorations = List.of();
        blockDetails = Map.of();
        var structure = BuildingStructureService.loadStructure(site.category(), site.buildingFile()).orElse(null);
        if (structure == null || !structure.structureFileName().equals(site.structureFile())
                || !structure.sha256().equals(site.structureHash()) || structure.blockCount() != site.totalBlocks()) {
            invalidPlan = ConstructionPhase.BLUEPRINT;
            return;
        }
        if (structure.blocks().stream().anyMatch(block -> ConstructionMaterials.isProtected(block.state())
                && !(block.state().getBlock() instanceof ResidentialControlBoxBlock)
                && !(block.state().getBlock() instanceof ServiceBoxBlock))) {
            invalidPlan = ConstructionPhase.SPECIAL_DATA;
            return;
        }
        var plannedDecorations = ConstructionDecorations.prepare(level, ledger, city, site, structure);
        var planned = BuildingStructureService.resolvePlacedBlocks(structure, site.origin(), site.rotationDegrees());
        var details = ConstructionBlockDetails.prepare(level, planned, structure.dataVersion());
        if (plannedDecorations.isEmpty() || details.isEmpty()) {
            invalidPlan = ConstructionPhase.SPECIAL_DATA;
            return;
        }
        invalidPlan = null;
        decorations = plannedDecorations.get();
        blockDetails = details.get();
        blocks = planned.stream().sorted(BUILD_ORDER).toList();
    }
}
