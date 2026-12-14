package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingEntityData;
import common.cn.nsimu.simukraft.building.BuildingStructure;
import common.cn.nsimu.simukraft.building.BuildingStructureService;
import common.cn.nsimu.simukraft.building.BuildingTransform;
import common.cn.nsimu.simukraft.building.ConstructionSite;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.painting.Painting;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;

final class ConstructionDecorations {
    private static final double EPSILON = 1.0E-5;

    private ConstructionDecorations() {}

    static Optional<List<Placement>> prepare(ServerLevel level, CityLedger ledger, CityData city,
                                              ConstructionSite site, BuildingStructure structure) {
        // The original builder only consumes the filtered hanging decorations.
        if (structure.entities().isEmpty()) {
            return Optional.of(List.of());
        }
        var rotation = BuildingTransform.rotation(site.rotationDegrees());
        var decorations = new ArrayList<Placement>();
        for (var entry : BuildingStructureService.resolvePlacedEntities(structure, site.origin(), site.rotationDegrees())) {
            if (!finite(entry.pos())) return Optional.empty();
            var id = entry.entityData().getStringOr("id", "");
            boolean painting = "minecraft:painting".equals(id);
            var factory = switch (id) {
                case "minecraft:painting" -> paintingFactory(level, entry, rotation);
                case "minecraft:item_frame", "minecraft:glow_item_frame" ->
                        ConstructionFrames.factory(level, entry.entityData(), rotation, structure.dataVersion());
                default -> null;
            };
            if (factory == null) return Optional.empty();
            var entity = atRecordedCenter(entry, factory);
            if (entity == null || !insideCity(level, ledger, city, entity)
                    || intersectsAnother(entity, decorations)) {
                return Optional.empty();
            }
            // Keep existing painting identities for sites that were already finishing before the update.
            var identity = "simukraft:construction-" + (painting ? "painting:" : "frame:")
                    + site.id() + ":" + decorations.size();
            entity.setUUID(UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)));
            decorations.add(new Placement(entity, factory));
        }
        return Optional.of(List.copyOf(decorations));
    }

    static boolean place(ServerLevel level, List<Placement> decorations) {
        List<Placement> waiting = new ArrayList<>();
        for (Placement placement : decorations) {
            HangingEntity planned = placement.entity();
            BlockPos min = corner(planned, false);
            BlockPos max = corner(planned, true);
            for (int x = min.getX() >> 4; x <= max.getX() >> 4; x++) {
                for (int z = min.getZ() >> 4; z <= max.getZ() >> 4; z++) {
                    if (!level.hasChunkAt(new BlockPos(x << 4, min.getY(), z << 4))) {
                        return false;
                    }
                }
            }
            var present = level.getEntity(planned.getUUID());
            if (present == null) {
                if (!planned.survives()) return false;
                waiting.add(placement);
            } else if (!matches(present, planned)) {
                return false;
            }
        }
        for (Placement placement : waiting) {
            // Use a fresh instance on each attempt because an integration may discard a vetoed spawn.
            var entity = placement.factory().apply(placement.entity().getPos());
            if (entity == null) return false;
            entity.setUUID(placement.entity().getUUID());
            if (!level.addFreshEntity(entity)) return false;
        }
        return true;
    }

    private static Function<BlockPos, HangingEntity> paintingFactory(ServerLevel level, BuildingEntityData entry,
                                                                      Rotation rotation) {
        var id = Identifier.tryParse(entry.entityData().getStringOr("variant", ""));
        int facing = entry.entityData().getIntOr("facing", -1);
        if (id == null || facing < 0 || facing > 3) return null;
        var variant = level.registryAccess().lookupOrThrow(Registries.PAINTING_VARIANT).get(id).orElse(null);
        if (variant == null) return null;
        Direction direction = rotation.rotate(Direction.from2DDataValue(facing));
        return anchor -> new Painting(level, anchor, direction, variant);
    }

    private static HangingEntity atRecordedCenter(BuildingEntityData entry, Function<BlockPos, HangingEntity> factory) {
        var entity = factory.apply(entry.blockPos());
        if (entity == null) return null;
        Vec3 adjustment = entry.pos().subtract(entity.getBoundingBox().getCenter());
        if (adjustment.lengthSqr() > EPSILON * EPSILON) {
            // Rotating an even-width painting can shift its anchor relative to its recorded center.
            if (Math.abs(adjustment.x) > 1 + EPSILON || Math.abs(adjustment.y) > 1 + EPSILON
                    || Math.abs(adjustment.z) > 1 + EPSILON) return null;
            var anchor = entry.blockPos().offset((int) Math.round(adjustment.x),
                    (int) Math.round(adjustment.y), (int) Math.round(adjustment.z));
            entity = factory.apply(anchor);
        }
        return entity != null && entry.pos().distanceToSqr(entity.getBoundingBox().getCenter()) <= EPSILON * EPSILON
                ? entity : null;
    }

    static boolean matches(Entity present, HangingEntity planned) {
        if (!(present instanceof HangingEntity existing) || existing.getType() != planned.getType()
                || existing.getDirection() != planned.getDirection()
                || !existing.getBoundingBox().equals(planned.getBoundingBox())) return false;
        if (existing instanceof Painting painting && planned instanceof Painting expected) {
            return painting.getVariant().equals(expected.getVariant());
        }
        return existing instanceof ItemFrame frame && planned instanceof ItemFrame expected
                && frame.getRotation() == expected.getRotation()
                && frame.isInvisible() == expected.isInvisible()
                && ItemStack.matches(frame.getItem(), expected.getItem());
    }

    private static boolean intersectsAnother(HangingEntity entity, List<Placement> others) {
        return others.stream().anyMatch(other -> other.entity().getBoundingBox().intersects(entity.getBoundingBox()));
    }

    private static boolean insideCity(ServerLevel level, CityLedger ledger, CityData city, HangingEntity entity) {
        BlockPos min = corner(entity, false);
        BlockPos max = corner(entity, true);
        if (level.isOutsideBuildHeight(min) || level.isOutsideBuildHeight(max)
                || !level.getWorldBorder().isWithinBounds(min) || !level.getWorldBorder().isWithinBounds(max)) return false;
        if ((max.getX() >> 4) - (min.getX() >> 4) > 2 || (max.getZ() >> 4) - (min.getZ() >> 4) > 2) return false;
        for (int x = min.getX() >> 4; x <= max.getX() >> 4; x++) {
            for (int z = min.getZ() >> 4; z <= max.getZ() >> 4; z++) {
                if (!ledger.canConstructInOwnedChunk(city, x, z)) return false;
            }
        }
        return true;
    }

    static BlockPos corner(HangingEntity entity, boolean upper) {
        var bounds = entity.getBoundingBox();
        var backing = entity.getDirection().getOpposite().getUnitVec3();
        // Include the supporting cells in the chunk and claim checks.
        return upper
                ? BlockPos.containing(bounds.maxX + Math.max(0, backing.x) - EPSILON,
                        bounds.maxY + Math.max(0, backing.y) - EPSILON,
                        bounds.maxZ + Math.max(0, backing.z) - EPSILON)
                : BlockPos.containing(bounds.minX + Math.min(0, backing.x) + EPSILON,
                        bounds.minY + Math.min(0, backing.y) + EPSILON,
                        bounds.minZ + Math.min(0, backing.z) + EPSILON);
    }

    private static boolean finite(Vec3 point) {
        return Double.isFinite(point.x) && Double.isFinite(point.y) && Double.isFinite(point.z);
    }

    record Placement(HangingEntity entity, Function<BlockPos, HangingEntity> factory) {}
}
